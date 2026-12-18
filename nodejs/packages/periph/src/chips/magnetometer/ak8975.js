'use strict';

/*
 * AK8975 3-axis magnetometer (Asahi Kasei Microdevices).
 *
 * Hall-sensor electronic compass: 13-bit output (0.3 µT/LSB typical, ±1229 µT) in a 16-bit
 * two's-complement register, single-measurement mode (7.3 ms typical, 9 ms maximum), a
 * self-test mode with an internal magnetic source and a fuse ROM with per-axis
 * sensitivity-adjustment values. I²C addresses 0x0C–0x0F (CAD1/CAD0; CSB tied to VID).
 */

const { guard } = require('../../background');
const { asTimeout } = require('../../errors');
const { toSigned } = require('../../connection/register');

const REG_WIA = 0x00;
const REG_INFO = 0x01;
const REG_ST1 = 0x02;
const REG_HXL = 0x03;
const REG_ST2 = 0x09;
const REG_CNTL = 0x0A;
const REG_ASTC = 0x0C;
const REG_I2CDIS = 0x0F;
const REG_ASAX = 0x10;

const WIA_VALUE = 0x48;
const MODE_POWER_DOWN = 0x00;
const MODE_SINGLE = 0x01;
const MODE_SELF_TEST = 0x08;
const MODE_FUSE_ROM = 0x0F;
const ASTC_SELF = 0x40;
const I2CDIS_KEY = 0x1B;
const ST1_DRDY = 0x01;
const ST2_HOFL = 0x08;
const ST2_DERR = 0x04;

const UT_PER_COUNT = 0.3;
const TIMEOUT_MS = 20;

/** AK8975 error: wrong WIA, a measurement timeout, HOFL or DERR. */
class AK8975Error extends Error {}

/**
 * AK8975 minimal interface: the magnetic field in µT with one call.
 *
 * Default behaviour (baked into Minimal): single-measurement mode on every call (the chip
 * returns to power-down by itself), sensitivity adjustment from the fuse ROM.
 */
class AK8975Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection (1 register-address byte) bound to 0x0C–0x0F. No bus access.
     */
    constructor(connection) {
        this._conn = connection;
        this._asa = [128, 128, 128];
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

    /**
     * Check WIA (0x48) and read ASAX/Y/Z through the fuse-ROM access mode, then return to power-down.
     * @returns {Promise<void>}
     * @throws {AK8975Error} If WIA is not 0x48.
     */
    async init() {
        if ((await this._read(REG_WIA))[0] !== WIA_VALUE) throw new AK8975Error('AK8975 not found (WIA != 0x48)');
        await this._conn.writeReg(REG_CNTL, MODE_POWER_DOWN);
        await this._delay(1);
        await this._conn.writeReg(REG_CNTL, MODE_FUSE_ROM);
        await this._delay(1);
        const asa = await this._read(REG_ASAX, 3);
        this._asa = [asa[0], asa[1], asa[2]];
        await this._conn.writeReg(REG_CNTL, MODE_POWER_DOWN);
        await this._delay(1);
    }

    _adjust(raw, axis) {
        return raw * ((this._asa[axis] - 128) * 0.5 / 128 + 1);
    }

    _field(raw) {
        return raw.map((v, i) => this._adjust(v, i) * UT_PER_COUNT);
    }

    async _waitDrdy() {
        for (let waited = 0; ; waited++) {
            if ((await this._read(REG_ST1))[0] & ST1_DRDY) return;
            if (waited >= TIMEOUT_MS) throw asTimeout(new AK8975Error('AK8975 measurement timeout'));
            await this._delay(1);
        }
    }

    async _readData() {
        const d = await this._read(REG_HXL, 7);
        if (d[6] & (ST2_HOFL | ST2_DERR)) {
            throw new AK8975Error('AK8975 data invalid (ST2 = 0x' + d[6].toString(16).padStart(2, '0') + ')');
        }
        return [toSigned(d[0] | (d[1] << 8), 16), toSigned(d[2] | (d[3] << 8), 16), toSigned(d[4] | (d[5] << 8), 16)];
    }

    async _measureRaw(mode = MODE_SINGLE) {
        await this._conn.writeReg(REG_CNTL, mode);
        await this._waitDrdy();
        return this._readData();
    }

    /**
     * Measure the magnetic field (single measurement).
     * @returns {Promise<{x: number, y: number, z: number}>} Field in µT, sensitivity-adjusted.
     * @throws {AK8975Error} On a timeout (20 ms), HOFL (overflow) or DERR (read error).
     */
    async readField() {
        const [x, y, z] = this._field(await this._measureRaw());
        return { x, y, z };
    }
}

