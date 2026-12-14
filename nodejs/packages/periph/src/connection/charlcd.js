'use strict';

/**
 * Block for at least `us` microseconds. Short waits spin on the monotonic clock (timers cannot
 * sleep that precisely); waits of 1 ms or more use a timer.
 * @param {number} us - Microseconds.
 * @returns {Promise<void>}
 */
async function sleepUs(us) {
    if (us < 1000) {
        const end = process.hrtime.bigint() + BigInt(Math.ceil(us * 1000));
        while (process.hrtime.bigint() < end) { /* spin */ }
        return;
    }
    // +1: a Node timer may fire just under 1 ms early
    await new Promise((resolve) => setTimeout(resolve, Math.ceil(us / 1000) + 1));
}

/**
 * Link to an HD44780-style character LCD controller (write-only).
 *
 * A CharLcdConnection delivers one instruction byte or one data byte (selected by RS) to the
 * controller and owns everything link-specific: nibble splitting, E strobes, I2C control bytes,
 * the interface-width reset sequence and the backlight line. It does not wait for the controller
 * to execute; that is the chip driver's job.
 */
class CharLcdConnection {
    /** Width of the controller interface, 4 or 8 (the Function Set DL bit). @returns {number} */
    get interfaceBits() { return 8; }

    /** True if the link can switch a backlight. @returns {boolean} */
    get hasBacklight() { return false; }

    /**
     * Send one instruction or data byte; does not wait for execution.
     * @param {number} value - The byte, 0x00 .. 0xFF.
     * @param {boolean} rs - false = instruction, true = data.
     * @returns {Promise<void>}
     * @abstract
     */
    async write(_value, _rs) { throw new Error('abstract'); }

    /** Power-up wait and interface-width synchronisation, called once before Function Set. @returns {Promise<void>} */
    async resetInterface() { await this.delayMs(50); }

    /**
     * Switch the backlight; ignored where there is no backlight line.
     * @param {boolean} on - true = backlight on.
     * @returns {Promise<void>}
     */
    async setBacklight(_on) {}

    /**
     * Wait at least `us` microseconds.
     * @param {number} us - Microseconds.
     * @returns {Promise<void>}
     */
    async delayUs(us) { await sleepUs(us); }

    /**
     * Wait at least `ms` milliseconds.
     * @param {number} ms - Milliseconds.
     * @returns {Promise<void>}
     */
    async delayMs(ms) { await sleepUs(ms * 1000); }

    /** Release what the connection itself created; injected connections and pins stay open. @returns {Promise<void>} */
    async close() {}
}

/**
 * Common part of the two 4-bit links: the "Initializing by Instruction" sequence.
 */
class CharLcd4BitConnection extends CharLcdConnection {
    get interfaceBits() { return 4; }

    /** Wait 50 ms, then strobe 0x3, 0x3, 0x3, 0x2 to switch the controller to 4-bit mode. @returns {Promise<void>} */
    async resetInterface() {
        await this._idle();
        await this.delayMs(50);
        await this._strobe(0x3);
        await this.delayMs(5);
        await this._strobe(0x3);
        await this.delayUs(150);
        await this._strobe(0x3);
        await this.delayUs(150);
        await this._strobe(0x2);
        await this.delayUs(150);
    }

    /** E low, R/W low, backlight as last set. @abstract */
    async _idle() { throw new Error('abstract'); }

    /** One E pulse with RS low and `nibble` on D4..D7. @abstract */
    async _strobe(_nibble) { throw new Error('abstract'); }
}

module.exports = { CharLcdConnection, CharLcd4BitConnection };
