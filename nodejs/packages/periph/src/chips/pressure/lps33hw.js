'use strict';

const { LPS22HBMinimal, LPS22HBFull } = require('./lps22hb');

/**
 * LPS33HW water-resistant MEMS absolute pressure sensor - minimal interface.
 *
 * Register- and wire-compatible with the LPS22HB; only the chip name in error
 * messages differs. Calibrated pressure (Pa) and temperature (degC) with no
 * configuration beyond the connection. I²C address is 0x5C (SA0=GND) or 0x5D (SA0=VDD).
 *
 * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C or SMBus register connection.
 */
class LPS33HWMinimal extends LPS22HBMinimal {
    static get NAME() { return 'LPS33HW'; }
}

/**
 * LPS33HW full interface - extends LPS22HBFull (configuration, one-shot, FIFO,
 * interrupts, AUTOZERO/AUTORIFP, reset, reboot).
 */
class LPS33HWFull extends LPS22HBFull {
    static get NAME() { return 'LPS33HW'; }
}

module.exports = { LPS33HWMinimal, LPS33HWFull };
