'use strict';

const _REG_ID         = 0xD0;
const _REG_CAL_START = 0xAA;
const _REG_CTRL_MEAS = 0xF4;
const _REG_OUT_MSB   = 0xF6;
const _REG_OUT_LSB   = 0xF7;
const _REG_OUT_XLSB  = 0xF8;
const _REG_SOFT_RESET = 0xE0;

const _CMD_TEMP = 0x2E;
const _CMD_PRESSURE = [0x34, 0x74, 0xB4, 0xF4];

const _CHIP_ID       = 0x55;
const _SOFT_RESET_CMD = 0xB6;

const _CONV_TIME = [0.0045, 0.0075, 0.0135, 0.0255];
const _CONV_TIME_TEMP = 0.0045;

function _delay(ms) {
    const start = Date.now();
    while (Date.now() - start < ms) { /* spin */ }
}

/**
 * BMP085 piezo-resistive pressure + temperature sensor — minimal interface.
 *
 * Provides calibrated temperature (°C) and pressure (Pa) with no configuration
 * beyond the connection. Fixed I²C address 0x77.
 *
 * Default OSS = 0 (Ultra Low Power, 4.5 ms conversion).
 *
 * Constructor caveat: JS constructors cannot be async, but the original
 * synchronous constructor validated the calibration block and threw
 * synchronously on invalid data — that guarantee cannot be preserved
 * exactly. The read is fired off unawaited (matching the fire-and-forget
 * convention used throughout this port); invalid calibration data now
 * surfaces as an *unhandled promise rejection* shortly after construction
 * rather than a synchronous throw from `new BMP085Minimal(...)`. Callers
 * that need to detect this deterministically should call
 * `await sensor.temperature()` right after construction and handle its
 * rejection.
 *
 * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C or SMBus register connection.
 */
class BMP085Minimal {
    static get NAME() { return 'BMP085'; }

    constructor(connection) {
        this._conn = connection;
        this._oss = 0;
        this._ready = this._readCalibration();
        this._ready.catch(() => {}); // surfaced by the public methods
    }

    async _readCalibration() {
        const data = await this._conn.readReg(_REG_CAL_START, 22);
        this._ac1 = data.readInt16BE(0);
        this._ac2 = data.readInt16BE(2);
        this._ac3 = data.readInt16BE(4);
        this._ac4 = data.readUInt16BE(6);
        this._ac5 = data.readUInt16BE(8);
        this._ac6 = data.readUInt16BE(10);
        this._b1  = data.readInt16BE(12);
        this._b2  = data.readInt16BE(14);
        this._mb  = data.readInt16BE(16);
        this._mc  = data.readInt16BE(18);
        this._md  = data.readInt16BE(20);

        // Sanity-check the RAW 16-bit words, not the signed-interpreted
        // coefficients: 8 of the 11 are signed (readInt16BE, range
        // -32768..32767), so a raw 0xFFFF word reads back as -1, which can
        // never equal the literal 0xFFFF -- comparing the signed value
        // would silently miss the "all-ones" sentinel on those 8 fields.
        for (let i = 0; i < 22; i += 2) {
            const raw16 = data.readUInt16BE(i);
            if (raw16 === 0x0000 || raw16 === 0xFFFF) {
                throw new Error(this.constructor.NAME + ' calibration data invalid');
            }
        }
    }

    async _writeReg(reg, value) {
        await this._conn.writeReg(reg, value);
    }

    async _readRawTemp() {
        await this._writeReg(_REG_CTRL_MEAS, _CMD_TEMP);
        _delay(_CONV_TIME_TEMP * 1000);
        const data = await this._conn.readReg(_REG_OUT_MSB, 2);
        return data.readUInt16BE(0);
    }

    async _readRawPressure() {
        const cmd = _CMD_PRESSURE[this._oss];
        await this._writeReg(_REG_CTRL_MEAS, cmd);
        _delay(_CONV_TIME[this._oss] * 1000);
        const data = await this._conn.readReg(_REG_OUT_MSB, 3);
        let up = ((data.readUInt16BE(0) << 8) | data[2]) >> (8 - this._oss);
        return up;
    }

    _compensateTemp(ut) {
        const ac1 = this._ac1, ac2 = this._ac2, ac3 = this._ac3;
        const ac4 = this._ac4, ac5 = this._ac5, ac6 = this._ac6;
        const b1 = this._b1, b2 = this._b2;
        const mc = this._mc, md = this._md;

        let x1 = Math.floor(((ut - ac6) * ac5) / 32768);
        let x2 = Math.floor((mc << 11) / (x1 + md));
        let b5 = x1 + x2;
        this._b5 = b5;
        return b5;
    }

