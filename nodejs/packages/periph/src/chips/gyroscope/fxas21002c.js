'use strict';

const { guard } = require('../../background');
const { toSigned } = require('../../connection/register');

const REG_OUT_X_MSB    = 0x01;
const REG_DR_STATUS    = 0x07;
const REG_F_STATUS     = 0x08;
const REG_F_SETUP      = 0x09;
const REG_INT_SRC_FLAG = 0x0B;
const REG_WHO_AM_I     = 0x0C;
const REG_CTRL_REG0    = 0x0D;
const REG_RT_CFG       = 0x0E;
const REG_RT_SRC       = 0x0F;
const REG_RT_THS       = 0x10;
const REG_RT_COUNT     = 0x11;
const REG_TEMP         = 0x12;
const REG_CTRL_REG1    = 0x13;
const REG_CTRL_REG2    = 0x14;
const REG_CTRL_REG3    = 0x15;

const WHO_AM_I_VALUE = 0xD7;
const I2C_ADDRESS = 0x20;
const I2C_ADDRESSES = [0x20, 0x21];

const CTRL_REG0_DEFAULT = 0x03;   // FS = 11 (±250 dps), BW = 00, HPF off
const CTRL_REG1_DEFAULT = 0x0C;   // DR = 011 (100 Hz), Standby
const MODE_MASK = 0x03;
const ACTIVE = 0x02;
const READY = 0x01;

/** Base sensitivity in mdps/LSB by full scale (dps); doubled when FS_DOUBLE = 1. */
const SENSITIVITY_MDPS = { 250: 7.8125, 500: 15.625, 1000: 31.25, 2000: 62.5 };
const FS_CODE = { 250: 3, 500: 2, 1000: 1, 2000: 0 };
const ODR_CODE = { 800: 0, 400: 1, 200: 2, 100: 3, 50: 4, 25: 5, 12.5: 6 };

const DPS_TO_RAD = Math.PI / 180.0;

/**
 * Interrupt source masks reported by `pollInterrupt()` (`INT_SRC_FLAG` bits).
 */
const FXAS21002CSource = {
    SOURCE_DATA_READY: 0x01,
    SOURCE_RATE_THRESHOLD: 0x02,
    SOURCE_FIFO: 0x04,
};

/** CTRL_REG2 (enable bit, route-to-INT1 bit) per interrupt source. */
const SOURCE_BITS = {
    0x01: [0x04, 0x08],
    0x02: [0x10, 0x20],
    0x04: [0x40, 0x80],
};

function _delayMs(ms) {
    return new Promise(resolve => setTimeout(resolve, ms));
}

class FXAS21002CMinimal {
    /**
     * FXAS21002C three-axis MEMS gyroscope — minimal interface.
     *
     * Provides angular rate readings on the X, Y and Z axes with no
     * configuration beyond the connection. I²C address is 0x20 (SA0 = GND) or
     * 0x21 (SA0 = VDDIO). SPI uses mode 0.
     *
     * Default configuration (baked in at construction):
     *     - ±250 dps full scale (7.8125 mdps/LSB)
     *     - 100 Hz ODR, LPF bandwidth code 0 (32 Hz), HPF off
     *     - FIFO off, no interrupts
     *     - Active mode after a 1/ODR + 60 ms (70 ms) start-up wait
     *
     * Initialisation runs asynchronously; every public method waits for it and
     * rethrows its failure (`WHO_AM_I` mismatch). Call `init()` to await it.
     *
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C, SMBus, or SPI register connection (SPI: read bit 0x80, no multi-byte bit).
     */
    constructor(connection) {
        this._conn = connection;
        this._fullScale = 250;
        this._double = false;
        this._odr = 100;
        this._ready = this._runInit();
        // The rejection is re-raised by every public method.
        this._ready.catch(() => {});
    }

    /**
     * Wait for the initialisation sequence started by the constructor.
     *
     * @returns {Promise<void>}
     * @throws {Error} If `WHO_AM_I` is not 0xD7.
     */
    async init() {
        await this._ready;
    }

