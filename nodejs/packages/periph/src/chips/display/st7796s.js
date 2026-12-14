'use strict';

/**
 * ST7796S colour TFT controller driver (320 x 480, 4-wire SPI).
 *
 * See specs/display/st7796s.md. Built on the shared MIPI DCS base (mipi_dcs_tft.js).
 */

const M = require('./mipi_dcs_tft');

// Command set control: unlocks and locks the commands from 0xB0 upwards.
const CSCON = 0xF0;

// Panel, power and gamma values sent at initialisation, in this order.
const INIT = Object.freeze([
    [0xB4, [0x01]],  // DIC
    [0xB6, [0x80, 0x02, 0x3B]],  // DFC
    [0xE8, [0x40, 0x8A, 0x00, 0x00, 0x29, 0x19, 0xA5, 0x33]],  // DOCA
    [0xC1, [0x06]],  // PWR2
    [0xC2, [0xA7]],  // PWR3
    [0xC5, [0x18]],  // VCMPCTL
    [0xE0, [0xF0, 0x09, 0x0B, 0x06, 0x04, 0x15, 0x2F, 0x54, 0x42, 0x3C, 0x17, 0x14, 0x18, 0x1B]],  // PGC
    [0xE1, [0xE0, 0x09, 0x0B, 0x06, 0x04, 0x03, 0x2B, 0x43, 0x42, 0x3B, 0x16, 0x14, 0x17, 0x1B]],  // NGC
]);

/** Send [command, params] pairs with the command set lock open. */
async function sendLocked(conn, commands) {
    for (const key of [0xC3, 0x96]) await conn.sendCommand(CSCON, [key]);
    for (const [cmd, params] of commands) await conn.sendCommand(cmd, params);
    for (const key of [0x3C, 0x69]) await conn.sendCommand(CSCON, [key]);
}

/**
 * ST7796S TFT controller — minimal interface.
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
class ST7796SMinimal extends M.MipiTftMinimal {
    constructor(connection, { rotation = 0, mirrorX = true, invert = false, bgr = true } = {}) {
        super(connection, { width: 320, height: 480, xOffset: 0, yOffset: 0, rotation, invert, bgr, mirrorX });
    }

    async _initExtra() {
        await sendLocked(this._conn, INIT);
    }
}

Object.assign(ST7796SMinimal, {
    RAM_WIDTH: 320,
    RAM_HEIGHT: 480,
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
 * ST7796S TFT controller — full interface.
 *
 * Adds the generic MipiTftFullOps operations and the ST7796S brightness, frame
 * rate, inversion, voltage and gamma settings. setGammaCurve() is not
 * supported. Takes the same arguments as ST7796SMinimal.
 */
class ST7796SFull extends M.MipiTftFullOps(ST7796SMinimal) {
    async _send(cmd, ...params) {
        await this._ready;
        await this._conn.sendCommand(cmd, params);
    }

    async _sendProtected(cmd, ...params) {
        await this._ready;
        await sendLocked(this._conn, [[cmd, params]]);
    }

    /**
     * Not supported: the ST7796S has no predefined gamma curves.
     * @param {number} curve - Ignored.
     * @throws {RangeError} Always.
     */
    async setGammaCurve(curve) {
        throw new RangeError('the ST7796S has no gamma curves; use setGammaTable()');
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
     * Frame rate in normal mode:
     * 10 MHz / ((168 + rtna + 32 * (15 - frs)) * 484) / 2^diva; the defaults give 60 Hz.
     * @param {number} [frs=10] - Frame rate step, 0..15.
     * @param {number} [rtna=16] - Extra clocks per line, 0..31.
     * @param {number} [diva=0] - Clock divider exponent, 0..3.
     * @throws {RangeError} A value is out of range.
     */
    async setFrameRate(frs = 10, rtna = 16, diva = 0) {
        checkRange('frs', frs, 0, 15);
        checkRange('rtna', rtna, 0, 31);
        checkRange('diva', diva, 0, 3);
        await this._sendProtected(0xB1, (frs << 4) | diva, rtna);
    }

    /**
     * Panel drive inversion scheme. This is not the picture inversion of setInversion().
     * @param {number} dots - 0 column inversion, 1 or 2 dot inversion.
     * @throws {RangeError} dots out of range.
     */
    async setDotInversion(dots) {
        checkRange('dots', dots, 0, 2);
        await this._sendProtected(0xB4, dots);
    }

    /**
     * Grayscale reference voltage: VAP = 3.55 V + 0.05 V * vrh + VCOM.
     * @param {number} vrh - 0..39.
     * @throws {RangeError} vrh out of range.
     */
    async setPowerControl(vrh) {
        checkRange('vrh', vrh, 0, 39);
        await this._sendProtected(0xC1, vrh);
    }

    /**
     * Gate driver voltages.
     * @param {number} vghs - 0..7, VGH step.
     * @param {number} vgls - 0..7, VGL step.
     * @throws {RangeError} A value is out of range.
     */
    async setGateVoltages(vghs, vgls) {
        checkRange('vghs', vghs, 0, 7);
        checkRange('vgls', vgls, 0, 7);
        await this._sendProtected(0xC0, 0x80, (vghs << 4) | vgls);
    }

    /**
     * VCOM level: 0.300 V + 0.025 V * vcmp.
     * @param {number} vcmp - 0..63.
     * @throws {RangeError} vcmp out of range.
     */
    async setVcom(vcmp) {
        checkRange('vcmp', vcmp, 0, 63);
        await this._sendProtected(0xC5, vcmp);
    }

    /**
     * Shift VCOM by a number of 25 mV steps, replacing the stored NV value.
     * @param {number} offset - -32..31.
     * @throws {RangeError} offset out of range.
     */
    async setVcomOffset(offset) {
        checkRange('offset', offset, -32, 31);
        await this._sendProtected(0xC6, 0x80 | (offset & 0x3F));
    }

    /**
     * Load the positive and negative gamma curves.
     * @param {Buffer|number[]} positive - 14 bytes.
     * @param {Buffer|number[]} negative - 14 bytes.
     * @throws {RangeError} A table does not hold 14 bytes.
     */
    async setGammaTable(positive, negative) {
        if (positive.length !== 14 || negative.length !== 14) throw new RangeError('gamma tables must hold 14 bytes');
        await this._ready;
        await sendLocked(this._conn, [[0xE0, [...positive]], [0xE1, [...negative]]]);
    }
}

module.exports = {
    ST7796SMinimal, ST7796SFull, color565: M.color565,
    BLACK: M.BLACK, WHITE: M.WHITE, RED: M.RED, GREEN: M.GREEN, BLUE: M.BLUE,
    YELLOW: M.YELLOW, CYAN: M.CYAN, MAGENTA: M.MAGENTA,
};
