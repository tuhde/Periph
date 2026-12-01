'use strict';

const REG_UV_CONF = 0x00;
const REG_UVA_DATA = 0x07;
const REG_UVB_DATA = 0x09;
const REG_UVCOMP1_DATA = 0x0A;
const REG_UVCOMP2_DATA = 0x0B;
const REG_ID = 0x0C;

// UV_CONF (0x00, low byte); bit 7 and the high byte are reserved.
const UV_IT_MASK = 0x70;
const HD = 0x08;
const UV_TRIG = 0x04;
const UV_AF = 0x02;
const SD = 0x01;
const CONF_MASK = 0x7F;

// Minimal default: 100 ms integration, normal dynamic, continuous, powered on.
const DEFAULT_UV_CONF = 0x10;
const ID_MASK = 0x0FFF;

const UV_IT_MS = [50, 100, 200, 400, 800];

// Default UV-index coefficients (application note 84339, open air, 100 ms).
const DEFAULT_COEFFICIENTS = { a: 2.22, b: 1.33, c: 2.95, d: 1.74, uvaResponse: 0.001461, uvbResponse: 0.002591 };
const RESPONSE_IT_MS = 100;

// Datasheet responsivity at 50 ms in counts per µW/cm².
const UVA_RESPONSIVITY = 0.93;
const UVB_RESPONSIVITY = 2.1;
const RESPONSIVITY_IT_MS = 50;
// 1 µW/cm² = 0.01 W/m².
const UW_CM2_TO_W_M2 = 0.01;

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function _wait(ms) {
    const scaled = ms * VEML6075Minimal.waitFactor;
    if (scaled > 0) await sleep(scaled);
}

// One integration time plus a 10 % margin for the internal oscillator.
function _measurementWaitMs(itMs) {
    return itMs + Math.floor(itMs / 10);
}

/**
 * VEML6075 UVA and UVB light sensor (Vishay) — minimal interface.
 *
 * Measures UVA (peak 365 nm) and UVB (peak 330 nm) as 16-bit counts plus two
 * compensation channels (UVcomp1 visible, UVcomp2 infrared) used to subtract
 * the visible/IR contribution from the UV index. The I²C address is fixed at
 * 0x10; every command code selects a 16-bit register transferred low byte
 * first. There is no interrupt output.
 *
 * UV index (Vishay application note 84339):
 * `uvaComp = uva − a·uvcomp1 − b·uvcomp2`, `uvbComp = uvb − c·uvcomp1 − d·uvcomp2`,
 * `uvIndex = (uvaComp·uvaResponse + uvbComp·uvbResponse) / 2`. The default
 * coefficients (a 2.22, b 1.33, c 2.95, d 1.74, uvaResponse 0.001461,
 * uvbResponse 0.002591) apply to the open-air sensor at 100 ms and the normal
 * dynamic setting; the responses are scaled by `100 / integration time`. The
 * high-dynamic setting is not compensated.
 */
