'use strict';

const REG_ALS_CONF_0 = 0x00;
const REG_ALS_WH = 0x01;
const REG_ALS_WL = 0x02;
const REG_POWER_SAVING = 0x03;
const REG_ALS = 0x04;
const REG_WHITE = 0x05;
const REG_ALS_INT = 0x06;
const REG_ID = 0x07;

// ALS_CONF_0 fields; bits 15:13, 10 and 3:2 are reserved and written as 0.
const GAIN_SHIFT = 11;
const GAIN_MASK = 0x1800;
const IT_SHIFT = 6;
const IT_MASK = 0x03C0;
const PERS_SHIFT = 4;
const PERS_MASK = 0x0030;
const INT_EN = 0x0002;
const SD = 0x0001;

const ID_LOW_MASK = 0x00FF;

// Gain → ALS_GAIN code, integration time (ms) → ALS_IT code.
const GAIN_CODES = new Map([[1, 0b00], [2, 0b01], [0.125, 0b10], [0.25, 0b11]]);
const IT_CODES = new Map([[25, 0b1100], [50, 0b1000], [100, 0b0000], [200, 0b0001], [400, 0b0010], [800, 0b0011]]);
const PERSISTENCE = [1, 2, 4, 8];

// Auto-range ladder, least to most sensitive: [gain, integration time ms].
const AUTO_LADDER = [[0.125, 25], [0.25, 25], [1, 25], [2, 25], [2, 50], [2, 100], [2, 200], [2, 400], [2, 800]];

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function _wait(ms) {
    const scaled = ms * VEML7700Minimal.waitFactor;
    if (scaled > 0) await sleep(scaled);
}

// One integration time plus a 10 % margin for the internal oscillator.
function _integrationWaitMs(itMs) {
    return itMs + Math.floor(itMs / 10);
}

/**
 * Resolution for a gain and integration time.
 * @param {number} gain - 0.125, 0.25, 1 or 2.
 * @param {number} itMs - 25, 50, 100, 200, 400 or 800.
 * @returns {number} lx per ALS count (0.0042 at ×2 / 800 ms).
 */
function resolutionFor(gain, itMs) {
    return 0.0042 * (800 / itMs) * (2 / gain);
}

/**
 * VEML7700 high-accuracy ambient light sensor (Vishay) — minimal interface.
 *
 * A 16-bit ALS channel (0 lx to about 140 000 lx, down to 0.0042 lx per
 * count) plus a 16-bit WHITE channel, gain ×1/8 … ×2, integration time
 * 25–800 ms. The I²C address is fixed at 0x10; every command code selects a
 * 16-bit register transferred low byte first. The chip powers up shut down.
 *
 * Conversion (linear): `resolution = 0.0042 · (800 / itMs) · (2 / gain)`,
 * `lux = raw · resolution`. The application note's non-linear correction
 * above about 1000 lx is not applied.
 */
class VEML7700Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection (1-byte command code).
     */
    constructor(connection) {
        this._conn = connection;
        this._gain = 1;
        this._itMs = 100;
        this._conf = 0x0000;
    }

    async _readWord(cmd) {
        const b = await this._conn.readReg(cmd, 2);
        return b[0] | (b[1] << 8);
    }

    async _writeWord(cmd, value) {
        await this._conn.writeReg(cmd, Buffer.from([value & 0xFF, (value >> 8) & 0xFF]));
    }

    _resolution() {
        return resolutionFor(this._gain, this._itMs);
    }

    /**
     * Check the ID (low byte 0x81), write ALS_CONF_0 = 0x0000 (gain ×1,
     * 100 ms, persistence 1, flags off, powered on), turn power saving off
     * and wait two integration times for the first result (scaled by
     * `VEML7700Minimal.waitFactor`).
     * @returns {Promise<void>}
     * @throws {Error} If the ID register does not match.
     */
    async init() {
        if (((await this._readWord(REG_ID)) & ID_LOW_MASK) !== VEML7700Minimal.DEVICE_ID) {
            throw new Error('VEML7700: unexpected device ID');
        }
        this._gain = 1;
        this._itMs = 100;
        this._conf = 0x0000;
        await this._writeWord(REG_ALS_CONF_0, this._conf);
        await this._writeWord(REG_POWER_SAVING, 0x0000);
        await _wait(2 * _integrationWaitMs(this._itMs));
    }

    /**
     * Read the illuminance.
     * @returns {Promise<number>} Illuminance in lux (ALS count × resolution,
     *   linear; 0.0672 lx per count at the defaults, full scale about 4400 lx).
     */
    async readLux() {
        return (await this._readWord(REG_ALS)) * this._resolution();
    }
}

