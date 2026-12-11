'use strict';

const { BMP085Minimal, BMP085Full } = require('./bmp085');

/**
 * BMP180 piezo-resistive pressure + temperature sensor — minimal interface.
 *
 * Provides calibrated temperature (°C) and pressure (Pa) with no configuration
 * beyond the connection. Fixed I²C address 0x77. The BMP180 is the
 * function-compatible successor of the BMP085, so this class only changes the
 * chip name in error messages; see BMP085Minimal for the constructor caveat.
 *
 * Default OSS = 0 (Ultra Low Power, 4.5 ms conversion).
 */
class BMP180Minimal extends BMP085Minimal {
    static get NAME() { return 'BMP180'; }
}

/**
 * BMP180 full interface — extends BMP085Full with oversampling control and
 * altitude helpers.
 *
 * OSS constants:
 * - BMP180Full.OSS_ULP — Ultra Low Power (oss=0, 4.5 ms)
 * - BMP180Full.OSS_STANDARD — Standard (oss=1, 7.5 ms)
 * - BMP180Full.OSS_HIGH_RES — High Resolution (oss=2, 13.5 ms)
 * - BMP180Full.OSS_ULTRA_HIGH_RES — Ultra High Resolution (oss=3, 25.5 ms)
 */
class BMP180Full extends BMP085Full {
    static get NAME() { return 'BMP180'; }
}

module.exports = { BMP180Minimal, BMP180Full };
