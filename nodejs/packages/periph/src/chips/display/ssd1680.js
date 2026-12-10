'use strict';

const {
    SSD1681Minimal, SSD1681Full, BLACK, WHITE, RED, MODE_COLOR, MODE_BW,
} = require('./ssd1681');

const _CMD_UPDATE_CTRL1 = 0x21;
const MAX_WIDTH = 176;
const MAX_HEIGHT = 296;

/**
 * SSD1680 black/white/red e-paper controller — minimal interface.
 *
 * Drives an electrophoretic panel of up to 176 source x 296 gate outputs. The
 * driver keeps the picture in framebuffers and sends it on show(), which writes
 * both RAM planes and runs a full update (0x22 + 0x20) with the OTP waveform.
 * show() resolves when BUSY is low again (several seconds, about 15 s for
 * three-colour panels).
 *
 * The connection is a DisplayConnection (see specs/transport_display.md) in
 * SIMPLEX wiring that owns CS#, D/C#, RES# and BUSY; RES# and BUSY must be
 * wired. BUSY is active high. Build it with resetPulseUs >= 10000. Every command
 * is sent with holdCs set, so CS# stays low over the command and its parameters
 * where the connection drives CS# itself.
 *
 * The constructor starts the initialisation sequence; every method that talks to
 * the controller waits for it, and `ready()` resolves (or rejects) when done.
 *
 * @param {object} connection - A DisplayConnection.
 * @param {object} [options]
 * @param {number} [options.width=176] - Pixels per row, a multiple of 8, 8..176.
 * @param {number} [options.height=296] - Rows, 1..296 (264 for the 2.7inch e-Paper (B) V2).
 * @param {number|null} [options.busyTimeoutMs=30000] - Limit for every BUSY wait in
 *   milliseconds, or null for no limit.
 * @throws {RangeError} If width or height is out of range.
 */
class SSD1680Minimal extends SSD1681Minimal {
    static get NAME() { return 'SSD1680'; }

    static get MAX_WIDTH() { return MAX_WIDTH; }

    static get MAX_HEIGHT() { return MAX_HEIGHT; }
}

/**
 * SSD1680 black/white/red e-paper controller — full interface.
 *
 * Extends SSD1680Minimal with drawing helpers, RAM-window updates, update mode,
 * mirroring and gate scan order, gate/source/VCOM voltages, border, soft start,
 * temperature sensor, a user waveform and a raw command.
 */
class SSD1680Full extends SSD1681Full {
    static get NAME() { return 'SSD1680'; }

    static get MAX_WIDTH() { return MAX_WIDTH; }

    static get MAX_HEIGHT() { return MAX_HEIGHT; }

    /**
     * Select the source output range (display update control 1).
     * @param {boolean} narrow - false for S0..S175, true for S8..S167.
     * @returns {Promise<void>}
     */
    async setSourceOutputMode(narrow) {
        await this._ready;
        await this._command(_CMD_UPDATE_CTRL1, [0x00, narrow ? 0x80 : 0x00]);
    }
}

module.exports = { SSD1680Minimal, SSD1680Full, BLACK, WHITE, RED, MODE_COLOR, MODE_BW };
