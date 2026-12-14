'use strict';

/**
 * ILI9341 colour TFT controller driver (240 x 320, 4-wire SPI).
 *
 * See specs/display/ili9341.md. Built on the shared MIPI DCS base (mipi_dcs_tft.js).
 */

const M = require('./mipi_dcs_tft');

// Power, timing, pump and gamma values sent at initialisation, in this order.
const INIT = Object.freeze([
    [0xCF, [0x00, 0xC1, 0x30]],                     // power control B
    [0xED, [0x64, 0x03, 0x12, 0x81]],               // power-on sequence
    [0xE8, [0x85, 0x00, 0x78]],                     // driver timing A
    [0xCB, [0x39, 0x2C, 0x00, 0x34, 0x02]],         // power control A
    [0xF7, [0x20]],                                 // pump ratio
    [0xEA, [0x00, 0x00]],                           // driver timing B
    [0xC0, [0x23]],                                 // PWCTR1
    [0xC1, [0x10]],                                 // PWCTR2
    [0xC5, [0x3E, 0x28]],                           // VMCTR1
    [0xC7, [0x86]],                                 // VMCTR2
    [0xB1, [0x00, 0x18]],                           // FRMCTR1
    [0xB6, [0x08, 0x82, 0x27]],                     // DFUNCTR
    [0xF2, [0x00]],                                 // 3GAMMA off
    [0x26, [0x01]],                                 // GAMSET
    [0xE0, [0x0F, 0x31, 0x2B, 0x0C, 0x0E, 0x08, 0x4E, 0xF1, 0x37, 0x07, 0x10, 0x03, 0x0E, 0x09, 0x00]],  // PGAMCTRL
    [0xE1, [0x00, 0x0E, 0x14, 0x03, 0x11, 0x07, 0x31, 0xC1, 0x48, 0x08, 0x0F, 0x0C, 0x31, 0x36, 0x0F]],  // NGAMCTRL
]);

/**
 * ILI9341 TFT controller — minimal interface.
 *
 * Inherits width, height, fill(), fillRect(), drawPixel(), blit(), displayOn(),
 * displayOff(), setBacklight() and color565() from MipiTftMinimal. The panel is
 * fixed at 240 x 320 pixels.
 *
 * @param {object} connection - A DisplayConnection (no BUSY pin).
 * @param {object} [options]
 * @param {number} [options.rotation=0] - 0..3, clockwise quarter turns.
 * @param {boolean} [options.mirrorX=true] - Flip the column direction (needed by the common modules).
 * @param {boolean} [options.invert=false] - Display inversion (IPS modules need true).
 * @param {boolean} [options.bgr=true] - Panel colour filter is blue-green-red.
 * @throws {RangeError} rotation is not 0..3.
 */
class ILI9341Minimal extends M.MipiTftMinimal {
    constructor(connection, { rotation = 0, mirrorX = true, invert = false, bgr = true } = {}) {
        super(connection, { width: 240, height: 320, xOffset: 0, yOffset: 0, rotation, invert, bgr, mirrorX });
    }

    async _initExtra() {
        for (const [cmd, params] of INIT) await this._conn.sendCommand(cmd, params);
    }
}

Object.assign(ILI9341Minimal, {
    RAM_WIDTH: 240,
    RAM_HEIGHT: 320,
    PIXEL_FORMAT: M.PixelFormat.RGB565,
    COLMOD: 0x55,
    RESET_WAIT_MS: 120,
    SWRESET_WAIT_MS: 120,
    SLPOUT_WAIT_MS: 120,
    SLPIN_WAIT_MS: 120,     // SLPOUT may not follow SLPIN sooner
});

function checkRange(name, value, low, high) {
    if (!(Number.isInteger(value) && value >= low && value <= high)) {
        throw new RangeError(`${name} must be ${low}..${high}`);
    }
}

