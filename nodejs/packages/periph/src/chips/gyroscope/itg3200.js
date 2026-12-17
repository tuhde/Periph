'use strict';

const { guard } = require('../../background');

const _REG_WHO_AM_I   = 0x00;
const _REG_SMPLRT_DIV = 0x15;
const _REG_DLPF_FS    = 0x16;
const _REG_INT_CFG    = 0x17;
const _REG_INT_STATUS = 0x1A;
const _REG_TEMP_OUT_H = 0x1B;
const _REG_GYRO_XOUT_H = 0x1D;
const _REG_PWR_MGM    = 0x3E;

const _FS_SEL = 0x18;        // FS_SEL = 3 (±2000 °/s), must always be written
const _PWR_PLL_X = 0x01;
const _PWR_RESET = 0x80;
const _PWR_SLEEP = 0x40;
const _PWR_STBY_MASK = 0x38;
const _PWR_CLK_MASK = 0x07;
const _INT_ENABLE_MASK = 0x05;
const _INT_PIN_MASK = 0xF0;
const _SENSITIVITY = 14.375; // LSB per °/s
const _DEFAULT_DIV = 7;      // 1 kHz output rate at the 8 kHz internal rate
const _DLPF_BANDWIDTHS = [256, 188, 98, 42, 20, 10, 5];

const _sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

function _temperature(raw) {
    return 35 + (raw + 13200) / 280;
}

/**
 * ITG3200 three-axis MEMS gyroscope (InvenSense) — minimal interface.
 *
 * Three 16-bit ADCs, fixed full-scale range of ±2000 °/s (14.375 LSB per °/s),
 * programmable low-pass filter and sample rate, die temperature, selectable
 * clock source and a data-ready / PLL-ready interrupt. I²C address 0x68
 * (AD0 = 0) or 0x69 (AD0 = 1).
 *
 * `init()` writes the working configuration: DLPF_FS = 0x18 (±2000 °/s, 256 Hz,
 * 8 kHz internal rate), SMPLRT_DIV = 7 (1 kHz output rate) and PWR_MGM = 0x01
 * (PLL on the X gyro). Wait at least 20 ms after power-on before calling it.
 */
class ITG3200Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection (0x68 / 0x69).
     */
    constructor(connection) {
        this._conn = connection;
        this._offset = [0, 0, 0];
        this._dlpf = 0;
        this._div = _DEFAULT_DIV;
        this._intCfg = 0;
        this._pwr = _PWR_PLL_X;
    }

    /**
     * Write the default configuration (±2000 °/s, 256 Hz low-pass, 1 kHz output, X-gyro PLL).
     * @returns {Promise<void>}
     */
    async init() {
        await this._applyDefaults();
    }

    async _applyDefaults() {
        this._dlpf = 0;
        this._div = _DEFAULT_DIV;
        this._intCfg = 0;
        this._pwr = _PWR_PLL_X;
        await this._conn.writeReg(_REG_DLPF_FS, Buffer.from([_FS_SEL | this._dlpf]));
        await this._conn.writeReg(_REG_SMPLRT_DIV, Buffer.from([this._div]));
        await this._conn.writeReg(_REG_PWR_MGM, Buffer.from([this._pwr]));
        await _sleep(1); // PLL settling
    }

    async _readCounts(reg, words) {
        const buf = await this._conn.readReg(reg, words * 2);
        const out = [];
        for (let i = 0; i < words; i++) out.push(buf.readInt16BE(2 * i));
        return out;
    }

    /**
     * Read the angular rates of all three axes in one 6-byte burst.
     * @returns {Promise<number[]>} `[x, y, z]` in °/s, minus the software offset.
     */
    async readGyro() {
        const c = await this._readCounts(_REG_GYRO_XOUT_H, 3);
        return c.map((v, i) => v / _SENSITIVITY - this._offset[i]);
    }
}

