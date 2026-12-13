'use strict';

/**
 * ST7735 colour TFT controller driver (up to 132 x 162, 4-wire SPI).
 *
 * See specs/display/st7735.md. Built on the shared MIPI DCS base (mipi_dcs_tft.js).
 */

const M = require('./mipi_dcs_tft');

/** Panel preset names. */
const Panel = Object.freeze({
    GREEN_128X160: 'green_128x160',
    RED_128X160: 'red_128x160',
    BLACK_128X160: 'black_128x160',
    GREEN_128X128: 'green_128x128',
    MINI_80X160: 'mini_80x160',
    MINI_80X160_IPS: 'mini_80x160_ips',
});

// preset: [width, height, ramWidth, ramHeight, xOffset, yOffset, bgr, invert]
const PANELS = {
    green_128x160: [128, 160, 132, 162, 2, 1, true, false],
    red_128x160: [128, 160, 128, 160, 0, 0, true, false],
    black_128x160: [128, 160, 128, 160, 0, 0, false, false],
    green_128x128: [128, 128, 132, 132, 2, 1, true, false],
    mini_80x160: [80, 160, 128, 160, 24, 0, false, false],
    mini_80x160_ips: [80, 160, 132, 162, 26, 1, true, true],
};

// Vendor initialisation: [command, parameters]
const INIT = [
    [0xB1, [0x01, 0x2C, 0x2D]],
    [0xB2, [0x01, 0x2C, 0x2D]],
    [0xB3, [0x01, 0x2C, 0x2D, 0x01, 0x2C, 0x2D]],
    [0xB4, [0x07]],
    [0xC0, [0xA2, 0x02, 0x84]],
    [0xC1, [0xC5]],
    [0xC2, [0x0A, 0x00]],
    [0xC3, [0x8A, 0x2A]],
    [0xC4, [0x8A, 0xEE]],
    [0xC5, [0x0E]],
    [0xE0, [0x02, 0x1C, 0x07, 0x12, 0x37, 0x32, 0x29, 0x2D, 0x29, 0x25, 0x2B, 0x39, 0x00, 0x01, 0x03, 0x10]],
    [0xE1, [0x03, 0x1D, 0x07, 0x06, 0x2E, 0x2C, 0x29, 0x2D, 0x2E, 0x2E, 0x37, 0x3F, 0x00, 0x00, 0x02, 0x10]],
];

/**
 * ST7735 TFT controller — minimal interface.
 *
 * Inherits width, height, fill(), fillRect(), drawPixel(), blit(), displayOn(),
 * displayOff(), setBacklight() and color565() from MipiTftMinimal.
 *
 * The panel preset describes the module (size, controller RAM, offsets, colour
 * order, inversion); each value except the RAM size can be overridden.
 *
 * @param {object} connection - A DisplayConnection (no BUSY pin).
 * @param {object} [options]
 * @param {string} [options.panel='green_128x160'] - One of the Panel values.
 * @param {number} [options.rotation=0] - 0..3, clockwise quarter turns.
 * @param {number|null} [options.width=null] - Panel columns in rotation 0; null takes the preset's.
 * @param {number|null} [options.height=null] - Panel rows in rotation 0; null takes the preset's.
 * @param {number|null} [options.xOffset=null] - RAM column of the first visible pixel; null takes
 *   the preset's, or centres a panel of a custom size.
 * @param {number|null} [options.yOffset=null] - RAM row of the first visible pixel; as xOffset.
 * @param {boolean|null} [options.invert=null] - Display inversion; null takes the preset's.
 * @param {boolean|null} [options.bgr=null] - Blue-green-red colour filter; null takes the preset's.
 * @throws {RangeError} Unknown preset, the panel does not fit into the controller RAM, or
 *   rotation is not 0..3.
 */
class ST7735Minimal extends M.MipiTftMinimal {
    constructor(connection, { panel = Panel.GREEN_128X160, rotation = 0, width = null, height = null,
                              xOffset = null, yOffset = null, invert = null, bgr = null } = {}) {
        if (!Object.hasOwn(PANELS, panel)) throw new RangeError(`unknown panel preset "${panel}"`);
        const [pWidth, pHeight, ramWidth, ramHeight, pX, pY, pBgr, pInvert] = PANELS[panel];
        const w = width ?? pWidth;
        const h = height ?? pHeight;
        const presetSize = w === pWidth && h === pHeight;
        super(connection, {
            width: w, height: h, ramWidth, ramHeight, rotation,
            xOffset: xOffset ?? (presetSize ? pX : null),
            yOffset: yOffset ?? (presetSize ? pY : null),
            invert: invert ?? pInvert,
            bgr: bgr ?? pBgr,
        });
    }

