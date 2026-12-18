'use strict';

const { guard } = require('../../background');
const { TimeoutError } = require('../../errors');

/**
 * Si4702/03 FM stereo radio tuner driver (Silicon Labs, 76-108 MHz).
 *
 * One driver serves both parts: the Si4703 adds an RDS/RBDS decoder to the
 * otherwise identical Si4702.
 *
 * The chip has no register pointer on I2C: a write always starts at register
 * 0x02 and a read always starts at register 0x0A (wrapping from 0x0F to 0x00).
 * The driver keeps a shadow of registers 0x02-0x07 and resends 0x02 upward on
 * every change. Register 0x07 is only written during the crystal start-up and
 * in `standby`.
 *
 * The chip must be reset into 2-wire mode (`reset2wire`) before it answers on
 * the bus. Its 3-wire interface is not SPI compatible and is not supported.
 */

const BAND = { US_EUROPE: 0, JAPAN_WIDE: 1, JAPAN: 2 };
const SPACE = { '200K': 0, '100K': 1, '50K': 2 };
const GPIO = { HIGH_Z: 0, FUNCTION: 1, LOW: 2, HIGH: 3 };
const SOURCE = { RDS_READY: 0x01, SEEK_TUNE_COMPLETE: 0x02 };

const BASE_KHZ = [87500, 76000, 76000];
const TOP_KHZ = [108000, 108000, 90000];
const SPACE_KHZ = [200, 100, 50];

const DEVICEID = 0x1242;

const DSMUTE = 0x8000;
const DMUTE = 0x4000;
const MONO = 0x2000;
const RDSM = 0x0800;
const SKMODE = 0x0400;
const SEEKUP = 0x0200;
const SEEK = 0x0100;
const DISABLE = 0x0040;
const ENABLE = 0x0001;

const TUNE = 0x8000;

const RDSIEN = 0x8000;
const STCIEN = 0x4000;
const RDS = 0x1000;
const DE = 0x0800;
const AGCD = 0x0400;

const VOLEXT = 0x0100;

const AHIZEN = 0x4000;

const RDSR = 0x8000;
const STC = 0x4000;
const SFBL = 0x2000;
const AFCRL = 0x1000;
const RDSS = 0x0800;
const ST = 0x0100;

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

/** Si4702/03 minimal driver: tune, set the volume, mute, seek. */
class Si4703Minimal {
    /**
     * Reset the chip into 2-wire (I2C) mode. Call before creating the I2C bus.
     *
     * With `sdio` (datasheet method 1) SDIO is held low during the rising edge of
     * RST; SEN must be high. Without it (method 2) the board straps GPIO1 and
     * GPIO3 high and only RST is pulsed. The caller releases SDIO afterwards.
     *
     * @param {object} rst - OutputPin wired to RST (active low).
     * @param {object} [sdio] - OutputPin wired to SDIO.
     * @returns {Promise<void>}
     */
    static async reset2wire(rst, sdio = null) {
        if (sdio) await sdio.set(false);
        await rst.set(false);
        await sleep(1);
        await rst.set(true);
        await sleep(1);
    }

    /**
     * @param {object} connection - I2C connection bound to address 0x10 (plain `read`/`write`).
     * @param {number} [frequencyMhz=100.0] - Initial frequency in MHz.
     * @param {number} [volume=8] - Initial volume, 0 (mute) to 15.
     * @param {boolean} [crystalOscillator=false] - True if a 32.768 kHz crystal sits on RCLK and GPIO3.
     * @throws {RangeError} If `volume` or `frequencyMhz` is out of range.
     */
    constructor(connection, frequencyMhz = 100.0, volume = 8, crystalOscillator = false) {
        if (!(volume >= 0 && volume <= 15)) throw new RangeError('volume must be 0-15');
        this._conn = connection;
        this._xosc = !!crystalOscillator;
        this._band = BAND.US_EUROPE;
        this._space = SPACE['100K'];
        this._standby = false;
        this._ahiz = false;
        this._rdsBefore = false;
        this._muteBefore = false;
        this._freqMhz = frequencyMhz;
        this._volume = volume;
        this._callback = null;
        this._edgeHandler = null;
        this._pollTimer = null;
        this._regs = [0, 0, 0, 0, 0, 0];
        this._device = 0;
        this._revision = 0;
        this._firmware = 0;
        this._checkFrequency(frequencyMhz);
    }

