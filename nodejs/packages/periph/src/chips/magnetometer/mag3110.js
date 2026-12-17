'use strict';

/*
 * MAG3110 3-axis magnetometer (Freescale / NXP Xtrinsic).
 *
 * ±1000 µT full scale, 16-bit signed output at 0.10 µT/LSB, 80 Hz … 0.08 Hz output data rate
 * with 16–128× oversampling, user offset registers, an 8-bit die temperature and a data-ready
 * output (INT1, active high). I²C address 0x0E (the FXMS3110CD variant uses 0x0F). Data bursts
 * start at OUT_X_MSB (0x01), big-endian X, Y, Z.
 */

const { guard } = require('../../background');
const { asTimeout } = require('../../errors');
const { toSigned } = require('../../connection/register');

const REG_DR_STATUS = 0x00;
const REG_OUT_X_MSB = 0x01;
const REG_WHO_AM_I = 0x07;
const REG_OFF_X_MSB = 0x09;
const REG_DIE_TEMP = 0x0F;
const REG_CTRL_REG1 = 0x10;
const REG_CTRL_REG2 = 0x11;

const WHO_AM_I_VALUE = 0xC4;
const CTRL1_AC = 0x01;
const CTRL1_TM = 0x02;
const CTRL1_FR = 0x04;
const CTRL1_DEFAULT = 0x01; // 80 Hz, OSR 16, active
const CTRL2_AUTO_MRST_EN = 0x80;
const CTRL2_RAW = 0x20;
const CTRL2_MAG_RST = 0x10;
const DR_ZYXDR = 0x08;

const UT_PER_COUNT = 0.1;
const TIMEOUT_MS = 100;
const OFFSET_LIMIT = 10000;
const OVERSAMPLING = [16, 32, 64, 128];

/** MAG3110 error: wrong WHO_AM_I or a timeout. */
class MAG3110Error extends Error {}

/**
 * MAG3110 minimal interface: the magnetic field in µT with one call.
 *
 * Default behaviour (baked into Minimal): ACTIVE at 80 Hz with 16× oversampling
 * (CTRL_REG1 = 0x01), automatic magnetic sensor resets (CTRL_REG2 = 0x80), user offsets applied
 * (RAW = 0, offsets 0), full 16-bit reads.
 */
class MAG3110Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection (1 register-address byte) bound to 0x0E. No bus access.
     */
    constructor(connection) {
        this._conn = connection;
        this._fast = false;
        this._rawMode = false;
        this._timeoutMs = TIMEOUT_MS;
    }

    /** Wait ms milliseconds (overridable in tests). */
    _delay(ms) {
        return ms > 0 ? new Promise((resolve) => setTimeout(resolve, ms)) : Promise.resolve();
    }

    async _read(reg, len = 1) {
        return Buffer.from(await this._conn.readReg(reg, len));
    }

    /**
     * Check WHO_AM_I (0xC4), write CTRL_REG2 = 0x80 and, through STANDBY, CTRL_REG1 = 0x01.
     * @returns {Promise<void>}
     * @throws {MAG3110Error} If WHO_AM_I is not 0xC4.
     */
    async init() {
        if ((await this._read(REG_WHO_AM_I))[0] !== WHO_AM_I_VALUE) {
            throw new MAG3110Error('MAG3110 not found (WHO_AM_I != 0xC4)');
        }
        await this._conn.writeReg(REG_CTRL_REG2, CTRL2_AUTO_MRST_EN);
        const c = (await this._read(REG_CTRL_REG1))[0];
        await this._conn.writeReg(REG_CTRL_REG1, c & ~CTRL1_AC & 0xFF);
        this._fast = false;
        this._rawMode = false;
        this._timeoutMs = TIMEOUT_MS;
        await this._conn.writeReg(REG_CTRL_REG1, CTRL1_DEFAULT);
    }

    async _waitReady() {
        for (let waited = 0; ; waited++) {
            if ((await this._read(REG_DR_STATUS))[0] & DR_ZYXDR) return;
            if (waited >= this._timeoutMs) throw asTimeout(new MAG3110Error('MAG3110 data-ready timeout'));
            await this._delay(1);
        }
    }

    /** Burst-read the data registers from OUT_X_MSB (clears ZYXDR). */
    async _readData() {
        if (this._fast) {
            const d = await this._read(REG_OUT_X_MSB, 3);
            return [toSigned(d[0], 8) * 256, toSigned(d[1], 8) * 256, toSigned(d[2], 8) * 256];
        }
        const d = await this._read(REG_OUT_X_MSB, 6);
        return [toSigned((d[0] << 8) | d[1], 16), toSigned((d[2] << 8) | d[3], 16), toSigned((d[4] << 8) | d[5], 16)];
    }

    static _toUt(raw) {
        return raw.map((v) => v * UT_PER_COUNT);
    }

    /**
     * Wait for new data and return the signed counts (0.10 µT each).
     * @returns {Promise<{x: number, y: number, z: number}>} Counts.
     * @throws {MAG3110Error} If ZYXDR is not set within the timeout (100 ms at 80 Hz).
     */
    async readRaw() {
        await this._waitReady();
        const [x, y, z] = await this._readData();
        return { x, y, z };
    }

    /**
     * Wait for new data and return the magnetic field.
     * @returns {Promise<{x: number, y: number, z: number}>} Field in µT.
     * @throws {MAG3110Error} If ZYXDR is not set within the timeout (100 ms at 80 Hz).
     */
    async readField() {
        await this._waitReady();
        const [x, y, z] = MAG3110Minimal._toUt(await this._readData());
        return { x, y, z };
    }
}

