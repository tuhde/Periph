'use strict';

/**
 * ST7789 colour TFT controller driver (up to 240 x 320, 4-wire SPI).
 *
 * See specs/display/st7789.md. Built on the shared MIPI DCS base (mipi_dcs_tft.js).
 */

const M = require('./mipi_dcs_tft');

/**
 * ST7789 TFT controller — minimal interface.
 *
 * Inherits width, height, fill(), fillRect(), drawPixel(), blit(), displayOn(),
 * displayOff(), setBacklight() and color565() from MipiTftMinimal.
 *
 * @param {object} connection - A DisplayConnection (no BUSY pin).
 * @param {object} [options]
 * @param {number} [options.width=240] - Panel columns in rotation 0.
 * @param {number} [options.height=320] - Panel rows in rotation 0.
 * @param {number|null} [options.xOffset=null] - RAM column of the first visible pixel; null centres.
 * @param {number|null} [options.yOffset=null] - RAM row of the first visible pixel; null centres
 *   (0 for the 240 x 240 panel).
 * @param {number} [options.rotation=0] - 0..3, clockwise quarter turns.
 * @param {boolean} [options.invert=true] - Display inversion.
 * @param {boolean} [options.bgr=false] - Panel colour filter is blue-green-red.
 * @throws {RangeError} The panel does not fit into 240 x 320, or rotation is not 0..3.
 */
class ST7789Minimal extends M.MipiTftMinimal {
    constructor(connection, { width = 240, height = 320, xOffset = null, yOffset = null,
                              rotation = 0, invert = true, bgr = false } = {}) {
        super(connection, { width, height, xOffset, yOffset, rotation, invert, bgr });
    }

    _defaultOffsets(width, height) {
        const [x, y] = super._defaultOffsets(width, height);
        return [x, width === 240 && height === 240 ? 0 : y];
    }
}

Object.assign(ST7789Minimal, {
    RAM_WIDTH: 240,
    RAM_HEIGHT: 320,
    PIXEL_FORMAT: M.PixelFormat.RGB565,
    COLMOD: 0x55,
    RESET_WAIT_MS: 120,
    SWRESET_WAIT_MS: 120,
    SLPOUT_WAIT_MS: 120,
    SLPIN_WAIT_MS: 5,
});

function checkRange(name, value, low, high) {
    if (!(Number.isInteger(value) && value >= low && value <= high)) {
        throw new RangeError(`${name} must be ${low}..${high}`);
    }
}

/**
 * ST7789 TFT controller — full interface.
 *
 * Adds the generic MipiTftFullOps operations and the ST7789 brightness, frame
 * rate, voltage and gamma settings. Takes the same arguments as ST7789Minimal.
 */
class ST7789Full extends M.MipiTftFullOps(ST7789Minimal) {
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
     * Content-adaptive brightness and colour enhancement.
     * @param {number} mode - 0 off, 1 user interface, 2 still picture, 3 moving image.
     * @param {number|null} [enhancement=null] - 0, 1 or 3; null leaves it disabled.
     * @throws {RangeError} mode or enhancement out of range.
     */
    async setContentAdaptive(mode, enhancement = null) {
        checkRange('mode', mode, 0, 3);
        let value = mode;
        if (enhancement !== null) {
            if (![0, 1, 3].includes(enhancement)) throw new RangeError('enhancement must be 0, 1 or 3');
            value |= 0x80 | (enhancement << 4);
        }
        await this._send(0x55, value);
    }

    /**
     * Frame rate in normal mode: 10 MHz / ((320 + front + back) * (250 + 16 * rtn)).
     * @param {number} rtn - 0..31 (0 = 119 Hz, 15 = 60 Hz, 31 = 39 Hz at the default porches).
     * @param {boolean} [columnInversion=false]
     * @throws {RangeError} rtn out of range.
     */
    async setFrameRate(rtn, columnInversion = false) {
        checkRange('rtn', rtn, 0, 31);
        await this._send(0xC6, (columnInversion ? 0xE0 : 0x00) | rtn);
    }

    /**
     * Back and front porch in lines.
     * @param {number} back - 1..127.
     * @param {number} front - 1..127.
     */
    async setPorch(back, front) {
        checkRange('back', back, 1, 127);
        checkRange('front', front, 1, 127);
        await this._send(0xB2, back, front, 0x00, 0x33, 0x33);
    }

    /** Gate high / low voltage codes, 0..7 each (GCTRL). */
    async setGateVoltage(vgh, vgl) {
        checkRange('vgh', vgh, 0, 7);
        checkRange('vgl', vgl, 0, 7);
        await this._send(0xB7, (vgh << 4) | vgl);
    }

    /** VCOM = 0.1 V + 0.025 V * code, code 0..63. */
    async setVcom(code) {
        checkRange('code', code, 0, 63);
        await this._send(0xBB, code);
    }

    /** Grayscale voltage level VRH from the register, code 0..39. */
    async setVrh(code) {
        checkRange('code', code, 0, 39);
        await this._send(0xC2, 0x01, 0xFF);
        await this._send(0xC3, code);
    }

    /** VDV = 0.025 V * (code - 32) from the register, code 0..63. */
    async setVdv(code) {
        checkRange('code', code, 0, 63);
        await this._send(0xC2, 0x01, 0xFF);
        await this._send(0xC4, code);
    }

    /** Analog supply levels (PWCTRL1): avdd 0..2, avcl 0..2, vds 0..3. */
    async setPowerControl(avdd, avcl, vds) {
        checkRange('avdd', avdd, 0, 2);
        checkRange('avcl', avcl, 0, 2);
        checkRange('vds', vds, 0, 3);
        await this._send(0xD0, 0xA4, (avdd << 6) | (avcl << 4) | vds);
    }

    /**
     * Load the positive and negative gamma curves.
     * @param {Buffer|number[]} positive - 14 bytes.
     * @param {Buffer|number[]} negative - 14 bytes.
     * @throws {RangeError} A table does not hold 14 bytes.
     */
    async setGammaTable(positive, negative) {
        if (positive.length !== 14 || negative.length !== 14) throw new RangeError('gamma tables must hold 14 bytes');
        await this._send(0xE0, ...positive);
        await this._send(0xE1, ...negative);
    }
}

module.exports = {
    ST7789Minimal, ST7789Full, color565: M.color565,
    BLACK: M.BLACK, WHITE: M.WHITE, RED: M.RED, GREEN: M.GREEN, BLUE: M.BLUE,
    YELLOW: M.YELLOW, CYAN: M.CYAN, MAGENTA: M.MAGENTA,
};
