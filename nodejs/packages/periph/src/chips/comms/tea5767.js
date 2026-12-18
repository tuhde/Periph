'use strict';

const { TimeoutError } = require('../../errors');

// Write block bit masks (W1..W5 = index 0..4 of the shadow).
const MUTE = 0x80;     // W1
const SM = 0x40;       // W1
const SUD = 0x80;      // W3
const SSL_SHIFT = 5;   // W3 bits 6:5
const SSL_MASK = 0x60;
const HLSI = 0x10;     // W3
const MS = 0x08;       // W3
const MR = 0x04;       // W3
const ML = 0x02;       // W3
const SWP1 = 0x01;     // W3
const SWP2 = 0x80;     // W4
const STBY = 0x40;     // W4
const BL = 0x20;       // W4
const XTAL = 0x10;     // W4
const SMUTE = 0x08;    // W4
const HCC = 0x04;      // W4
const SNC = 0x02;      // W4
const SI = 0x01;       // W4
const PLLREF = 0x80;   // W5
const DTC = 0x40;      // W5

// Read block bit masks.
const RF = 0x80;       // R1
const BLF = 0x40;      // R1
const STEREO = 0x80;   // R3

const F_IF_HZ = 225000;
const FREQ_MIN_MHZ = 76.0;
const FREQ_MAX_MHZ = 108.0;

// Datasheet Fig 3: PLL and level ADC are valid 10 ms after a write.
const SETTLE_MS = 10;
// RF poll after a preset tune: 18 x 5 ms (+ the 10 ms settle = 100 ms).
const TUNE_POLL_MS = 5;
const TUNE_POLLS = 18;
// Search: poll every 10 ms, give up after 10 s.
const SEEK_POLL_MS = 10;
const SEEK_POLLS = 1000;

function sleep(ms) {
    return new Promise((resolve) => setTimeout(resolve, ms));
}

function frefHz(clock) {
    return clock === 0 ? 32768 : 50000;
}

function freqToPll(frequencyMhz, highSide, clock) {
    // Quantize the input to 1 kHz first so float noise cannot move a rounding edge.
    const fHz = Math.floor(frequencyMhz * 1000 + 0.5) * 1000;
    const fLo = highSide ? fHz + F_IF_HZ : fHz - F_IF_HZ;
    const fref = frefHz(clock);
    // Round half up: floor((4*fLo + fref/2) / fref).
    const n = Math.floor((8 * fLo + fref) / (2 * fref));
    return Math.max(0, Math.min(0x3FFF, n));
}

function pllToFreq(pll, highSide, clock) {
    const loX4 = pll * frefHz(clock);
    const fX4 = highSide ? loX4 - 4 * F_IF_HZ : loX4 + 4 * F_IF_HZ;
    // Round to the nearest 50 kHz.
    const steps = Math.floor((fX4 + 100000) / 200000);
    return steps / 20;
}

function checkFrequency(frequencyMhz) {
    if (!(frequencyMhz >= FREQ_MIN_MHZ && frequencyMhz <= FREQ_MAX_MHZ)) {
        throw new RangeError('frequencyMhz must be 76.0-108.0');
    }
}

/**
 * TEA5767 single-chip FM stereo radio — minimal interface.
 *
 * Tunes to a station, mutes, and seeks the next station. No configuration
 * required beyond the connection.
 *
 * The TEA5767 has no registers: every write sends five control bytes in
 * fixed order and every read returns five status bytes. This driver keeps a
 * 5-byte shadow of the control bytes and always writes all of them.
 * Defaults match the common modules: 32.768 kHz crystal, high-side
 * injection, US/Europe search band, 50 µs de-emphasis, soft mute, high cut
 * control and stereo noise cancelling on.
 *
 * Initial tune: JS constructors cannot be async, so the first write starts
 * in the constructor and every public method awaits it first. `await
 * fm.init()` right after construction to surface a bus error at a
 * predictable point.
 */
