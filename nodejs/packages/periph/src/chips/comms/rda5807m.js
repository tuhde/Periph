'use strict';

const BAND_BASE_KHZ = [87000, 76000, 76000, 65000];
const SPACE_KHZ = [100, 200, 50, 25];

const STC_TIMEOUT_MS = 500;
const STC_POLL_MS = 1;

// Undocumented, measured on real hardware: after standby wake-up or a soft
// reset, the chip needs this long before it will lock onto a subsequent TUNE
// (FM_READY otherwise never asserts, even after minutes). Same requirement as
// the datasheet's power-up sequencing, just not called out for these two cases.
const RESET_RECOVERY_MS = 250;
// Undocumented, measured on real hardware: FM_READY lags STC by up to ~20 ms
// after any register write.
const READY_SETTLE_MS = 30;

const DHIZ = 0x8000;
const DMUTE = 0x4000;
const MONO = 0x2000;
const BASS = 0x1000;
const SEEKUP = 0x0200;
const SEEK = 0x0100;
const SKMODE = 0x0080;
const RDS_EN = 0x0008;
const NEW_METHOD = 0x0004;
const SOFT_RESET = 0x0002;
const ENABLE = 0x0001;

const TUNE = 0x0010;

const DE = 0x0800;
const SOFTMUTE_EN = 0x0200;
const AFCD = 0x0100;

const INT_MODE = 0x8000;

const BAND_65M_50M = 0x0200;

const RDSR = 0x8000;
const STC = 0x4000;
const SF = 0x2000;
const ST = 0x0400;

const FM_TRUE = 0x0100;
const FM_READY = 0x0080;

function sleep(ms) {
    const end = Date.now() + ms;
    while (Date.now() < end) {}
}

function freqToChan(band, space, eastEurope50m, frequencyMhz) {
    const base = (band === 3 && eastEurope50m) ? 50000 : BAND_BASE_KHZ[band];
    const freqKhz = Math.round(frequencyMhz * 1000);
    let chan = Math.round((freqKhz - base) / SPACE_KHZ[space]);
    if (chan < 0) chan = 0;
    if (chan > 1023) chan = 1023;
    return chan;
}

function chanToFreq(band, space, eastEurope50m, chan) {
    const base = (band === 3 && eastEurope50m) ? 50000 : BAND_BASE_KHZ[band];
    return (base + chan * SPACE_KHZ[space]) / 1000.0;
}

/**
 * RDA5807M single-chip FM stereo radio tuner — minimal interface.
 *
 * Tunes to a station, adjusts volume, mutes, and seeks the next station.
 * No configuration required beyond the connection.
 *
 * Unlike most chips in this project, the RDA5807M has no register-pointer
 * byte: writes always start at the fixed register 0x02 and reads always
 * start at the fixed register 0x0A. This driver keeps an in-memory shadow
 * of registers 0x02-0x07 (6 big-endian 16-bit words) and rewrites all of
 * them on every change, since the chip cannot be told to start a write
 * anywhere else.
 *
 * Constructor caveat: JS constructors cannot be async, but the initial tune
 * needs to poll STC (Seek/Tune Complete) before the TUNE bit can be safely
 * cleared. The constructor fires this off unawaited (same fire-and-forget
 * convention used for every other constructor-time register write in this
 * port) — in practice the promise settles before the constructor's next
 * synchronous statement runs, since I2C/SMBus connections are synchronous
 * under the hood, but this is not guaranteed the way a real blocking wait
 * was in the pre-async version. Call `await radio.frequency()` (or any other
 * async method) once before relying on tuned state if this matters for your
 * use case.
 */
class RDA5807MMinimal {
    static BAND_US_EUROPE = 0;
    static BAND_JAPAN = 1;
    static BAND_WORLD = 2;
    static BAND_EAST_EUROPE = 3;

    static SPACE_100K = 0;
    static SPACE_200K = 1;
    static SPACE_50K = 2;
    static SPACE_25K = 3;