    _compensatePressure(up) {
        const oss = this._oss;
        const ac1 = this._ac1, ac2 = this._ac2, ac3 = this._ac3;
        const ac4 = this._ac4;
        const b1 = this._b1, b2 = this._b2;
        const b5 = this._b5;

        let b6 = b5 - 4000;
        let x1 = Math.floor((b2 * Math.floor((b6 * b6) / 4096)) / 2048);
        let x2 = Math.floor((ac2 * b6) / 2048);
        let x3 = x1 + x2;
        let b3 = Math.floor((((ac1 * 4) + x3) << oss) / 4);
        x1 = Math.floor((ac3 * b6) / 8192);
        x2 = Math.floor((b1 * Math.floor((b6 * b6) / 4096)) / 65536);
        x3 = Math.floor((x1 + x2 + 2) / 4);
        let b4 = Math.floor((ac4 * (x3 + 32768)) / 32768);
        let b7 = Math.floor((up - b3) * (50000 >>> oss));

        let p;
        if (b7 < 0x80000000) {
            p = Math.floor((b7 * 2) / b4);
        } else {
            p = Math.floor((b7 / b4) * 2);
        }

        x1 = Math.floor((p >> 8) * (p >> 8));
        x1 = Math.floor((x1 * 3038) / 65536);
        x2 = Math.floor((-7357 * p) / 65536);
        p = p + Math.floor((x1 + x2 + 3791) / 16);

        return p;
    }

    /**
     * Read calibrated temperature.
     * @returns {Promise<number>} Temperature in degrees Celsius.
     */
    async temperature() {
        await this._ready;
        const ut = await this._readRawTemp();
        const b5 = this._compensateTemp(ut);
        // Datasheet formula is T = ((B5+8) >> 4) / 10.0 - an integer
        // right-shift (floor), THEN a float divide. Dividing (b5+8) by
        // 160.0 directly is not equivalent: it skips the flooring the
        // shift performs whenever (b5+8) isn't a multiple of 16, silently
        // rounding up instead of down.
        return Math.floor((b5 + 8) / 16) / 10.0;
    }

    /**
     * Read calibrated pressure.
     *
     * Reads temperature first to refresh B5, then reads pressure.
     * Self-contained — may be called without a prior temperature() call.
     *
     * @returns {Promise<number>} Pressure in pascals.
     */
    async pressure() {
        await this._ready;
        const ut = await this._readRawTemp();
        this._compensateTemp(ut);
        const up = await this._readRawPressure();
        const p_pa = this._compensatePressure(up);
        return p_pa;
    }
}

/**
 * BMP085 full interface — extends BMP085Minimal with OSS control and altitude helpers.
 *
 * OSS constants:
 * - BMP085Full.OSS_ULP — Ultra Low Power (oss=0, 4.5 ms)
 * - BMP085Full.OSS_STANDARD — Standard (oss=1, 7.5 ms)
 * - BMP085Full.OSS_HIGH_RES — High Resolution (oss=2, 13.5 ms)
 * - BMP085Full.OSS_ULTRA_HIGH_RES — Ultra High Resolution (oss=3, 25.5 ms)
 *
 * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C or SMBus register connection.
 * @param {number} [oss=0] - Oversampling mode 0–3.
 */
class BMP085Full extends BMP085Minimal {
    static OSS_ULP            = 0;
    static OSS_STANDARD        = 1;
    static OSS_HIGH_RES        = 2;
    static OSS_ULTRA_HIGH_RES = 3;

    constructor(connection, oss = 0) {
        super(connection);
        this._oss = oss & 0x03;
    }

    /**
     * Read the current oversampling mode.
     * @returns {number} OSS value 0–3.
     */
    oversampling() {
        return this._oss;
    }

    /**
     * Change the oversampling mode for subsequent pressure() calls.
     * @param {number} oss - New OSS value 0–3.
     */
    setOversampling(oss) {
        this._oss = oss & 0x03;
    }

    /**
     * Compute altitude above sea level from the current pressure.
     * @param {number} [seaLevelPa=101325.0] - Reference sea-level pressure in Pa.
     * @returns {Promise<number>} Altitude in metres.
     */
    async altitude(seaLevelPa = 101325.0) {
        await this._ready;
        const p = await this.pressure();
        return 44330 * (1 - Math.pow(p / seaLevelPa, 1 / 5.255));
    }

    /**
     * Compute sea-level pressure for a known altitude.
     * @param {number} altitudeM - Altitude in metres.
     * @returns {Promise<number>} Sea-level pressure in Pa.
     */
    async seaLevelPressure(altitudeM) {
        await this._ready;
        const p = await this.pressure();
        return p / Math.pow(1 - altitudeM / 44330, 5.255);
    }

    /**
     * Read the chip ID register.
     * @returns {Promise<number>} Chip ID; expect 0x55.
     */
    async chipId() {
        await this._ready;
        const data = await this._conn.readReg(_REG_ID, 1);
        return data[0];
    }

    /**
     * Perform a soft reset and re-read calibration coefficients.
     * @returns {Promise<void>}
     */
    async reset() {
        await this._ready;
        await this._writeReg(_REG_SOFT_RESET, _SOFT_RESET_CMD);
        _delay(10);
        await this._readCalibration();
    }
}

module.exports = { BMP085Minimal, BMP085Full };