class VEML6075Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection (1-byte command code).
     */
    constructor(connection) {
        this._conn = connection;
        this._itMs = 100;
        this._coef = { ...DEFAULT_COEFFICIENTS };
    }

    async _readWord(cmd) {
        const b = await this._conn.readReg(cmd, 2);
        return b[0] | (b[1] << 8);
    }

    async _writeWord(cmd, value) {
        await this._conn.writeReg(cmd, Buffer.from([value & 0xFF, (value >> 8) & 0xFF]));
    }

    async _readChannels() {
        return {
            uva: await this._readWord(REG_UVA_DATA),
            uvb: await this._readWord(REG_UVB_DATA),
            uvcomp1: await this._readWord(REG_UVCOMP1_DATA),
            uvcomp2: await this._readWord(REG_UVCOMP2_DATA),
        };
    }

    _uvIndex({ uva, uvb, uvcomp1, uvcomp2 }) {
        const c = this._coef;
        const scale = RESPONSE_IT_MS / this._itMs;
        const uvaComp = uva - c.a * uvcomp1 - c.b * uvcomp2;
        const uvbComp = uvb - c.c * uvcomp1 - c.d * uvcomp2;
        return (uvaComp * c.uvaResponse * scale + uvbComp * c.uvbResponse * scale) / 2;
    }

    /**
     * Check the ID (0x0026 with mask 0x0FFF), write UV_CONF = 0x10 (100 ms,
     * normal dynamic, continuous, powered on) and wait for the first
     * measurement (scaled by `VEML6075Minimal.waitFactor`).
     * @returns {Promise<void>}
     * @throws {Error} If the ID register does not match.
     */
    async init() {
        if (((await this._readWord(REG_ID)) & ID_MASK) !== VEML6075Minimal.DEVICE_ID) {
            throw new Error('VEML6075: unexpected device ID');
        }
        await this._writeWord(REG_UV_CONF, DEFAULT_UV_CONF);
        this._itMs = 100;
        await _wait(_measurementWaitMs(this._itMs));
    }

    /**
     * Read UVA, UVB and the compensated UV index.
     * @returns {Promise<{uva: number, uvb: number, uvIndex: number}>} Raw UVA and
     *   UVB counts (0–65535) and the dimensionless UV index.
     */
    async read() {
        const ch = await this._readChannels();
        return { uva: ch.uva, uvb: ch.uvb, uvIndex: this._uvIndex(ch) };
    }
}

VEML6075Minimal.I2C_ADDRESS = 0x10;
VEML6075Minimal.DEVICE_ID = 0x0026;
/** Multiplier for every wait (tests set it to 0 to skip the sleeps). */
VEML6075Minimal.waitFactor = 1;

/**
 * VEML6075 full interface — extends Minimal with the single channels, the
 * compensation channels, irradiance, integration time, the high-dynamic
 * setting, shutdown, active-force mode and trigger, the UV-index coefficients
 * and the device ID. UV_CONF fields are changed by read-modify-write; the
 * reserved bits and UV_TRIG are written as 0.
 */
class VEML6075Full extends VEML6075Minimal {
    async _updateConf(mask, value) {
        const conf = (await this._readWord(REG_UV_CONF)) & CONF_MASK & ~UV_TRIG;
        await this._writeWord(REG_UV_CONF, (conf & ~mask) | (value & mask));
    }

    /**
     * Read the raw UVA output.
     * @returns {Promise<number>} UVA_DATA counts (0–65535).
     */
    async readUva() {
        return this._readWord(REG_UVA_DATA);
    }

    /**
     * Read the raw UVB output.
     * @returns {Promise<number>} UVB_DATA counts (0–65535).
     */
    async readUvb() {
        return this._readWord(REG_UVB_DATA);
    }

    /**
     * Read the two compensation channels.
     * @returns {Promise<{uvcomp1: number, uvcomp2: number}>} Visible and infrared response counts.
     */
    async readComp() {
        return { uvcomp1: await this._readWord(REG_UVCOMP1_DATA), uvcomp2: await this._readWord(REG_UVCOMP2_DATA) };
    }

    /**
     * Read the four raw data channels.
     * @returns {Promise<{uva: number, uvb: number, uvcomp1: number, uvcomp2: number}>} Counts.
     */
    async readAll() {
        return this._readChannels();
    }

    /**
     * Read the compensated UV index.
     * @returns {Promise<number>} Dimensionless UV index.
     */
    async readUvIndex() {
        return this._uvIndex(await this._readChannels());
    }

    /**
     * Read the UVA irradiance from the datasheet responsivity (0.93 counts per
     * µW/cm² at 50 ms, scaled by the integration time); not compensated.
     * @returns {Promise<number>} Irradiance in W/m².
     */
    async readUvaIrradiance() {
        return this._irradiance(await this.readUva(), UVA_RESPONSIVITY);
    }

    /**
     * Read the UVB irradiance from the datasheet responsivity (2.1 counts per
     * µW/cm² at 50 ms, scaled by the integration time); not compensated.
     * @returns {Promise<number>} Irradiance in W/m².
     */
    async readUvbIrradiance() {
        return this._irradiance(await this.readUvb(), UVB_RESPONSIVITY);
    }

