'use strict';

const { guard } = require('../../background');

const _REG_SENSOR_VOLTAGE = 0x00;
const _REG_TDIE = 0x01;
const _REG_CONFIG = 0x02;
const _REG_TOBJ = 0x03;
const _REG_STATUS = 0x04;
const _REG_STATUS_MASK = 0x05;
const _REG_TOBJ_HIGH = 0x06;
const _REG_TOBJ_LOW = 0x07;
const _REG_TDIE_HIGH = 0x08;
const _REG_TDIE_LOW = 0x09;
const _REG_DEVICE_ID = 0x1F;

const _DEVICE_ID = 0x0078;
const _TEMP_LSB = 0.03125;
const _VOLTAGE_LSB = 156.25e-9;
const _LIMIT_LSB = 0.5;

const _CONFIG_RST = 0x8000;
const _CONFIG_MOD = 0x1000;
const _CONFIG_CR_SHIFT = 9;
const _CONFIG_CR_MASK = 0x0E00;
const _CONFIG_TC = 0x0040;
const _CONFIG_COMP = 0x0020;

const _STATUS_CRTF = 0x4000;
const _STATUS_ALRTEN = 0x8000;
const _SOURCE_MASK = 0x7F00;

// Seconds per result for CR = 0..7.
const _CONVERSION_TIMES = [0.26, 0.51, 1.01, 2.01, 4.01, 1.0, 4.0, 4.0];
// Wait for the first conversion at most this long (longest rate plus margin), in ms.
const _READY_TIMEOUT_MS = 4500;

// name -> [register, LSB, signed, shift, bits]
const _COEFFICIENTS = {
    S0: [0x0A, 4.5475e-18, false, 0, 16],
    A1: [0x0B, 3.815e-06, true, 0, 16],
    A2: [0x0C, 5.96e-08, true, 0, 16],
    B0: [0x0D, 1.5625e-07, true, 0, 16],
    B1: [0x0E, 6.1035e-10, true, 0, 16],
    B2: [0x0F, 9.5367e-12, true, 0, 16],
    C2: [0x10, 4.768e-02, true, 4, 12],
    TC0: [0x11, 5e-06, true, 0, 16],
    TC1: [0x12, 3.125e-02, true, 0, 16],
};

const _sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

function _signed(value, bits) {
    const sign = 1 << (bits - 1);
    return (value ^ sign) - sign;
}

function _encodeLimit(celsius) {
    const c = Math.min(255.5, Math.max(-256, celsius));
    const counts = c >= 0 ? Math.floor(c / _LIMIT_LSB + 0.5) : -Math.floor(-c / _LIMIT_LSB + 0.5);
    return (counts & 0x3FF) << 6;
}

/**
 * TMP007 contactless infrared thermopile temperature sensor (Texas Instruments) — minimal interface.
 *
 * Measures the thermopile voltage and its own die temperature and computes the
 * object temperature on chip with factory calibration coefficients. Object and
 * die temperature are 14-bit values with 0.03125 °C/LSB (range ±256 °C). All
 * registers are 16-bit big-endian words behind a 1-byte pointer. Eight
 * addresses (0x40–0x47) via ADR1/ADR0.
 *
 * `init()` verifies the device ID (0x0078) and leaves the power-on
 * configuration untouched. The first temperature read after `init()` waits
 * for the first conversion.
 */
class TMP007Minimal {
    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C register connection (0x40–0x47).
     */
    constructor(connection) {
        this._conn = connection;
        this._ready = false;
    }

    /**
     * Read DEVICE_ID and check it.
     * @returns {Promise<void>}
     * @throws {Error} If the device ID is not 0x0078.
     */
    async init() {
        this._ready = false;
        if ((await this._readWord(_REG_DEVICE_ID)) !== _DEVICE_ID) {
            throw new Error('TMP007: unexpected device ID');
        }
    }

    async _readWord(reg) {
        const buf = await this._conn.readReg(reg, 2);
        return (buf[0] << 8) | buf[1];
    }

    async _writeWord(reg, value) {
        await this._conn.writeReg(reg, Buffer.from([(value >> 8) & 0xFF, value & 0xFF]));
    }

    async _waitReady() {
        // After power-up, reset or a CONFIG write the first result appears
        // after one conversion time; STATUS[CRTF] flags it.
        if (this._ready) return;
        const deadline = Date.now() + _READY_TIMEOUT_MS;
        while (!((await this._readWord(_REG_STATUS)) & _STATUS_CRTF)) {
            if (Date.now() > deadline) break;
            await _sleep(10);
        }
        this._ready = true;
    }