/**
 * ILI9341 TFT controller — full interface.
 *
 * Adds the generic MipiTftFullOps operations and the ILI9341 brightness, frame
 * rate, inversion control, voltage and gamma settings. Takes the same arguments
 * as ILI9341Minimal.
 */
class ILI9341Full extends M.MipiTftFullOps(ILI9341Minimal) {
    async _send(cmd, ...params) {
        await this._ready;
        await this._conn.sendCommand(cmd, params);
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
     * Content-adaptive brightness control.
     * @param {number} mode - 0 off, 1 user interface, 2 still picture, 3 moving image.
     * @throws {RangeError} mode out of range.
     */
    async setContentAdaptive(mode) {
        checkRange('mode', mode, 0, 3);
        await this._send(0x55, mode);
    }

    /**
     * Frame rate in normal mode: 615 kHz / (rtna * 2^diva * 324).
     * @param {number} rtna - Clocks per line, 16..31.
     * @param {number} [diva=0] - Clock divider exponent, 0..3.
     * @throws {RangeError} rtna or diva out of range.
     */
    async setFrameRate(rtna, diva = 0) {
        checkRange('rtna', rtna, 16, 31);
        checkRange('diva', diva, 0, 3);
        await this._send(0xB1, diva, rtna);
    }

    /**
     * Line/column or frame inversion of the panel drive per mode (INVTR). This is
     * the drive scheme, not the picture inversion of setInversion().
     * @param {boolean} normal
     * @param {boolean} idle
     * @param {boolean} partial
     */
    async setInversionControl(normal, idle, partial) {
        await this._send(0xB4, (normal ? 0x04 : 0) | (idle ? 0x02 : 0) | (partial ? 0x01 : 0));
    }

    /**
     * Grayscale voltage and step-up factors (PWCTR1, PWCTR2).
     * @param {number} vrh - 3..63, GVDD = 3.00 V + 0.05 V * (vrh - 3).
     * @param {number} bt - 0..3.
     * @throws {RangeError} A value is out of range.
     */
    async setPowerControl(vrh, bt) {
        checkRange('vrh', vrh, 3, 63);
        checkRange('bt', bt, 0, 3);
        await this._send(0xC0, vrh);
        await this._send(0xC1, 0x10 | bt);
    }

    /**
     * VCOM levels (VMCTR1).
     * @param {number} vmh - 0..127, VCOMH = 2.700 V + 0.025 V * vmh.
     * @param {number} vml - 0..100, VCOML = -2.500 V + 0.025 V * vml.
     * @throws {RangeError} A value is out of range.
     */
    async setVcom(vmh, vml) {
        checkRange('vmh', vmh, 0, 127);
        checkRange('vml', vml, 0, 100);
        await this._send(0xC5, vmh, vml);
    }

    /**
     * Shift VCOMH and VCOML by a number of 25 mV steps (VMCTR2).
     * @param {number} offset - -63..63.
     * @throws {RangeError} offset out of range.
     */
    async setVcomOffset(offset) {
        checkRange('offset', offset, -63, 63);
        await this._send(0xC7, 0x80 | (offset + 64));
    }

    /**
     * Load the positive and negative gamma curves.
     * @param {Buffer|number[]} positive - 15 bytes.
     * @param {Buffer|number[]} negative - 15 bytes.
     * @throws {RangeError} A table does not hold 15 bytes.
     */
    async setGammaTable(positive, negative) {
        if (positive.length !== 15 || negative.length !== 15) throw new RangeError('gamma tables must hold 15 bytes');
        await this._send(0xE0, ...positive);
        await this._send(0xE1, ...negative);
    }
}

module.exports = {
    ILI9341Minimal, ILI9341Full, color565: M.color565,
    BLACK: M.BLACK, WHITE: M.WHITE, RED: M.RED, GREEN: M.GREEN, BLUE: M.BLUE,
    YELLOW: M.YELLOW, CYAN: M.CYAN, MAGENTA: M.MAGENTA,
};