    _irradiance(counts, responsivity) {
        const perUwCm2 = responsivity * this._itMs / RESPONSIVITY_IT_MS;
        return counts / perUwCm2 * UW_CM2_TO_W_M2;
    }

    /**
     * Set the integration time (UV_IT). Wait one integration time before the
     * next read; the chip returns the previous result until then.
     * @param {number} milliseconds - 50, 100, 200, 400 or 800.
     * @returns {Promise<void>}
     * @throws {RangeError} If `milliseconds` is not a valid integration time.
     */
    async setIntegrationTime(milliseconds) {
        const code = UV_IT_MS.indexOf(milliseconds);
        if (code < 0) throw new RangeError('VEML6075: milliseconds must be 50, 100, 200, 400 or 800');
        await this._updateConf(UV_IT_MASK, code << 4);
        this._itMs = milliseconds;
    }

    /**
     * Read the integration time (UV_IT).
     * @returns {Promise<number>} 50, 100, 200, 400 or 800 ms.
     * @throws {Error} If UV_IT holds a reserved code.
     */
    async getIntegrationTime() {
        const code = ((await this._readWord(REG_UV_CONF)) & UV_IT_MASK) >> 4;
        if (code >= UV_IT_MS.length) throw new Error('VEML6075: UV_IT holds a reserved code');
        this._itMs = UV_IT_MS[code];
        return this._itMs;
    }

    /**
     * Select the high (`true`) or normal (`false`) dynamic setting (HD).
     * @param {boolean} on - True for the high dynamic setting.
     * @returns {Promise<void>}
     */
    async setHighDynamic(on) {
        await this._updateConf(HD, on ? HD : 0);
    }

    /**
     * Power the sensor on (SD = 0). Wait one integration time before reading.
     * @returns {Promise<void>}
     */
    async powerOn() {
        await this._updateConf(SD, 0);
    }

    /**
     * Shut the sensor down (SD = 1, 0.8 µA); the last results are kept.
     * @returns {Promise<void>}
     */
    async shutdown() {
        await this._updateConf(SD, SD);
    }

    /**
     * Select active-force mode (`true`, measure only on trigger) or continuous mode (UV_AF).
     * @param {boolean} on - True for active-force mode.
     * @returns {Promise<void>}
     */
    async setActiveForce(on) {
        await this._updateConf(UV_AF, on ? UV_AF : 0);
    }

    /**
     * Trigger one measurement in active-force mode (UV_TRIG = 1, cleared by
     * the chip), wait one integration time and read the four channels.
     * @returns {Promise<{uva: number, uvb: number, uvcomp1: number, uvcomp2: number}>} Counts.
     */
    async trigger() {
        await this._updateConf(UV_TRIG, UV_TRIG);
        await _wait(_measurementWaitMs(this._itMs));
        return this._readChannels();
    }

    /**
     * Override the UV-index coefficients. The responses apply at 100 ms; the
     * driver scales them to the current integration time.
     * @param {number} a - UVcomp1 weight in the UVA compensation (default 2.22).
     * @param {number} b - UVcomp2 weight in the UVA compensation (default 1.33).
     * @param {number} c - UVcomp1 weight in the UVB compensation (default 2.95).
     * @param {number} d - UVcomp2 weight in the UVB compensation (default 1.74).
     * @param {number} uvaResponse - UV index per compensated UVA count (default 0.001461).
     * @param {number} uvbResponse - UV index per compensated UVB count (default 0.002591).
     */
    setCompensationCoefficients(a, b, c, d, uvaResponse, uvbResponse) {
        this._coef = { a, b, c, d, uvaResponse, uvbResponse };
    }

    /**
     * Read the ID register.
     * @returns {Promise<number>} The full ID word (low byte 0x26; the high byte
     *   carries the company code, slave-address bits and version code).
     */
    async deviceId() {
        return this._readWord(REG_ID);
    }
}

module.exports = { VEML6075Minimal, VEML6075Full };