    /**
     * @param {import('../../connection/connection').Connection} connection - I²C connection bound to address 0x10.
     * @param {number} [frequencyMhz=100.0] - Initial frequency in MHz.
     * @param {number} [volume=8] - Initial volume, 0 (mute) to 15 (max).
     */
    constructor(connection, frequencyMhz = 100.0, volume = 8) {
        this._conn = connection;
        this._band = RDA5807MMinimal.BAND_WORLD;
        this._space = RDA5807MMinimal.SPACE_100K;
        this._eastEurope50m = false;

        const ctrl = DHIZ | DMUTE | SKMODE | NEW_METHOD | ENABLE;
        const chan = freqToChan(this._band, this._space, this._eastEurope50m, frequencyMhz);
        const chanReg = (chan << 6) | TUNE | (this._band << 2) | this._space;
        const r4 = SOFTMUTE_EN | DE;
        const r5 = INT_MODE | (8 << 8) | (volume & 0x0F);
        const r6 = 0x0000;
        const r7 = (16 << 10) | BAND_65M_50M | 0x0002;

        this._regs = [ctrl, chanReg, r4, r5, r6, r7];
        this._currentFreq = frequencyMhz;
        this._ready = Promise.all([this._writeRegs(), this._waitStc()])
            .then(() => { this._regs[1] &= ~TUNE; });
        this._ready.catch(() => {}); // surfaced by the public methods
    }

    async _writeRegs() {
        const buf = Buffer.alloc(12);
        for (let i = 0; i < 6; i++) buf.writeUInt16BE(this._regs[i] & 0xFFFF, i * 2);
        await this._conn.write(buf);
    }

    async _readStatus(n) {
        const buf = await this._conn.read(n);
        const words = [];
        for (let i = 0; i < n / 2; i++) words.push(buf.readUInt16BE(i * 2));
        return words;
    }

    async _waitStc() {
        let elapsed = 0;
        while (elapsed < STC_TIMEOUT_MS) {
            const [statusA] = await this._readStatus(2);
            if (statusA & STC) return statusA;
            sleep(STC_POLL_MS);
            elapsed += STC_POLL_MS;
        }
        return 0;
    }

    /**
     * Tune to a frequency, blocking until the tune completes.
     * @param {number} frequencyMhz - Target frequency in MHz.
     * @returns {Promise<void>}
     */
    async setFrequency(frequencyMhz) {
        await this._ready;
        const chan = freqToChan(this._band, this._space, this._eastEurope50m, frequencyMhz);
        this._regs[1] = (chan << 6) | TUNE | (this._band << 2) | this._space;
        this._currentFreq = frequencyMhz;
        await this._writeRegs();
        await this._waitStc();
        this._regs[1] &= ~TUNE;
    }

    /** @returns {Promise<number>} Currently tuned frequency in MHz, derived from READCHAN. */
    async frequency() {
        await this._ready;
        const [statusA] = await this._readStatus(2);
        const readchan = statusA & 0x03FF;
        return chanToFreq(this._band, this._space, this._eastEurope50m, readchan);
    }

    /**
     * Set the output volume.
     * @param {number} level - Volume 0 (mute) to 15 (max), logarithmic scale.
     * @returns {Promise<void>}
     */
    async setVolume(level) {
        await this._ready;
        this._regs[3] = (this._regs[3] & ~0x000F) | (level & 0x0F);
        await this._writeRegs();
    }

    /**
     * Mute or unmute the audio output.
     * @param {boolean} enable - True to mute, false for normal operation.
     * @returns {Promise<void>}
     */
    async mute(enable) {
        await this._ready;
        if (enable) this._regs[0] &= ~DMUTE;
        else this._regs[0] |= DMUTE;
        await this._writeRegs();
    }