    async _initExtra() {
        for (const [command, params] of INIT) await this._conn.sendCommand(command, params);
    }
}

Object.assign(ST7735Minimal, {
    RAM_WIDTH: 132,
    RAM_HEIGHT: 162,
    PIXEL_FORMAT: M.PixelFormat.RGB565,
    COLMOD: 0x55,
    RESET_WAIT_MS: 120,
    SWRESET_WAIT_MS: 120,
    SLPOUT_WAIT_MS: 120,
    SLPIN_WAIT_MS: 120,
});

function checkRange(name, value, low, high) {
    if (!(Number.isInteger(value) && value >= low && value <= high)) {
        throw new RangeError(`${name} must be ${low}..${high}`);
    }
}

/**
 * ST7735 TFT controller — full interface.
 *
 * Adds the generic MipiTftFullOps operations and the ST7735 frame rate,
 * inversion type, voltage and gamma settings. Takes the same arguments as
 * ST7735Minimal.
 */
class ST7735Full extends M.MipiTftFullOps(ST7735Minimal) {
    async _send(cmd, ...params) {
        await this._ready;
        await this._conn.sendCommand(cmd, params);
    }

    /**
     * Frame rate in normal mode: 850 kHz / ((2 * rtna + 40) * (lines + front + back + 2)).
     * @param {number} rtna - 0..15.
     * @param {number} [front=44] - Front porch in lines, 1..63.
     * @param {number} [back=45] - Back porch in lines, 1..63.
     * @throws {RangeError} A value is out of range.
     */
    async setFrameRate(rtna, front = 44, back = 45) {
        checkRange('rtna', rtna, 0, 15);
        checkRange('front', front, 1, 63);
        checkRange('back', back, 1, 63);
        await this._send(0xB1, rtna, front, back);
    }

    /**
     * Column (true) or dot (false) inversion per display mode.
     * @param {boolean} normal
     * @param {boolean} idle
     * @param {boolean} partial
     */
    async setInversionControl(normal, idle, partial) {
        await this._send(0xB4, (normal ? 4 : 0) | (idle ? 2 : 0) | (partial ? 1 : 0));
    }

    /**
     * Analog supply and grayscale reference levels (PWCTR1).
     * @param {number} avdd - 0..7, AVDD = 4.5 V + 0.1 V * avdd.
     * @param {number} vrhp - 0..31, GVDD = 4.7 V - 0.05 V * vrhp.
     * @param {number} vrhn - 0..31, GVCL = -4.7 V + 0.05 V * vrhn.
     * @throws {RangeError} A value is out of range.
     */
    async setPowerControl(avdd, vrhp, vrhn) {
        checkRange('avdd', avdd, 0, 7);
        checkRange('vrhp', vrhp, 0, 31);
        checkRange('vrhn', vrhn, 0, 31);
        await this._send(0xC0, (avdd << 5) | vrhp, vrhn, 0x84);
    }

    /** Gate supply levels (PWCTR2): vgh25 0..3, vgl 0..3, vgh 0..2. */
    async setGateVoltage(vgh25, vgl, vgh) {
        checkRange('vgh25', vgh25, 0, 3);
        checkRange('vgl', vgl, 0, 3);
        checkRange('vgh', vgh, 0, 2);
        await this._send(0xC1, (vgh25 << 6) | (vgl << 2) | vgh);
    }

    /** VCOM = -(0.425 V + 0.025 V * code), code 0..63. */
    async setVcom(code) {
        checkRange('code', code, 0, 63);
        await this._send(0xC5, code);
    }

    /**
     * Load the positive and negative gamma curves.
     * @param {Buffer|number[]} positive - 16 bytes.
     * @param {Buffer|number[]} negative - 16 bytes.
     * @throws {RangeError} A table does not hold 16 bytes.
     */
    async setGammaTable(positive, negative) {
        if (positive.length !== 16 || negative.length !== 16) throw new RangeError('gamma tables must hold 16 bytes');
        await this._send(0xE0, ...positive);
        await this._send(0xE1, ...negative);
    }
}

module.exports = {
    ST7735Minimal, ST7735Full, Panel, color565: M.color565,
    BLACK: M.BLACK, WHITE: M.WHITE, RED: M.RED, GREEN: M.GREEN, BLUE: M.BLUE,
    YELLOW: M.YELLOW, CYAN: M.CYAN, MAGENTA: M.MAGENTA,
};