    /**
     * Read the object temperature (waits for the first conversion on the first call).
     * @returns {Promise<number>} Object temperature in °C (0.03125 °C resolution).
     * @throws {Error} If the result is flagged invalid (nDV).
     */
    async objectTemperature() {
        await this._waitReady();
        const word = await this._readWord(_REG_TOBJ);
        if (word & 0x0001) throw new Error('TMP007: object temperature invalid (nDV)');
        return (_signed(word, 16) >> 2) * _TEMP_LSB;
    }

    /**
     * Read the die (sensor package) temperature.
     * @returns {Promise<number>} Die temperature in °C (0.03125 °C resolution).
     */
    async dieTemperature() {
        await this._waitReady();
        return (_signed(await this._readWord(_REG_TDIE), 16) >> 2) * _TEMP_LSB;
    }
}

TMP007Minimal.I2C_ADDRESS = 0x40;

/**
 * TMP007 full interface — extends Minimal with the conversion rate, transient
 * correction, power-down and reset, raw counts, thermopile voltage, status
 * flags, the four temperature limits, the alert mode, the (volatile)
 * calibration coefficients and the ALERT interrupt API.
 *
 * Every configuration change is a read-modify-write on the chip's CONFIG or
 * STATUS_MASK register. The nonvolatile memory store command is deliberately
 * not supported.
 */
class TMP007Full extends TMP007Minimal {
    constructor(connection) {
        super(connection);
        this._callback = null;
        this._intPinUsed = null;
        this._edgeHandler = null;
        this._pollTimer = null;
    }

    async _updateConfig(clear, setBits) {
        // Any CONFIG write restarts the conversion.
        const value = ((await this._readWord(_REG_CONFIG)) & ~(clear | _CONFIG_RST) & 0xFFFF) | setBits;
        await this._writeWord(_REG_CONFIG, value);
        this._ready = false;
    }

    /**
     * Set the conversion rate / averaging (CR) and restart the conversion.
     * @param {number} rate - 0..7: 0 = 1 avg 0.26 s, 1 = 2 avg 0.51 s, 2 = 4 avg 1.01 s (default),
     *   3 = 8 avg 2.01 s, 4 = 16 avg 4.01 s, 5 = 1 avg per 1 s, 6 = 2 avg per 4 s, 7 = 4 avg per 4 s.
     * @returns {Promise<void>}
     * @throws {RangeError} If rate is not 0–7.
     */
    async setConversionRate(rate) {
        if (!Number.isInteger(rate) || rate < 0 || rate > 7) throw new RangeError('rate must be 0..7');
        await this._updateConfig(_CONFIG_CR_MASK, rate << _CONFIG_CR_SHIFT);
    }

    /**
     * Seconds per result for the configured conversion rate (reads CONFIG).
     * @returns {Promise<number>} 0.26 / 0.51 / 1.01 / 2.01 / 4.01 / 1.0 / 4.0 / 4.0 s.
     */
    async conversionTime() {
        return _CONVERSION_TIMES[((await this._readWord(_REG_CONFIG)) & _CONFIG_CR_MASK) >> _CONFIG_CR_SHIFT];
    }

    /**
     * Enable or disable the transient correction and output filter (TC).
     * @param {boolean} enable - True to enable (default), false to disable.
     * @returns {Promise<void>}
     */
    async setTransientCorrection(enable) {
        await this._updateConfig(_CONFIG_TC, enable ? _CONFIG_TC : 0);
    }

    /**
     * Enter power-down (MOD = 0); the registers keep their values.
     * @returns {Promise<void>}
     */
    async powerDown() {
        await this._updateConfig(_CONFIG_MOD, 0);
    }

    /**
     * Resume conversions (MOD = 1); the first result follows after one conversion time.
     * @returns {Promise<void>}
     */
    async powerUp() {
        await this._updateConfig(0, _CONFIG_MOD);
    }

    /**
     * Software reset (RST): restores the power-on registers, then re-checks the device ID.
     * @returns {Promise<void>}
     * @throws {Error} If the device ID is wrong after the reset.
     */
    async reset() {
        await this._writeWord(_REG_CONFIG, _CONFIG_RST);
        await _sleep(50);
        this._ready = false;
        if ((await this._readWord(_REG_DEVICE_ID)) !== _DEVICE_ID) {
            throw new Error('TMP007: unexpected device ID');
        }
    }

    /**
     * Read the thermopile voltage.
     * @returns {Promise<number>} Sensor voltage in V (156.25 nV/LSB, ±5.12 mV).
     */
    async sensorVoltage() {
        return _signed(await this._readWord(_REG_SENSOR_VOLTAGE), 16) * _VOLTAGE_LSB;
    }

