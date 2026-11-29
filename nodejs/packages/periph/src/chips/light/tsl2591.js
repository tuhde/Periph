'use strict';

const CMD = 0xA0;

const REG_ENABLE = 0x00;
const REG_CONFIG = 0x01;
const REG_ID = 0x12;
const REG_STATUS = 0x13;
const REG_C0DATAL = 0x14;

const ENABLE_PON = 0x01;
const ENABLE_AEN = 0x02;

const STATUS_AVALID = 0x01;

const GAIN_LOW = 0x00;
const GAIN_MEDIUM = 0x10;
const GAIN_HIGH = 0x20;
const GAIN_MAX = 0x30;

const ATIME_100MS = 0;

// Nominal gain factors of the ams formula, by CONFIG.AGAIN value.
const GAIN_FACTOR = { [GAIN_LOW]: 1, [GAIN_MEDIUM]: 25, [GAIN_HIGH]: 428, [GAIN_MAX]: 9876 };
// Glass attenuation × device factor of the ams DN40 formula.
const LUX_DF = 408;

// AVALID poll step; the timeout is one integration time + 10 % + 10 ms.
const POLL_MS = 5;

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

/**
 * Full-scale ADC count of an integration time.
 * @param {number} atime - ATIME_100MS … ATIME_600MS (0–5).
 * @returns {number} 36863 for 100 ms, 65535 for 200 ms and longer.
 */
function saturationCount(atime) {
    return atime === ATIME_100MS ? 36863 : 65535;
}

/**
 * Convert raw channel counts into lux with the ams DN40 formula:
 * cpl = atime_ms × again / 408, lux = (ch0 − ch1)(1 − ch1/ch0) / cpl with the
 * nominal gain factors 1 / 25 / 428 / 9876.
 * @param {number} ch0 - Channel 0 count (visible + infrared).
 * @param {number} ch1 - Channel 1 count (infrared).
 * @param {number} gain - GAIN_LOW, GAIN_MEDIUM, GAIN_HIGH or GAIN_MAX.
 * @param {number} atime - ATIME_100MS … ATIME_600MS (0–5).
 * @returns {number} Illuminance in lux; 0 for ch0 = 0.
 * @throws {RangeError} If gain or atime is not a valid setting.
 */
function calculateLux(ch0, ch1, gain, atime) {
    if (!(gain in GAIN_FACTOR)) throw new RangeError('gain must be GAIN_LOW, GAIN_MEDIUM, GAIN_HIGH or GAIN_MAX');
    if (!Number.isInteger(atime) || atime < 0 || atime > 5) throw new RangeError('atime must be 0-5');
    if (ch0 <= 0) return 0;
    const cpl = ((atime + 1) * 100 * GAIN_FACTOR[gain]) / LUX_DF;
    return ((ch0 - ch1) * (1 - ch1 / ch0)) / cpl;
}

async function _wait(ms) {
    const scaled = ms * TSL2591Minimal.waitFactor;
    if (scaled > 0) await sleep(scaled);
}

/**
 * TSL2591 very-high-sensitivity ambient light sensor (ams OSRAM) — minimal interface.
 *
 * Channel 0 responds to visible and infrared light, channel 1 to infrared;
 * the two 16-bit integrating ADC counts are combined with the ams DN40
 * formula into lux (dynamic range about 600 000 000 : 1). The I²C address is
 * fixed at 0x29. Every register access starts with the command byte
 * `0xA0 | register`; both channels are read in one 4-byte block read (`0xB4`)
 * so the pair belongs to one integration.
 */
