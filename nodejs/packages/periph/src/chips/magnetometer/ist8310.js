'use strict';

/*
 * IST8310 3-axis AMR magnetometer (iSentek).
 *
 * 16-bit output at 3.3 LSB/µT (0.3 µT/LSB), ±1600 µT on X/Y and ±2500 µT on Z, on-chip
 * set/reset, 1–200 Hz output data rate. I²C addresses 0x0C–0x0F (CAD0/CAD1; floating pins
 * give 0x0E). The register map comes from open-source drivers (the public datasheet has none)
 * and is unverified on hardware.
 */

const { asTimeout } = require('../../errors');
const { toSigned } = require('../../connection/register');

const REG_WAI = 0x00;
const REG_STAT1 = 0x02;
const REG_DATAX_L = 0x03;
const REG_CNTL1 = 0x0A;
const REG_CNTL2 = 0x0B;
const REG_AVGCNTL = 0x41;
const REG_PDCNTL = 0x42;

const WAI_VALUE = 0x10;
const CNTL1_SINGLE = 0x01;
const CNTL2_SRST = 0x01;
const AVGCNTL_DEFAULT = 0x24;
const PDCNTL_NORMAL = 0xC0;
const STAT1_DRDY = 0x01;
const STAT1_DOR = 0x02;

const LSB_PER_UT = 3.3;
const TIMEOUT_MS = 50;
const RESET_MS = 50;
const AVG_CODES = { 1: 0, 2: 1, 4: 2, 8: 3, 16: 4 };

/** IST8310 error: wrong WAI or a measurement timeout. */
class IST8310Error extends Error {}

/**
 * IST8310 minimal interface: the magnetic field in µT with one call.
 *
 * Default behaviour (baked into Minimal): single-measurement mode on every call, 16-sample
 * averaging (AVGCNTL = 0x24) and the normal pulse duration (PDCNTL = 0xC0).
 */
class IST8310Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection (1 register-address byte) bound to 0x0C–0x0F. No bus access.
     */
    constructor(connection) {
        this._conn = connection;
        this._elapsed = 0;
    }

    /** Wait ms milliseconds (overridable in tests). */
    _delay(ms) {
        this._elapsed += ms;
        return ms > 0 ? new Promise((resolve) => setTimeout(resolve, ms)) : Promise.resolve();
    }

    async _read(reg, len = 1) {
        return Buffer.from(await this._conn.readReg(reg, len));
    }

    async _applyDefaults() {
        await this._conn.writeReg(REG_AVGCNTL, AVGCNTL_DEFAULT);
        await this._conn.writeReg(REG_PDCNTL, PDCNTL_NORMAL);
    }

    /**
     * Check WAI (0x10) and apply the AVGCNTL / PDCNTL defaults.
     * @returns {Promise<void>}
     * @throws {IST8310Error} If WAI is not 0x10.
     */
    async init() {
        if ((await this._read(REG_WAI))[0] !== WAI_VALUE) throw new IST8310Error('IST8310 not found (WAI != 0x10)');
        await this._applyDefaults();
    }

    async _measureRaw() {
        await this._conn.writeReg(REG_CNTL1, CNTL1_SINGLE);
        for (let waited = 0; ; waited++) {
            if ((await this._read(REG_STAT1))[0] & STAT1_DRDY) break;
            if (waited >= TIMEOUT_MS) throw asTimeout(new IST8310Error('IST8310 measurement timeout'));
            await this._delay(1);
        }
        const d = await this._read(REG_DATAX_L, 6);
        return [toSigned(d[0] | (d[1] << 8), 16), toSigned(d[2] | (d[3] << 8), 16), toSigned(d[4] | (d[5] << 8), 16)];
    }

    static _toUt(raw) {
        return raw.map((v) => v / LSB_PER_UT);
    }

    /**
     * Measure the magnetic field (single measurement).
     * @returns {Promise<{x: number, y: number, z: number}>} Field in µT.
     * @throws {IST8310Error} If DRDY is not set within 50 ms.
     */
    async readField() {
        const [x, y, z] = IST8310Minimal._toUt(await this._measureRaw());
        return { x, y, z };
    }
}

/**
 * IST8310 full interface: raw data, status flags, averaging, software and hardware reset,
 * hard-iron offset and heading. Extends IST8310Minimal.
 */