class TEA5767Minimal {
    /**
     * @param {import('../../connection/connection').Connection} connection - I²C connection bound to address 0x60 (plain read/write).
     * @param {number} [frequencyMhz=100.0] - Initial frequency in MHz, 76.0-108.0.
     * @throws {RangeError} If the frequency is outside 76.0-108.0 MHz.
     */
    constructor(connection, frequencyMhz = 100.0) {
        checkFrequency(frequencyMhz);
        this._conn = connection;
        this._band = 0;
        this._clock = 0;
        this._highSide = true;
        this._muted = false;
        this._freq = frequencyMhz;
        const pll = freqToPll(frequencyMhz, true, 0);
        this._w = [
            (pll >> 8) & 0x3F,
            pll & 0xFF,
            (2 << SSL_SHIFT) | HLSI,
            XTAL | SMUTE | HCC | SNC,
            0x00,
        ];
        this._ready = this._write().then(() => this._waitTuned());
        // Re-raised by every public method; mark handled so it never
        // surfaces as an unhandled rejection on its own.
        this._ready.catch(() => {});
    }

    /**
     * Wait for the initial tune started by the constructor. Optional — every
     * other method awaits it too.
     * @returns {Promise<void>}
     */
    async init() {
        await this._ready;
    }

    async _write() {
        await this._conn.write(Buffer.from(this._w));
        await sleep(SETTLE_MS);
    }

    async _read() {
        return Buffer.from(await this._conn.read(5));
    }

    _setPll(pll) {
        this._w[0] = (this._w[0] & 0xC0) | ((pll >> 8) & 0x3F);
        this._w[1] = pll & 0xFF;
    }

    _setBit(index, mask, enable) {
        if (enable) this._w[index] |= mask;
        else this._w[index] &= ~mask & 0xFF;
    }

    async _waitTuned() {
        if (this._w[3] & STBY) return;
        for (let i = 0; i < TUNE_POLLS; i++) {
            if ((await this._read())[0] & RF) return;
            await sleep(TUNE_POLL_MS);
        }
    }

    async _tune(frequencyMhz) {
        this._setPll(freqToPll(frequencyMhz, this._highSide, this._clock));
        this._freq = frequencyMhz;
        await this._write();
        await this._waitTuned();
    }

    /**
     * Preset-tune to a frequency, resolving once the tuning has settled.
     * @param {number} frequencyMhz - Target frequency in MHz, 76.0-108.0.
     * @returns {Promise<void>}
     * @throws {RangeError} If the frequency is outside 76.0-108.0 MHz.
     */
    async setFrequency(frequencyMhz) {
        await this._ready;
        checkFrequency(frequencyMhz);
        await this._tune(frequencyMhz);
    }

    /**
     * Read the currently tuned frequency from the chip.
     * @returns {Promise<number>} Frequency in MHz from the PLL word in R1/R2, rounded to 0.05 MHz.
     */
    async frequency() {
        await this._ready;
        const r = await this._read();
        return pllToFreq(((r[0] & 0x3F) << 8) | r[1], this._highSide, this._clock);
    }

    /**
     * Mute or unmute the audio output.
     * @param {boolean} enable - true to mute both channels, false to unmute.
     * @returns {Promise<void>}
     */
    async mute(enable) {
        await this._ready;
        this._muted = !!enable;
        this._setBit(0, MUTE, enable);
        await this._write();
    }

    /**
     * Search for the next station, resolving when the search ends. The audio
     * is muted during the search. At the band limit the tuner is re-tuned to
     * the frequency it had before the seek.
     * @param {boolean} [up=true] - true to search upward in frequency, false downward.
     * @returns {Promise<number|null>} Found frequency in MHz, or null at the band limit.
     * @throws {Error} If the search does not finish within 10 s.
     */
    async seek(up = true) {
        await this._ready;
        const f0 = this._freq;
        const start = up ? f0 + 0.1 : f0 - 0.1;
        this._setPll(freqToPll(start, this._highSide, this._clock));
        this._w[0] |= SM | MUTE;
        this._setBit(2, SUD, up);
        await this._write();
        let r = null;
        for (let i = 0; i < SEEK_POLLS; i++) {
            const s = await this._read();
            if (s[0] & RF) { r = s; break; }
            await sleep(SEEK_POLL_MS);
        }
        this._w[0] &= ~SM & 0xFF;
        this._setBit(0, MUTE, this._muted);
        if (r === null) {
            await this._tune(f0);
            throw new TimeoutError('TEA5767 seek timeout');
        }
        const pll = ((r[0] & 0x3F) << 8) | r[1];
        this._setPll(pll);
        await this._write();
        if (r[0] & BLF) {
            await this._tune(f0);
            return null;
        }
        await this._waitTuned();
        this._freq = pllToFreq(pll, this._highSide, this._clock);
        return this._freq;
    }
}