VEML7700Minimal.I2C_ADDRESS = 0x10;
VEML7700Minimal.DEVICE_ID = 0x81;
/** Multiplier for every wait (tests set it to 0 to skip the sleeps). */
VEML7700Minimal.waitFactor = 1;

/**
 * VEML7700 full interface — extends Minimal with the raw and WHITE channels,
 * gain, integration time, persistence, the threshold window and its flags,
 * power saving, shutdown/wake, the device ID and auto-ranging.
 *
 * Configuration writes go through a shadow of ALS_CONF_0 so unrelated fields
 * are preserved.
 */
class VEML7700Full extends VEML7700Minimal {
    async _updateConf(mask, value) {
        this._conf = (this._conf & ~mask) | (value & mask);
        await this._writeWord(REG_ALS_CONF_0, this._conf);
    }

    async _apply(gain, itMs) {
        await this._updateConf(GAIN_MASK | IT_MASK,
            (GAIN_CODES.get(gain) << GAIN_SHIFT) | (IT_CODES.get(itMs) << IT_SHIFT));
        this._gain = gain;
        this._itMs = itMs;
        await _wait(2 * _integrationWaitMs(itMs));
    }

    /**
     * Read the raw ALS count.
     * @returns {Promise<number>} ALS count (0–65535).
     */
    async readRaw() {
        return this._readWord(REG_ALS);
    }

    /**
     * Read the WHITE channel.
     * @returns {Promise<number>} WHITE count (0–65535); no lux conversion is specified.
     */
    async readWhite() {
        return this._readWord(REG_WHITE);
    }

    /**
     * Resolution for the current gain and integration time.
     * @returns {number} lx per ALS count.
     */
    resolution() {
        return this._resolution();
    }

    /**
     * Set the ALS gain (ALS_GAIN) and wait two integration times.
     * @param {number} gain - 0.125 (×1/8), 0.25 (×1/4), 1 or 2.
     * @returns {Promise<void>}
     * @throws {RangeError} If `gain` is not one of these values.
     */
    async setGain(gain) {
        if (!GAIN_CODES.has(gain)) throw new RangeError('gain must be 0.125, 0.25, 1 or 2');
        await this._apply(gain, this._itMs);
    }

    /**
     * Current ALS gain.
     * @returns {number} 0.125, 0.25, 1 or 2.
     */
    getGain() {
        return this._gain;
    }

    /**
     * Set the integration time (ALS_IT) and wait two integration times.
     * @param {number} ms - 25, 50, 100, 200, 400 or 800.
     * @returns {Promise<void>}
     * @throws {RangeError} If `ms` is not one of these values.
     */
    async setIntegrationTime(ms) {
        if (!IT_CODES.has(ms)) throw new RangeError('ms must be 25, 50, 100, 200, 400 or 800');
        await this._apply(this._gain, ms);
    }

    /**
     * Current integration time.
     * @returns {number} 25, 50, 100, 200, 400 or 800 ms.
     */
    getIntegrationTime() {
        return this._itMs;
    }

    /**
     * Set how many consecutive crossings set a threshold flag (ALS_PERS).
     * @param {number} count - 1, 2, 4 or 8.
     * @returns {Promise<void>}
     * @throws {RangeError} If `count` is not one of these values.
     */
    async setPersistence(count) {
        const code = PERSISTENCE.indexOf(count);
        if (code < 0) throw new RangeError('count must be 1, 2, 4 or 8');
        await this._updateConf(PERS_MASK, code << PERS_SHIFT);
    }

