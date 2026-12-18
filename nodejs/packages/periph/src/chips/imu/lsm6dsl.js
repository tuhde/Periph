'use strict';

const { guard } = require('../../background');
const { TimeoutError } = require('../../errors');

const _REG_FUNC_CFG_ACCESS = 0x01;
const _REG_FIFO_CTRL1 = 0x06;
const _REG_FIFO_CTRL2 = 0x07;
const _REG_FIFO_CTRL3 = 0x08;
const _REG_FIFO_CTRL4 = 0x09;
const _REG_FIFO_CTRL5 = 0x0A;
const _REG_DRDY_PULSE = 0x0B;
const _REG_INT1_CTRL = 0x0D;
const _REG_INT2_CTRL = 0x0E;
const _REG_WHO_AM_I = 0x0F;
const _REG_CTRL1_XL = 0x10;
const _REG_CTRL2_G = 0x11;
const _REG_CTRL3_C = 0x12;
const _REG_CTRL4_C = 0x13;
const _REG_CTRL5_C = 0x14;
const _REG_CTRL6_C = 0x15;
const _REG_CTRL7_G = 0x16;
const _REG_CTRL8_XL = 0x17;
const _REG_CTRL10_C = 0x19;
const _REG_WAKE_UP_SRC = 0x1B;
const _REG_STATUS = 0x1E;
const _REG_OUT_TEMP_L = 0x20;
const _REG_OUTX_L_G = 0x22;
const _REG_OUTX_L_XL = 0x28;
const _REG_FIFO_STATUS1 = 0x3A;
const _REG_FIFO_STATUS2 = 0x3B;
const _REG_FIFO_STATUS3 = 0x3C;
const _REG_FIFO_DATA = 0x3E;
const _REG_TIMESTAMP0 = 0x40;
const _REG_TIMESTAMP2 = 0x42;
const _REG_STEP_COUNTER = 0x4B;
const _REG_FUNC_SRC1 = 0x53;
const _REG_TAP_CFG = 0x58;
const _REG_TAP_THS_6D = 0x59;
const _REG_INT_DUR2 = 0x5A;
const _REG_WAKE_UP_THS = 0x5B;
const _REG_WAKE_UP_DUR = 0x5C;
const _REG_FREE_FALL = 0x5D;
const _REG_MD1_CFG = 0x5E;
const _REG_MD2_CFG = 0x5F;
const _REG_X_OFS_USR = 0x73;

const _BANKA_PEDO_THS = 0x0F;
const _BANKA_SM_THS = 0x13;
const _BANKA_PEDO_DEB = 0x14;

const _WHO_AM_I_VALUE = 0x6A;
const _FS_XL_CODE = [0, 2, 3, 1];
const _FF_TABLE = [156, 219, 250, 312, 344, 406, 469, 500];

const _FUNC_PEDO = 1;
const _FUNC_TILT = 2;
const _FUNC_SIGM = 4;
const _FUNC_FILT = 8;

const _G = 9.80665;
const _DEG_TO_RAD = Math.PI / 180.0;

const _sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));
const _clamp = (v, lo, hi) => Math.max(lo, Math.min(hi, v));

/**
 * Interrupt source bit masks used by `LSM6DSLFull` (`pollInterrupt()` return value
 * and the argument of `enableInterrupt()` / `disableInterrupt()`).
 */
const LSM6DSLSource = {
    DATA_READY_XL: 0x0001,
    DATA_READY_G: 0x0002,
    DATA_READY_TEMP: 0x0004,
    FIFO_THRESHOLD: 0x0008,
    FIFO_OVERRUN: 0x0010,
    FIFO_FULL: 0x0020,
    WAKE_UP: 0x0040,
    FREE_FALL: 0x0080,
    SLEEP: 0x0100,
    SINGLE_TAP: 0x0200,
    DOUBLE_TAP: 0x0400,
    ORIENTATION: 0x0800,
    TILT: 0x1000,
    STEP_DETECTED: 0x2000,
    SIGNIFICANT_MOTION: 0x4000,
    STEP_OVERFLOW: 0x8000,
};

// source -> [INTx_CTRL bit, MDx_CFG bit, allowed pins]
const _ROUTES = {
    0x0001: [0x01, 0, [1, 2]],
    0x0002: [0x02, 0, [1, 2]],
    0x0004: [0x04, 0, [2]],
    0x0008: [0x08, 0, [1, 2]],
    0x0010: [0x10, 0, [1, 2]],
    0x0020: [0x20, 0, [1, 2]],
    0x0040: [0, 0x20, [1, 2]],
    0x0080: [0, 0x10, [1, 2]],
    0x0100: [0, 0x80, [1, 2]],
    0x0200: [0, 0x40, [1, 2]],
    0x0400: [0, 0x08, [1, 2]],
    0x0800: [0, 0x04, [1, 2]],
    0x1000: [0, 0x02, [1, 2]],
    0x2000: [0x80, 0, [1]],
    0x4000: [0x40, 0, [1]],
    0x8000: [0x40, 0, [2]],
};

/**
 * LSM6DSL 6-axis IMU (STMicroelectronics) — minimal interface.
 *
 * Provides 3-axis acceleration and 3-axis angular rate with no configuration
 * beyond the connection. Runs the initialisation sequence: soft reset,
 * `WHO_AM_I` check, block data update and address auto-increment on, both
 * sensors on.
 *
 * Default configuration (written at construction):
 * - Accelerometer ±2 g, gyroscope ±250 dps
 * - Both output data rates 104 Hz, high-performance mode
 * - FIFO bypass, all interrupt routes off, embedded functions off
 *
 * Constructor caveat: JS constructors cannot be async, so the initialisation
 * sequence — including the `WHO_AM_I` identity check — starts in the
 * constructor and every public method awaits it first. A wrong or absent
 * device therefore rejects the first call made on the driver; call
 * `await imu.init()` right after construction to surface it at a predictable
 * point.
 */
