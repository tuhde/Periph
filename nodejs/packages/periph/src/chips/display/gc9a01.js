'use strict';

/**
 * GC9A01 colour TFT controller driver (240 x 240 round panel, 4-wire SPI).
 *
 * See specs/display/gc9a01.md. Built on the shared MIPI DCS base (mipi_dcs_tft.js).
 */

const M = require('./mipi_dcs_tft');

// Inter-register enable, power, timing and gamma values sent at initialisation, in
// this order. Most registers are undocumented (from Adafruit_GC9A01A).
const INIT = Object.freeze([
    [0xEF, []],
    [0xEB, [0x14]],
    [0xFE, []],
    [0xEF, []],
    [0xEB, [0x14]],
    [0x84, [0x40]],
    [0x85, [0xFF]],
    [0x86, [0xFF]],
    [0x87, [0xFF]],
    [0x88, [0x0A]],
    [0x89, [0x21]],
    [0x8A, [0x00]],
    [0x8B, [0x80]],
    [0x8C, [0x01]],
    [0x8D, [0x01]],
    [0x8E, [0xFF]],
    [0x8F, [0xFF]],
    [0xB6, [0x00, 0x00]],
    [0x90, [0x08, 0x08, 0x08, 0x08]],
    [0xBD, [0x06]],
    [0xBC, [0x00]],
    [0xFF, [0x60, 0x01, 0x04]],
    [0xC3, [0x13]],
    [0xC4, [0x13]],
    [0xC9, [0x22]],
    [0xBE, [0x11]],
    [0xE1, [0x10, 0x0E]],
    [0xDF, [0x21, 0x0C, 0x02]],
    [0xF0, [0x45, 0x09, 0x08, 0x08, 0x26, 0x2A]],
    [0xF1, [0x43, 0x70, 0x72, 0x36, 0x37, 0x6F]],
    [0xF2, [0x45, 0x09, 0x08, 0x08, 0x26, 0x2A]],
    [0xF3, [0x43, 0x70, 0x72, 0x36, 0x37, 0x6F]],
    [0xED, [0x1B, 0x0B]],
    [0xAE, [0x77]],
    [0xCD, [0x63]],
    [0xE8, [0x34]],
    [0x62, [0x18, 0x0D, 0x71, 0xED, 0x70, 0x70, 0x18, 0x0F, 0x71, 0xEF, 0x70, 0x70]],
    [0x63, [0x18, 0x11, 0x71, 0xF1, 0x70, 0x70, 0x18, 0x13, 0x71, 0xF3, 0x70, 0x70]],
    [0x64, [0x28, 0x29, 0xF1, 0x01, 0xF1, 0x00, 0x07]],
    [0x66, [0x3C, 0x00, 0xCD, 0x67, 0x45, 0x45, 0x10, 0x00, 0x00, 0x00]],
    [0x67, [0x00, 0x3C, 0x00, 0x00, 0x00, 0x01, 0x54, 0x10, 0x32, 0x98]],
    [0x74, [0x10, 0x85, 0x80, 0x00, 0x00, 0x4E, 0x00]],
    [0x98, [0x3E, 0x07]],
]);

/**
 * GC9A01 TFT controller — minimal interface.
 *
 * Inherits width, height, fill(), fillRect(), drawPixel(), blit(), displayOn(),
 * displayOff(), setBacklight() and color565() from MipiTftMinimal. The panel is
 * fixed at 240 x 240 pixels.
 *
 * @param {object} connection - A DisplayConnection (no BUSY pin).
 * @param {object} [options]
 * @param {number} [options.rotation=0] - 0..3, clockwise quarter turns.
 * @param {boolean} [options.mirrorX=true] - Flip the column direction (needed by the common modules).
 * @param {boolean} [options.invert=true] - Display inversion (IPS panel).
 * @param {boolean} [options.bgr=true] - Panel colour filter is blue-green-red.
 * @throws {RangeError} rotation is not 0..3.
 */
class GC9A01Minimal extends M.MipiTftMinimal {
    constructor(connection, { rotation = 0, mirrorX = true, invert = true, bgr = true } = {}) {
        super(connection, { width: 240, height: 240, xOffset: 0, yOffset: 0, rotation, invert, bgr, mirrorX });
    }

