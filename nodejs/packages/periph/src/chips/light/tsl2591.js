'use strict';

const { guard } = require('../../background');
const { TimeoutError } = require('../../errors');

const CMD = 0xA0;
const CMD_FORCE_INT = 0xE4;
const CMD_CLEAR_ALS = 0xE6;
const CMD_CLEAR_BOTH = 0xE7;
const CMD_CLEAR_NP = 0xEA;

const REG_ENABLE = 0x00;
const REG_CONFIG = 0x01;
const REG_AILTL = 0x04;
const REG_NPAILTL = 0x08;
const REG_PERSIST = 0x0C;
const REG_ID = 0x12;
const REG_STATUS = 0x13;
const REG_C0DATAL = 0x14;

const ENABLE_PON = 0x01;
const ENABLE_AEN = 0x02;
const ENABLE_AIEN = 0x10;
const ENABLE_SAI = 0x40;
const ENABLE_NPIEN = 0x80;

const CONFIG_SRESET = 0x80;

const STATUS_AVALID = 0x01;

const SOURCE_ALS = 0x10;
const SOURCE_NO_PERSIST = 0x20;

const AUTO_GAIN_MIN_COUNT = 100;
const AUTO_GAIN_MAX_COUNT = 30000;

// PERSIST.APERS code -> consecutive out-of-range cycles.
const PERSIST_CYCLES = [0, 1, 2, 3, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60];

const GAIN_LOW = 0x00;
const GAIN_MEDIUM = 0x10;
const GAIN_HIGH = 0x20;
const GAIN_MAX = 0x30;

const ATIME_100MS = 0;

// Gains from least to most sensitive, used by autoGain().
const GAINS = [GAIN_LOW, GAIN_MEDIUM, GAIN_HIGH, GAIN_MAX];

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

    /** Interrupt source: STATUS.AINT (persist window). */
    static get SOURCE_ALS() { return SOURCE_ALS; }

    /** Interrupt source: STATUS.NPINTR (no-persist window). */
    static get SOURCE_NO_PERSIST() { return SOURCE_NO_PERSIST; }

    /** Default lower channel-0 limit of autoGain(). */
    static get AUTO_GAIN_MIN_COUNT() { return AUTO_GAIN_MIN_COUNT; }

    /** Default upper channel-0 limit of autoGain(). */
    static get AUTO_GAIN_MAX_COUNT() { return AUTO_GAIN_MAX_COUNT; }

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
        throw new TimeoutError('TSL2591: timeout waiting for AVALID');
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

/**
 * TSL2591 full interface — extends Minimal with raw counts, gain and
 * integration time, auto-gain, power control, the persist and no-persist
 * threshold windows, persistence, sleep-after-interrupt, special-function
 * interrupt commands, status, reset and interrupt delivery.
 */