class LSM6DSLMinimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C (0x6A with SA0 = GND, 0x6B with SA0 = VDD_IO), SMBus or SPI (read bit 0x80) register connection.
     */
    constructor(connection) {
        this._conn = connection;
        this._ctrl1 = 0x00;
        this._ctrl2 = 0x00;
        this._ctrl3 = 0x04;
        this._ctrl4 = 0x00;
        this._ctrl6 = 0x00;
        this._ctrl7 = 0x00;
        this._ctrl8 = 0x00;
        this._ctrl10 = 0x00;
        this._accelFs = 0;
        this._gyroFs = 1;
        this._accelSens = 0.061;
        this._gyroSens = 8.75;
        this._ready = this._runInitSequence();
        // Re-raised by every public method; mark handled so it never surfaces on its own.
        this._ready.catch(() => {});
    }

    /**
     * Wait for the initialisation sequence started by the constructor.
     * @returns {Promise<void>}
     * @throws {Error} If `WHO_AM_I` is not 0x6A (wrong chip, wrong address, or wiring problem).
     */
    async init() {
        await this._ready;
    }

    async _softReset() {
        await this._conn.writeReg(_REG_CTRL3_C, 0x01);   // SW_RESET
        const deadline = Date.now() + 100;
        while ((await this._conn.readReg(_REG_CTRL3_C, 1))[0] & 0x01) {
            if (Date.now() > deadline) throw new TimeoutError('LSM6DSL soft reset did not complete');
            await _sleep(1);
        }
        await _sleep(35);
    }

    async _runInitSequence() {
        await _sleep(35);
        await this._softReset();
        const who = (await this._conn.readReg(_REG_WHO_AM_I, 1))[0];
        if (who !== _WHO_AM_I_VALUE) {
            throw new Error('LSM6DSL WHO_AM_I: expected 0x' + _WHO_AM_I_VALUE.toString(16).padStart(2, '0') +
                ', got 0x' + who.toString(16).padStart(2, '0'));
        }
        this._ctrl3 = 0x44;                               // BDU = 1, IF_INC = 1
        await this._conn.writeReg(_REG_CTRL3_C, this._ctrl3);
        this._accelFs = 0; this._gyroFs = 1;
        this._updateSens();
        this._ctrl1 = 0x40;                               // 104 Hz, ±2 g
        this._ctrl2 = 0x40;                               // 104 Hz, ±250 dps
        await this._conn.writeReg(_REG_CTRL1_XL, this._ctrl1);
        await this._conn.writeReg(_REG_CTRL2_G, this._ctrl2);
        await _sleep(80);
    }

    _updateSens() {
        this._accelSens = 0.061 * (1 << this._accelFs);   // mg/LSB
        this._gyroSens = 4.375 * (1 << this._gyroFs);     // mdps/LSB
    }

    async _vec(reg, sens, scale) {
        const b = await this._conn.readReg(reg, 6);
        return [0, 2, 4].map((o) => b.readInt16LE(o) * sens / 1000.0 * scale);
    }

    /**
     * Read 3-axis linear acceleration.
     * @returns {Promise<number[]>} `[x, y, z]` in m/s².
     */
    async accel() {
        await this._ready;
        return this._vec(_REG_OUTX_L_XL, this._accelSens, _G);
    }

    /**
     * Read 3-axis angular rate.
     * @returns {Promise<number[]>} `[x, y, z]` in rad/s.
     */
    async gyro() {
        await this._ready;
        return this._vec(_REG_OUTX_L_G, this._gyroSens, _DEG_TO_RAD);
    }
}

/**
 * LSM6DSL full interface — extends `LSM6DSLMinimal`.
 *
 * Adds raw and burst reads, temperature, timestamp, full-scale / ODR / filter
 * configuration, accelerometer offsets, the FIFO, the embedded functions
 * (wake-up, free-fall, tap, orientation, inactivity, pedometer, tilt,
 * significant motion), self-test and interrupts.
 */