    async _runInit() {
        const who = (await this._conn.readReg(REG_WHO_AM_I, 1))[0];
        if (who !== WHO_AM_I_VALUE) {
            throw new Error('FXAS21002C not found: WHO_AM_I expected 0xD7, got 0x' +
                who.toString(16).toUpperCase().padStart(2, '0'));
        }
        // CTRL_REG0/1 may only change in Standby: write the defaults there, then go Active.
        await this._conn.writeReg(REG_CTRL_REG0, CTRL_REG0_DEFAULT);
        await this._conn.writeReg(REG_CTRL_REG1, CTRL_REG1_DEFAULT);
        await this._conn.writeReg(REG_CTRL_REG1, CTRL_REG1_DEFAULT | ACTIVE);
        await _delayMs(70);
    }

    _sensitivity() {
        const sens = SENSITIVITY_MDPS[this._fullScale];
        return this._double ? sens * 2 : sens;
    }

    async _readRaw() {
        const buf = await this._conn.readReg(REG_OUT_X_MSB, 6);
        return [
            toSigned((buf[0] << 8) | buf[1], 16),
            toSigned((buf[2] << 8) | buf[3], 16),
            toSigned((buf[4] << 8) | buf[5], 16),
        ];
    }

    /**
     * Read angular rate on all three axes as a single 6-byte burst
     * (`OUT_X_MSB`..`OUT_Z_LSB`, big-endian) converted to rad/s.
     *
     * @returns {Promise<[number, number, number]>} (x, y, z) in rad/s.
     */
    async gyro() {
        await this._ready;
        const scale = this._sensitivity() * 1e-3 * DPS_TO_RAD;
        const [x, y, z] = await this._readRaw();
        return [x * scale, y * scale, z * scale];
    }
}

class FXAS21002CFull extends FXAS21002CMinimal {
    /**
     * FXAS21002C full interface — extends FXAS21002CMinimal with ODR / full
     * scale / filter configuration, power modes, temperature, self-test, FIFO,
     * rate-threshold detection and interrupts.
     *
     * Registers the chip only accepts in Standby or Ready mode are changed by
     * briefly dropping to Standby and then restoring the previous mode.
     *
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C, SMBus, or SPI register connection.
     */
    constructor(connection) {
        super(connection);
        this._callback = null;
        this._intPinUsed = null;
        this._pollTimer = null;
        this._lastStatus = 0;
    }

    async _modify(reg, mask, value) {
        const cur = (await this._conn.readReg(reg, 1))[0];
        await this._conn.writeReg(reg, (cur & ~mask & 0xFF) | (value & mask));
    }

    /** Drop to Standby; returns the previous mode bits for `_restore`. */
    async _enterStandby() {
        const ctrl1 = (await this._conn.readReg(REG_CTRL_REG1, 1))[0];
        const prev = ctrl1 & MODE_MASK;
        if (prev) {
            await this._conn.writeReg(REG_CTRL_REG1, ctrl1 & ~MODE_MASK & 0xFF);
        }
        return prev;
    }

    /** Return to the mode bits saved by `_enterStandby`. */
    async _restore(prev) {
        if (!prev) return;
        const ctrl1 = (await this._conn.readReg(REG_CTRL_REG1, 1))[0];
        await this._conn.writeReg(REG_CTRL_REG1, (ctrl1 & ~MODE_MASK & 0xFF) | prev);
        await _delayMs((prev & ACTIVE) ? 1000.0 / this._odr + 60 : 5);
    }

