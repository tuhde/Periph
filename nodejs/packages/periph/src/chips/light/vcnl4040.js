'use strict';

// The VCNL4040 shares its register protocol with the VCNL4200 and reuses that
// driver (vcnl4200.js) with its own register addresses, value tables and
// defaults; only sunlight cancellation and the white-channel switch are
// VCNL4040-specific.
const { VCNL4x00Minimal, VCNL4x00Full } = require('./vcnl4200');

const REG_PS_CONF3_MS = 0x04;
const PS_SC_EN = 0x0001;
const WHITE_EN = 0x8000; // active low: 0 = white channel enabled

const SOURCE_PS_AWAY = 0x01;
const SOURCE_PS_CLOSE = 0x02;
const SOURCE_ALS_HIGH = 0x10;
const SOURCE_ALS_LOW = 0x20;
const FLAG_PROTECTION = 0x40;

const ALS_SENSITIVITY = { 80: 0.1, 160: 0.05, 320: 0.025, 640: 0.0125 };

/**
 * ALS resolution of an integration time.
 * @param {number} milliseconds - 80, 160, 320 or 640.
 * @returns {number} lx per count (0.1, 0.05, 0.025 or 0.0125).
 * @throws {RangeError} If `milliseconds` is not a valid integration time.
 */
function alsSensitivity(milliseconds) {
    if (!(milliseconds in ALS_SENSITIVITY)) throw new RangeError('VCNL4040: milliseconds must be 80, 160, 320 or 640');
    return ALS_SENSITIVITY[milliseconds];
}

/**
 * Maximum ALS detection range of an integration time.
 * @param {number} milliseconds - 80, 160, 320 or 640.
 * @returns {number} 65535 counts × the sensitivity, in lx (6553.5 … 819.2).
 * @throws {RangeError} If `milliseconds` is not a valid integration time.
 */
function alsMaxRange(milliseconds) {
    return 65535 * alsSensitivity(milliseconds);
}

/**
 * VCNL4040 proximity sensor with ambient light sensor (Vishay) — minimal interface.
 *
 * Combines a proximity sensor (12- or 16-bit output, internal 940 nm IRED at
 * 50–200 mA), a 16-bit ambient-light sensor (0.0125–0.1 lx/count) and a white
 * channel. The I²C address is fixed at 0x60; every command code selects a
 * 16-bit register transferred low byte first.
 */
class VCNL4040Minimal extends VCNL4x00Minimal {}

VCNL4040Minimal._CHIP = {
    NAME: 'VCNL4040',
    DEVICE_ID: 0x0186,
    DEVICE_ID_MASK: 0xFFFF,
    REG_INT_FLAG: 0x0B,
    REG_ID: 0x0C,
    // Minimal defaults: ALS 80 ms on; PS duty 1/160, 1T, on, 16 bit; white off, 50 mA.
    DEFAULT_ALS_CONF: 0x0000,
    DEFAULT_PS_CONF12: 0x0880,
    DEFAULT_PS_CONF3_MS: 0x8000,
    ALS_IT_MS: [80, 160, 320, 640],
    ALS_SENSITIVITY,
    PS_DUTY: [40, 80, 160, 320],
    PS_IT: [1, 1.5, 2, 2.5, 3, 3.5, 4, 8],
    PS_MS: 0x4000,
    // First ALS result after power-on (80 ms integration + margin).
    INIT_WAIT_MS: 100,
    // One active-force PS cycle; the datasheet gives no bound, 20 ms covers 8T x 8 pulses.
    TRIGGER_WAIT_MS: 20,
};
VCNL4040Minimal.I2C_ADDRESS = 0x60;
VCNL4040Minimal.DEVICE_ID = 0x0186;
VCNL4040Minimal.SOURCE_PS_AWAY = SOURCE_PS_AWAY;
VCNL4040Minimal.SOURCE_PS_CLOSE = SOURCE_PS_CLOSE;
VCNL4040Minimal.SOURCE_ALS_HIGH = SOURCE_ALS_HIGH;
VCNL4040Minimal.SOURCE_ALS_LOW = SOURCE_ALS_LOW;
VCNL4040Minimal.FLAG_PROTECTION = FLAG_PROTECTION;
/** Multiplier for every wait (tests set it to 0 to skip the sleeps). */
VCNL4040Minimal.waitFactor = 1;

/**
 * VCNL4040 full interface — extends Minimal with the raw ALS and white
 * channels, ALS and PS configuration, thresholds, cancellation, active-force
 * and logic-output modes, power control and interrupt delivery. Fields that
 * share a word (0x03, 0x04) are changed by read-modify-write.
 */
class VCNL4040Full extends VCNL4x00Full(VCNL4040Minimal) {
    /**
     * Enable or disable sunlight cancellation (PS_SC_EN).
     * @param {boolean} on - true enables it.
     * @returns {Promise<void>}
     */
    async setPsSunlightCancel(on) {
        await this._setBit(REG_PS_CONF3_MS, PS_SC_EN, on);
    }

    /**
     * Enable or disable the white channel (WHITE_EN, active low).
     * @param {boolean} on - true enables it (writes WHITE_EN = 0).
     * @returns {Promise<void>}
     */
    async setWhiteChannel(on) {
        await this._setBit(REG_PS_CONF3_MS, WHITE_EN, !on);
    }
}

module.exports = { VCNL4040Minimal, VCNL4040Full, alsSensitivity, alsMaxRange };