class LSM6DSLFull extends LSM6DSLMinimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C, SMBus or SPI register connection.
     */
    constructor(connection) {
        super(connection);
        this._tapCfg = 0;
        this._tapThs = 0;
        this._wakeThs = 0;
        this._wakeDur = 0;
        this._int1 = 0;
        this._int2 = 0;
        this._md1 = 0;
        this._md2 = 0;
        this._fifoModeOdr = 0;
        this._funcUsers = 0;
        this._intCallback = null;
        this._intHandler = null;
        this._pollTimer = null;
    }

    // -- low-level helpers ---------------------------------------------

    async _w(reg, value) {
        await this._conn.writeReg(reg, value & 0xFF);
    }

    async _r1(reg) {
        return (await this._conn.readReg(reg, 1))[0];
    }

    async _setCtrl1(v) { this._ctrl1 = v & 0xFF; await this._w(_REG_CTRL1_XL, this._ctrl1); }
    async _setCtrl2(v) { this._ctrl2 = v & 0xFF; await this._w(_REG_CTRL2_G, this._ctrl2); }
    async _setCtrl3(v) { this._ctrl3 = (v | 0x44) & 0xFF; await this._w(_REG_CTRL3_C, this._ctrl3); }
    async _setCtrl4(v) { this._ctrl4 = v & 0xFF; await this._w(_REG_CTRL4_C, this._ctrl4); }
    async _setCtrl6(v) { this._ctrl6 = v & 0xFF; await this._w(_REG_CTRL6_C, this._ctrl6); }
    async _setCtrl7(v) { this._ctrl7 = v & 0xFF; await this._w(_REG_CTRL7_G, this._ctrl7); }
    async _setCtrl8(v) { this._ctrl8 = v & 0xFF; await this._w(_REG_CTRL8_XL, this._ctrl8); }
    async _setCtrl10(v) { this._ctrl10 = v & 0xFF; await this._w(_REG_CTRL10_C, this._ctrl10); }
    async _setTapCfg(v) { this._tapCfg = v & 0xFF; await this._w(_REG_TAP_CFG, this._tapCfg); }

    async _basicInts() {
        if (!(this._tapCfg & 0x80)) await this._setTapCfg(this._tapCfg | 0x80);
    }

    // Track the users of CTRL10_C.FUNC_EN and update the bit.
    async _func(user, on) {
        if (on) this._funcUsers |= user; else this._funcUsers &= ~user;
        if (this._funcUsers) await this._setCtrl10(this._ctrl10 | 0x04);
        else await this._setCtrl10(this._ctrl10 & ~0x04);
    }

    // Write bank-A registers with both sensors powered down.
    async _bankAWrite(writes) {
        const c1 = this._ctrl1, c2 = this._ctrl2;
        await this._w(_REG_CTRL1_XL, c1 & 0x0F);
        await this._w(_REG_CTRL2_G, c2 & 0x0F);
        await this._w(_REG_FUNC_CFG_ACCESS, 0x80);
        for (const [reg, val] of writes) await this._w(reg, val);
        await this._w(_REG_FUNC_CFG_ACCESS, 0x00);
        await this._w(_REG_CTRL1_XL, c1);
        await this._w(_REG_CTRL2_G, c2);
        await _sleep(80);
    }

    _fullScaleG() {
        return 2 << this._accelFs;
    }

    // -- raw data and conversions --------------------------------------

    /**
     * Read raw acceleration counts.
     * @returns {Promise<number[]>} Signed 16-bit `[x, y, z]`.
     */
    async accelRaw() {
        await this._ready;
        const b = await this._conn.readReg(_REG_OUTX_L_XL, 6);
        return [0, 2, 4].map((o) => b.readInt16LE(o));
    }

    /**
     * Read raw angular-rate counts.
     * @returns {Promise<number[]>} Signed 16-bit `[x, y, z]`.
     */
    async gyroRaw() {
        await this._ready;
        const b = await this._conn.readReg(_REG_OUTX_L_G, 6);
        return [0, 2, 4].map((o) => b.readInt16LE(o));
    }

    /**
     * Burst-read temperature, angular rate and acceleration in one sample.
     * @returns {Promise<Array>} `[[ax, ay, az], [gx, gy, gz], tempC]` — m/s², rad/s, °C.
     */
    async readAll() {
        await this._ready;
        const b = await this._conn.readReg(_REG_OUT_TEMP_L, 14);
        const gyro = [2, 4, 6].map((o) => b.readInt16LE(o) * this._gyroSens / 1000.0 * _DEG_TO_RAD);
        const accel = [8, 10, 12].map((o) => b.readInt16LE(o) * this._accelSens / 1000.0 * _G);
        return [accel, gyro, 25.0 + b.readInt16LE(0) / 256.0];
    }

    /**
     * Read the die temperature.
     * @returns {Promise<number>} Temperature in °C.
     */
    async temperature() {
        await this._ready;
        const b = await this._conn.readReg(_REG_OUT_TEMP_L, 2);
        return 25.0 + b.readInt16LE(0) / 256.0;
    }

    /**
     * Read the new-data flags (`STATUS_REG`).
     * @returns {Promise<boolean[]>} `[accelerometer, gyroscope, temperature]`.
     */
    async dataReady() {
        await this._ready;
        const v = await this._r1(_REG_STATUS);
        return [(v & 0x01) !== 0, (v & 0x02) !== 0, (v & 0x04) !== 0];
    }

    // -- configuration -------------------------------------------------

    /**
     * Configure the accelerometer (CTRL1_XL, CTRL6_C.XL_HM_MODE).
     * @param {number} [fullScale=0] - 0 = ±2 g, 1 = ±4 g, 2 = ±8 g, 3 = ±16 g.
     * @param {number} [odr=4] - Output data rate code 0–11 (0 power-down, 1 = 12.5 Hz … 10 = 6.66 kHz, 11 = 1.6 Hz low power).
     * @param {boolean} [lowPower=false] - Disable high-performance mode.
     * @returns {Promise<void>}
     */
    async configureAccel(fullScale = 0, odr = 4, lowPower = false) {
        await this._ready;
        if (!(fullScale >= 0 && fullScale <= 3)) throw new RangeError('fullScale must be 0-3');
        if (!(odr >= 0 && odr <= 11)) throw new RangeError('odr must be 0-11');
        this._accelFs = fullScale;
        this._updateSens();
        await this._setCtrl6((this._ctrl6 & ~0x10) | ((lowPower || odr === 11) ? 0x10 : 0));
        await this._setCtrl1((odr << 4) | (_FS_XL_CODE[fullScale] << 2) | (this._ctrl1 & 0x03));
    }

    /**
     * Configure the gyroscope (CTRL2_G, CTRL7_G.G_HM_MODE).
     * @param {number} [fullScale=1] - 0 = ±125, 1 = ±250, 2 = ±500, 3 = ±1000, 4 = ±2000 dps.
     * @param {number} [odr=4] - Output data rate code 0–10 (0 power-down, 1 = 12.5 Hz … 10 = 6.66 kHz).
     * @param {boolean} [lowPower=false] - Disable high-performance mode.
     * @returns {Promise<void>}
     */
    async configureGyro(fullScale = 1, odr = 4, lowPower = false) {
        await this._ready;
        if (!(fullScale >= 0 && fullScale <= 4)) throw new RangeError('fullScale must be 0-4');
        if (!(odr >= 0 && odr <= 10)) throw new RangeError('odr must be 0-10');
        this._gyroFs = fullScale;
        this._updateSens();
        await this._setCtrl7((this._ctrl7 & ~0x80) | (lowPower ? 0x80 : 0));
        const fs = fullScale === 0 ? 0x02 : ((fullScale - 1) << 2);
        await this._setCtrl2((odr << 4) | fs);
    }

    /**
     * Configure the accelerometer filter chain (CTRL1_XL, CTRL8_XL).
     * @param {boolean} [lpf1OdrDiv4=false] - LPF1 bandwidth ODR/4 instead of ODR/2.
     * @param {boolean} [analogBw400Hz=false] - Analog bandwidth 400 Hz instead of 1.5 kHz.
     * @param {boolean} [lpf2=false] - Select LPF2.
     * @param {number} [cutoff=0] - `HPCF_XL` 0–3 (LPF2 / high-pass cutoff).
     * @param {boolean} [highPass=false] - Use the high-pass / slope path.
     * @param {boolean} [lowNoise=false] - Composite filter input ODR/4 (low noise).
     * @returns {Promise<void>}
     */
    async configureAccelFilters(lpf1OdrDiv4 = false, analogBw400Hz = false, lpf2 = false,
        cutoff = 0, highPass = false, lowNoise = false) {
        await this._ready;
        if (!(cutoff >= 0 && cutoff <= 3)) throw new RangeError('cutoff must be 0-3');
        await this._setCtrl1((this._ctrl1 & ~0x03) | (lpf1OdrDiv4 ? 0x02 : 0) | (analogBw400Hz ? 0x01 : 0));
        await this._setCtrl8((this._ctrl8 & 0x11) | (lpf2 ? 0x80 : 0) | (cutoff << 5) |
            (lowNoise ? 0x08 : 0) | (highPass ? 0x04 : 0));
        await this._func(_FUNC_FILT, !!(lpf2 || highPass));
    }

    /**
     * Configure the gyroscope filters (CTRL4_C, CTRL6_C, CTRL7_G).
     * @param {boolean} [lpf1=false] - Enable LPF1.
     * @param {number} [bandwidth=0] - `FTYPE` 0–3 LPF1 bandwidth selection.
     * @param {boolean} [highPass=false] - Enable the high-pass filter (high-performance mode only).
     * @param {number} [hpCutoff=0] - `HPM_G` 0–3 = 16 mHz / 65 mHz / 260 mHz / 1.04 Hz.
     * @returns {Promise<void>}
     */
    async configureGyroFilters(lpf1 = false, bandwidth = 0, highPass = false, hpCutoff = 0) {
        await this._ready;
        if (!(bandwidth >= 0 && bandwidth <= 3 && hpCutoff >= 0 && hpCutoff <= 3)) {
            throw new RangeError('bandwidth and hpCutoff must be 0-3');
        }
        await this._setCtrl4((this._ctrl4 & ~0x02) | (lpf1 ? 0x02 : 0));
        await this._setCtrl6((this._ctrl6 & ~0x03) | bandwidth);
        await this._setCtrl7((this._ctrl7 & ~0x70) | (highPass ? 0x40 : 0) | (hpCutoff << 4));
    }

    /**
     * Enable or disable gyroscope sleep mode (CTRL4_C.SLEEP).
     * @param {boolean} enabled
     * @returns {Promise<void>}
     */
    async setGyroSleep(enabled) {
        await this._ready;
        await this._setCtrl4((this._ctrl4 & ~0x40) | (enabled ? 0x40 : 0));
    }

    // -- timestamp -----------------------------------------------------

    /**
     * Read the 24-bit timestamp counter (needs `enableTimestamp()`).
     * @returns {Promise<number>} Counter value, wraps at 0xFFFFFF.
     */
    async timestamp() {
        await this._ready;
        const b = await this._conn.readReg(_REG_TIMESTAMP0, 3);
        return b[0] | (b[1] << 8) | (b[2] << 16);
    }

    /**
     * Enable the timestamp counter (CTRL10_C.TIMER_EN, WAKE_UP_DUR.TIMER_HR).
     * @param {boolean} [enabled=true]
     * @param {boolean} [highResolution=false] - 25 µs per LSB instead of 6.4 ms.
     * @returns {Promise<void>}
     */
    async enableTimestamp(enabled = true, highResolution = false) {
        await this._ready;
        this._wakeDur = (this._wakeDur & ~0x10) | (highResolution ? 0x10 : 0);
        await this._w(_REG_WAKE_UP_DUR, this._wakeDur);
        await this._setCtrl10((this._ctrl10 & ~0x20) | (enabled ? 0x20 : 0));
    }

    /**
     * Reset the timestamp counter (writes 0xAA to TIMESTAMP2_REG).
     * @returns {Promise<void>}
     */
    async resetTimestamp() {
        await this._ready;
        await this._w(_REG_TIMESTAMP2, 0xAA);
    }

    // -- offsets -------------------------------------------------------

    /**
     * Set the accelerometer user offsets (volatile). Picks the fine weight
     * (2⁻¹⁰ g, ±0.124 g) when every value fits, otherwise the coarse weight
     * (2⁻⁶ g, ±1.98 g). The Z value is negated because the chip subtracts it.
     * @param {number} x - X offset in m/s².
     * @param {number} y - Y offset in m/s².
     * @param {number} z - Z offset in m/s².
     * @returns {Promise<void>}
     */
    async setAccelOffset(x, y, z) {
        await this._ready;
        const vals = [x, y, z];
        const fine = vals.map((v) => Math.round(v / _G * 1024));
        let codes, coarse;
        if (Math.max(...fine.map(Math.abs)) <= 127) {
            codes = fine; coarse = false;
        } else {
            codes = vals.map((v) => Math.round(v / _G * 64)); coarse = true;
        }
        codes = codes.map((c) => _clamp(c, -127, 127));
        codes[2] = -codes[2];
        await this._setCtrl6((this._ctrl6 & ~0x08) | (coarse ? 0x08 : 0));
        for (let i = 0; i < 3; i++) await this._w(_REG_X_OFS_USR + i, codes[i] & 0xFF);
    }

    // -- FIFO ----------------------------------------------------------

    /**
     * Configure the FIFO (FIFO_CTRL1 … FIFO_CTRL5). The FIFO is put in bypass first, which empties it.
     * @param {number} [mode=6] - 0 bypass, 1 FIFO, 3 continuous-to-FIFO, 4 bypass-to-continuous, 6 continuous.
     * @param {number} [odr=4] - FIFO ODR code 0–10; must not exceed the sensor ODRs.
     * @param {number} [gyroDecimation=1] - 0 = not stored, 1 = none, 2–7 = ÷2 ÷3 ÷4 ÷8 ÷16 ÷32.
     * @param {number} [accelDecimation=1] - Same codes for the accelerometer.
     * @param {number} [watermark=0] - Threshold in 16-bit words (0–2047, 0 = off).
     * @param {boolean} [stopOnThreshold=false] - Limit the FIFO depth to the threshold.
     * @param {boolean} [temperature=false] - Store temperature as the 4th data set.
     * @returns {Promise<void>}
     */
    async configureFifo(mode = 6, odr = 4, gyroDecimation = 1, accelDecimation = 1,
        watermark = 0, stopOnThreshold = false, temperature = false) {
        await this._ready;
        if (![0, 1, 3, 4, 6].includes(mode)) throw new RangeError('mode must be 0, 1, 3, 4 or 6');
        if (!(odr >= 0 && odr <= 10)) throw new RangeError('odr must be 0-10');
        if (!(gyroDecimation >= 0 && gyroDecimation <= 7 && accelDecimation >= 0 && accelDecimation <= 7)) {
            throw new RangeError('decimation must be 0-7');
        }
        if (!(watermark >= 0 && watermark <= 2047)) throw new RangeError('watermark must be 0-2047');
        await this._w(_REG_FIFO_CTRL5, 0x00);
        await this._w(_REG_FIFO_CTRL1, watermark & 0xFF);
        await this._w(_REG_FIFO_CTRL2, ((watermark >> 8) & 0x07) | (temperature ? 0x08 : 0));
        await this._w(_REG_FIFO_CTRL3, (gyroDecimation << 3) | accelDecimation);
        await this._w(_REG_FIFO_CTRL4, (stopOnThreshold ? 0x80 : 0) | (temperature ? 0x08 : 0));
        this._fifoModeOdr = mode === 0 ? 0 : ((odr << 3) | mode);
        await this._w(_REG_FIFO_CTRL5, this._fifoModeOdr);
    }

    /**
     * Read `FIFO_STATUS2`.
     * @returns {Promise<number>} Raw byte (bit 7 watermark, 6 overrun, 5 smart-full, 4 empty).
     */
    async fifoStatus() {
        await this._ready;
        return this._r1(_REG_FIFO_STATUS2);
    }

    /**
     * Read the number of unread FIFO words.
     * @returns {Promise<number>} `DIFF_FIFO[10:0]`.
     */
    async fifoCount() {
        await this._ready;
        const b = await this._conn.readReg(_REG_FIFO_STATUS1, 2);
        return ((b[1] & 0x07) << 8) | b[0];
    }

    /**
     * Read the FIFO pattern index of the next word.
     * @returns {Promise<number>} 10-bit `FIFO_PATTERN`.
     */
    async fifoPattern() {
        await this._ready;
        const b = await this._conn.readReg(_REG_FIFO_STATUS3, 2);
        return ((b[1] & 0x03) << 8) | b[0];
    }

    /**
     * Read 16-bit words from the FIFO (one word per transaction).
     * @param {number} [words] - Number of words (default: all unread).
     * @returns {Promise<Buffer>} Little-endian words as read; see the spec for the data-set order.
     */
    async readFifo(words) {
        await this._ready;
        let n = await this.fifoCount();
        if (words !== undefined && words !== null) n = Math.min(n, words);
        const chunks = [];
        for (let i = 0; i < n; i++) chunks.push(Buffer.from(await this._conn.readReg(_REG_FIFO_DATA, 2)));
        return Buffer.concat(chunks);
    }

    /**
     * Empty the FIFO (bypass, then the configured mode again). The first sample after a mode switch should be discarded.
     * @returns {Promise<void>}
     */
    async resetFifo() {
        await this._ready;
        await this._w(_REG_FIFO_CTRL5, 0x00);
        await this._w(_REG_FIFO_CTRL5, this._fifoModeOdr);
    }

    // -- embedded functions --------------------------------------------

    /**
     * Configure wake-up detection (WAKE_UP_THS, WAKE_UP_DUR, TAP_CFG).
     * @param {number} [thresholdG=0.5] - Threshold in g (resolution full scale / 64).
     * @param {number} [duration=0] - Wake-up duration in ODR periods (0–3).
     * @param {boolean} [slopeFilter=true] - Slope filter (true) or high-pass filter (false).
     * @returns {Promise<void>}
     */
    async configureWakeUp(thresholdG = 0.5, duration = 0, slopeFilter = true) {
        await this._ready;
        const code = _clamp(Math.round(thresholdG / (this._fullScaleG() / 64.0)), 0, 63);
        this._wakeThs = (this._wakeThs & 0x80) | code;
        await this._w(_REG_WAKE_UP_THS, this._wakeThs);
        this._wakeDur = (this._wakeDur & ~0x60) | ((duration & 3) << 5);
        await this._w(_REG_WAKE_UP_DUR, this._wakeDur);
        await this._setTapCfg((this._tapCfg & ~0x10) | (slopeFilter ? 0 : 0x10) | 0x80);
    }

    /**
     * Configure free-fall detection (FREE_FALL, WAKE_UP_DUR.FF_DUR5).
     * @param {number} [thresholdMg=312] - Nearest of 156 / 219 / 250 / 312 / 344 / 406 / 469 / 500 mg.
     * @param {number} [duration=3] - Duration in ODR periods (0–63).
     * @returns {Promise<void>}
     */
    async configureFreeFall(thresholdMg = 312, duration = 3) {
        await this._ready;
        let best = 0;
        for (let i = 1; i < 8; i++) {
            if (Math.abs(_FF_TABLE[i] - thresholdMg) < Math.abs(_FF_TABLE[best] - thresholdMg)) best = i;
        }
        duration = _clamp(duration, 0, 63);
        await this._w(_REG_FREE_FALL, ((duration & 0x1F) << 3) | best);
        this._wakeDur = (this._wakeDur & ~0x80) | ((duration & 0x20) ? 0x80 : 0);
        await this._w(_REG_WAKE_UP_DUR, this._wakeDur);
        await this._basicInts();
    }

    /**
     * Configure tap detection (TAP_THS_6D, TAP_CFG, INT_DUR2, WAKE_UP_THS). Use an accelerometer ODR of 416 Hz or more for useful tap timing.
     * @param {number} [thresholdG=1.0] - Threshold in g (resolution full scale / 32).
     * @param {number} [axes=0b111] - Axis mask (bit 0 X, 1 Y, 2 Z).
     * @param {number} [shock=2] - Shock duration code 0–3.
     * @param {number} [quiet=2] - Quiet time code 0–3.
     * @param {number} [duration=3] - Double-tap gap code 0–15.
     * @param {boolean} [doubleTap=true] - Enable double-tap besides single-tap.
     * @returns {Promise<void>}
     */
    async configureTap(thresholdG = 1.0, axes = 0b111, shock = 2, quiet = 2, duration = 3, doubleTap = true) {
        await this._ready;
        const code = _clamp(Math.round(thresholdG / (this._fullScaleG() / 32.0)), 0, 31);
        this._tapThs = (this._tapThs & 0xE0) | code;
        await this._w(_REG_TAP_THS_6D, this._tapThs);
        let cfg = this._tapCfg & ~0x0E;
        cfg |= ((axes & 1) ? 0x08 : 0) | ((axes & 2) ? 0x04 : 0) | ((axes & 4) ? 0x02 : 0);
        await this._setTapCfg(cfg | 0x80);
        await this._w(_REG_INT_DUR2, ((duration & 0x0F) << 4) | ((quiet & 3) << 2) | (shock & 3));
        this._wakeThs = (this._wakeThs & 0x3F) | (doubleTap ? 0x80 : 0);
        await this._w(_REG_WAKE_UP_THS, this._wakeThs);
    }

    /**
     * Read the tap source register (clears latched flags).
     * @returns {Promise<Array>} `[count, axes, negative]` — count 0/1/2, axis mask bit 0 X / 1 Y / 2 Z.
     */
    async tapStatus() {
        await this._ready;
        const v = await this._r1(_REG_WAKE_UP_SRC + 1);
        const count = (v & 0x10) ? 2 : ((v & 0x20) ? 1 : 0);
        const axes = ((v & 0x04) ? 1 : 0) | ((v & 0x02) ? 2 : 0) | ((v & 0x01) ? 4 : 0);
        return [count, axes, (v & 0x08) !== 0];
    }

    /**
     * Configure 4D/6D orientation detection (TAP_THS_6D).
     * @param {number} [thresholdDeg=80] - 80, 70, 60 or 50 degrees (nearest is used).
     * @param {boolean} [fourD=false] - 4D mode (Z-axis position detection off).
     * @returns {Promise<void>}
     */
    async configureOrientation(thresholdDeg = 80, fourD = false) {
        await this._ready;
        const table = [80, 70, 60, 50];
        let code = 0;
        for (let i = 1; i < 4; i++) {
            if (Math.abs(table[i] - thresholdDeg) < Math.abs(table[code] - thresholdDeg)) code = i;
        }
        this._tapThs = (this._tapThs & 0x1F) | (code << 5) | (fourD ? 0x80 : 0);
        await this._w(_REG_TAP_THS_6D, this._tapThs);
        await this._basicInts();
    }

    /**
     * Read the 4D/6D source register (clears latched flags).
     * @returns {Promise<number>} Raw `D6D_SRC` (bits 5:0 ZH ZL YH YL XH XL, bit 6 `D6D_IA`).
     */
    async orientation() {
        await this._ready;
        return this._r1(_REG_WAKE_UP_SRC + 2);
    }

    /**
     * Configure activity / inactivity (TAP_CFG.INACT_EN, WAKE_UP_DUR.SLEEP_DUR).
     * @param {number} [mode=1] - 0 off, 1 accelerometer to 12.5 Hz, 2 plus gyroscope sleep, 3 plus gyroscope power-down.
     * @param {number} [sleepDuration=1] - Inactivity time in units of 512 / ODR (0–15).
     * @returns {Promise<void>}
     */
    async configureInactivity(mode = 1, sleepDuration = 1) {
        await this._ready;
        if (!(mode >= 0 && mode <= 3)) throw new RangeError('mode must be 0-3');
        this._wakeDur = (this._wakeDur & ~0x0F) | (sleepDuration & 0x0F);
        await this._w(_REG_WAKE_UP_DUR, this._wakeDur);
        await this._setTapCfg((this._tapCfg & ~0x60) | (mode << 5) | 0x80);
    }

    /**
     * Set `TAP_CFG.INTERRUPTS_ENABLE` (wake-up, free-fall, tap, 6D, inactivity).
     * @param {boolean} [enabled=true]
     * @returns {Promise<void>}
     */
    async enableBasicInterrupts(enabled = true) {
        await this._ready;
        await this._setTapCfg((this._tapCfg & ~0x80) | (enabled ? 0x80 : 0));
    }

    /**
     * Configure the pedometer (bank A, performed with the sensors powered down).
     * @param {number} [threshold=16] - Minimum peak threshold `ths_min` (0–31).
     * @param {boolean} [use4g=false] - Process 4 g data instead of 2 g.
     * @param {number} [debounceTime=13] - `DEB_TIME` (0–31, × 80 ms).
     * @param {number} [debounceSteps=6] - `DEB_STEP` (0–7).
     * @returns {Promise<void>}
     */
    async configurePedometer(threshold = 16, use4g = false, debounceTime = 13, debounceSteps = 6) {
        await this._ready;
        await this._bankAWrite([
            [_BANKA_PEDO_THS, (use4g ? 0x80 : 0) | (threshold & 0x1F)],
            [_BANKA_PEDO_DEB, ((debounceTime & 0x1F) << 3) | (debounceSteps & 0x07)],
        ]);
    }

    /**
     * Enable the pedometer and step detector (CTRL10_C.PEDO_EN, FUNC_EN).
     * @param {boolean} [enabled=true]
     * @returns {Promise<void>}
     */
    async enablePedometer(enabled = true) {
        await this._ready;
        await this._setCtrl10((this._ctrl10 & ~0x10) | (enabled ? 0x10 : 0));
        await this._func(_FUNC_PEDO, enabled);
    }

    /**
     * Read the step counter.
     * @returns {Promise<number>} 16-bit step count.
     */
    async stepCount() {
        await this._ready;
        const b = await this._conn.readReg(_REG_STEP_COUNTER, 2);
        return b[0] | (b[1] << 8);
    }

    /**
     * Reset the step counter (pulses CTRL10_C.PEDO_RST_STEP).
     * @returns {Promise<void>}
     */
    async resetStepCount() {
        await this._ready;
        await this._w(_REG_CTRL10_C, this._ctrl10 | 0x02);
        await this._w(_REG_CTRL10_C, this._ctrl10);
    }

    /**
     * Enable tilt detection (CTRL10_C.TILT_EN, FUNC_EN).
     * @param {boolean} [enabled=true]
     * @returns {Promise<void>}
     */
    async enableTilt(enabled = true) {
        await this._ready;
        await this._setCtrl10((this._ctrl10 & ~0x08) | (enabled ? 0x08 : 0));
        await this._func(_FUNC_TILT, enabled);
    }

    /**
     * Configure the significant-motion threshold (bank A `SM_THS`).
     * @param {number} [threshold=6] - 8-bit threshold (the datasheet states no units).
     * @returns {Promise<void>}
     */
    async configureSignificantMotion(threshold = 6) {
        await this._ready;
        await this._bankAWrite([[_BANKA_SM_THS, threshold & 0xFF]]);
    }

    /**
     * Enable significant-motion detection (CTRL10_C.SIGN_MOTION_EN, FUNC_EN).
     * @param {boolean} [enabled=true]
     * @returns {Promise<void>}
     */
    async enableSignificantMotion(enabled = true) {
        await this._ready;
        await this._setCtrl10((this._ctrl10 & ~0x01) | (enabled ? 0x01 : 0));
        await this._func(_FUNC_SIGM, enabled);
    }

    // -- self-test -----------------------------------------------------

    async _waitSample(mask) {
        const deadline = Date.now() + 500;
        while (!((await this._r1(_REG_STATUS)) & mask)) {
            if (Date.now() > deadline) throw new TimeoutError('LSM6DSL timeout waiting for data');
            await _sleep(1);
        }
    }

    async _avg(reg, mask, n = 5) {
        const acc = [0, 0, 0];
        for (let k = 0; k < n; k++) {
            await this._waitSample(mask);
            const b = await this._conn.readReg(reg, 6);
            for (let i = 0; i < 3; i++) acc[i] += b.readInt16LE(2 * i);
        }
        return acc.map((a) => a / n);
    }

    async _selfTest(ctrlReg, ctrlVal, stVal, dataReg, mask, saved, lo, hi, lsb, scale) {
        let off, on;
        await this._w(_REG_CTRL5_C, 0x00);
        try {
            await this._w(ctrlReg, ctrlVal);
            await _sleep(100);
            await this._waitSample(mask);
            await this._conn.readReg(dataReg, 6);           // discard
            off = await this._avg(dataReg, mask);
            await this._w(_REG_CTRL5_C, stVal);
            await _sleep(100);
            await this._waitSample(mask);
            await this._conn.readReg(dataReg, 6);
            on = await this._avg(dataReg, mask);
        } finally {
            await this._w(_REG_CTRL5_C, 0x00);
            await this._w(ctrlReg, saved);
            await _sleep(80);
        }
        const delta = [0, 1, 2].map((i) => Math.abs(on[i] - off[i]) * lsb);
        return [delta.every((d) => d >= lo && d <= hi), delta.map((d) => d / 1000.0 * scale)];
    }

    /**
     * Run the accelerometer self-test (keep the device still).
     * @returns {Promise<Array>} `[passed, [x, y, z]]` — output change in m/s²; passes when every axis changes by 90–1700 mg.
     */
    async selfTestAccel() {
        await this._ready;
        return this._selfTest(_REG_CTRL1_XL, 0x30, 0x01, _REG_OUTX_L_XL, 0x01,
            this._ctrl1, 90.0, 1700.0, 0.061, _G);
    }

    /**
     * Run the gyroscope self-test (keep the device still).
     * @returns {Promise<Array>} `[passed, [x, y, z]]` — output change in rad/s; passes when every axis changes by 150–700 dps.
     */
    async selfTestGyro() {
        await this._ready;
        return this._selfTest(_REG_CTRL2_G, 0x5C, 0x04, _REG_OUTX_L_G, 0x02,
            this._ctrl2, 150000.0, 700000.0, 70.0, _DEG_TO_RAD);
    }

    /**
     * Soft-reset the chip and wait 35 ms; cached state returns to the reset values.
     * @returns {Promise<void>}
     */
    async reset() {
        await this._ready;
        await this._softReset();
        this._ctrl1 = this._ctrl2 = this._ctrl4 = this._ctrl6 = 0;
        this._ctrl7 = this._ctrl8 = this._ctrl10 = 0;
        this._ctrl3 = 0x04;
        this._tapCfg = this._tapThs = this._wakeThs = this._wakeDur = 0;
        this._int1 = this._int2 = this._md1 = this._md2 = 0;
        this._fifoModeOdr = 0;
        this._funcUsers = 0;
        this._accelFs = 0; this._gyroFs = 1;
        this._updateSens();
    }

    // -- interrupts ----------------------------------------------------

    /**
     * Configure the interrupt pads.
     * @param {boolean} [activeLow=false] - Pads active low (`H_LACTIVE`).
     * @param {boolean} [openDrain=false] - Open-drain instead of push-pull (`PP_OD`).
     * @param {boolean} [latched=false] - Latch event interrupts until the source register is read.
     * @param {boolean} [pulsedDataReady=false] - 75 µs data-ready pulses instead of latched.
     * @param {boolean} [allOnInt1=false] - OR every source onto INT1 (`INT2_on_INT1`).
     * @returns {Promise<void>}
     */
    async configureInterruptPins(activeLow = false, openDrain = false, latched = false,
        pulsedDataReady = false, allOnInt1 = false) {
        await this._ready;
        await this._setCtrl3((this._ctrl3 & ~0x30) | (activeLow ? 0x20 : 0) | (openDrain ? 0x10 : 0));
        await this._setTapCfg((this._tapCfg & ~0x01) | (latched ? 0x01 : 0));
        await this._w(_REG_DRDY_PULSE, pulsedDataReady ? 0x80 : 0x00);
        await this._setCtrl4((this._ctrl4 & ~0x20) | (allOnInt1 ? 0x20 : 0));
    }

    async _route(source, pin, on) {
        const route = _ROUTES[source];
        if (!route) throw new RangeError('unknown interrupt source');
        const [ctrlBit, mdBit, pins] = route;
        if (!pins.includes(pin)) throw new RangeError('source cannot be routed to INT' + pin);
        if (ctrlBit) {
            if (pin === 1) {
                this._int1 = on ? (this._int1 | ctrlBit) : (this._int1 & ~ctrlBit);
                await this._w(_REG_INT1_CTRL, this._int1);
            } else {
                this._int2 = on ? (this._int2 | ctrlBit) : (this._int2 & ~ctrlBit);
                await this._w(_REG_INT2_CTRL, this._int2);
            }
        } else if (pin === 1) {
            this._md1 = on ? (this._md1 | mdBit) : (this._md1 & ~mdBit);
            await this._w(_REG_MD1_CFG, this._md1);
        } else {
            this._md2 = on ? (this._md2 | mdBit) : (this._md2 & ~mdBit);
            await this._w(_REG_MD2_CFG, this._md2);
        }
    }

    /**
     * Route one interrupt source to INT1 or INT2.
     * @param {number} source - One of the `SOURCE_*` constants.
     * @param {number} [pin=1] - 1 or 2.
     * @returns {Promise<void>}
     * @throws {RangeError} On an unknown source or an impossible pin.
     */
    async enableInterrupt(source, pin = 1) {
        await this._ready;
        await this._route(source, pin, true);
        if (_ROUTES[source][1]) await this._basicInts();
    }

    /**
     * Remove one interrupt source from INT1 or INT2.
     * @param {number} source - One of the `SOURCE_*` constants.
     * @param {number} [pin=1] - 1 or 2.
     * @returns {Promise<void>}
     */
    async disableInterrupt(source, pin = 1) {
        await this._ready;
        await this._route(source, pin, false);
        if (!(this._md1 || this._md2)) await this.enableBasicInterrupts(false);
    }

    /**
     * Read the status and source registers (clears latched flags).
     * @returns {Promise<number>} Combined status using the `SOURCE_*` bit layout.
     */
    async pollInterrupt() {
        await this._ready;
        const src = await this._conn.readReg(_REG_WAKE_UP_SRC, 4);   // WAKE_UP, TAP, D6D, STATUS
        const fifo = await this._r1(_REG_FIFO_STATUS2);
        const func = await this._r1(_REG_FUNC_SRC1);
        const wu = src[0], tap = src[1], d6d = src[2], st = src[3];
        let status = st & 0x07;
        status |= (fifo & 0x80 ? 0x08 : 0) | (fifo & 0x40 ? 0x10 : 0) | (fifo & 0x20 ? 0x20 : 0);
        status |= (wu & 0x08 ? 0x40 : 0) | (wu & 0x20 ? 0x80 : 0) | (wu & 0x10 ? 0x100 : 0);
        status |= (tap & 0x20 ? 0x200 : 0) | (tap & 0x10 ? 0x400 : 0);
        status |= d6d & 0x40 ? 0x800 : 0;
        status |= (func & 0x20 ? 0x1000 : 0) | (func & 0x10 ? 0x2000 : 0);
        status |= (func & 0x40 ? 0x4000 : 0) | (func & 0x08 ? 0x8000 : 0);
        return status;
    }

    /**
     * Subscribe to interrupt-pin assertions. Uses the connection's `intPin`
     * when present, otherwise falls back to a 5 ms polling timer.
     * @param {function(number): void} callback - Called with the status from `pollInterrupt()`.
     * @returns {Promise<void>}
     */
    async onInterrupt(callback) {
        await this._ready;
        this._intCallback = callback;
        const intPin = this._conn ? this._conn.intPin : null;
        if (intPin) {
            this._intHandler = guard(this, () => this._dispatchInt());
            await intPin.onEdge(this._intHandler, 'rising');
        } else {
            this._pollTimer = setInterval(guard(this, () => this._dispatchInt()), 5);
        }
    }

    /**
     * Unsubscribe from interrupt-pin assertions.
     * @returns {Promise<void>}
     */
    async offInterrupt() {
        this._intCallback = null;
        const intPin = this._conn ? this._conn.intPin : null;
        if (intPin && this._intHandler) await intPin.offEdge(this._intHandler);
        this._intHandler = null;
        if (this._pollTimer !== null) {
            clearInterval(this._pollTimer);
            this._pollTimer = null;
        }
    }

    async _dispatchInt() {
        const cb = this._intCallback;
        if (!cb) return;
        try {
            const status = await this.pollInterrupt();
            if (status) cb(status);
        } catch (err) {
            // ignore: the next edge or poll retries
        }
    }
}