    /**
     * Run the initialization sequence (about 0.3 s, 0.9 s with the crystal oscillator) and tune.
     * @returns {Promise<void>}
     * @throws {Error} If DEVICEID is not 0x1242 (chip not found) or the tune times out.
     */
    async init() {
        const words = await this._readWords(16);
        if (words[6] !== DEVICEID) {
            throw new Error(`Si4703 not found (DEVICEID 0x${words[6].toString(16).padStart(4, '0')})`);
        }
        this._regs = words.slice(8, 14);
        if (this._xosc) {
            this._regs[5] = 0x8100;
            await this._writeRegs(5);
            await sleep(500);
        }
        this._regs[0] = DMUTE | SKMODE | ENABLE;
        await this._writeRegs(0);
        await sleep(110);
        const chipid = (await this._readWords(16))[7];
        this._device = (chipid >> 6) & 0x0F;
        this._revision = (chipid >> 10) & 0x3F;
        this._firmware = chipid & 0x3F;

        this._regs[2] = DE;
        this._regs[3] = (0x19 << 8) | (SPACE['100K'] << 4) | this._volume;
        this._regs[4] = (4 << 4) | 8;
        await this._writeRegs(4);
        await this.setFrequency(this._freqMhz);
    }

    async _writeRegs(last) {
        const buf = Buffer.alloc((last + 1) * 2);
        for (let i = 0; i <= last; i++) buf.writeUInt16BE(this._regs[i] & 0xFFFF, i * 2);
        await this._conn.write(buf);
    }

    async _readWords(count) {
        const buf = await this._conn.read(count * 2);
        const words = [];
        for (let i = 0; i < count; i++) words.push(buf.readUInt16BE(i * 2));
        return words;
    }

    _checkActive() {
        if (this._standby) throw new Error('Si4703 is in standby');
    }

    _checkFrequency(frequencyMhz) {
        const khz = Math.round(frequencyMhz * 1000);
        if (khz < BASE_KHZ[this._band] || khz > TOP_KHZ[this._band]) {
            throw new RangeError('frequency outside the band');
        }
    }

    _chan(frequencyMhz) {
        const khz = Math.round(frequencyMhz * 1000);
        const spacing = SPACE_KHZ[this._space];
        return Math.floor((khz - BASE_KHZ[this._band] + Math.floor(spacing / 2)) / spacing);
    }

    async _waitStc(set, pollMs, timeoutMs) {
        let elapsed = 0;
        for (;;) {
            const status = await this._readWords(2);
            if (!!(status[0] & STC) === set) return status;
            if (elapsed >= timeoutMs) throw new TimeoutError('Si4703 timeout waiting for STC');
            await sleep(pollMs);
            elapsed += pollMs;
        }
    }

    /**
     * Tune to the nearest channel, blocking until the tune completes.
     * @param {number} frequencyMhz - Target frequency in MHz.
     * @returns {Promise<void>}
     * @throws {RangeError} If the frequency is outside the selected band.
     * @throws {Error} If the tune times out or the chip is in standby.
     */
    async setFrequency(frequencyMhz) {
        this._checkActive();
        this._checkFrequency(frequencyMhz);
        this._regs[1] = TUNE | this._chan(frequencyMhz);
        await this._writeRegs(1);
        await sleep(60);
        try {
            await this._waitStc(true, 10, 500);
        } finally {
            this._regs[1] &= ~TUNE;
            await this._writeRegs(1);
        }
        await this._waitStc(false, 10, 100);
        this._freqMhz = frequencyMhz;
    }

    /**
     * Read the tuned frequency.
     * @returns {Promise<number>} Frequency in MHz, from READCHAN.
     */
    async frequency() {
        this._checkActive();
        const readchan = (await this._readWords(2))[1] & 0x03FF;
        return (BASE_KHZ[this._band] + readchan * SPACE_KHZ[this._space]) / 1000.0;
    }

