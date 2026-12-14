'use strict';

const { MonoFramebuffer, SpiOledBus } = require('./mono_oled');

const WIDTH = 84;
const HEIGHT = 48;
const PAGES = 6;

const _CMD_FUNCTION = 0x20;     // | PD << 2 | V << 1 | H
const _CMD_EXTENDED = 0x21;     // function set with H = 1
const _CMD_POWER_DOWN = 0x24;   // function set with PD = 1
const _CMD_BLANK = 0x08;
const _CMD_ALL_ON = 0x09;
const _CMD_NORMAL = 0x0C;
const _CMD_INVERSE = 0x0D;
const _CMD_TEMP = 0x04;         // | TC (H = 1)
const _CMD_BIAS = 0x10;         // | BS (H = 1)
const _CMD_VOP = 0x80;          // | VOP (H = 1)
const _CMD_Y = 0x40;            // | bank (H = 0)
const _CMD_X = 0x80;            // | column (H = 0)

function checkRange(value, max, name) {
    if (!(Number.isInteger(value) && value >= 0 && value <= max)) throw new RangeError(`${name} must be 0..${max}`);
    return value;
}

/**
 * PCD8544 48 x 84 LCD controller-driver (Nokia 3310 / 5110 displays) — minimal interface (4-wire SPI).
 *
 * All drawing goes into a 504-byte framebuffer (6 banks of 84 columns, bit 0 = top pixel of the
 * bank); `show()` sends it to the display RAM. The chip cannot be read. A blank screen usually means
 * the contrast (LCD voltage VOP) is too low, a solid black one that it is too high; adjust contrast
 * first, then bias. VLCD = 3.06 V + VOP * 0.06 V. The constructor starts the initialisation; every
 * method that talks to the chip waits for it, and `ready()` resolves when done.
 *
 * @param {object} connection - DisplayConnection (4-wire, D/C, RES), SPI mode 0, at most 4 MHz.
 * @param {number} [contrast=60] - VOP, 0..90 (60 is about 6.7 V, common module practice).
 * @param {number} [bias=3] - Bias system BS, 0..7.
 * @param {number} [tempCoefficient=0] - VLCD temperature coefficient, 0..3.
 */
class PCD8544Minimal {
    constructor(connection, contrast = 60, bias = 3, tempCoefficient = 0) {
        this._contrast = checkRange(contrast, 90, 'contrast');
        this._bias = checkRange(bias, 7, 'bias');
        this._tc = checkRange(tempCoefficient, 3, 'tempCoefficient');
        this._bus = new SpiOledBus(connection);
        this.width = WIDTH;
        this.height = HEIGHT;
        this._canvas = new MonoFramebuffer(WIDTH, HEIGHT);
        this._displayOn = true;
        this._invert = false;
        this._allOn = false;
        this._ready = this._initSequence();
        this._ready.catch(() => {}); // surfaced through ready() and the first awaited call
    }

    /**
     * Resolves when initialisation has finished; rejects if it failed.
     * @returns {Promise<void>}
     */
    ready() { return this._ready; }

    // ---- internals -------------------------------------------------------------------------

    _command(...values) {
        return this._bus.writeCommands(Buffer.from(values));
    }

    _sendSettings() {
        return this._command(_CMD_EXTENDED, _CMD_TEMP | this._tc, _CMD_BIAS | this._bias,
            _CMD_VOP | this._contrast, _CMD_FUNCTION);
    }

    _setAddress(page) {
        return this._command(_CMD_Y | page, _CMD_X);
    }

    async _writeBlank() {
        await this._setAddress(0);
        await this._bus.writeData(Buffer.alloc(WIDTH * PAGES));
    }

    async _writeFrame() {
        await this._setAddress(0);
        await this._bus.writeData(Buffer.from(this._canvas.data));
    }

    async _initSequence() {
        await this._bus.hardwareReset();
        await this._sendSettings();
        await this._writeBlank();
        await this._command(_CMD_NORMAL);
    }

    // ---- public API ------------------------------------------------------------------------

    /** Zero the framebuffer. Call `show()` to update the panel. */
    clear() {
        this._canvas.clear();
    }

    /**
     * Set or clear one pixel in the framebuffer. Out-of-range coordinates are ignored.
     * @param {number} x - Column, 0..83.
     * @param {number} y - Row, 0..47.
     * @param {boolean} [on=true] - True to set the pixel, false to clear it.
     */
    setPixel(x, y, on = true) {
        this._canvas.setPixel(x, y, on);
    }

    /**
     * Write the whole framebuffer to the display RAM (address 0, 0, then 504 data bytes).
     * @returns {Promise<void>}
     */
    async show() {
        await this._ready;
        await this._writeFrame();
    }
}

/**
 * PCD8544 LCD controller-driver — full interface (4-wire SPI).
 *
 * Extends PCD8544Minimal with drawing primitives, contrast and drive settings, display modes,
 * power-down, refresh and raw commands. Every setting sent is cached, because nothing can be read
 * back. Constructor arguments are those of PCD8544Minimal.
 */
class PCD8544Full extends PCD8544Minimal {
    /**
     * Return a framebuffer pixel; out-of-range coordinates read as false.
     * @param {number} x - Column.
     * @param {number} y - Row.
     * @returns {boolean}
     */
    getPixel(x, y) {
        return this._canvas.getPixel(x, y);
    }

    /**
     * Set (or clear) the whole framebuffer.
     * @param {boolean} [on=true] - True to set every pixel.
     */
    fill(on = true) {
        this._canvas.fill(on);
    }