    /**
     * Configure ODR, full scale, low-pass bandwidth and range doubling.
     * Goes to Standby, writes `CTRL_REG0` / `CTRL_REG3` / `DR` and returns to
     * the previous mode.
     *
     * @param {number} [odr=100] - Hz: 12.5, 25, 50, 100, 200, 400 or 800.
     * @param {number} [fullScale=250] - dps: 250, 500, 1000 or 2000.
     * @param {number} [bandwidth=0] - Low-pass cutoff code 0-2 (0 = widest).
     * @param {boolean} [doubleRange=false] - `FS_DOUBLE`: doubles every full scale.
     * @returns {Promise<void>}
     * @throws {Error} If an argument is out of range.
     */
    async configure(odr = 100, fullScale = 250, bandwidth = 0, doubleRange = false) {
        await this._ready;
        if (!(odr in ODR_CODE)) throw new Error('odr must be 12.5, 25, 50, 100, 200, 400 or 800');
        if (!(fullScale in FS_CODE)) throw new Error('fullScale must be 250, 500, 1000 or 2000');
        if (bandwidth < 0 || bandwidth > 2) throw new Error('bandwidth must be 0..2');
        const prev = await this._enterStandby();
        await this._modify(REG_CTRL_REG0, 0xC3, (bandwidth << 6) | FS_CODE[fullScale]);
        await this._modify(REG_CTRL_REG3, 0x01, doubleRange ? 1 : 0);
        await this._modify(REG_CTRL_REG1, 0x1C, ODR_CODE[odr] << 2);
        this._fullScale = fullScale;
        this._double = !!doubleRange;
        this._odr = odr;
        await this._restore(prev);
    }

    /**
     * Set the power mode, waiting the datasheet transition time when entering
     * Active (1/ODR + 60 ms from Standby, 1/ODR + 5 ms from Ready).
     *
     * @param {string} mode - `'standby'`, `'ready'` or `'active'`.
     * @returns {Promise<void>}
     * @throws {Error} If the mode name is invalid.
     */
    async setMode(mode) {
        await this._ready;
        const bits = { standby: 0, ready: READY, active: ACTIVE }[mode];
        if (bits === undefined) throw new Error("mode must be 'standby', 'ready' or 'active'");
        const ctrl1 = (await this._conn.readReg(REG_CTRL_REG1, 1))[0];
        const was = ctrl1 & MODE_MASK;
        await this._conn.writeReg(REG_CTRL_REG1, (ctrl1 & ~MODE_MASK & 0xFF) | bits);
        if (bits & ACTIVE) {
            await _delayMs(1000.0 / this._odr + ((was & READY) && !(was & ACTIVE) ? 5 : 60));
        } else if (bits) {
            await _delayMs(5);
        }
    }

    /**
     * Software-reset the chip and re-apply the Minimal defaults. The device
     * does not acknowledge the `RST` write, so the NACK is tolerated. The chip
     * is left in Standby; call `setMode('active')` to resume measurement.
     *
     * @returns {Promise<void>}
     */
    async reset() {
        await this._ready;
        try {
            await this._conn.writeReg(REG_CTRL_REG1, 0x40);
        } catch (e) { /* the chip resets without acknowledging */ }
        for (let i = 0; i < 20; i++) {
            await _delayMs(5);
            try {
                if ((await this._conn.readReg(REG_WHO_AM_I, 1))[0] === WHO_AM_I_VALUE) break;
            } catch (e) { /* still booting */ }
        }
        this._fullScale = 250;
        this._double = false;
        this._odr = 100;
        await this._conn.writeReg(REG_CTRL_REG0, CTRL_REG0_DEFAULT);
        await this._conn.writeReg(REG_CTRL_REG1, CTRL_REG1_DEFAULT);
    }

    /**
     * Read the device ID register.
     * @returns {Promise<number>} `WHO_AM_I` (0xD7).
     */
    async whoAmI() {
        await this._ready;
        return (await this._conn.readReg(REG_WHO_AM_I, 1))[0];
    }

    /**
     * Read raw 16-bit signed angular rate counts.
     * @returns {Promise<[number, number, number]>} (x, y, z) raw counts.
     */
    async gyroRaw() {
        await this._ready;
        return this._readRaw();
    }

    /**
     * Read angular rate in degrees per second.
     * @returns {Promise<[number, number, number]>} (x, y, z) in deg/s.
     */
    async gyroDps() {
        await this._ready;
        const sens = this._sensitivity() * 1e-3;
        const [x, y, z] = await this._readRaw();
        return [x * sens, y * sens, z * sens];
    }