/**
 * MAG3110 full interface: data rate, standby/active, triggered measurement, fast read, raw mode,
 * user offsets, die temperature, sensor reset, heading and the INT1 data-ready interrupt.
 * Extends MAG3110Minimal.
 */
class MAG3110Full extends MAG3110Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection bound to 0x0E; an optional `intPin` (INT1) is used by onInterrupt(). No bus access.
     */
    constructor(connection) {
        super(connection);
        this._callback = null;
        this._edgeHandler = null;
        this._pollTimer = null;
    }

    async _writeCtrl1(value) {
        const c = (await this._read(REG_CTRL_REG1))[0];
        if (c & CTRL1_AC) await this._conn.writeReg(REG_CTRL_REG1, c & ~CTRL1_AC & 0xFF);
        await this._conn.writeReg(REG_CTRL_REG1, value);
    }

    async _writeCtrl2(extra = 0) {
        await this._conn.writeReg(REG_CTRL_REG2, CTRL2_AUTO_MRST_EN | (this._rawMode ? CTRL2_RAW : 0) | extra);
    }

    /**
     * Select the DR code whose ODR (80 / 2^(DR + OS) Hz) is nearest to odrHz; the chip passes
     * through STANDBY and its mode is restored.
     * @param {number} odrHz - Requested output data rate in Hz (> 0).
     * @param {number} [oversampling=16] - 16, 32, 64 or 128.
     * @returns {Promise<void>}
     * @throws {RangeError} On an invalid oversampling ratio or a rate ≤ 0.
     */
    async setRate(odrHz, oversampling = 16) {
        const os = OVERSAMPLING.indexOf(oversampling);
        if (os < 0) throw new RangeError('oversampling must be 16, 32, 64 or 128');
        if (!(odrHz > 0)) throw new RangeError('odrHz must be > 0');
        const odr = (dr) => 80 / 2 ** (dr + os);
        let best = 0;
        for (let dr = 1; dr < 8; dr++) {
            if (Math.abs(odr(dr) - odrHz) < Math.abs(odr(best) - odrHz)) best = dr;
        }
        const c = (await this._read(REG_CTRL_REG1))[0];
        await this._writeCtrl1((best << 5) | (os << 3) | (c & (CTRL1_FR | CTRL1_AC)));
        this._timeoutMs = Math.max(TIMEOUT_MS, 2000 / odr(best));
    }

    /**
     * Read the output data rate and oversampling ratio from CTRL_REG1.
     * @returns {Promise<{odrHz: number, oversampling: number}>}
     */
    async getRate() {
        const c = (await this._read(REG_CTRL_REG1))[0];
        const dr = c >> 5;
        const os = (c >> 3) & 0x03;
        return { odrHz: 80 / 2 ** (dr + os), oversampling: 16 << os };
    }

    /** Enter STANDBY (AC ← 0). @returns {Promise<void>} */
    async standby() {
        const c = (await this._read(REG_CTRL_REG1))[0];
        await this._conn.writeReg(REG_CTRL_REG1, c & ~(CTRL1_AC | CTRL1_TM) & 0xFF);
    }

    /** Enter ACTIVE: continuous measurements at the programmed ODR (AC ← 1). @returns {Promise<void>} */
    async active() {
        const c = (await this._read(REG_CTRL_REG1))[0];
        await this._conn.writeReg(REG_CTRL_REG1, (c & ~CTRL1_TM & 0xFF) | CTRL1_AC);
    }

    /**
     * Triggered single measurement from STANDBY (TM ← 1); the chip stays in STANDBY.
     * @returns {Promise<{x: number, y: number, z: number}>} Field in µT.
     * @throws {MAG3110Error} If ZYXDR is not set within the timeout.
     */
    async trigger() {
        await this.standby();
        await this._readData(); // clear a stale ZYXDR
        const c = (await this._read(REG_CTRL_REG1))[0];
        await this._conn.writeReg(REG_CTRL_REG1, (c & ~CTRL1_AC & 0xFF) | CTRL1_TM);
        return this.readField();
    }

    /**
     * Enable or disable Fast Read (FR): only the MSB registers are read, so the resolution is
     * 256 counts (25.6 µT). The chip passes through STANDBY and its mode is restored.
     * @param {boolean} on - true for 8-bit reads.
     * @returns {Promise<void>}
     */
    async setFastRead(on) {
        let c = (await this._read(REG_CTRL_REG1))[0] & ~(CTRL1_TM | CTRL1_FR) & 0xFF;
        if (on) c |= CTRL1_FR;
        await this._writeCtrl1(c);
        this._fast = !!on;
    }

    /**
     * Select raw data (no user offset; the factory calibration stays applied) or offset-corrected
     * data (RAW bit).
     * @param {boolean} raw - true sets RAW.
     * @returns {Promise<void>}
     */
    async setRawMode(raw) {
        this._rawMode = !!raw;
        await this._writeCtrl2();
    }

    /**
     * Write the user offset registers (applied when RAW = 0).
     * @param {number} x - X offset in counts (±10000).
     * @param {number} y - Y offset in counts (±10000).
     * @param {number} z - Z offset in counts (±10000).
     * @returns {Promise<void>}
     * @throws {RangeError} If an offset is outside ±10000.
     */
    async setOffsets(x, y, z) {
        const buf = Buffer.alloc(6);
        [x, y, z].forEach((v, i) => {
            v = Math.trunc(v);
            if (v < -OFFSET_LIMIT || v > OFFSET_LIMIT) throw new RangeError('offset must be within ±10000 counts');
            buf.writeUInt16BE((v << 1) & 0xFFFF, 2 * i);
        });
        await this._conn.writeReg(REG_OFF_X_MSB, buf);
    }

    /**
     * Read the user offset registers.
     * @returns {Promise<{x: number, y: number, z: number}>} Offsets in counts.
     */
    async getOffsets() {
        const d = await this._read(REG_OFF_X_MSB, 6);
        const o = [0, 2, 4].map((i) => d.readInt16BE(i) >> 1);
        return { x: o[0], y: o[1], z: o[2] };
    }

    /**
     * Hard-iron calibration: rotate the board through all orientations while it samples raw
     * readings (RAW = 1); (max + min) / 2 per axis is stored in the offset registers and the
     * previous RAW setting restored.
     * @param {number} [samples=100] - Number of readings (at 80 Hz, 100 samples take 1.25 s).
     * @returns {Promise<{x: number, y: number, z: number}>} The stored offsets in counts.
     * @throws {RangeError} If samples < 1.
     * @throws {MAG3110Error} On a data-ready timeout.
     */
    async calibrateOffsets(samples = 100) {
        if (!(samples >= 1)) throw new RangeError('samples must be >= 1');
        const wasRaw = this._rawMode;
        await this.setRawMode(true);
        const lo = [32767, 32767, 32767];
        const hi = [-32768, -32768, -32768];
        try {
            for (let n = 0; n < samples; n++) {
                const r = await this.readRaw();
                [r.x, r.y, r.z].forEach((v, i) => {
                    if (v < lo[i]) lo[i] = v;
                    if (v > hi[i]) hi[i] = v;
                });
            }
        } finally {
            await this.setRawMode(wasRaw);
        }
        const off = [0, 1, 2].map((i) => Math.max(-OFFSET_LIMIT, Math.min(OFFSET_LIMIT, Math.trunc((lo[i] + hi[i]) / 2))));
        await this.setOffsets(off[0], off[1], off[2]);
        return { x: off[0], y: off[1], z: off[2] };
    }

    /**
     * Read the die temperature (1 °C/LSB, offset not trimmed).
     * @returns {Promise<number>} Temperature in °C.
     */
    async readTemperature() {
        return toSigned((await this._read(REG_DIE_TEMP))[0], 8);
    }

    /**
     * Read DR_STATUS (ZYXOW … XDR flags).
     * @returns {Promise<number>}
     */
    async readStatus() {
        return (await this._read(REG_DR_STATUS))[0];
    }

    /**
     * One-shot magnetic sensor reset (Mag_RST); waits until it self-clears.
     * @returns {Promise<void>}
     * @throws {MAG3110Error} If Mag_RST does not clear within 100 ms.
     */
    async sensorReset() {
        await this._writeCtrl2(CTRL2_MAG_RST);
        for (let waited = 0; ; waited++) {
            if (!((await this._read(REG_CTRL_REG2))[0] & CTRL2_MAG_RST)) return;
            if (waited >= TIMEOUT_MS) throw asTimeout(new MAG3110Error('MAG3110 sensor reset timeout'));
            await this._delay(1);
        }
    }

    /**
     * Read the device ID.
     * @returns {Promise<number>} WHO_AM_I (0xC4).
     */
    async whoAmI() {
        return (await this._read(REG_WHO_AM_I))[0];
    }

    /**
     * Compass heading from atan2(y, x) of a fresh reading (board level, no tilt compensation).
     * @returns {Promise<number>} Heading in degrees, 0–360.
     */
    async heading() {
        const { x, y } = await this.readField();
        return (Math.atan2(y, x) * 180 / Math.PI + 360) % 360;
    }

    /**
     * Report whether ZYXDR is set (reads DR_STATUS only; does not clear INT1).
     * @returns {Promise<boolean>}
     */
    async pollInterrupt() {
        return !!((await this._read(REG_DR_STATUS))[0] & DR_ZYXDR);
    }

    async _handle() {
        if (!this._callback) return;
        const [x, y, z] = MAG3110Minimal._toUt(await this._readData());
        if (this._callback) this._callback(x, y, z);
    }

    /**
     * Subscribe to INT1 (rising edge via `connection.intPin`) or poll at the ODR period;
     * `callback(x, y, z)` receives the field in µT for every new sample (the driver reads the
     * data, which clears INT1).
     * @param {function(number, number, number): void} callback
     * @returns {Promise<void>}
     */
    async onInterrupt(callback) {
        await this.offInterrupt();
        this._callback = callback;
        if (this._conn.intPin) {
            this._edgeHandler = guard(this, () => this._handle());
            await this._conn.intPin.onEdge(this._edgeHandler, 'rising');
            await this._readData(); // clear a pending INT1
        } else {
            const { odrHz } = await this.getRate();
            let busy = false;
            this._pollTimer = setInterval(guard(this, async () => {
                if (busy) return;
                busy = true;
                try {
                    if (await this.pollInterrupt()) await this._handle();
                } catch (e) {
                    // a failed poll is retried at the next period
                } finally {
                    busy = false;
                }
            }), Math.max(1, Math.round(1000 / odrHz)));
        }
    }

    /** Unsubscribe and stop the polling timer. @returns {Promise<void>} */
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

/** Default 7-bit I²C address (the FXMS3110CD variant uses 0x0F). */
MAG3110Minimal.I2C_ADDRESS = 0x0E;

module.exports = { MAG3110Minimal, MAG3110Full, MAG3110Error };