    /**
     * Draw a Bresenham line into the framebuffer.
     * @param {number} x0 - Start column.
     * @param {number} y0 - Start row.
     * @param {number} x1 - End column.
     * @param {number} y1 - End row.
     * @param {boolean} [on=true] - True to set pixels, false to clear them.
     */
    drawLine(x0, y0, x1, y1, on = true) {
        this._canvas.drawLine(x0, y0, x1, y1, on);
    }

    /**
     * Draw a rectangle outline or a filled rectangle into the framebuffer.
     * @param {number} x - Left column.
     * @param {number} y - Top row.
     * @param {number} w - Width in pixels.
     * @param {number} h - Height in pixels.
     * @param {boolean} [on=true] - True to set pixels, false to clear them.
     * @param {boolean} [fill=false] - True for a filled rectangle.
     */
    drawRect(x, y, w, h, on = true, fill = false) {
        this._canvas.drawRect(x, y, w, h, on, fill);
    }

    /**
     * Copy a column-major bitmap (8 pixels per byte, bit 0 = top) into the framebuffer.
     * @param {number} x - Left column of the bitmap.
     * @param {number} y - Top row, a multiple of 8.
     * @param {Buffer|number[]} columns - Bitmap bytes, bank row by bank row.
     * @param {number} [heightPages=1] - Number of 8-pixel-high rows of the bitmap.
     * @throws {RangeError} If y is not a multiple of 8.
     */
    blit(x, y, columns, heightPages = 1) {
        this._canvas.blit(x, y, columns, heightPages);
    }

    /**
     * Write one framebuffer bank to the display RAM (cheaper partial update).
     * @param {number} page - Bank 0..5; other values are ignored.
     * @returns {Promise<void>}
     */
    async showPage(page) {
        await this._ready;
        if (!(page >= 0 && page < PAGES)) return;
        await this._setAddress(page);
        await this._bus.writeData(Buffer.from(this._canvas.page(page)));
    }

    async _extended(value) {
        await this._ready;
        await this._command(_CMD_EXTENDED, value, _CMD_FUNCTION);
    }

    /**
     * Set the LCD voltage VOP.
     * @param {number} value - 0..90 (90 gives 8.46 V; 0 switches the generator off).
     * @returns {Promise<void>}
     */
    async setContrast(value) {
        this._contrast = checkRange(value, 90, 'contrast');
        await this._extended(_CMD_VOP | value);
    }

    /**
     * Set the bias system.
     * @param {number} bias - BS 0..7, giving 1/(11 - BS) bias.
     * @returns {Promise<void>}
     */
    async setBias(bias) {
        this._bias = checkRange(bias, 7, 'bias');
        await this._extended(_CMD_BIAS | bias);
    }

    /**
     * Set the VLCD temperature coefficient.
     * @param {number} tc - 0..3 (about 1, 9, 17 and 24 mV/K).
     * @returns {Promise<void>}
     */
    async setTempCoefficient(tc) {
        this._tc = checkRange(tc, 3, 'tempCoefficient');
        await this._extended(_CMD_TEMP | tc);
    }

    /** Display control byte of the cached state: blank wins over all-on, which wins over inverse. */
    _mode() {
        if (!this._displayOn) return _CMD_BLANK;
        if (this._allOn) return _CMD_ALL_ON;
        return this._invert ? _CMD_INVERSE : _CMD_NORMAL;
    }

    /**
     * Blank the display, or restore the normal, inverse or all-on mode (RAM is kept).
     * @param {boolean} on - True for display on, false for blank.
     * @returns {Promise<void>}
     */
    async setDisplay(on) {
        await this._ready;
        this._displayOn = !!on;
        await this._command(this._mode());
    }

    /**
     * Invert the image without changing RAM. While off or all-on only the cached state changes.
     * @param {boolean} on - True to invert.
     * @returns {Promise<void>}
     */
    async setInvert(on) {
        await this._ready;
        this._invert = !!on;
        if (this._displayOn && !this._allOn) await this._command(this._mode());
    }

    /**
     * Force all segments on (RAM unchanged). While the display is off only the cached state changes.
     * @param {boolean} on - True to switch every segment on.
     * @returns {Promise<void>}
     */
    async setAllOn(on) {
        await this._ready;
        this._allOn = !!on;
        if (this._displayOn) await this._command(this._mode());
    }

    /**
     * Blank the display, zero the RAM (the framebuffer is kept) and enter power-down.
     * @returns {Promise<void>}
     */
    async sleep() {
        await this._ready;
        await this._command(_CMD_BLANK);
        await this._writeBlank();
        await this._command(_CMD_POWER_DOWN);
    }

    /**
     * Leave power-down, rewrite the RAM from the framebuffer and restore the display mode.
     * @returns {Promise<void>}
     */
    async wake() {
        await this._ready;
        await this._command(_CMD_FUNCTION);
        await this._writeFrame();
        await this._command(this._mode());
    }

    /**
     * Hardware reset, every cached setting, the picture and the display mode.
     * @returns {Promise<void>}
     */
    async refresh() {
        await this._ready;
        await this._bus.hardwareReset();
        await this._sendSettings();
        await this._writeFrame();
        await this._command(this._mode());
    }

    /**
     * Send raw command bytes. The caller must leave the basic instruction set (H = 0) selected.
     * @param {...number} values - Command bytes.
     * @returns {Promise<void>}
     */
    async sendCommand(...values) {
        await this._ready;
        await this._command(...values);
    }
}

module.exports = { PCD8544Minimal, PCD8544Full };