    /**
     * Read the die temperature (`TEMP`, 1 °C/LSB, factory compensated only in Active mode).
     * @returns {Promise<number>} Temperature in °C.
     */
    async temperature() {
        await this._ready;
        return toSigned((await this._conn.readReg(REG_TEMP, 1))[0], 8);
    }

    /**
     * Check whether a new X/Y/Z sample set is ready (`DR_STATUS[ZYXDR]`).
     * @returns {Promise<boolean>}
     */
    async dataReady() {
        await this._ready;
        return ((await this._conn.readReg(REG_DR_STATUS, 1))[0] & 0x08) !== 0;
    }

    /**
     * Read `DR_STATUS` (data-ready and overwrite flags).
     * @returns {Promise<number>} The raw byte.
     */
    async readStatus() {
        await this._ready;
        return (await this._conn.readReg(REG_DR_STATUS, 1))[0];
    }

    /**
     * Run the built-in self-test: measure at ±2000 dps with `ST` = 0 and 1 and
     * return the per-axis difference (datasheet: absolute delta 7000-25000
     * counts; the device must be stationary). Configuration and mode are
     * restored afterwards.
     *
     * @returns {Promise<[number, number, number]>} (dx, dy, dz) raw count deltas.
     */
    async selfTest() {
        await this._ready;
        const wasMode = await this._enterStandby();
        const savedFs = this._fullScale;
        const savedDouble = this._double;
        const reg0 = (await this._conn.readReg(REG_CTRL_REG0, 1))[0];
        const reg3 = (await this._conn.readReg(REG_CTRL_REG3, 1))[0];
        const base = (await this._conn.readReg(REG_CTRL_REG1, 1))[0] & ~MODE_MASK & ~0x20 & 0xFF;
        await this._conn.writeReg(REG_CTRL_REG0, reg0 & 0xFC);
        await this._conn.writeReg(REG_CTRL_REG3, reg3 & 0xFE);
        const samples = [];
        for (const st of [0x00, 0x20]) {
            await this._conn.writeReg(REG_CTRL_REG1, base | st);
            await this._conn.writeReg(REG_CTRL_REG1, base | st | ACTIVE);
            await _delayMs(1000.0 / this._odr + 60);
            samples.push(await this._readRaw());
            await this._conn.writeReg(REG_CTRL_REG1, base | st);
        }
        await this._conn.writeReg(REG_CTRL_REG1, base);
        await this._conn.writeReg(REG_CTRL_REG0, reg0);
        await this._conn.writeReg(REG_CTRL_REG3, reg3);
        this._fullScale = savedFs;
        this._double = savedDouble;
        await this._restore(wasMode);
        return [0, 1, 2].map(i => samples[1][i] - samples[0][i]);
    }

    /**
     * Enable or disable the high-pass filter and select its cutoff.
     *
     * @param {boolean} enable - `HPF_EN`.
     * @param {number} [cutoff=0] - `SEL` code 0-3 (0 = highest cutoff).
     * @returns {Promise<void>}
     * @throws {Error} If `cutoff` is not 0..3.
     */
    async setHighPass(enable, cutoff = 0) {
        await this._ready;
        if (cutoff < 0 || cutoff > 3) throw new Error('cutoff must be 0..3');
        const prev = await this._enterStandby();
        await this._modify(REG_CTRL_REG0, 0x1C, (cutoff << 3) | (enable ? 0x04 : 0));
        await this._restore(prev);
    }

    /**
     * Configure the 32-sample FIFO.
     *
     * @param {string} mode - `'off'`, `'circular'` or `'stop'`.
     * @param {number} [watermark=0] - 0-32 (0 = no watermark flag).
     * @returns {Promise<void>}
     * @throws {Error} If an argument is out of range.
     */
    async setFifo(mode, watermark = 0) {
        await this._ready;
        const code = { off: 0, circular: 1, stop: 2 }[mode];
        if (code === undefined) throw new Error("mode must be 'off', 'circular' or 'stop'");
        if (watermark < 0 || watermark > 32) throw new Error('watermark must be 0..32');
        const prev = await this._enterStandby();
        // Stop mode may only be left via the disabled state.
        await this._conn.writeReg(REG_F_SETUP, 0x00);
        if (code) {
            await this._conn.writeReg(REG_F_SETUP, (code << 6) | (watermark & 0x3F));
        }
        await this._restore(prev);
    }