    /**
     * Set the threshold window (ALS_WL / ALS_WH) in raw counts.
     * @param {number} low - Low threshold, 0–65535.
     * @param {number} high - High threshold, 0–65535.
     * @returns {Promise<void>}
     * @throws {RangeError} If a threshold is outside 0–65535.
     */
    async setThresholds(low, high) {
        const ok = (v) => Number.isInteger(v) && v >= 0 && v <= 0xFFFF;
        if (!ok(low) || !ok(high)) throw new RangeError('thresholds must be 0-65535');
        await this._writeWord(REG_ALS_WL, low);
        await this._writeWord(REG_ALS_WH, high);
    }

    /**
     * Read the threshold window.
     * @returns {Promise<{low: number, high: number}>} Raw counts.
     */
    async getThresholds() {
        return { low: await this._readWord(REG_ALS_WL), high: await this._readWord(REG_ALS_WH) };
    }

    /**
     * Enable or disable the threshold flags (ALS_INT_EN).
     * @param {boolean} enable - True to set flags in ALS_INT on threshold crossings.
     * @returns {Promise<void>}
     */
    async enableThresholdFlags(enable) {
        await this._updateConf(INT_EN, enable ? INT_EN : 0);
    }

    /**
     * Read the threshold flags (ALS_INT).
     * @returns {Promise<number>} `FLAG_LOW` (0x8000) and/or `FLAG_HIGH` (0x4000).
     */
    async readInterruptFlags() {
        return (await this._readWord(REG_ALS_INT)) & (VEML7700Full.FLAG_LOW | VEML7700Full.FLAG_HIGH);
    }

    /**
     * Configure power saving (POWER_SAVING). Modes 1–4 lengthen the refresh
     * time (600–4100 ms at 100 ms integration time) and lower the supply current.
     * @param {number} mode - 1, 2, 3 or 4.
     * @param {boolean} [enable=true] - True to enable power saving.
     * @returns {Promise<void>}
     * @throws {RangeError} If `mode` is outside 1–4.
     */
    async setPowerSaving(mode, enable = true) {
        if (![1, 2, 3, 4].includes(mode)) throw new RangeError('mode must be 1-4');
        await this._writeWord(REG_POWER_SAVING, ((mode - 1) << 1) | (enable ? 1 : 0));
    }

    /**
     * Shut the sensor down (ALS_SD = 1, 0.5 µA); the last data stays readable.
     * @returns {Promise<void>}
     */
    async shutdown() {
        await this._updateConf(SD, SD);
    }

    /**
     * Power the sensor on (ALS_SD = 0) and wait one integration time.
     * @returns {Promise<void>}
     */
    async wake() {
        await this._updateConf(SD, 0);
        await _wait(_integrationWaitMs(this._itMs));
    }

    /**
     * Read the ID register.
     * @returns {Promise<number>} 0xC481 for the 0x10 part (low byte 0x81 = device ID).
     */
    async readId() {
        return this._readWord(REG_ID);
    }

    /**
     * Pick a gain/integration time that keeps the count in 1000–30000.
     *
     * Reads at the current setting; if the count is outside the window the
     * driver steps along the ladder ×1/8 @ 25 ms, ×1/4 @ 25 ms, ×1 @ 25 ms,
     * ×2 @ 25 … 800 ms (waiting two integration times per step) until the
     * count fits or the end of the ladder is reached.
     * @returns {Promise<number>} Illuminance in lux at the final setting.
     */
    async autoRange() {
        let raw = await this.readRaw();
        for (let i = 0; i < AUTO_LADDER.length; i++) {
            const sensitivity = this._gain * this._itMs;
            let step;
            if (raw < VEML7700Full.AUTO_LOW) {
                step = AUTO_LADDER.find(([g, t]) => g * t > sensitivity);
            } else if (raw > VEML7700Full.AUTO_HIGH) {
                step = AUTO_LADDER.filter(([g, t]) => g * t < sensitivity).pop();
            }
            if (!step) break;
            await this._apply(step[0], step[1]);
            raw = await this.readRaw();
        }
        return raw * this._resolution();
    }
}

VEML7700Full.FLAG_LOW = 0x8000;
VEML7700Full.FLAG_HIGH = 0x4000;
VEML7700Full.AUTO_LOW = 1000;
VEML7700Full.AUTO_HIGH = 30000;

module.exports = { VEML7700Minimal, VEML7700Full, resolutionFor };