    /**
     * Set the output volume.
     * @param {number} level - 0 (mute) to 15 (maximum).
     * @returns {Promise<void>}
     * @throws {RangeError} If `level` is outside 0-15.
     */
    async setVolume(level) {
        if (!(level >= 0 && level <= 15)) throw new RangeError('volume must be 0-15');
        this._regs[3] = (this._regs[3] & ~0x000F) | level;
        await this._writeRegs(3);
    }

    /**
     * Mute or unmute the audio output.
     * @param {boolean} enable - true to mute (DMUTE = 0), false for normal operation.
     * @returns {Promise<void>}
     */
    async mute(enable) {
        if (enable) this._regs[0] &= ~DMUTE;
        else this._regs[0] |= DMUTE;
        await this._writeRegs(0);
    }

    /**
     * Seek to the next station, blocking until the seek completes.
     * @param {boolean} [up=true] - true to seek upward, false downward.
     * @returns {Promise<number|null>} The new frequency in MHz, or null at the band limit or without a station.
     * @throws {Error} If the seek times out.
     */
    async seek(up = true) {
        this._checkActive();
        if (up) this._regs[0] |= SEEKUP;
        else this._regs[0] &= ~SEEKUP;
        this._regs[0] |= SEEK;
        await this._writeRegs(0);
        const channels = Math.floor((TOP_KHZ[this._band] - BASE_KHZ[this._band]) / SPACE_KHZ[this._space]) + 1;
        let status;
        try {
            status = await this._waitStc(true, this._xosc ? 200 : 50, 60 * channels + 1000);
        } finally {
            this._regs[0] &= ~SEEK;
            await this._writeRegs(0);
        }
        await this._waitStc(false, 10, 100);
        if (status[0] & SFBL) return null;
        this._freqMhz = (BASE_KHZ[this._band] + (status[1] & 0x03FF) * SPACE_KHZ[this._space]) / 1000.0;
        return this._freqMhz;
    }
}

/** Si4702/03 full driver: band and seek configuration, RDS, status, standby, interrupt. */
class Si4703Full extends Si4703Minimal {
    /**
     * Select band, channel spacing, de-emphasis and the seek limit behaviour; re-tunes.
     * @param {object} [options]
     * @param {number} [options.band=BAND.US_EUROPE] - BAND_US_EUROPE, BAND_JAPAN_WIDE or BAND_JAPAN.
     * @param {number} [options.space=SPACE_100K] - SPACE_200K, SPACE_100K or SPACE_50K.
     * @param {number} [options.deEmphasisUs=50] - 50 or 75 microseconds.
     * @param {boolean} [options.seekWrap=false] - true to wrap at the band limit.
     * @returns {Promise<void>}
     * @throws {RangeError} If an option is out of range.
     */
    async configure({ band = BAND.US_EUROPE, space = SPACE['100K'], deEmphasisUs = 50, seekWrap = false } = {}) {
        if (![0, 1, 2].includes(band) || ![0, 1, 2].includes(space) || ![50, 75].includes(deEmphasisUs)) {
            throw new RangeError('invalid band, space or de-emphasis');
        }
        this._checkActive();
        this._band = band;
        this._space = space;
        if (deEmphasisUs === 50) this._regs[2] |= DE;
        else this._regs[2] &= ~DE;
        this._regs[3] = (this._regs[3] & ~0x00F0) | (space << 4) | (band << 6);
        if (seekWrap) this._regs[0] &= ~SKMODE;
        else this._regs[0] |= SKMODE;
        await this._writeRegs(3);
        const f = Math.min(Math.max(this._freqMhz, BASE_KHZ[band] / 1000), TOP_KHZ[band] / 1000);
        await this.setFrequency(f);
    }