    /**
     * Read the raw object temperature count.
     * @returns {Promise<number>} Signed 14-bit count (0.03125 °C/LSB).
     */
    async objectTemperatureRaw() {
        return _signed(await this._readWord(_REG_TOBJ), 16) >> 2;
    }

    /**
     * Read the raw die temperature count.
     * @returns {Promise<number>} Signed 14-bit count (0.03125 °C/LSB).
     */
    async dieTemperatureRaw() {
        return _signed(await this._readWord(_REG_TDIE), 16) >> 2;
    }

    /**
     * Report a finished conversion (CRTF); reading STATUS clears it.
     * @returns {Promise<boolean>} True if a new result is available.
     */
    async dataReady() {
        return ((await this._readWord(_REG_STATUS)) & _STATUS_CRTF) !== 0;
    }

    /**
     * Report whether the object temperature is valid (TOBJ bit 0, nDV = 0).
     * @returns {Promise<boolean>} True if valid.
     */
    async dataValid() {
        return ((await this._readWord(_REG_TOBJ)) & 0x0001) === 0;
    }

    /**
     * Read the STATUS register (clears latched interrupt-mode flags).
     * @returns {Promise<number>} Register value (ALRTF, CRTF, OHF, OLF, LHF, LLF, nDVF, MCRPT, DOF in bits 15..7).
     */
    async readStatus() {
        return this._readWord(_REG_STATUS);
    }

    async _getLimit(reg) {
        return (_signed(await this._readWord(reg), 16) >> 6) * _LIMIT_LSB;
    }

    /**
     * Set the object temperature limits (OLF / OHF sources).
     * @param {number} low - Low limit in °C.
     * @param {number} high - High limit in °C; both rounded to 0.5 °C and clamped to −256…+255.5 °C.
     * @returns {Promise<void>}
     */
    async setObjectLimits(low, high) {
        await this._writeWord(_REG_TOBJ_LOW, _encodeLimit(low));
        await this._writeWord(_REG_TOBJ_HIGH, _encodeLimit(high));
    }

    /**
     * Read the object temperature limits.
     * @returns {Promise<number[]>} [low, high] in °C.
     */
    async getObjectLimits() {
        return [await this._getLimit(_REG_TOBJ_LOW), await this._getLimit(_REG_TOBJ_HIGH)];
    }

    /**
     * Set the die temperature limits (LLF / LHF sources).
     * @param {number} low - Low limit in °C.
     * @param {number} high - High limit in °C; both rounded to 0.5 °C and clamped to −256…+255.5 °C.
     * @returns {Promise<void>}
     */
    async setDieLimits(low, high) {
        await this._writeWord(_REG_TDIE_LOW, _encodeLimit(low));
        await this._writeWord(_REG_TDIE_HIGH, _encodeLimit(high));
    }

    /**
     * Read the die temperature limits.
     * @returns {Promise<number[]>} [low, high] in °C.
     */
    async getDieLimits() {
        return [await this._getLimit(_REG_TDIE_LOW), await this._getLimit(_REG_TDIE_HIGH)];
    }

    /**
     * Select the alert mode (INT/COMP). In interrupt mode the flags latch until STATUS is read;
     * in comparator mode they follow the condition and OLF/LLF read 0.
     * @param {boolean} comparator - True for comparator mode, false for interrupt mode.
     * @returns {Promise<void>}
     */
    async setAlertMode(comparator) {
        await this._updateConfig(_CONFIG_COMP, comparator ? _CONFIG_COMP : 0);
    }

    /**
     * Read the device ID register.
     * @returns {Promise<number>} 0x0078.
     */
    async deviceId() {
        return this._readWord(_REG_DEVICE_ID);
    }

    /**
     * Read the calibration coefficients.
     * @returns {Promise<Object<string, number>>} Keys S0, A1, A2, B0, B1, B2, C2, TC0, TC1.
     */
    async getCoefficients() {
        const result = {};
        for (const [name, [reg, lsb, signed, shift, bits]] of Object.entries(_COEFFICIENTS)) {
            const word = (await this._readWord(reg)) >> shift;
            result[name] = (signed ? _signed(word, bits) : word) * lsb;
        }
        return result;
    }

