'use strict';
const { CharLcd4BitConnection } = require('./charlcd');

/**
 * Character LCD behind a PCF8574 I2C backpack. Each byte written to the expander sets all eight
 * outputs, so one instruction or data byte is one I2C write transaction of 4 bytes (5 when RS
 * changes).
 */
class PCF8574CharLcdConnection extends CharLcd4BitConnection {
    /**
     * @param {object} connection - I2C connection addressed to the expander (0x27 PCF8574,
     *   0x3F PCF8574A).
     * @param {object} [pins] - Expander bit number (0..7) of each signal; the defaults match the
     *   common backpacks. R/W is always written 0.
     */
    constructor(connection, { rs = 0, rw = 1, e = 2, backlight = 3, d4 = 4, d5 = 5, d6 = 6, d7 = 7 } = {}) {
        super();
        this._conn = connection;
        this._rsMask = 1 << rs;
        this._eMask = 1 << e;
        this._blMask = 1 << backlight;
        this._dataMasks = [1 << d4, 1 << d5, 1 << d6, 1 << d7];
        this._rs = null; // RS level on the expander outputs, null = unknown
        this._backlight = true;
    }

    get hasBacklight() { return true; }

    _byte(nibble, rs) {
        let value = rs ? this._rsMask : 0;
        if (this._backlight) value |= this._blMask;
        for (let i = 0; i < 4; i++) {
            if (nibble & (1 << i)) value |= this._dataMasks[i];
        }
        return value;
    }

    /**
     * Send one instruction or data byte as two nibbles in a single I2C transaction.
     * @param {number} value - The byte, 0x00 .. 0xFF.
     * @param {boolean} rs - false = instruction, true = data.
     * @returns {Promise<void>}
     */
    async write(value, rs) {
        const level = !!rs;
        const high = this._byte((value >> 4) & 0x0F, level);
        const low = this._byte(value & 0x0F, level);
        const data = [high | this._eMask, high, low | this._eMask, low];
        if (level !== this._rs) data.unshift(high); // RS setup time before E rises
        this._rs = level;
        await this._conn.write(Buffer.from(data));
    }

    /**
     * Switch the backlight at once, keeping RS and holding E low.
     * @param {boolean} on - true = backlight on.
     * @returns {Promise<void>}
     */
    async setBacklight(on) {
        this._backlight = !!on;
        await this._conn.write(Buffer.from([this._byte(0, this._rs)]));
    }

    async _idle() {
        this._rs = false;
        await this._conn.write(Buffer.from([this._byte(0, false)]));
    }

    async _strobe(nibble) {
        const value = this._byte(nibble, false);
        await this._conn.write(Buffer.from([value | this._eMask, value]));
    }
}

module.exports = { PCF8574CharLcdConnection };