/**
 * ITG3200 full interface — extends Minimal with raw values, the temperature,
 * sample rate, low-pass filter, clock source, axis standby, sleep/reset, a
 * software zero-rate offset and the INT interrupt API.
 */
class ITG3200Full extends ITG3200Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection (0x68 / 0x69).
     */
    constructor(connection) {
        super(connection);
        this._callback = null;
        this._edgeHandler = null;
        this._intPinUsed = null;
        this._pollTimer = null;
    }

    _internalRate() {
        return this._dlpf === 0 ? 8000 : 1000;
    }

    async _writePwr(clear, set) {
        this._pwr = ((this._pwr & ~clear) | set) & 0xFF;
        await this._conn.writeReg(_REG_PWR_MGM, Buffer.from([this._pwr]));
    }

    async _writeIntCfg(clear, set) {
        this._intCfg = ((this._intCfg & ~clear) | set) & 0xFF;
        await this._conn.writeReg(_REG_INT_CFG, Buffer.from([this._intCfg]));
    }

    /**
     * Read the raw rate counts.
     * @returns {Promise<number[]>} `[x, y, z]` signed 16-bit counts (14.375 LSB per °/s).
     */
    async readRaw() {
        return this._readCounts(_REG_GYRO_XOUT_H, 3);
    }

    /**
     * Read the die temperature (meant for compensation, not a calibrated thermometer).
     * @returns {Promise<number>} Temperature in °C (35 + (raw + 13200) / 280).
     */
    async readTemperature() {
        return _temperature((await this._readCounts(_REG_TEMP_OUT_H, 1))[0]);
    }

    /**
     * Read temperature and the three rates in one 8-byte burst.
     * @returns {Promise<Array>} `[temperatureC, [x, y, z]]` with rates in °/s.
     */
    async readAll() {
        const c = await this._readCounts(_REG_TEMP_OUT_H, 4);
        return [_temperature(c[0]), [1, 2, 3].map((i) => c[i] / _SENSITIVITY - this._offset[i - 1])];
    }

    /**
     * Set the output sample rate via SMPLRT_DIV.
     * @param {number} hz - Rate in Hz; the internal rate is 8 kHz with the 256 Hz low-pass and 1 kHz otherwise, divided by SMPLRT_DIV + 1.
     * @returns {Promise<void>}
     * @throws {RangeError} If the rate cannot be reached.
     */
    async setSampleRate(hz) {
        if (!(hz > 0)) throw new RangeError('hz must be positive');
        const div = Math.round(this._internalRate() / hz) - 1;
        if (div < 0 || div > 255) throw new RangeError('sample rate not reachable');
        this._div = div;
        await this._conn.writeReg(_REG_SMPLRT_DIV, Buffer.from([div]));
    }

    /**
     * Return the configured output sample rate (no bus access).
     * @returns {number} Rate in Hz.
     */
    getSampleRate() {
        return this._internalRate() / (this._div + 1);
    }

    /**
     * Set the low-pass bandwidth (DLPF_CFG), keeping the output rate; the
     * divider is recomputed and clamped to 0–255.
     * @param {number} bandwidthHz - 256, 188, 98, 42, 20, 10 or 5.
     * @returns {Promise<void>}
     * @throws {RangeError} If the bandwidth is not supported.
     */
    async setDlpf(bandwidthHz) {
        const code = _DLPF_BANDWIDTHS.indexOf(bandwidthHz);
        if (code < 0) throw new RangeError('bandwidthHz must be 256, 188, 98, 42, 20, 10 or 5');
        const rate = this.getSampleRate();
        this._dlpf = code;
        this._div = Math.max(0, Math.min(255, Math.round(this._internalRate() / rate) - 1));
        await this._conn.writeReg(_REG_DLPF_FS, Buffer.from([_FS_SEL | this._dlpf]));
        await this._conn.writeReg(_REG_SMPLRT_DIV, Buffer.from([this._div]));
    }

    /**
     * Select the clock source (CLK_SEL) and wait for the PLL.
     * @param {number} source - 0 internal, 1/2/3 PLL on X/Y/Z gyro, 4 external 32.768 kHz, 5 external 19.2 MHz.
     * @returns {Promise<void>}
     * @throws {RangeError} If source is not 0–5.
     */
    async setClockSource(source) {
        if (!Number.isInteger(source) || source < 0 || source > 5) throw new RangeError('source must be 0..5');
        await this._writePwr(_PWR_CLK_MASK, source);
        await _sleep(1);
    }

    /**
     * Put individual gyro axes into standby.
     * @param {boolean} x - true to put the X gyro in standby.
     * @param {boolean} y - true to put the Y gyro in standby.
     * @param {boolean} z - true to put the Z gyro in standby.
     * @returns {Promise<void>}
     */
    async setStandby(x, y, z) {
        await this._writePwr(_PWR_STBY_MASK, (x ? 0x20 : 0) | (y ? 0x10 : 0) | (z ? 0x08 : 0));
    }

    /**
     * Enter sleep mode (SLEEP = 1); only the serial interface stays active.
     * @returns {Promise<void>}
     */
    async sleep() {
        await this._writePwr(0, _PWR_SLEEP);
    }

    /**
     * Leave sleep mode (SLEEP = 0).
     * @returns {Promise<void>}
     */
    async wake() {
        await this._writePwr(_PWR_SLEEP, 0);
    }

    /**
     * Reset the device (H_RESET), wait 50 ms and re-apply the defaults.
     * @returns {Promise<void>}
     */
    async reset() {
        await this._conn.writeReg(_REG_PWR_MGM, Buffer.from([_PWR_RESET]));
        await _sleep(50);
        await this._applyDefaults();
    }

    /**
     * Average the rate at rest and store it as the zero-rate offset (replaces
     * the previous one). Keep the sensor still while this runs.
     * @param {number} [samples=100] - Number of readings (≥ 1).
     * @returns {Promise<number[]>} The new offset `[x, y, z]` in °/s.
     * @throws {RangeError} If samples is below 1.
     */
    async calibrate(samples = 100) {
        if (!Number.isInteger(samples) || samples < 1) throw new RangeError('samples must be >= 1');
        const period = Math.max(1, 1000 / this.getSampleRate());
        const sum = [0, 0, 0];
        for (let i = 0; i < samples; i++) {
            const c = await this._readCounts(_REG_GYRO_XOUT_H, 3);
            for (let k = 0; k < 3; k++) sum[k] += c[k];
            await _sleep(period);
        }
        this._offset = sum.map((v) => v / samples / _SENSITIVITY);
        return [...this._offset];
    }

    /**
     * Set the software zero-rate offset subtracted from every rate.
     * @param {number} x - X offset in °/s.
     * @param {number} y - Y offset in °/s.
     * @param {number} z - Z offset in °/s.
     */
    setOffset(x, y, z) {
        this._offset = [x, y, z];
    }

    /**
     * Return the software zero-rate offset.
     * @returns {number[]} `[x, y, z]` in °/s.
     */
    getOffset() {
        return [...this._offset];
    }

    /**
     * Read WHO_AM_I.
     * @returns {Promise<number>} Register value (0x68 at AD0 = 0; bits 6:1 hold the I²C address).
     */
    async whoAmI() {
        return (await this._conn.readReg(_REG_WHO_AM_I, 1))[0];
    }

    /**
     * Configure the INT pin without changing the enabled sources.
     * @param {boolean} [activeLow=false] - true for an active-low level.
     * @param {boolean} [openDrain=false] - true for an open-drain output.
     * @param {boolean} [latch=true] - true to latch until cleared, false for a 50 µs pulse.
     * @param {boolean} [anyReadClear=true] - true to clear on any register read, false on INT_STATUS only.
     * @returns {Promise<void>}
     */
    async configureInterrupt(activeLow = false, openDrain = false, latch = true, anyReadClear = true) {
        await this._writeIntCfg(_INT_PIN_MASK,
            (activeLow ? 0x80 : 0) | (openDrain ? 0x40 : 0) | (latch ? 0x20 : 0) | (anyReadClear ? 0x10 : 0));
    }

    /**
     * Enable an interrupt source.
     * @param {number} source - `ITG3200Full.SOURCE_DATA_READY` or `SOURCE_PLL_READY`.
     * @returns {Promise<void>}
     * @throws {RangeError} If source is not a single SOURCE_* constant.
     */
    async enableInterrupt(source) {
        if (source !== ITG3200Full.SOURCE_DATA_READY && source !== ITG3200Full.SOURCE_PLL_READY) {
            throw new RangeError('source must be SOURCE_DATA_READY or SOURCE_PLL_READY');
        }
        await this._writeIntCfg(0, source);
    }

    /**
     * Disable an interrupt source.
     * @param {number} source - `ITG3200Full.SOURCE_DATA_READY` or `SOURCE_PLL_READY`.
     * @returns {Promise<void>}
     * @throws {RangeError} If source is not a single SOURCE_* constant.
     */
    async disableInterrupt(source) {
        if (source !== ITG3200Full.SOURCE_DATA_READY && source !== ITG3200Full.SOURCE_PLL_READY) {
            throw new RangeError('source must be SOURCE_DATA_READY or SOURCE_PLL_READY');
        }
        await this._writeIntCfg(source, 0);
    }

    /**
     * Read INT_STATUS (this clears it).
     * @returns {Promise<number>} A mask of SOURCE_* constants.
     */
    async pollInterrupt() {
        return (await this._conn.readReg(_REG_INT_STATUS, 1))[0] & _INT_ENABLE_MASK;
    }

    /**
     * Subscribe to data-ready events. Configures INT as push-pull, active high,
     * latched with any-read clear and enables the data-ready source. With an
     * interrupt pin (`connection.intPin` or `intPin`) the callback runs on every
     * rising edge; otherwise a polling task (one sample period per poll) is used.
     * @param {(status: number) => void} callback - Receives the SOURCE_* mask.
     * @param {object} [intPin] - Optional pin overriding `connection.intPin`.
     * @returns {Promise<void>}
     */
    async onInterrupt(callback, intPin = null) {
        this._callback = callback;
        await this.configureInterrupt(false, false, true, true);
        await this.enableInterrupt(ITG3200Full.SOURCE_DATA_READY);
        const pin = intPin || this._conn.intPin || null;
        this._intPinUsed = pin;
        if (pin) {
            this._edgeHandler = guard(this, async () => {
                const status = await this.pollInterrupt();
                if (status && this._callback) this._callback(status);
            });
            await pin.onEdge(this._edgeHandler, 'rising');
        } else {
            let busy = false;
            this._pollTimer = setInterval(guard(this, async () => {
                if (busy) return;
                busy = true;
                try {
                    const status = await this.pollInterrupt();
                    if (status && this._callback) this._callback(status);
                } finally {
                    busy = false;
                }
            }), Math.max(1, 1000 / this.getSampleRate()));
        }
    }

    /**
     * Unsubscribe and disable the interrupt sources.
     * @returns {Promise<void>}
     */
    async offInterrupt() {
        if (this._intPinUsed && this._edgeHandler) {
            await this._intPinUsed.offEdge(this._edgeHandler);
            this._edgeHandler = null;
            this._intPinUsed = null;
        }
        if (this._pollTimer) {
            clearInterval(this._pollTimer);
            this._pollTimer = null;
        }
        this._callback = null;
        await this._writeIntCfg(_INT_ENABLE_MASK, 0);
    }
}

ITG3200Minimal.I2C_ADDRESS = 0x68;
/** Interrupt source: new data available (RAW_RDY). */
ITG3200Full.SOURCE_DATA_READY = 0x01;
/** Interrupt source: PLL ready after a clock change (ITG_RDY). */
ITG3200Full.SOURCE_PLL_READY = 0x04;

module.exports = { ITG3200Minimal, ITG3200Full };