/**
 * TEA5767 full interface — extends TEA5767Minimal with band, clock,
 * injection and audio-processing configuration, standby, the software
 * ports, and status readout.
 */
class TEA5767Full extends TEA5767Minimal {
    static BAND_US_EUROPE = 0;
    static BAND_JAPAN = 1;

    static CLOCK_32K = 0;
    static CLOCK_13M = 1;
    static CLOCK_6M5 = 2;

    static DE_EMPHASIS_50US = 0;
    static DE_EMPHASIS_75US = 1;

    static SSL_LOW = 1;
    static SSL_MID = 2;
    static SSL_HIGH = 3;

    /**
     * Change tuner-level settings and re-tune to the current frequency. Only
     * the options given are changed. The PLL word is recomputed because clock
     * and injection side change its meaning.
     * @param {object} [options]
     * @param {number} [options.band] - BAND_US_EUROPE (87.5-108 MHz) or BAND_JAPAN (76-91 MHz); bounds the search only.
     * @param {number} [options.clock] - CLOCK_32K, CLOCK_13M or CLOCK_6M5.
     * @param {boolean} [options.highSideInjection] - true for high-side, false for low-side LO injection.
     * @param {number} [options.deEmphasis] - DE_EMPHASIS_50US or DE_EMPHASIS_75US.
     * @param {number} [options.searchStopLevel] - SSL_LOW, SSL_MID or SSL_HIGH.
     * @returns {Promise<void>}
     * @throws {RangeError} If a constant is out of range.
     */
    async configure({ band, clock, highSideInjection, deEmphasis, searchStopLevel } = {}) {
        await this._ready;
        if (band !== undefined && band !== 0 && band !== 1) {
            throw new RangeError('band must be BAND_US_EUROPE or BAND_JAPAN');
        }
        if (clock !== undefined && ![0, 1, 2].includes(clock)) {
            throw new RangeError('clock must be CLOCK_32K, CLOCK_13M or CLOCK_6M5');
        }
        if (searchStopLevel !== undefined && ![1, 2, 3].includes(searchStopLevel)) {
            throw new RangeError('searchStopLevel must be SSL_LOW, SSL_MID or SSL_HIGH');
        }
        if (band !== undefined) {
            this._band = band;
            this._setBit(3, BL, band === 1);
        }
        if (clock !== undefined) {
            this._clock = clock;
            this._setBit(3, XTAL, clock === 0);
            this._setBit(4, PLLREF, clock === 2);
        }
        if (highSideInjection !== undefined) {
            this._highSide = !!highSideInjection;
            this._setBit(2, HLSI, this._highSide);
        }
        if (deEmphasis !== undefined) this._setBit(4, DTC, deEmphasis === 1);
        if (searchStopLevel !== undefined) {
            this._w[2] = (this._w[2] & ~SSL_MASK & 0xFF) | (searchStopLevel << SSL_SHIFT);
        }
        await this._tune(this._freq);
    }

    async _setAndWrite(index, mask, enable) {
        await this._ready;
        this._setBit(index, mask, enable);
        await this._write();
    }

    /**
     * Force mono or allow stereo.
     * @param {boolean} enable - true to force mono, false to allow stereo.
     * @returns {Promise<void>}
     */
    async setMono(enable) { await this._setAndWrite(2, MS, enable); }

