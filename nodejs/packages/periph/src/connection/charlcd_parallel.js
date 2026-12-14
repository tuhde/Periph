'use strict';
const { CharLcd4BitConnection } = require('./charlcd');

/**
 * Character LCD on a 4-bit parallel bus of GPIOs. Tie R/W to GND; leave D0..D3 open.
 */
class ParallelCharLcdConnection extends CharLcd4BitConnection {
    /**
     * @param {object} pins
     * @param {import('./output_pin').OutputPin} pins.rs - Register select.
     * @param {import('./output_pin').OutputPin} pins.e - Enable.
     * @param {import('./output_pin').OutputPin} pins.d4 - Data bit 4.
     * @param {import('./output_pin').OutputPin} pins.d5 - Data bit 5.
     * @param {import('./output_pin').OutputPin} pins.d6 - Data bit 6.
     * @param {import('./output_pin').OutputPin} pins.d7 - Data bit 7.
     * @param {import('./output_pin').OutputPin|null} [pins.backlight=null] - Pin driving the
     *   backlight transistor (high = on).
     */
    constructor({ rs, e, d4, d5, d6, d7, backlight = null }) {
        super();
        this._rs = rs;
        this._e = e;
        this._data = [d4, d5, d6, d7];
        this._backlightPin = backlight;
        this._backlight = true;
    }

    get hasBacklight() { return this._backlightPin !== null; }

    /**
     * Send one instruction or data byte, high nibble first.
     * @param {number} value - The byte, 0x00 .. 0xFF.
     * @param {boolean} rs - false = instruction, true = data.
     * @returns {Promise<void>}
     */
    async write(value, rs) {
        await this._rs.set(!!rs);
        await this._nibble((value >> 4) & 0x0F);
        await this._nibble(value & 0x0F);
    }

    /**
     * Switch the backlight pin; ignored without one.
     * @param {boolean} on - true = backlight on.
     * @returns {Promise<void>}
     */
    async setBacklight(on) {
        this._backlight = !!on;
        if (this._backlightPin) await this._backlightPin.set(this._backlight);
    }

    async _nibble(nibble) {
        for (let i = 0; i < 4; i++) await this._data[i].set((nibble & (1 << i)) !== 0);
        await this.delayUs(1);
        await this._e.set(true);
        await this.delayUs(1);
        await this._e.set(false);
        await this.delayUs(1);
    }

    async _idle() {
        await this._e.set(false);
        await this._rs.set(false);
        await this.setBacklight(this._backlight);
    }

    async _strobe(nibble) {
        await this._rs.set(false);
        await this._nibble(nibble);
    }
}

module.exports = { ParallelCharLcdConnection };