/**
 * AK8975 full interface: raw data, status, self-test, offset, heading and the DRDY interrupt.
 * Extends AK8975Minimal.
 */
class AK8975Full extends AK8975Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection bound to 0x0C–0x0F; an optional `intPin` (DRDY) is used by onInterrupt().
     */
    constructor(connection) {
        super(connection);
        this._offset = [0, 0, 0];
        this._callback = null;
        this._edgeHandler = null;
        this._pollTimer = null;
    }

    /**
     * Measure the field with the software offset subtracted.
     * @returns {Promise<{x: number, y: number, z: number}>} Field in µT.
     */
    async readField() {
        const [x, y, z] = this._field(await this._measureRaw());
        return { x: x - this._offset[0], y: y - this._offset[1], z: z - this._offset[2] };
    }

    /**
     * Measure and return the raw signed counts (no sensitivity adjustment).
     * @returns {Promise<{x: number, y: number, z: number}>} Counts (−4096…+4095).
     */
    async readRaw() {
        const [x, y, z] = await this._measureRaw();
        return { x, y, z };
    }

    /**
     * Decode ST1 and ST2 (reading ST2 clears DRDY).
     * @returns {Promise<{drdy: boolean, hofl: boolean, derr: boolean}>}
     */
    async readStatus() {
        const st1 = (await this._read(REG_ST1))[0];
        const st2 = (await this._read(REG_ST2))[0];
        return { drdy: !!(st1 & ST1_DRDY), hofl: !!(st2 & ST2_HOFL), derr: !!(st2 & ST2_DERR) };
    }

    /**
     * The fuse-ROM sensitivity-adjustment values read by init().
     * @returns {number[]} [asax, asay, asaz]
     */
    readSensitivity() {
        return this._asa.slice();
    }

    /**
     * Compass heading from a fresh measurement (board flat).
     * @param {number} [declinationDeg=0] - Magnetic declination added to the heading.
     * @returns {Promise<number>} Heading in degrees, 0–360.
     */
    async heading(declinationDeg = 0) {
        const { x, y } = await this.readField();
        return (Math.atan2(y, x) * 180 / Math.PI + declinationDeg + 360) % 360;
    }

    /**
     * Run the self-test (internal magnetic source).
     * @returns {Promise<{passed: boolean, x: number, y: number, z: number}>} Sensitivity-adjusted counts; passed when −100 ≤ X ≤ 100, −100 ≤ Y ≤ 100 and −1000 ≤ Z ≤ −300.
     */
    async selfTest() {
        await this._conn.writeReg(REG_CNTL, MODE_POWER_DOWN);
        await this._delay(1);
        await this._conn.writeReg(REG_ASTC, ASTC_SELF);
        let raw;
        try {
            raw = await this._measureRaw(MODE_SELF_TEST);
        } finally {
            await this._conn.writeReg(REG_ASTC, 0x00);
        }
        const [x, y, z] = raw.map((v, i) => this._adjust(v, i));
        return { passed: x >= -100 && x <= 100 && y >= -100 && y <= 100 && z >= -1000 && z <= -300, x, y, z };
    }

    /** Set power-down mode (CNTL = 0x00). @returns {Promise<void>} */
    async powerDown() {
        await this._conn.writeReg(REG_CNTL, MODE_POWER_DOWN);
    }

    /** Read the device ID. @returns {Promise<number>} WIA (0x48). */
    async whoAmI() {
        return (await this._read(REG_WIA))[0];
    }

    /** Read the AKM device information register. @returns {Promise<number>} INFO. */
    async info() {
        return (await this._read(REG_INFO))[0];
    }

    /**
     * Set the software hard-iron offset subtracted by readField().
     * @param {number} x - µT
     * @param {number} y - µT
     * @param {number} z - µT
     */
    setOffset(x, y, z) {
        this._offset = [x, y, z];
    }

    /** @returns {number[]} The software hard-iron offset [x, y, z] in µT. */
    getOffset() {
        return this._offset.slice();
    }

    /**
     * Min/max hard-iron calibration; rotate the board while it runs. The midpoint per axis is
     * stored as the offset and applied by readField().
     * @param {number} [seconds=10] - Duration.
     * @returns {Promise<number[]>} The stored [x, y, z] offset in µT.
     */
    async calibrate(seconds = 10) {
        this._offset = [0, 0, 0];
        let lo = null;
        let hi = null;
        const end = this._elapsed + seconds * 1000;
        for (;;) {
            try {
                const f = this._field(await this._measureRaw());
                lo = lo ? lo.map((v, i) => Math.min(v, f[i])) : f.slice();
                hi = hi ? hi.map((v, i) => Math.max(v, f[i])) : f.slice();
            } catch (e) {
                if (!(e instanceof AK8975Error)) throw e;
            }
            if (this._elapsed >= end) break;
            await this._delay(10);
        }
        if (lo) this._offset = lo.map((v, i) => (v + hi[i]) / 2);
        return this._offset.slice();
    }

    /**
     * Disable the I²C interface (writes 0x1B to I2CDIS). Irreversible until VDD/VID are cycled.
     * @param {boolean} confirm - Must be `true`.
     * @returns {Promise<void>}
     * @throws {Error} Unless `confirm === true`.
     */
    async disableI2c(confirm) {
        if (confirm !== true) throw new Error('disableI2c requires confirm === true');
        await this._conn.writeReg(REG_I2CDIS, I2CDIS_KEY);
    }

    /**
     * Report whether DRDY is set (reads ST1, does not clear it).
     * @returns {Promise<boolean>}
     */
    async pollInterrupt() {
        return !!((await this._read(REG_ST1))[0] & ST1_DRDY);
    }

    async _handle() {
        if (!this._callback) return;
        let f = null;
        try {
            f = this._field(await this._readData());
        } catch (e) {
            if (!(e instanceof AK8975Error)) throw e;
        }
        await this._conn.writeReg(REG_CNTL, MODE_SINGLE);
        if (f && this._callback) {
            this._callback(f[0] - this._offset[0], f[1] - this._offset[1], f[2] - this._offset[2]);
        }
    }

    /**
     * Subscribe to DRDY (rising edge via `connection.intPin`) or poll every 5 ms. Starts a single
     * measurement now and another after every delivery; `callback(x, y, z)` receives the
     * offset-corrected field in µT.
     * @param {function(number, number, number): void} callback
     * @returns {Promise<void>}
     */
    async onInterrupt(callback) {
        await this.offInterrupt();
        this._callback = callback;
        await this._conn.writeReg(REG_CNTL, MODE_SINGLE);
        if (this._conn.intPin) {
            this._edgeHandler = guard(this, () => this._handle());
            await this._conn.intPin.onEdge(this._edgeHandler, 'rising');
        } else {
            let busy = false;
            this._pollTimer = setInterval(guard(this, async () => {
                if (busy) return;
                busy = true;
                try {
                    if (await this.pollInterrupt()) await this._handle();
                } finally {
                    busy = false;
                }
            }), 5);
        }
    }

    /** Unsubscribe, stop delivery and enter power-down. @returns {Promise<void>} */
    async offInterrupt() {
        const active = this._callback !== null;
        if (this._conn.intPin && this._edgeHandler) {
            await this._conn.intPin.offEdge(this._edgeHandler);
            this._edgeHandler = null;
        }
        if (this._pollTimer) {
            clearInterval(this._pollTimer);
            this._pollTimer = null;
        }
        this._callback = null;
        if (active) await this._conn.writeReg(REG_CNTL, MODE_POWER_DOWN);
    }
}

/** Default 7-bit I²C address (CAD1 = CAD0 = 0). Valid range 0x0C–0x0F. */
AK8975Minimal.I2C_ADDRESS = 0x0C;

module.exports = { AK8975Minimal, AK8975Full, AK8975Error };