    /**
     * Set the seek qualifiers.
     * @param {object} [options]
     * @param {number} [options.threshold=25] - RSSI threshold, 0-127.
     * @param {number} [options.snr=4] - SNR threshold, 0 (off) to 7.
     * @param {number} [options.impulse=8] - Impulse-noise threshold, 0 (off) to 15.
     * @returns {Promise<void>}
     * @throws {RangeError} If an option is out of range.
     */
    async configureSeek({ threshold = 25, snr = 4, impulse = 8 } = {}) {
        if (!(threshold >= 0 && threshold <= 127 && snr >= 0 && snr <= 7 && impulse >= 0 && impulse <= 15)) {
            throw new RangeError('seek qualifier out of range');
        }
        this._regs[3] = (this._regs[3] & 0x00FF) | (threshold << 8);
        this._regs[4] = (this._regs[4] & ~0x00FF) | (snr << 4) | impulse;
        await this._writeRegs(4);
    }

    /**
     * Force mono output.
     * @param {boolean} enable - true to force mono, false to allow stereo.
     * @returns {Promise<void>}
     */
    async setMono(enable) {
        if (enable) this._regs[0] |= MONO;
        else this._regs[0] &= ~MONO;
        await this._writeRegs(0);
    }

    /**
     * Configure soft mute.
     * @param {boolean} enable - true to enable soft mute (DSMUTE = 0).
     * @param {number} [rate=0] - Attack/recover rate, 0 (fastest) to 3.
     * @param {number} [attenuation=0] - 0 = 16 dB, 1 = 14 dB, 2 = 12 dB, 3 = 10 dB.
     * @returns {Promise<void>}
     * @throws {RangeError} If `rate` or `attenuation` is outside 0-3.
     */
    async setSoftmute(enable, rate = 0, attenuation = 0) {
        if (!(rate >= 0 && rate <= 3 && attenuation >= 0 && attenuation <= 3)) {
            throw new RangeError('rate and attenuation must be 0-3');
        }
        if (enable) this._regs[0] &= ~DSMUTE;
        else this._regs[0] |= DSMUTE;
        this._regs[4] = (this._regs[4] & 0x0FFF) | (rate << 14) | (attenuation << 12);
        await this._writeRegs(4);
    }

    /**
     * Lower the volume range by 30 dB (VOLEXT).
     * @param {boolean} enable - true for the extended (quieter) range.
     * @returns {Promise<void>}
     */
    async setExtendedVolumeRange(enable) {
        if (enable) this._regs[4] |= VOLEXT;
        else this._regs[4] &= ~VOLEXT;
        await this._writeRegs(4);
    }

    /**
     * Set the stereo/mono blend range (BLNDADJ).
     * @param {number} range - 0 = 31-49, 1 = 37-55, 2 = 19-37, 3 = 25-43 dBuV.
     * @returns {Promise<void>}
     * @throws {RangeError} If `range` is outside 0-3.
     */
    async setStereoBlend(range) {
        if (!(range >= 0 && range <= 3)) throw new RangeError('range must be 0-3');
        this._regs[2] = (this._regs[2] & ~0x00C0) | (range << 6);
        await this._writeRegs(2);
    }

    /**
     * Enable or disable the automatic gain control.
     * @param {boolean} enable - true to enable AGC (AGCD = 0).
     * @returns {Promise<void>}
     */
    async setAgc(enable) {
        if (enable) this._regs[2] &= ~AGCD;
        else this._regs[2] |= AGCD;
        await this._writeRegs(2);
    }

    /**
     * Configure a general-purpose output.
     * @param {number} pin - 1, 2 or 3.
     * @param {number} mode - GPIO.HIGH_Z, GPIO.FUNCTION (pin 2: interrupt, pin 3: stereo), GPIO.LOW or GPIO.HIGH.
     * @returns {Promise<void>}
     * @throws {RangeError} If `pin` or `mode` is invalid, FUNCTION is used on pin 1, or pin 3 is used with the crystal oscillator.
     */
    async setGpio(pin, mode) {
        if (![1, 2, 3].includes(pin) || !(mode >= 0 && mode <= 3)) throw new RangeError('invalid GPIO pin or mode');
        if (pin === 1 && mode === GPIO.FUNCTION) throw new RangeError('GPIO1 has no function mode');
        if (pin === 3 && this._xosc) throw new RangeError('GPIO3 is used by the crystal oscillator');
        const shift = [0, 2, 4][pin - 1];
        this._regs[2] = (this._regs[2] & ~(3 << shift)) | (mode << shift);
        await this._writeRegs(2);
    }