    /**
     * Seek to the next station, blocking until the seek completes.
     * @param {boolean} [up=true] - True to seek upward, false to seek downward.
     * @returns {Promise<number|null>} New frequency in MHz, or null if the seek failed.
     */
    async seek(up = true) {
        await this._ready;
        if (up) this._regs[0] |= SEEKUP;
        else this._regs[0] &= ~SEEKUP;
        this._regs[0] |= SEEK;
        await this._writeRegs();
        const statusA = await this._waitStc();
        this._regs[0] &= ~SEEK;
        await this._writeRegs();

        if (statusA & SF) return null;
        const readchan = statusA & 0x03FF;
        const freq = chanToFreq(this._band, this._space, this._eastEurope50m, readchan);
        this._currentFreq = freq;
        return freq;
    }
}

/**
 * RDA5807M full interface — extends RDA5807MMinimal with band/spacing
 * configuration, RDS, status, and power management.
 */
class RDA5807MFull extends RDA5807MMinimal {
    /**
     * Reconfigure tuner-level settings. Only options that are provided are changed.
     * Changing band or space re-tunes to the current frequency.
     * @param {object} [options]
     * @param {number} [options.band] - BAND_US_EUROPE, BAND_JAPAN, BAND_WORLD, or BAND_EAST_EUROPE.
     * @param {number} [options.space] - SPACE_100K, SPACE_200K, SPACE_50K, or SPACE_25K.
     * @param {boolean} [options.deEmphasis] - True for 50 µs, false for 75 µs.
     * @param {number} [options.seekThreshold] - Seek SNR threshold, 0-15.
     * @param {boolean} [options.seekMode] - True to stop seeking at the band limit.
     * @param {number} [options.clkMode] - Reference clock select, 0-7.
     * @param {boolean} [options.afcDisable] - True to disable AFC.
     * @param {boolean} [options.eastEurope50m] - Sub-band select when band is BAND_EAST_EUROPE.
     * @returns {Promise<void>}
     */
    async configure(options = {}) {
        await this._ready;
        const { band, space, deEmphasis, seekThreshold, seekMode, clkMode, afcDisable, eastEurope50m } = options;
        let retune = false;
        const currentFreq = await this.frequency();

        if (band !== undefined && band !== this._band) {
            this._band = band;
            retune = true;
        }
        if (space !== undefined && space !== this._space) {
            this._space = space;
            retune = true;
        }
        if (eastEurope50m !== undefined && eastEurope50m !== this._eastEurope50m) {
            this._eastEurope50m = eastEurope50m;
            retune = true;
        }

        this._regs[1] = (this._regs[1] & ~0x000F) | (this._band << 2) | this._space;

        if (deEmphasis !== undefined) {
            if (deEmphasis) this._regs[2] |= DE;
            else this._regs[2] &= ~DE;
        }
        if (afcDisable !== undefined) {
            if (afcDisable) this._regs[2] |= AFCD;
            else this._regs[2] &= ~AFCD;
        }
        if (seekThreshold !== undefined) {
            this._regs[3] = (this._regs[3] & ~0x0F00) | ((seekThreshold & 0x0F) << 8);
        }
        if (seekMode !== undefined) {
            if (seekMode) this._regs[0] |= SKMODE;
            else this._regs[0] &= ~SKMODE;
        }
        if (clkMode !== undefined) {
            this._regs[0] = (this._regs[0] & ~0x0070) | ((clkMode & 0x07) << 4);
        }
        if (eastEurope50m !== undefined) {
            if (eastEurope50m) this._regs[5] &= ~BAND_65M_50M;
            else this._regs[5] |= BAND_65M_50M;
        }

        if (retune) await this.setFrequency(currentFreq);
        else await this._writeRegs();
    }

    /** @param {boolean} enable - True to enable bass boost.
     * @returns {Promise<void>} */
    async setBassBoost(enable) {
        await this._ready;
        if (enable) this._regs[0] |= BASS;
        else this._regs[0] &= ~BASS;
        await this._writeRegs();
    }

