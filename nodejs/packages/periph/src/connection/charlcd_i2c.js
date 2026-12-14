'use strict';
const { CharLcdConnection } = require('./charlcd');

/**
 * Character LCD controller with a native I2C interface (AiP31068, RW1063, ST7032). Every byte is
 * one I2C write of [control, value]: control 0x00 = instruction, 0x40 = data. No backlight line.
 */
class I2CCharLcdConnection extends CharLcdConnection {
    /**
     * @param {object} connection - I2C connection addressed to the controller (0x3E AiP31068 /
     *   ST7032, 0x3C .. 0x3F RW1063), at most 400 kHz.
     */
    constructor(connection) {
        super();
        this._conn = connection;
    }

    /**
     * Send one instruction or data byte.
     * @param {number} value - The byte, 0x00 .. 0xFF.
     * @param {boolean} rs - false = instruction, true = data.
     * @returns {Promise<void>}
     */
    async write(value, rs) {
        await this._conn.write(Buffer.from([rs ? 0x40 : 0x00, value & 0xFF]));
    }
}

module.exports = { I2CCharLcdConnection };