    /**
     * Write calibration coefficients to the volatile registers (lost at reset; the nonvolatile
     * store command is deliberately not supported).
     * @param {Object<string, number>} coeffs - Any of S0, A1, A2, B0, B1, B2, C2, TC0, TC1.
     * @returns {Promise<void>}
     * @throws {RangeError} On an unknown coefficient name.
     */
    async setCoefficients(coeffs) {
        for (const name of Object.keys(coeffs)) {
            if (!(name in _COEFFICIENTS)) throw new RangeError(`unknown coefficient ${name}`);
        }
        for (const [name, value] of Object.entries(coeffs)) {
            const [reg, lsb, signed, shift, bits] = _COEFFICIENTS[name];
            let counts = Math.round(value / lsb);
            const lo = signed ? -(1 << (bits - 1)) : 0;
            const hi = signed ? (1 << (bits - 1)) - 1 : (1 << bits) - 1;
            counts = Math.max(lo, Math.min(hi, counts));
            await this._writeWord(reg, ((counts & ((1 << bits) - 1)) << shift) & 0xFFFF);
        }
    }

    _checkSource(source) {
        if (!Number.isInteger(source) || source <= 0 || (source & ~_SOURCE_MASK)) {
            throw new RangeError('source must be a combination of SOURCE_* constants');
        }
    }

    /**
     * Enable interrupt sources in STATUS_MASK and the ALERT pin (ALRTEN).
     * @param {number} source - One or more SOURCE_* constants (bit-or).
     * @returns {Promise<void>}
     * @throws {RangeError} If source contains other bits.
     */
    async enableInterrupt(source) {
        this._checkSource(source);
        const mask = await this._readWord(_REG_STATUS_MASK);
        await this._writeWord(_REG_STATUS_MASK, mask | _STATUS_ALRTEN | source);
    }

    /**
     * Disable interrupt sources in STATUS_MASK.
     * @param {number} source - One or more SOURCE_* constants (bit-or).
     * @returns {Promise<void>}
     * @throws {RangeError} If source contains other bits.
     */
    async disableInterrupt(source) {
        this._checkSource(source);
        const mask = await this._readWord(_REG_STATUS_MASK);
        await this._writeWord(_REG_STATUS_MASK, mask & ~source & 0xFFFF);
    }

    /**
     * Read STATUS (clears latched interrupt-mode flags).
     * @returns {Promise<number>} The STATUS word; test it against the SOURCE_* masks.
     */
    async pollInterrupt() {
        return this._readWord(_REG_STATUS);
    }

    /**
     * Subscribe to ALERT events. Enable the wanted sources first with `enableInterrupt()`.
     * With a pin (argument or `connection.intPin`) the callback runs on every falling edge (ALERT is
     * active low); otherwise a timer polls STATUS once per conversion time and reports an enabled flag.
     * @param {function(number): void} callback - Called with the STATUS word.
     * @param {object} [intPin=null] - Optional InputPin overriding `connection.intPin`.
     * @returns {Promise<void>}
     */
    async onInterrupt(callback, intPin = null) {
        this._callback = callback;
        const pin = intPin || this._conn.intPin || null;
        this._intPinUsed = pin;
        if (pin) {
            this._edgeHandler = guard(this, async () => {
                const status = await this.pollInterrupt();
                if (this._callback) this._callback(status);
            });
            await pin.onEdge(this._edgeHandler, 'falling');
        } else {
            const period = Math.max(10, (await this.conversionTime()) * 1000);
            let busy = false;
            this._pollTimer = setInterval(guard(this, async () => {
                if (busy) return;
                busy = true;
                try {
                    const status = await this.pollInterrupt();
                    const mask = await this._readWord(_REG_STATUS_MASK);
                    if ((status & mask & _SOURCE_MASK) && this._callback) this._callback(status);
                } finally {
                    busy = false;
                }
            }), period);
        }
    }

    /**
     * Unsubscribe and stop delivery.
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
    }
}

/** Interrupt source: conversion ready (CRTF). */
TMP007Full.SOURCE_CONVERSION_READY = 0x4000;
/** Interrupt source: object temperature above the high limit (OHF). */
TMP007Full.SOURCE_OBJECT_HIGH = 0x2000;
/** Interrupt source: object temperature below the low limit (OLF, interrupt mode only). */
TMP007Full.SOURCE_OBJECT_LOW = 0x1000;
/** Interrupt source: die temperature above the high limit (LHF). */
TMP007Full.SOURCE_DIE_HIGH = 0x0800;
/** Interrupt source: die temperature below the low limit (LLF, interrupt mode only). */
TMP007Full.SOURCE_DIE_LOW = 0x0400;
/** Interrupt source: data invalid (nDVF). */
TMP007Full.SOURCE_DATA_INVALID = 0x0200;
/** Interrupt source: memory corrupt (MCRPT). */
TMP007Full.SOURCE_MEMORY_CORRUPT = 0x0100;

module.exports = { TMP007Minimal, TMP007Full };