    async _initExtra() {
        for (const [cmd, params] of INIT) await this._conn.sendCommand(cmd, params);
    }
}

Object.assign(GC9A01Minimal, {
    RAM_WIDTH: 240,
    RAM_HEIGHT: 240,
    PIXEL_FORMAT: M.PixelFormat.RGB565,
    COLMOD: 0x55,
    RESET_WAIT_MS: 120,
    SWRESET_WAIT_MS: 150,
    SLPOUT_WAIT_MS: 120,
    SLPIN_WAIT_MS: 120,     // SLPOUT may not follow SLPIN sooner
});

function checkRange(name, value, low, high) {
    if (!(Number.isInteger(value) && value >= low && value <= high)) {
        throw new RangeError(`${name} must be ${low}..${high}`);
    }
}

/**
 * GC9A01 TFT controller — full interface.
 *
 * Adds the generic MipiTftFullOps operations and the GC9A01 brightness, dot
 * inversion, voltage and gamma settings. setGammaCurve() is not supported.
 * Takes the same arguments as GC9A01Minimal.
 */
class GC9A01Full extends M.MipiTftFullOps(GC9A01Minimal) {
    async _send(cmd, ...params) {
        await this._ready;
        await this._conn.sendCommand(cmd, params);
    }

    /**
     * Not supported: the GC9A01 has no predefined gamma curves.
     * @throws {RangeError} Always.
     */
    async setGammaCurve() {
        throw new RangeError('the GC9A01 has no gamma curves; use setGammaTable()');
    }

    /**
     * Display brightness (LEDPWM pin) with brightness control enabled.
     * @param {number} value - 0..255.
     * @throws {RangeError} value out of range.
     */
    async setBrightness(value) {
        checkRange('value', value, 0, 255);
        await this._send(0x51, value);
        await this._send(0x53, 0x24);
    }

    /**
     * Panel drive inversion scheme. This is not the picture inversion of setInversion().
     * @param {number} dots - 0 column inversion, or 1, 2, 4 or 8 dot inversion.
     * @throws {RangeError} dots is not 0, 1, 2, 4 or 8.
     */
    async setDotInversion(dots) {
        const dinv = [0, 1, 2, 4, 8].indexOf(dots);
        if (dinv < 0) throw new RangeError('dots must be 0, 1, 2, 4 or 8');
        await this._send(0xE8, (dinv << 4) | 0x04);
    }

    /**
     * Grayscale reference voltages (0xC3, 0xC4, 0xC9).
     * @param {number} vreg1a - 0..127.
     * @param {number} vreg1b - 0..127.
     * @param {number} vrh - 0..63.
     * @throws {RangeError} A value is out of range.
     */
    async setPowerControl(vreg1a, vreg1b, vrh) {
        checkRange('vreg1a', vreg1a, 0, 127);
        checkRange('vreg1b', vreg1b, 0, 127);
        checkRange('vrh', vrh, 0, 63);
        await this._send(0xC3, vreg1a);
        await this._send(0xC4, vreg1b);
        await this._send(0xC9, vrh);
    }

    /**
     * Load the positive and negative gamma curves.
     * @param {Buffer|number[]} positive - 12 bytes (SET_GAMMA3 and SET_GAMMA4).
     * @param {Buffer|number[]} negative - 12 bytes (SET_GAMMA1 and SET_GAMMA2).
     * @throws {RangeError} A table does not hold 12 bytes.
     */
    async setGammaTable(positive, negative) {
        if (positive.length !== 12 || negative.length !== 12) throw new RangeError('gamma tables must hold 12 bytes');
        const p = Array.from(positive);
        const n = Array.from(negative);
        await this._send(0xF2, ...p.slice(0, 6));
        await this._send(0xF3, ...p.slice(6));
        await this._send(0xF0, ...n.slice(0, 6));
        await this._send(0xF1, ...n.slice(6));
    }
}

module.exports = {
    GC9A01Minimal, GC9A01Full, color565: M.color565,
    BLACK: M.BLACK, WHITE: M.WHITE, RED: M.RED, GREEN: M.GREEN, BLUE: M.BLUE,
    YELLOW: M.YELLOW, CYAN: M.CYAN, MAGENTA: M.MAGENTA,
};