class IST8310Full extends IST8310Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection bound to 0x0C–0x0F. No bus access.
     * @param {object|null} [rstPin=null] - Optional OutputPin driving RSTN (active low); driven high by init() and pulsed by resetPin().
     */
    constructor(connection, rstPin = null) {
        super(connection);
        this._rstPin = rstPin;
        this._offset = [0, 0, 0];
    }

    /**
     * Drive RSTN high (when given), check WAI (0x10) and apply the AVGCNTL / PDCNTL defaults.
     * @returns {Promise<void>}
     * @throws {IST8310Error} If WAI is not 0x10.
     */
    async init() {
        if (this._rstPin) await this._rstPin.set(true);
        await super.init();
    }

    /**
     * Measure the field with the software offset subtracted.
     * @returns {Promise<{x: number, y: number, z: number}>} Field in µT, offset-corrected.
     * @throws {IST8310Error} If DRDY is not set within 50 ms.
     */
    async readField() {
        const [x, y, z] = IST8310Minimal._toUt(await this._measureRaw());
        return { x: x - this._offset[0], y: y - this._offset[1], z: z - this._offset[2] };
    }

    /**
     * Measure and return the raw signed counts (3.3 LSB/µT).
     * @returns {Promise<{x: number, y: number, z: number}>} Raw counts.
     * @throws {IST8310Error} If DRDY is not set within 50 ms.
     */
    async readRaw() {
        const [x, y, z] = await this._measureRaw();
        return { x, y, z };
    }

    /**
     * Compass heading from a fresh measurement (sensor plane level).
     * @param {number} [declinationDeg=0] - Magnetic declination in degrees, added to the heading.
     * @returns {Promise<number>} Heading in degrees, 0–360.
     */
    async heading(declinationDeg = 0) {
        const { x, y } = await this.readField();
        return (Math.atan2(y, x) * 180 / Math.PI + declinationDeg + 360) % 360;
    }

    /** Report whether a measurement is ready (STAT1 bit 0). @returns {Promise<boolean>} DRDY. */
    async dataReady() {
        return !!((await this._read(REG_STAT1))[0] & STAT1_DRDY);
    }

    /** Report whether data was overwritten before being read (STAT1 bit 1). @returns {Promise<boolean>} DOR. */
    async dataOverrun() {
        return !!((await this._read(REG_STAT1))[0] & STAT1_DOR);
    }

    /**
     * Set the samples averaged per measurement (AVGCNTL).
     * @param {number} xzSamples - Samples on X and Z: 1, 2, 4, 8 or 16.
     * @param {number} ySamples - Samples on Y: 1, 2, 4, 8 or 16.
     * @returns {Promise<void>}
     * @throws {RangeError} On any other count.
     */
    async setAveraging(xzSamples, ySamples) {
        const xz = AVG_CODES[xzSamples];
        const y = AVG_CODES[ySamples];
        if (xz === undefined || y === undefined) throw new RangeError('averaging must be 1, 2, 4, 8 or 16 samples');
        await this._conn.writeReg(REG_AVGCNTL, (y << 3) | xz);
    }

    /** Software reset (CNTL2 SRST), wait 50 ms, re-apply the Minimal defaults. @returns {Promise<void>} */
    async softReset() {
        await this._conn.writeReg(REG_CNTL2, CNTL2_SRST);
        await this._delay(RESET_MS);
        await this._applyDefaults();
    }

    /**
     * Pulse RSTN low, wait 50 ms, re-apply the Minimal defaults.
     * @returns {Promise<void>}
     * @throws {Error} If no rstPin was given to the constructor.
     */
    async resetPin() {
        if (!this._rstPin) throw new Error('resetPin() requires an rstPin at construction');
        await this._rstPin.set(false);
        await this._delay(1);
        await this._rstPin.set(true);
        await this._delay(RESET_MS);
        await this._applyDefaults();
    }

    /** Read the device ID. @returns {Promise<number>} WAI (0x10). */
    async whoAmI() {
        return (await this._read(REG_WAI))[0];
    }

    /**
     * Set the software hard-iron offset subtracted by readField().
     * @param {number} x - X offset in µT.
     * @param {number} y - Y offset in µT.
     * @param {number} z - Z offset in µT.
     */
    setOffset(x, y, z) {
        this._offset = [x, y, z];
    }

    /** @returns {number[]} The software hard-iron offset [x, y, z] in µT. */
    getOffset() {
        return this._offset.slice();
    }

    /**
     * Min/max hard-iron calibration; rotate the board while it runs. The offset (midpoint of
     * the range per axis) is stored and applied by readField().
     * @param {number} [seconds=10] - Duration of the calibration.
     * @returns {Promise<number[]>} The stored offset [x, y, z] in µT.
     */
    async calibrate(seconds = 10) {
        this._offset = [0, 0, 0];
        let lo = null;
        let hi = null;
        const end = this._elapsed + seconds * 1000;
        for (;;) {
            try {
                const f = IST8310Minimal._toUt(await this._measureRaw());
                lo = lo ? lo.map((v, i) => Math.min(v, f[i])) : f.slice();
                hi = hi ? hi.map((v, i) => Math.max(v, f[i])) : f.slice();
            } catch (e) {
                if (!(e instanceof IST8310Error)) throw e;
            }
            if (this._elapsed >= end) break;
            await this._delay(10);
        }
        if (lo) this._offset = lo.map((v, i) => (v + hi[i]) / 2);
        return this._offset.slice();
    }
}

/** Default 7-bit I²C address (CAD0/CAD1 floating). Valid range 0x0C–0x0F. */
IST8310Minimal.I2C_ADDRESS = 0x0E;

module.exports = { IST8310Minimal, IST8310Full, IST8310Error };