Object.assign(LSM6DSLFull, {
    SOURCE_DATA_READY_XL: LSM6DSLSource.DATA_READY_XL,
    SOURCE_DATA_READY_G: LSM6DSLSource.DATA_READY_G,
    SOURCE_DATA_READY_TEMP: LSM6DSLSource.DATA_READY_TEMP,
    SOURCE_FIFO_THRESHOLD: LSM6DSLSource.FIFO_THRESHOLD,
    SOURCE_FIFO_OVERRUN: LSM6DSLSource.FIFO_OVERRUN,
    SOURCE_FIFO_FULL: LSM6DSLSource.FIFO_FULL,
    SOURCE_WAKE_UP: LSM6DSLSource.WAKE_UP,
    SOURCE_FREE_FALL: LSM6DSLSource.FREE_FALL,
    SOURCE_SLEEP: LSM6DSLSource.SLEEP,
    SOURCE_SINGLE_TAP: LSM6DSLSource.SINGLE_TAP,
    SOURCE_DOUBLE_TAP: LSM6DSLSource.DOUBLE_TAP,
    SOURCE_ORIENTATION: LSM6DSLSource.ORIENTATION,
    SOURCE_TILT: LSM6DSLSource.TILT,
    SOURCE_STEP_DETECTED: LSM6DSLSource.STEP_DETECTED,
    SOURCE_SIGNIFICANT_MOTION: LSM6DSLSource.SIGNIFICANT_MOTION,
    SOURCE_STEP_OVERFLOW: LSM6DSLSource.STEP_OVERFLOW,
});

module.exports = { LSM6DSLMinimal, LSM6DSLFull, LSM6DSLSource };