    /**
     * Mute the left and/or right channel; a muted channel forces mono.
     * @param {boolean} left - true to mute the left channel.
     * @param {boolean} right - true to mute the right channel.
     * @returns {Promise<void>}
     */
    async setChannelMute(left, right) {
        await this._ready;
        this._setBit(2, ML, left);
        this._setBit(2, MR, right);
        await this._write();
    }

    /**
     * Enable or disable soft mute (attenuation at low RF level).
     * @param {boolean} enable - true to enable soft mute.
     * @returns {Promise<void>}
     */
    async setSoftMute(enable) { await this._setAndWrite(3, SMUTE, enable); }

    /**
     * Enable or disable high cut control (signal-dependent audio bandwidth).
     * @param {boolean} enable - true to enable high cut control.
     * @returns {Promise<void>}
     */
    async setHighCutControl(enable) { await this._setAndWrite(3, HCC, enable); }

    /**
     * Enable or disable stereo noise cancelling (signal-dependent blend).
     * @param {boolean} enable - true to enable stereo noise cancelling.
     * @returns {Promise<void>}
     */
    async setStereoNoiseCancel(enable) { await this._setAndWrite(3, SNC, enable); }

    /**
     * Enter or leave standby (low-current mode, bus stays active). Leaving
     * standby resolves once the tuning has settled.
     * @param {boolean} enable - true to enter standby, false to wake up.
     * @returns {Promise<void>}
     */
    async standby(enable) {
        await this._setAndWrite(3, STBY, enable);
        if (!enable) await this._waitTuned();
    }

    /**
     * Drive one of the open-collector software ports.
     * @param {number} port - 1 (SWPORT1) or 2 (SWPORT2).
     * @param {boolean} high - true releases the pin (HIGH), false pulls it LOW.
     * @returns {Promise<void>}
     * @throws {RangeError} If port is not 1 or 2.
     */
    async setPort(port, high) {
        if (port === 1) await this._setAndWrite(2, SWP1, high);
        else if (port === 2) await this._setAndWrite(3, SWP2, high);
        else throw new RangeError('port must be 1 or 2');
    }

    /**
     * Route the ready flag to pin SWPORT1 instead of software port 1.
     * @param {boolean} enable - true to make SWPORT1 the ready-flag output.
     * @returns {Promise<void>}
     */
    async setSearchIndicator(enable) { await this._setAndWrite(3, SI, enable); }

    async _status() {
        await this._ready;
        return this._read();
    }

    /**
     * Check the ready flag.
     * @returns {Promise<boolean>} true if the last preset or search has completed.
     */
    async isReady() { return ((await this._status())[0] & RF) !== 0; }

    /**
     * Check the band limit flag.
     * @returns {Promise<boolean>} true if a search ran into the band limit.
     */
    async bandLimitReached() { return ((await this._status())[0] & BLF) !== 0; }

    /**
     * Check the stereo indicator.
     * @returns {Promise<boolean>} true if the station is received in stereo.
     */
    async isStereo() { return ((await this._status())[2] & STEREO) !== 0; }

    /**
     * Read the level ADC.
     * @returns {Promise<number>} Signal level 0-15 (about 3 dB per step, no absolute scale).
     */
    async signalLevel() { return (await this._status())[3] >> 4; }

    /**
     * Read the IF counter.
     * @returns {Promise<number>} Raw IF count 0-127; about 0x37 (225 kHz) when on tune.
     */
    async ifCounter() { return (await this._status())[2] & 0x7F; }

    /**
     * Read and decode all status fields from one 5-byte read.
     * @returns {Promise<{frequencyMhz: number, ready: boolean, bandLimit: boolean, stereo: boolean, signalLevel: number, ifCounter: number}>}
     */
    async readStatus() {
        const r = await this._status();
        return {
            frequencyMhz: pllToFreq(((r[0] & 0x3F) << 8) | r[1], this._highSide, this._clock),
            ready: (r[0] & RF) !== 0,
            bandLimit: (r[0] & BLF) !== 0,
            stereo: (r[2] & STEREO) !== 0,
            signalLevel: r[3] >> 4,
            ifCounter: r[2] & 0x7F,
        };
    }
}

module.exports = { TEA5767Minimal, TEA5767Full };