class TSL2591Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection (1-byte register address).
     */
    constructor(connection) {
        this._conn = connection;
        this._gain = GAIN_MEDIUM;
        this._atime = ATIME_100MS;
        this._enable = ENABLE_PON | ENABLE_AEN;
    }

    /** 7-bit I²C address (fixed). */
    static get I2C_ADDRESS() { return 0x29; }

    /** Value of the ID register. */
    static get DEVICE_ID() { return 0x50; }

    /** Low gain (1×). */
    static get GAIN_LOW() { return GAIN_LOW; }

    /** Medium gain (≈ 25×). */
    static get GAIN_MEDIUM() { return GAIN_MEDIUM; }

    /** High gain (≈ 428×). */
    static get GAIN_HIGH() { return GAIN_HIGH; }

    /** Maximum gain (≈ 9876×). */
    static get GAIN_MAX() { return GAIN_MAX; }

    /** 100 ms integration (full scale 36863). */
    static get ATIME_100MS() { return 0; }

    /** 200 ms integration. */
    static get ATIME_200MS() { return 1; }

    /** 300 ms integration. */
    static get ATIME_300MS() { return 2; }

    /** 400 ms integration. */
    static get ATIME_400MS() { return 3; }

    /** 500 ms integration. */
    static get ATIME_500MS() { return 4; }

    /** 600 ms integration. */
    static get ATIME_600MS() { return 5; }

    async _readByte(reg) {
        return (await this._conn.readReg(CMD | reg, 1))[0];
    }

    async _writeByte(reg, value) {
        await this._conn.writeReg(CMD | reg, Buffer.from([value & 0xFF]));
    }

    async _applyDefaults() {
        this._gain = GAIN_MEDIUM;
        this._atime = ATIME_100MS;
        this._enable = ENABLE_PON | ENABLE_AEN;
        await this._writeByte(REG_CONFIG, this._gain | this._atime);
        await this._writeByte(REG_ENABLE, this._enable);
        await this._waitValid();
    }

    async _waitValid() {
        const timeoutMs = (this._atime + 1) * 110 + 10;
        const steps = Math.floor(timeoutMs / POLL_MS) + 1;
        for (let i = 0; i < steps; i++) {
            if ((await this._readByte(REG_STATUS)) & STATUS_AVALID) return;
            await _wait(POLL_MS);
        }
        throw new Error('TSL2591: timeout waiting for AVALID');
    }

    async _readChannels() {
        await this._waitValid();
        const b = await this._conn.readReg(CMD | REG_C0DATAL, 4);
        return { ch0: b[0] | (b[1] << 8), ch1: b[2] | (b[3] << 8) };
    }

    _luxFrom(ch0, ch1) {
        const limit = saturationCount(this._atime);
        if (ch0 >= limit || ch1 >= limit) {
            throw new Error(`TSL2591: channel saturated (ch0=${ch0}, ch1=${ch1})`);
        }
        return calculateLux(ch0, ch1, this._gain, this._atime);
    }

    /**
     * Run the initialization sequence: check ID = 0x50, CONFIG ← 0x10 (medium
     * gain, 100 ms), ENABLE ← 0x03 (PON | AEN) and wait for STATUS.AVALID
     * (polling scaled by `TSL2591Minimal.waitFactor`).
     * @returns {Promise<void>}
     * @throws {Error} If the ID is not 0x50 or AVALID does not come up.
     */
    async init() {
        if ((await this._readByte(REG_ID)) !== TSL2591Minimal.DEVICE_ID) {
            throw new Error('TSL2591: unexpected device ID');
        }
        await this._applyDefaults();
    }

    /**
     * Read the illuminance: waits for AVALID, block-reads both channels and
     * applies the ams formula.
     * @returns {Promise<number>} Lux; 0 when channel 0 reads 0.
     * @throws {Error} If a channel is saturated (count at or above 36863 at 100 ms, 65535 otherwise) or AVALID times out.
     */
    async read() {
        const { ch0, ch1 } = await this._readChannels();
        return this._luxFrom(ch0, ch1);
    }
}

/** Multiplier for every wait (tests set it to 0 to skip the sleeps). */
TSL2591Minimal.waitFactor = 1;

module.exports = { TSL2591Minimal, calculateLux, saturationCount };
