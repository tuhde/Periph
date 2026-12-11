'use strict';

// The AD7705 is the 2-channel version of the AD7706 (same register map, access protocol and
// calibration); it reuses the AD7706 driver with two channels.

const { AD7706Minimal, AD7706Full } = require('./ad7706');

/**
 * AD7705 minimal driver — Channel 1 voltage read with sensible defaults.
 */
class AD7705Minimal extends AD7706Minimal {
    static get CHANNELS() { return 2; }
}

/**
 * AD7705 full driver — adds per-channel configuration, calibration, and power control.
 */
class AD7705Full extends AD7706Full {
    static get CHANNELS() { return 2; }
}

module.exports = { AD7705Minimal, AD7705Full };
