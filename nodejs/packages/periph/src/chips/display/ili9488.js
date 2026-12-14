'use strict';

/**
 * ILI9488 colour TFT controller driver (320 x 480, 4-wire SPI).
 *
 * See specs/display/ili9488.md. Built on the shared MIPI DCS base (mipi_dcs_tft.js).
 * Over SPI the chip only takes 18-bit pixels: the API stays RGB565 and the display
 * connection converts to three bytes per pixel.
 */

const M = require('./mipi_dcs_tft');

// Panel, power and gamma values sent at initialisation, in this order.
const INIT = Object.freeze([
    [0xE0, [0x00, 0x03, 0x09, 0x08, 0x16, 0x0A, 0x3F, 0x78, 0x4C, 0x09, 0x0A, 0x08, 0x16, 0x1A, 0x0F]],  // PGAMCTRL
    [0xE1, [0x00, 0x16, 0x19, 0x03, 0x0F, 0x05, 0x32, 0x45, 0x46, 0x04, 0x0E, 0x0D, 0x35, 0x37, 0x0F]],  // NGAMCTRL
    [0xC0, [0x17, 0x15]],                   // PWCTRL1
    [0xC1, [0x41]],                         // PWCTRL2
    [0xC5, [0x00, 0x12, 0x80]],             // VMCTRL
    [0xB0, [0x00]],                         // IFMODE
    [0xB1, [0xA0]],                         // FRMCTR1
    [0xB4, [0x02]],                         // INVTR
    [0xB6, [0x02, 0x02, 0x3B]],             // DISCTRL
    [0xB7, [0xC6]],                         // ETMOD
    [0xF7, [0xA9, 0x51, 0x2C, 0x82]],       // Adjust control 3
]);

/**
 * ILI9488 TFT controller — minimal interface.
 *
 * Inherits width, height, fill(), fillRect(), drawPixel(), blit(), displayOn(),
 * displayOff(), setBacklight() and color565() from MipiTftMinimal. The panel is
 * fixed at 320 x 480 pixels.
 *
 * @param {object} connection - A DisplayConnection (no BUSY pin).
 * @param {object} [options]
 * @param {number} [options.rotation=0] - 0..3, clockwise quarter turns.
 * @param {boolean} [options.mirrorX=true] - Flip the column direction (needed by the common modules).
 * @param {boolean} [options.invert=false] - Display inversion (IPS modules need true).
 * @param {boolean} [options.bgr=true] - Panel colour filter is blue-green-red.
 * @throws {RangeError} rotation is not 0..3.
 */
class ILI9488Minimal extends M.MipiTftMinimal {
    constructor(connection, { rotation = 0, mirrorX = true, invert = false, bgr = true } = {}) {
        super(connection, { width: 320, height: 480, xOffset: 0, yOffset: 0, rotation, invert, bgr, mirrorX });
    }

    async _initExtra() {
        for (const [cmd, params] of INIT) await this._conn.sendCommand(cmd, params);
    }
}

Object.assign(ILI9488Minimal, {
    RAM_WIDTH: 320,
    RAM_HEIGHT: 480,
    PIXEL_FORMAT: M.PixelFormat.RGB666,
    COLMOD: 0x66,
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
 * ILI9488 TFT controller — full interface.
 *
 * Adds the generic MipiTftFullOps operations and the ILI9488 brightness, frame
 * rate, inversion, voltage and gamma settings. setGammaCurve() is not
 * supported. Takes the same arguments as ILI9488Minimal.
 */
class ILI9488Full extends M.MipiTftFullOps(ILI9488Minimal) {
    async _send(cmd, ...params) {
        await this._ready;
        await this._conn.sendCommand(cmd, params);
    }

    /**
     * Not supported: the ILI9488 has no predefined gamma curves.
     * @param {number} curve - Ignored.
     * @throws {RangeError} Always.
     */
    async setGammaCurve(curve) {
        throw new RangeError('the ILI9488 has no gamma curves; use setGammaTable()');
    }

    /**
     * Display brightness (PWM output) with brightness control enabled.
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
     * Frame rate in normal mode; the defaults give the initialisation rate of 60.76 Hz.
     * @param {number} [frs=10] - Frame rate step, 0..15.
     * @param {number} [diva=0] - Clock divider exponent, 0..3.
     * @param {number} [rtna=17] - Clocks per line, 16..31.
     * @throws {RangeError} A value is out of range.
     */
    async setFrameRate(frs = 10, diva = 0, rtna = 17) {
        checkRange('frs', frs, 0, 15);
        checkRange('diva', diva, 0, 3);
        checkRange('rtna', rtna, 16, 31);
        await this._send(0xB1, (frs << 4) | diva, rtna);
    }

    /**
     * Panel drive inversion scheme. This is not the picture inversion of setInversion().
     * @param {number} dots - 0 column inversion, 1 or 2 dot inversion.
     * @throws {RangeError} dots out of range.
     */
    async setDotInversion(dots) {
        checkRange('dots', dots, 0, 2);
        await this._send(0xB4, dots);
    }

    /**
     * Gamma reference voltages and step-up factors.
     * @param {number} vrh1 - 1..31, positive gamma reference voltage step.
     * @param {number} vrh2 - 1..31, negative gamma reference voltage step.
     * @param {number} bt - 0, 1 or 3..7, step-up factor setting.
     * @throws {RangeError} A value is out of range.
     */
    async setPowerControl(vrh1, vrh2, bt) {
        checkRange('vrh1', vrh1, 1, 31);
        checkRange('vrh2', vrh2, 1, 31);
        if (![0, 1, 3, 4, 5, 6, 7].includes(bt)) throw new RangeError('bt must be 0, 1 or 3..7');
        await this._send(0xC0, vrh1, vrh2);
        await this._send(0xC1, 0x40 | bt);
    }

    /**
     * VCOM level: -2 V + 0.015625 V * vcm.
     * @param {number} vcm - 0..128.
     * @throws {RangeError} vcm out of range.
     */
    async setVcom(vcm) {
        checkRange('vcm', vcm, 0, 128);
        await this._send(0xC5, 0x00, vcm, 0x80);
    }

    /**
     * Load the positive and negative gamma curves.
     * @param {Buffer|number[]} positive - 15 bytes.
     * @param {Buffer|number[]} negative - 15 bytes.
     * @throws {RangeError} A table does not hold 15 bytes.
     */
    async setGammaTable(positive, negative) {
        if (positive.length !== 15 || negative.length !== 15) throw new RangeError('gamma tables must hold 15 bytes');
        await this._ready;
        await this._conn.sendCommand(0xE0, [...positive]);
        await this._conn.sendCommand(0xE1, [...negative]);
    }
}

module.exports = {
    ILI9488Minimal, ILI9488Full, color565: M.color565,
    BLACK: M.BLACK, WHITE: M.WHITE, RED: M.RED, GREEN: M.GREEN, BLUE: M.BLUE,
    YELLOW: M.YELLOW, CYAN: M.CYAN, MAGENTA: M.MAGENTA,
};