    /**
     * Read the received signal strength.
     * @returns {Promise<number>} RSSI in dBuV, 0-75.
     */
    async signalStrength() {
        this._checkActive();
        return (await this._readWords(1))[0] & 0x00FF;
    }

    /**
     * Check the stereo indicator.
     * @returns {Promise<boolean>} true if the station is received in stereo.
     */
    async isStereo() {
        this._checkActive();
        return !!((await this._readWords(1))[0] & ST);
    }

    /**
     * Check whether the current channel carries a station.
     * @returns {Promise<boolean>} true if AFCRL is clear and RSSI is at least the seek threshold.
     */
    async isStation() {
        this._checkActive();
        const status = (await this._readWords(1))[0];
        return !(status & AFCRL) && (status & 0xFF) >= (this._regs[3] >> 8);
    }

    /**
     * Check for the RDS decoder.
     * @returns {boolean} true on a Si4703, false on a Si4702.
     */
    hasRds() {
        return this._device === 9;
    }

    /**
     * Enable or disable the RDS decoder (verbose mode).
     * @param {boolean} enable
     * @returns {Promise<void>}
     * @throws {Error} On a Si4702 (no RDS).
     */
    async enableRds(enable) {
        if (!this.hasRds()) throw new Error('Si4702 has no RDS');
        if (enable) {
            this._regs[2] |= RDS;
            this._regs[0] |= RDSM;
        } else {
            this._regs[2] &= ~RDS;
            this._regs[0] &= ~RDSM;
        }
        await this._writeRegs(2);
    }

    /**
     * Check RDS synchronisation (verbose mode).
     * @returns {Promise<boolean>}
     */
    async rdsSynchronized() {
        this._checkActive();
        return !!((await this._readWords(1))[0] & RDSS);
    }

    /**
     * Check whether a new RDS group is ready.
     * @returns {Promise<boolean>}
     */
    async rdsReady() {
        this._checkActive();
        return !!((await this._readWords(1))[0] & RDSR);
    }

    /**
     * Read the four RDS blocks if a group is ready.
     * @param {number} [maxErrors=2] - Highest tolerated block error level, 0-2.
     * @returns {Promise<number[]|null>} [A, B, C, D], or null if no group is ready or a block error level exceeds `maxErrors`.
     * @throws {RangeError} If `maxErrors` is outside 0-2.
     */
    async readRdsGroup(maxErrors = 2) {
        if (!(maxErrors >= 0 && maxErrors <= 2)) throw new RangeError('maxErrors must be 0-2');
        this._checkActive();
        const w = await this._readWords(6);
        if (!(w[0] & RDSR)) return null;
        const levels = [(w[0] >> 9) & 3, (w[1] >> 14) & 3, (w[1] >> 12) & 3, (w[1] >> 10) & 3];
        if (levels.some((l) => l > maxErrors)) return null;
        return [w[2], w[3], w[4], w[5]];
    }

    async _setAhiz(enable) {
        const reg7 = (await this._readWords(14))[13];
        const value = enable ? (reg7 | AHIZEN) : (reg7 & ~AHIZEN);
        const buf = Buffer.alloc(12);
        for (let i = 0; i < 5; i++) buf.writeUInt16BE(this._regs[i] & 0xFFFF, i * 2);
        buf.writeUInt16BE(value & 0xFFFF, 10);
        await this._conn.write(buf);
        this._ahiz = enable;
    }

