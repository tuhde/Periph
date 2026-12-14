'use strict';
const { CharLcdConnection } = require('./charlcd');

/**
 * In-memory CharLcdConnection for unit tests — no hardware, no bus. `events` records every call
 * in order: ['reset'], ['write', rs, value], ['backlight', on], ['delayUs', us], ['delayMs', ms].
 * Delays resolve at once.
 */
class CharLcdConnectionMock extends CharLcdConnection {
    /**
     * @param {number} [interfaceBits=4] - Reported interface width, 4 or 8.
     * @param {boolean} [hasBacklight=true] - Reported backlight capability.
     */
    constructor(interfaceBits = 4, hasBacklight = true) {
        super();
        this._bits = interfaceBits;
        this._hasBacklight = hasBacklight;
        this.events = [];
    }

    get interfaceBits() { return this._bits; }

    get hasBacklight() { return this._hasBacklight; }

    /** [rs, value] of every write() so far. @returns {Array<[boolean, number]>} */
    get writes() { return this.events.filter((e) => e[0] === 'write').map((e) => [e[1], e[2]]); }

    /** Forget all recorded events. */
    clearLog() { this.events = []; }

    async write(value, rs) { this.events.push(['write', !!rs, value]); }
    async resetInterface() { this.events.push(['reset']); }
    async setBacklight(on) { this.events.push(['backlight', !!on]); }
    async delayUs(us) { this.events.push(['delayUs', us]); }
    async delayMs(ms) { this.events.push(['delayMs', ms]); }
}

module.exports = { CharLcdConnectionMock };
