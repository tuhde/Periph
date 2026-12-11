'use strict';

// The AD5251 is the 64-position version of the AD5252 (same instruction set, quick
// commands and EEMEM); it reuses the AD5252 driver with 64 positions.

const { AD5252Minimal, AD5252Full } = require('./ad5252');

/**
 * AD5251 dual 64-position I²C digital potentiometer with EEMEM (Analog
 * Devices) — minimal interface.
 *
 * Two independent 3-terminal potentiometers (A, W, B). The chip has no
 * register map: the instruction byte works as a one-byte register pointer
 * (RDAC1 = 0x01 for channel 0, RDAC3 = 0x03 for channel 1), so the driver
 * uses a RegisterConnection with a 1-byte register width. The I²C address is
 * 0x2C–0x2F (AD1, AD0 pins). Wipers power up from EEMEM (midscale 32 until
 * a value is stored).
 */
class AD5251Minimal extends AD5252Minimal {
    static get NAME() { return 'AD5251'; }
    static get POSITIONS() { return 64; }

    /**
     * @param {import('../../connection/register_connection').RegisterConnection} connection - I²C or SMBus register connection (0x2C–0x2F).
     * @param {number} [rAb=50000] - End-to-end resistance RAB in ohms.
     * @param {number} [rWiper=75] - Wiper resistance RW in ohms.
     */
    constructor(connection, rAb = 50000.0, rWiper = 75.0) {
        super(connection, rAb, rWiper);
    }
}

/**
 * AD5251 full interface — extends Minimal with ratio and W–A helpers, quick
 * commands (±1 step, ±6 dB), EEMEM store/restore/reset, user EEMEM and the
 * factory RAB tolerance. EEMEM writes poll with the NOP quick command until
 * the chip acknowledges again (timeout 100 ms).
 */
class AD5251Full extends AD5252Full {
    static get NAME() { return 'AD5251'; }
    static get POSITIONS() { return 64; }

    constructor(connection, rAb = 50000.0, rWiper = 75.0) {
        super(connection, rAb, rWiper);
    }
}

AD5251Minimal.I2C_ADDRESS = 0x2C;

module.exports = { AD5251Minimal, AD5251Full };