    /**
     * Power the chip down or up. Registers are kept while VIO and RST stay high;
     * the tune, seek and status calls throw while in standby.
     * @param {boolean} enable - true to power down, false to power up and re-tune.
     * @param {boolean} [audioHighImpedance=false] - With `enable`, hold the audio outputs at VIO/2.
     * @returns {Promise<void>}
     */
    async standby(enable, audioHighImpedance = false) {
        if (enable) {
            if (this._standby) return;
            this._rdsBefore = !!(this._regs[2] & RDS);
            this._muteBefore = !!(this._regs[0] & DMUTE);
            this._regs[2] &= ~RDS;
            await this._writeRegs(2);
            if (audioHighImpedance) await this._setAhiz(true);
            this._regs[0] = (this._regs[0] & ~DMUTE) | ENABLE | DISABLE;
            await this._writeRegs(0);
            await sleep(2);
            this._regs[0] &= ~(ENABLE | DISABLE);
            this._standby = true;
        } else {
            if (!this._standby) return;
            if (this._ahiz) await this._setAhiz(false);
            if (this._muteBefore) this._regs[0] |= DMUTE;
            this._regs[0] |= ENABLE;
            this._regs[0] &= ~DISABLE;
            await this._writeRegs(0);
            await sleep(110);
            this._standby = false;
            if (this._rdsBefore) {
                this._regs[2] |= RDS;
                await this._writeRegs(2);
            }
            await this.setFrequency(this._freqMhz);
        }
    }

    /**
     * Read the part identification.
     * @returns {{device: number, revision: number, firmware: number}} device is 1 for the Si4702 and 9 for the Si4703.
     */
    partInfo() {
        return { device: this._device, revision: this._revision, firmware: this._firmware };
    }

    /**
     * Enable interrupt sources on GPIO2.
     * @param {number} source - SOURCE.RDS_READY and/or SOURCE.SEEK_TUNE_COMPLETE.
     * @returns {Promise<void>}
     */
    async enableInterrupt(source) {
        if (source & SOURCE.RDS_READY) this._regs[2] |= RDSIEN;
        if (source & SOURCE.SEEK_TUNE_COMPLETE) this._regs[2] |= STCIEN;
        this._regs[2] = (this._regs[2] & ~0x000C) | (GPIO.FUNCTION << 2);
        await this._writeRegs(2);
    }

    /**
     * Disable interrupt sources; GPIO2 returns to high impedance when none remain.
     * @param {number} source - SOURCE.RDS_READY and/or SOURCE.SEEK_TUNE_COMPLETE.
     * @returns {Promise<void>}
     */
    async disableInterrupt(source) {
        if (source & SOURCE.RDS_READY) this._regs[2] &= ~RDSIEN;
        if (source & SOURCE.SEEK_TUNE_COMPLETE) this._regs[2] &= ~STCIEN;
        if (!(this._regs[2] & (RDSIEN | STCIEN))) this._regs[2] &= ~0x000C;
        await this._writeRegs(2);
    }

    /**
     * Read the pending interrupt sources.
     * @returns {Promise<number>} Bits SOURCE.RDS_READY and SOURCE.SEEK_TUNE_COMPLETE.
     */
    async pollInterrupt() {
        const status = (await this._readWords(1))[0];
        return ((status & RDSR) ? SOURCE.RDS_READY : 0) | ((status & STC) ? SOURCE.SEEK_TUNE_COMPLETE : 0);
    }

    /**
     * Subscribe to GPIO2 pulses: falling edge on `connection.intPin`, or a 20 ms
     * polling timer without one. Call `enableInterrupt` first.
     * @param {function(number): void} callback - Called with the source bits.
     * @returns {Promise<void>}
     */
    async onInterrupt(callback) {
        this._callback = callback;
        const dispatch = async () => {
            const status = await this.pollInterrupt();
            if (status && this._callback) this._callback(status);
        };
        if (this._conn.intPin) {
            this._edgeHandler = guard(this, dispatch);
            await this._conn.intPin.onEdge(this._edgeHandler, 'falling');
        } else {
            this._pollTimer = setInterval(guard(this, dispatch), 20);
        }
    }

    /**
     * Unsubscribe from GPIO2.
     * @returns {Promise<void>}
     */
    async offInterrupt() {
        if (this._conn.intPin && this._edgeHandler) {
            await this._conn.intPin.offEdge(this._edgeHandler);
            this._edgeHandler = null;
        }
        if (this._pollTimer) {
            clearInterval(this._pollTimer);
            this._pollTimer = null;
        }
        this._callback = null;
    }
}

module.exports = { Si4703Minimal, Si4703Full, BAND, SPACE, GPIO, SOURCE };