class TSL2591Full extends TSL2591Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection (1-byte register address).
     */
    constructor(connection) {
        super(connection);
        this._callback = null;
        this._intPinUsed = null;
        this._pollTimer = null;
        this._polling = false;
        this._edgeHandler = guard(this, () => this._service());
    }

    async _writeEnable() {
        await this._writeByte(REG_ENABLE, this._enable);
    }

    async _writeConfig() {
        await this._writeByte(REG_CONFIG, this._gain | this._atime);
        if (this._enable & ENABLE_AEN) {
            // Restart the integration so AVALID only reports data taken with the new setting.
            await this._writeByte(REG_ENABLE, this._enable & ~ENABLE_AEN);
            await this._writeEnable();
        }
    }

    async _command(cmd) {
        await this._conn.write(Buffer.from([cmd]));
    }

    /**
     * Read both ADC channels in one block read (waits for AVALID).
     * @returns {Promise<{ch0: number, ch1: number}>} Channel 0 (visible + IR) and channel 1 (IR) counts.
     */
    async readRaw() {
        return this._readChannels();
    }

    /**
     * Read the illuminance; same as read().
     * @returns {Promise<number>} Lux.
     * @throws {Error} If a channel is saturated.
     */
    async readLux() {
        return this.read();
    }

    /**
     * Set the ADC gain (CONFIG.AGAIN); while the ALS is enabled the integration restarts.
     * @param {number} gain - GAIN_LOW, GAIN_MEDIUM, GAIN_HIGH or GAIN_MAX.
     * @returns {Promise<void>}
     * @throws {RangeError} On any other value.
     */
    async setGain(gain) {
        if (!GAINS.includes(gain)) throw new RangeError('gain must be GAIN_LOW, GAIN_MEDIUM, GAIN_HIGH or GAIN_MAX');
        this._gain = gain;
        await this._writeConfig();
    }

    /**
     * Current ADC gain.
     * @returns {number} GAIN_LOW … GAIN_MAX.
     */
    getGain() { return this._gain; }

    /**
     * Set the integration time (CONFIG.ATIME); while the ALS is enabled the integration restarts.
     * @param {number} atime - ATIME_100MS … ATIME_600MS (0–5).
     * @returns {Promise<void>}
     * @throws {RangeError} On any other value.
     */
    async setIntegrationTime(atime) {
        if (!Number.isInteger(atime) || atime < 0 || atime > 5) throw new RangeError('atime must be 0-5');
        this._atime = atime;
        await this._writeConfig();
    }

    /**
     * Current integration time setting.
     * @returns {number} ATIME_100MS … ATIME_600MS (0–5).
     */
    getIntegrationTime() { return this._atime; }

    /**
     * Current integration time.
     * @returns {number} Integration time in s, (ATIME + 1) × 0.1.
     */
    integrationTime() { return (this._atime + 1) * 0.1; }

    /**
     * Raise or lower the gain until channel 0 lies within the limits: one gain
     * up while channel 0 is below minCount, one gain down while it is above
     * maxCount or a channel saturates, waiting for a fresh integration after
     * every change; stops at the end of the gain range. The integration time
     * is not changed.
     * @param {number} [minCount=100] - Lower channel-0 limit in counts.
     * @param {number} [maxCount=30000] - Upper channel-0 limit in counts.
     * @returns {Promise<number>} The selected gain.
     */
    async autoGain(minCount = AUTO_GAIN_MIN_COUNT, maxCount = AUTO_GAIN_MAX_COUNT) {
        let index = GAINS.indexOf(this._gain);
        for (let step = 0; step < 2 * GAINS.length; step++) {
            const { ch0, ch1 } = await this._readChannels();
            const limit = saturationCount(this._atime);
            if ((ch0 > maxCount || ch0 >= limit || ch1 >= limit) && index > 0) index--;
            else if (ch0 < minCount && index < GAINS.length - 1) index++;
            else break;
            await this.setGain(GAINS[index]);
        }
        return this._gain;
    }

    /**
     * Power up and enable the ALS (ENABLE.PON | AEN); keeps the interrupt enables.
     * @returns {Promise<void>}
     */
    async enable() {
        this._enable |= ENABLE_PON | ENABLE_AEN;
        await this._writeEnable();
    }

    /**
     * Power down (ENABLE.PON = AEN = 0); keeps the interrupt enables.
     * @returns {Promise<void>}
     */
    async disable() {
        this._enable &= ~(ENABLE_PON | ENABLE_AEN);
        await this._writeEnable();
    }

    /**
     * Whether an integration has completed since the ALS was enabled.
     * @returns {Promise<boolean>} STATUS.AVALID.
     */
    async dataValid() {
        return ((await this._readByte(REG_STATUS)) & STATUS_AVALID) !== 0;
    }

    /**
     * Set a channel-0 interrupt window (one 4-byte auto-increment write).
     * @param {number} low - Low threshold, channel-0 counts 0–65535.
     * @param {number} high - High threshold, channel-0 counts 0–65535.
     * @param {boolean} [noPersist=false] - false for AILT/AIHT (persist filter), true for NPAILT/NPAIHT.
     * @returns {Promise<void>}
     * @throws {RangeError} If a value is outside 0–65535.
     */
    async setThresholds(low, high, noPersist = false) {
        for (const v of [low, high]) {
            if (!Number.isInteger(v) || v < 0 || v > 0xFFFF) throw new RangeError('threshold must be 0-65535');
        }
        const reg = noPersist ? REG_NPAILTL : REG_AILTL;
        await this._conn.writeReg(CMD | reg, Buffer.from([low & 0xFF, low >> 8, high & 0xFF, high >> 8]));
    }

    /**
     * Set the persist filter (PERSIST.APERS).
     * @param {number} cycles - 0–60 consecutive out-of-range cycles, rounded to
     *   the nearest valid value (0, 1, 2, 3, 5, 10, 15, …, 60; ties go down).
     * @returns {Promise<void>}
     * @throws {RangeError} If cycles is outside 0–60.
     */
    async setPersistence(cycles) {
        if (!Number.isInteger(cycles) || cycles < 0 || cycles > 60) throw new RangeError('cycles must be 0-60');
        let best = 0;
        PERSIST_CYCLES.forEach((value, code) => {
            if (Math.abs(value - cycles) < Math.abs(PERSIST_CYCLES[best] - cycles)) best = code;
        });
        await this._writeByte(REG_PERSIST, best);
    }

    /**
     * Set ENABLE.SAI: power down at the end of the ALS cycle that raised an interrupt.
     * @param {boolean} enabled - true to sleep after an interrupt.
     * @returns {Promise<void>}
     */
    async setSleepAfterInterrupt(enabled) {
        if (enabled) this._enable |= ENABLE_SAI;
        else this._enable &= ~ENABLE_SAI;
        await this._writeEnable();
    }

    /**
     * Force AINT and NPINTR (special function 0xE4); clear with clearInterrupt({ both: true }).
     * @returns {Promise<void>}
     */
    async forceInterrupt() {
        await this._command(CMD_FORCE_INT);
    }

    /**
     * Clear interrupts with a special function: 0xE6 (ALS), 0xEA (no-persist) or 0xE7 (both).
     * @param {object} [options]
     * @param {boolean} [options.noPersist=false] - Clear the no-persist interrupt instead of the ALS one.
     * @param {boolean} [options.both=false] - Clear both; overrides noPersist.
     * @returns {Promise<void>}
     */
    async clearInterrupt({ noPersist = false, both = false } = {}) {
        await this._command(both ? CMD_CLEAR_BOTH : noPersist ? CMD_CLEAR_NP : CMD_CLEAR_ALS);
    }

    /**
     * Read and decode STATUS.
     * @returns {Promise<{avalid: boolean, aint: boolean, npintr: boolean}>}
     */
    async status() {
        const v = await this._readByte(REG_STATUS);
        return { avalid: (v & STATUS_AVALID) !== 0, aint: (v & SOURCE_ALS) !== 0, npintr: (v & SOURCE_NO_PERSIST) !== 0 };
    }

    /**
     * Read the ID register.
     * @returns {Promise<number>} Device ID (0x50).
     */
    async deviceId() {
        return this._readByte(REG_ID);
    }

    /**
     * Reset the chip (CONFIG.SRESET; a missing acknowledge is ignored) and
     * re-apply the Minimal defaults: medium gain, 100 ms, ALS enabled,
     * interrupts off; waits for AVALID.
     * @returns {Promise<void>}
     */
    async reset() {
        try {
            await this._writeByte(REG_CONFIG, CONFIG_SRESET);
        } catch (e) {
            // the chip may not acknowledge the reset write
        }
        await _wait(10);
        await this._applyDefaults();
    }

    /**
     * Compute lux from raw counts (no bus access); see calculateLux().
     * @param {number} ch0 - Channel 0 count.
     * @param {number} ch1 - Channel 1 count.
     * @param {number} gain - GAIN_LOW … GAIN_MAX.
     * @param {number} atime - ATIME_100MS … ATIME_600MS.
     * @returns {number} Lux; 0 for ch0 = 0.
     */
    luxFromRaw(ch0, ch1, gain, atime) {
        return calculateLux(ch0, ch1, gain, atime);
    }

    /**
     * Enable interrupt sources on INT.
     * @param {number} source - SOURCE_ALS (ENABLE.AIEN), SOURCE_NO_PERSIST (ENABLE.NPIEN) or both or-ed.
     * @returns {Promise<void>}
     */
    async enableInterrupt(source) {
        if (source & SOURCE_ALS) this._enable |= ENABLE_AIEN;
        if (source & SOURCE_NO_PERSIST) this._enable |= ENABLE_NPIEN;
        await this._writeEnable();
    }

    /**
     * Disable interrupt sources.
     * @param {number} source - SOURCE_ALS, SOURCE_NO_PERSIST or both or-ed.
     * @returns {Promise<void>}
     */
    async disableInterrupt(source) {
        if (source & SOURCE_ALS) this._enable &= ~ENABLE_AIEN;
        if (source & SOURCE_NO_PERSIST) this._enable &= ~ENABLE_NPIEN;
        await this._writeEnable();
    }

    /**
     * Read STATUS and clear the reported interrupts with the matching special function.
     * @returns {Promise<number>} Pending sources (SOURCE_ALS | SOURCE_NO_PERSIST), 0 if none.
     */
    async pollInterrupt() {
        const sources = (await this._readByte(REG_STATUS)) & (SOURCE_ALS | SOURCE_NO_PERSIST);
        if (sources === (SOURCE_ALS | SOURCE_NO_PERSIST)) await this.clearInterrupt({ both: true });
        else if (sources === SOURCE_NO_PERSIST) await this.clearInterrupt({ noPersist: true });
        else if (sources === SOURCE_ALS) await this.clearInterrupt();
        return sources;
    }

    /**
     * Subscribe to INT (falling edge). `callback(status)` receives the pending
     * sources as returned by pollInterrupt(), which also clears them. With a
     * pin (options.intPin or connection.intPin) the handler runs on the edge;
     * without one a timer calls pollInterrupt() once per integration time.
     * @param {function} callback - Called with (status).
     * @param {object} [options]
     * @param {import('../../connection/input_pin').InputPin|null} [options.intPin] - Overrides connection.intPin.
     * @returns {Promise<void>}
     */
    async onInterrupt(callback, options = {}) {
        this._callback = callback;
        const intPin = options.intPin ?? this._conn.intPin ?? null;
        this._intPinUsed = intPin;
        if (this._pollTimer) { clearInterval(this._pollTimer); this._pollTimer = null; }
        if (intPin) {
            await intPin.onEdge(this._edgeHandler, 'falling');
        } else {
            this._pollTimer = setInterval(guard(this, () => this._service()), (this._atime + 1) * 100);
        }
    }

    /**
     * Unsubscribe and stop delivery.
     * @returns {Promise<void>}
     */
    async offInterrupt() {
        if (this._intPinUsed) {
            await this._intPinUsed.offEdge(this._edgeHandler);
            this._intPinUsed = null;
        }
        if (this._pollTimer) { clearInterval(this._pollTimer); this._pollTimer = null; }
        this._callback = null;
    }

    async _service() {
        if (this._polling) return;
        this._polling = true;
        try {
            const sources = await this.pollInterrupt();
            if (sources && this._callback) this._callback(sources);
        } finally {
            this._polling = false;
        }
    }
}

module.exports = { TSL2591Minimal, TSL2591Full, calculateLux, saturationCount };