    /** @param {boolean} enable - True to force mono, false to allow stereo.
     * @returns {Promise<void>} */
    async setMono(enable) {
        await this._ready;
        if (enable) this._regs[0] |= MONO;
        else this._regs[0] &= ~MONO;
        await this._writeRegs();
    }

    /** @param {boolean} enable - True to enable soft mute (chip default).
     * @returns {Promise<void>} */
    async setSoftmute(enable) {
        await this._ready;
        if (enable) this._regs[2] |= SOFTMUTE_EN;
        else this._regs[2] &= ~SOFTMUTE_EN;
        await this._writeRegs();
    }

    /** @param {boolean} enable - True to enable RDS/RBDS.
     * @returns {Promise<void>} */
    async enableRds(enable) {
        await this._ready;
        if (enable) this._regs[0] |= RDS_EN;
        else this._regs[0] &= ~RDS_EN;
        await this._writeRegs();
    }

    /** @returns {Promise<boolean>} True if a new RDS/RBDS group is available. */
    async rdsReady() {
        await this._ready;
        const [statusA] = await this._readStatus(2);
        return !!(statusA & RDSR);
    }

    /**
     * Read the four raw RDS/RBDS blocks, if a new group is ready. Does not
     * decode group content — the caller interprets the raw blocks.
     * @returns {Promise<number[]|null>} [blockA, blockB, blockC, blockD], or null.
     */
    async readRdsGroup() {
        await this._ready;
        const [statusA, , blockA, blockB, blockC, blockD] = await this._readStatus(12);
        if (!(statusA & RDSR)) return null;
        return [blockA, blockB, blockC, blockD];
    }

    /** @returns {Promise<boolean>} True if the current station is being received in stereo. */
    async isStereo() {
        await this._ready;
        const [statusA] = await this._readStatus(2);
        return !!(statusA & ST);
    }

    /** @returns {Promise<boolean>} True if the current channel is a real station. */
    async isStation() {
        await this._ready;
        const [, statusB] = await this._readStatus(4);
        return !!(statusB & FM_TRUE);
    }

    /** @returns {Promise<boolean>} True if the tuner is ready. */
    async isReady() {
        await this._ready;
        const [, statusB] = await this._readStatus(4);
        return !!(statusB & FM_READY);
    }

    /** @returns {Promise<number>} Raw RSSI, 0 (weakest) to 127 (strongest), logarithmic. */
    async signalStrength() {
        await this._ready;
        const [, statusB] = await this._readStatus(4);
        return (statusB >> 9) & 0x7F;
    }

    /**
     * Power the chip down or up. Powering back up clears the tuner's PLL
     * lock, so waking from standby blocks briefly for the chip to recover,
     * then re-tunes to the last known frequency (mirroring the datasheet's
     * power-up sequencing, which the chip otherwise never recovers from on
     * its own).
     * @param {boolean} enable - True to power down, false to power up.
     * @returns {Promise<void>}
     */
    async standby(enable) {
        await this._ready;
        if (enable) this._regs[0] &= ~ENABLE;
        else this._regs[0] |= ENABLE;
        await this._writeRegs();
        if (!enable) {
            sleep(RESET_RECOVERY_MS);
            await this.setFrequency(this._currentFreq);
            sleep(READY_SETTLE_MS);
        }
    }

    /**
     * Pulse the soft-reset bit, then re-apply the current configuration.
     * A soft reset restores the chip's power-on register defaults and
     * clears the tuner's PLL lock, so this blocks briefly for the chip to
     * recover, then re-tunes to the last known frequency (the chip never
     * reacquires lock on its own otherwise).
     * @returns {Promise<void>}
     */
    async softReset() {
        await this._ready;
        this._regs[0] |= SOFT_RESET;
        await this._writeRegs();
        this._regs[0] &= ~SOFT_RESET;
        await this._writeRegs();
        sleep(RESET_RECOVERY_MS);
        await this.setFrequency(this._currentFreq);
        sleep(READY_SETTLE_MS);
    }
}

module.exports = { RDA5807MMinimal, RDA5807MFull };
