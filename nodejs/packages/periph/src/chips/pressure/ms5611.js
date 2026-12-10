'use strict';

const { MS5607Minimal, MS5607Full, crc4 } = require('./ms5607');

// The MS5611 shares the command set, PROM layout and CRC-4 of the MS5607; only the compensation
// constants differ.
const PARAMS = { offShift: 16n, sensShift: 15n, off2: [5n, 2n], sens2: [5n, 4n], off2Low: [7n, 1n], sens2Low: [11n, 2n] };

/**
 * MS5611 barometric pressure sensor — minimal interface (see MS5607Minimal; first-order shifts and
 * second-order terms differ). Pressure is in pascals. The constructor does not touch the bus.
 */
class MS5611Minimal extends MS5607Minimal {
    static get NAME() { return 'MS5611'; }

    static get PARAMS() { return PARAMS; }
}

/**
 * MS5611 full interface — single values, raw codes, oversampling, non-blocking conversion, PROM access, altitude.
 *
 * Extends MS5607Full with the MS5611 compensation constants.
 */
class MS5611Full extends MS5607Full {
    static get NAME() { return 'MS5611'; }

    static get PARAMS() { return PARAMS; }
}

module.exports = { MS5611Minimal, MS5611Full, crc4 };