    /**
     * Read the number of samples in the FIFO (`F_STATUS[F_CNT]`).
     * @returns {Promise<number>} 0-32.
     */
    async fifoCount() {
        await this._ready;
        return (await this._conn.readReg(REG_F_STATUS, 1))[0] & 0x3F;
    }

    /**
     * Drain the FIFO with one 6-byte burst per sample (each burst starts at
     * `OUT_X_MSB`, so the head sample is exposed and then advances).
     *
     * @returns {Promise<Array<[number, number, number]>>} Samples in rad/s, oldest first.
     */
    async readFifo() {
        const n = await this.fifoCount();
        const scale = this._sensitivity() * 1e-3 * DPS_TO_RAD;
        const result = [];
        for (let i = 0; i < n; i++) {
            const [x, y, z] = await this._readRaw();
            result.push([x * scale, y * scale, z * scale]);
        }
        return result;
    }

    /**
     * Select where the register auto-increment wraps after `OUT_Z_LSB`.
     *
     * @param {boolean} enable - True: wrap to `OUT_X_MSB` (0x01); false: wrap to `STATUS`.
     * @returns {Promise<void>}
     */
    async setWrapToOne(enable) {
        await this._ready;
        const prev = await this._enterStandby();
        await this._modify(REG_CTRL_REG3, 0x08, enable ? 0x08 : 0);
        await this._restore(prev);
    }

    /**
     * Configure rate-threshold detection. `THS` = round(threshold / (256 ×
     * sensitivity)) − 1, clamped 0-127.
     *
     * @param {number} thresholdDps - Threshold in °/s (absolute value).
     * @param {string} [axes='xyz'] - Subset of `'xyz'`.
     * @param {number} [count=1] - Debounce count in ODR periods, 0-255.
     * @param {boolean} [latch=false] - Latch events until `readRateThreshold()` (`ELE`).
     * @param {boolean} [clearOnBelow=false] - `DBCNTM`: reset the debounce counter when below.
     * @returns {Promise<void>}
     * @throws {Error} If an argument is out of range.
     */
    async setRateThreshold(thresholdDps, axes = 'xyz', count = 1, latch = false, clearOnBelow = false) {
        await this._ready;
        if (count < 0 || count > 255) throw new Error('count must be 0..255');
        let mask = 0;
        for (const ch of axes) {
            const bit = { x: 0x01, y: 0x02, z: 0x04 }[ch];
            if (bit === undefined) throw new Error("axes must be a subset of 'xyz'");
            mask |= bit;
        }
        let ths = Math.round(Math.abs(thresholdDps) / (256 * this._sensitivity() * 1e-3)) - 1;
        ths = Math.max(0, Math.min(127, ths));
        const prev = await this._enterStandby();
        await this._conn.writeReg(REG_RT_CFG, mask | (latch ? 0x08 : 0));
        await this._conn.writeReg(REG_RT_THS, (clearOnBelow ? 0x80 : 0) | ths);
        await this._conn.writeReg(REG_RT_COUNT, count);
        await this._restore(prev);
    }

    /**
     * Read `RT_SRC`; this clears latched events.
     * @returns {Promise<number>} The raw byte (bit 6 EA, per-axis event and polarity bits).
     */
    async readRateThreshold() {
        await this._ready;
        return (await this._conn.readReg(REG_RT_SRC, 1))[0];
    }

    /**
     * Configure the INT1/INT2 polarity and driver (`IPOL`, `PP_OD`).
     *
     * @param {boolean} [activeHigh=false] - True for active-high.
     * @param {boolean} [openDrain=false] - True for open-drain (open-source when active-high).
     * @returns {Promise<void>}
     */
    async setInterruptPin(activeHigh = false, openDrain = false) {
        await this._ready;
        await this._modify(REG_CTRL_REG2, 0x03, (activeHigh ? 0x02 : 0) | (openDrain ? 0x01 : 0));
    }

    /**
     * Enable one interrupt source and route it to INT1 or INT2.
     *
     * @param {number} source - One `FXAS21002CSource.SOURCE_*` mask.
     * @param {number} [pin=1] - 1 for INT1, 2 for INT2.
     * @returns {Promise<void>}
     * @throws {Error} If the source or pin is invalid.
     */
    async enableInterrupt(source, pin = 1) {
        await this._ready;
        if (pin !== 1 && pin !== 2) throw new Error('pin must be 1 or 2');
        const bits = SOURCE_BITS[source];
        if (!bits) throw new Error('source must be a single SOURCE_* constant');
        await this._modify(REG_CTRL_REG2, bits[0] | bits[1], bits[0] | (pin === 1 ? bits[1] : 0));
    }

    /**
     * Disable one interrupt source.
     *
     * @param {number} source - One `FXAS21002CSource.SOURCE_*` mask.
     * @returns {Promise<void>}
     * @throws {Error} If the source is invalid.
     */
    async disableInterrupt(source) {
        await this._ready;
        const bits = SOURCE_BITS[source];
        if (!bits) throw new Error('source must be a single SOURCE_* constant');
        await this._modify(REG_CTRL_REG2, bits[0], 0);
    }

    /**
     * Read `INT_SRC_FLAG` and return the source bits. Data-ready clears by
     * reading the output registers; a latched rate threshold by
     * `readRateThreshold()`.
     *
     * @returns {Promise<number>} A mask of `SOURCE_*` constants.
     */
    async pollInterrupt() {
        await this._ready;
        return (await this._conn.readReg(REG_INT_SRC_FLAG, 1))[0] & 0x07;
    }

    /**
     * Subscribe to the INT1 or INT2 line. The edge follows the configured
     * polarity. Without an INT pin on the connection a 5 ms polling timer
     * takes over.
     *
     * @param {function(number): void} callback - Receives the `pollInterrupt()` mask.
     * @param {number} [pin=1] - 1 for INT1, 2 for INT2.
     * @returns {Promise<void>}
     * @throws {Error} If the pin is not 1 or 2.
     */
    async onInterrupt(callback, pin = 1) {
        await this._ready;
        if (pin !== 1 && pin !== 2) throw new Error('pin must be 1 or 2');
        this._callback = callback;
        const intPin = this._conn.intPin || null;
        this._intPinUsed = intPin;
        if (intPin) {
            const ctrl2 = (await this._conn.readReg(REG_CTRL_REG2, 1))[0];
            this._intHandler = guard(this, this._intHandler.bind(this));
            intPin.onEdge(this._intHandler, (ctrl2 & 0x02) ? 'rising' : 'falling');
        } else {
            this._lastStatus = await this.pollInterrupt();
            this._pollTimer = setInterval(guard(this, () => this._pollLoop()), 5);
        }
    }

    /**
     * Unsubscribe from the INT line (or stop the polling timer).
     * @returns {Promise<void>}
     */
    async offInterrupt() {
        if (this._intPinUsed) {
            this._intPinUsed.offEdge(this._intHandler);
            this._intPinUsed = null;
        } else if (this._pollTimer) {
            clearInterval(this._pollTimer);
            this._pollTimer = null;
        }
        this._callback = null;
    }

    async _intHandler() {
        const status = await this.pollInterrupt();
        if (this._callback) this._callback(status);
    }

    async _pollLoop() {
        const status = await this.pollInterrupt();
        if (status !== this._lastStatus) {
            this._lastStatus = status;
            if (this._callback) this._callback(status);
        }
    }
}

// The interrupt source constants are also exposed directly on the class.
Object.assign(FXAS21002CFull, FXAS21002CSource);

module.exports = {
    FXAS21002CMinimal,
    FXAS21002CFull,
    FXAS21002CSource,
    I2C_ADDRESS,
    I2C_ADDRESSES,
};
