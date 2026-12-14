'use strict';

/**
 * Shared base for colour TFT controllers of the MIPI DCS command family.
 *
 * See specs/display/mipi_dcs_tft.md. There is no driver for this module on its
 * own: chip modules (st7789.js, ...) extend MipiTftMinimal and apply the
 * MipiTftFullOps mix-in. The base has no framebuffer: every drawing call writes
 * straight to display RAM through an address window.
 */

const { PixelFormat } = require('../../connection/display');

const BLACK = 0x0000;
const WHITE = 0xFFFF;
const RED = 0xF800;
const GREEN = 0x07E0;
const BLUE = 0x001F;
const YELLOW = 0xFFE0;
const CYAN = 0x07FF;
const MAGENTA = 0xF81F;

const CMD = Object.freeze({
    SWRESET: 0x01, SLPIN: 0x10, SLPOUT: 0x11, PTLON: 0x12, NORON: 0x13, INVOFF: 0x20, INVON: 0x21,
    GAMSET: 0x26, DISPOFF: 0x28, DISPON: 0x29, CASET: 0x2A, RASET: 0x2B, RAMWR: 0x2C, PTLAR: 0x30,
    VSCRDEF: 0x33, TEOFF: 0x34, TEON: 0x35, MADCTL: 0x36, VSCSAD: 0x37, IDMOFF: 0x38, IDMON: 0x39,
    COLMOD: 0x3A, RDID1: 0xDA,
});

const ROTATION_BITS = [0x00, 0x60, 0xC0, 0xA0];

/**
 * Pack 8-bit R, G, B into an RGB565 value.
 * @param {number} r - Red 0..255.
 * @param {number} g - Green 0..255.
 * @param {number} b - Blue 0..255.
 * @returns {number} RGB565.
 */
function color565(r, g, b) {
    return ((r & 0xF8) << 8) | ((g & 0xFC) << 3) | ((b & 0xFF) >> 3);
}

/**
 * Minimal interface of a MIPI DCS colour TFT controller (abstract).
 *
 * The constructor starts the initialisation sequence; every method waits for it
 * and `ready()` resolves (or rejects) when it is done. Calls must be awaited one
 * after the other: two overlapping command streams would corrupt each other.
 *
 * A chip subclass defines the static properties RAM_WIDTH, RAM_HEIGHT,
 * PIXEL_FORMAT, COLMOD, RESET_WAIT_MS, SWRESET_WAIT_MS, SLPOUT_WAIT_MS and
 * SLPIN_WAIT_MS and may override _defaultOffsets() and _initExtra().
 *
 * @param {object} connection - A DisplayConnection (no BUSY pin).
 * @param {object} options
 * @param {number} options.width - Visible columns of the panel in rotation 0.
 * @param {number} options.height - Visible rows of the panel in rotation 0.
 * @param {number|null} [options.xOffset=null] - RAM column of the top-left visible pixel; null centres.
 * @param {number|null} [options.yOffset=null] - RAM row of the top-left visible pixel; null centres.
 * @param {number} [options.rotation=0] - 0..3, clockwise quarter turns.
 * @param {boolean} [options.invert=false] - INVON (true) or INVOFF (false) during initialisation.
 * @param {boolean} [options.bgr=false] - Set the BGR bit of MADCTL.
 * @param {boolean} [options.mirrorX=false] - Flip the MX bit of MADCTL in every rotation; only for
 *   panels centred on the RAM width.
 * @param {number} [options.ramWidth] - Controller RAM columns; default the class constant RAM_WIDTH.
 * @param {number} [options.ramHeight] - Controller RAM rows; default the class constant RAM_HEIGHT.
 * @throws {RangeError} The panel does not fit into the controller RAM, rotation is not 0..3, or mirrorX is set
 *   for a panel that is not centred on the RAM width.
 */
class MipiTftMinimal {
    constructor(connection, { width, height, xOffset = null, yOffset = null, rotation = 0, invert = false, bgr = false,
                              mirrorX = false, ramWidth = null, ramHeight = null }) {
        this._ramWidth = ramWidth ?? this.constructor.RAM_WIDTH;
        this._ramHeight = ramHeight ?? this.constructor.RAM_HEIGHT;
        const [defaultX, defaultY] = this._defaultOffsets(width, height);
        const x0 = xOffset ?? defaultX;
        const y0 = yOffset ?? defaultY;
        if (!(width >= 1 && height >= 1 && x0 >= 0 && y0 >= 0
              && width + x0 <= this._ramWidth && height + y0 <= this._ramHeight)) {
            throw new RangeError(`panel does not fit into the ${this._ramWidth} x ${this._ramHeight} controller RAM`);
        }
        if (mirrorX && 2 * x0 + width !== this._ramWidth) {
            throw new RangeError('mirrorX needs a panel centred on the RAM width');
        }
        this._conn = connection;
        this._panelWidth = width;
        this._panelHeight = height;
        this._x0 = x0;
        this._y0 = y0;
        this._bgr = !!bgr;
        this._mirrorX = !!mirrorX;
        this._applyRotation(rotation);
        this._ready = this._initSequence(!!invert);
        this._ready.catch(() => {});   // surfaced by ready() and by every method
    }

    /** Resolves when the initialisation sequence is done. @returns {Promise<void>} */
    ready() { return this._ready; }

    /** @returns {number} Logical width at the current rotation. */
    get width() { return this._width; }
    /** @returns {number} Logical height at the current rotation. */
    get height() { return this._height; }

    /** Offsets used when none are given: the panel is centred in the RAM. */
    _defaultOffsets(width, height) {
        return [Math.floor((this._ramWidth - width) / 2), Math.floor((this._ramHeight - height) / 2)];
    }

    /** Vendor commands sent during initialisation; none in the base. */
    async _initExtra() {}

    async _initSequence(invert) {
        const c = this._conn;
        const chip = this.constructor;
        await c.setBacklight(false);
        await c.reset();
        await c.delayMs(chip.RESET_WAIT_MS);
        await c.sendCommand(CMD.SWRESET);
        await c.delayMs(chip.SWRESET_WAIT_MS);
        await c.sendCommand(CMD.SLPOUT);
        await c.delayMs(chip.SLPOUT_WAIT_MS);
        await c.sendCommand(CMD.COLMOD, [chip.COLMOD]);
        await this._sendMadctl();
        await c.sendCommand(invert ? CMD.INVON : CMD.INVOFF);
        await this._initExtra();
        await c.sendCommand(CMD.NORON);
        await this._fillRect(0, 0, this._width, this._height, BLACK);
        await c.sendCommand(CMD.DISPON);
        await c.setBacklight(true);
    }

    _applyRotation(rotation) {
        if (![0, 1, 2, 3].includes(rotation)) throw new RangeError('rotation must be 0..3');
        const w = this._panelWidth, h = this._panelHeight, x0 = this._x0, y0 = this._y0;
        const restX = this._ramWidth - w - x0;
        const restY = this._ramHeight - h - y0;
        this._rotation = rotation;
        [this._width, this._height, this._col, this._row] = [
            [w, h, x0, y0], [h, w, y0, restX], [w, h, restX, restY], [h, w, restY, x0],
        ][rotation];
    }

    async _sendMadctl() {
        const bits = ROTATION_BITS[this._rotation] ^ (this._mirrorX ? 0x40 : 0);
        await this._conn.sendCommand(CMD.MADCTL, [bits | (this._bgr ? 0x08 : 0)]);
    }

    /** Send a command with 16-bit big-endian parameters. */
    async _command16(cmd, ...values) {
        const params = Buffer.alloc(values.length * 2);
        values.forEach((v, i) => params.writeUInt16BE(v, 2 * i));
        await this._conn.sendCommand(cmd, params);
    }

    async _setWindow(x, y, w, h) {
        await this._command16(CMD.CASET, x + this._col, x + this._col + w - 1);
        await this._command16(CMD.RASET, y + this._row, y + this._row + h - 1);
    }

    /** Intersect a rectangle with the screen; returns [x, y, w, h], w or h <= 0 when empty. */
    _clip(x, y, w, h) {
        const x1 = Math.min(x + w, this._width);
        const y1 = Math.min(y + h, this._height);
        x = Math.max(x, 0);
        y = Math.max(y, 0);
        return [x, y, x1 - x, y1 - y];
    }

    async _fillRect(x, y, w, h, color) {
        [x, y, w, h] = this._clip(x, y, w, h);
        if (!(w > 0 && h > 0)) return;
        await this._setWindow(x, y, w, h);
        const c = this._conn;
        await c.beginWrite(CMD.RAMWR);
        try {
            await c.sendFill(color, w * h, this.constructor.PIXEL_FORMAT);
        } finally {
            await c.endWrite();
        }
    }

    /**
     * Fill the whole screen with one colour.
     * @param {number} color - RGB565.
     */
    async fill(color) {
        await this._ready;
        await this._fillRect(0, 0, this._width, this._height, color);
    }

    /**
     * Fill a rectangle, clipped to the screen; nothing is sent if it is off screen.
     * @param {number} x
     * @param {number} y
     * @param {number} w
     * @param {number} h
     * @param {number} color - RGB565.
     */
    async fillRect(x, y, w, h, color) {
        await this._ready;
        await this._fillRect(x, y, w, h, color);
    }

    /**
     * Set one pixel; ignored outside the screen.
     * @param {number} x
     * @param {number} y
     * @param {number} color - RGB565.
     */
    async drawPixel(x, y, color) {
        await this.fillRect(x, y, 1, 1, color);
    }

    /**
     * Copy an RGB565 bitmap to the screen, clipped to the screen.
     * @param {number} x
     * @param {number} y
     * @param {number} w - Bitmap width.
     * @param {number} h - Bitmap height.
     * @param {Buffer|Uint8Array|number[]|Uint16Array} data - Big-endian bytes, or 16-bit values.
     * @throws {RangeError} data holds fewer than w * h pixels.
     */
    async blit(x, y, w, h, data) {
        await this._ready;
        if (!(w > 0 && h > 0)) return;
        const words = data instanceof Uint16Array;
        const src = words || Buffer.isBuffer(data) ? data : Buffer.from(data);
        const unit = words ? 1 : 2;
        if (src.length < w * h * unit) throw new RangeError('bitmap data is shorter than w * h pixels');
        const [cx, cy, cw, ch] = this._clip(x, y, w, h);
        if (!(cw > 0 && ch > 0)) return;
        await this._setWindow(cx, cy, cw, ch);
        const c = this._conn;
        const format = this.constructor.PIXEL_FORMAT;
        await c.beginWrite(CMD.RAMWR);
        try {
            if (cw === w) {
                const start = (cy - y) * w * unit;
                await c.sendPixels(src.subarray(start, start + cw * ch * unit), format);
            } else {
                for (let row = cy - y; row < cy - y + ch; row++) {
                    const start = (row * w + cx - x) * unit;
                    await c.sendPixels(src.subarray(start, start + cw * unit), format);
                }
            }
        } finally {
            await c.endWrite();
        }
    }

    /** Switch the display on (DISPON). */
    async displayOn() {
        await this._ready;
        await this._conn.sendCommand(CMD.DISPON);
    }

    /** Blank the display (DISPOFF); the RAM content is kept. */
    async displayOff() {
        await this._ready;
        await this._conn.sendCommand(CMD.DISPOFF);
    }

    /**
     * Switch the module backlight (no effect without a bl pin on the connection).
     * @param {boolean} on
     */
    async setBacklight(on) {
        await this._ready;
        await this._conn.setBacklight(on);
    }

    /**
     * Pack 8-bit R, G, B into RGB565.
     * @param {number} r
     * @param {number} g
     * @param {number} b
     * @returns {number}
     */
    static color565(r, g, b) { return color565(r, g, b); }

    /** Same as the static color565(). */
    color565(r, g, b) { return color565(r, g, b); }
}

/**
 * Generic Full operations of a MIPI DCS TFT, mixed into a chip's Minimal class.
 *
 * @param {typeof MipiTftMinimal} Base - The chip's Minimal class.
 * @returns {typeof MipiTftMinimal} A subclass of Base with the Full operations.
 */
const MipiTftFullOps = (Base) => class extends Base {
    /**
     * Change the orientation. The screen is not redrawn.
     * @param {number} rotation - 0..3, clockwise quarter turns.
     * @throws {RangeError} rotation is not 0..3.
     */
    async setRotation(rotation) {
        await this._ready;
        this._applyRotation(rotation);
        await this._sendMadctl();
    }

    /**
     * Select the colour filter order.
     * @param {boolean} bgr - true if the panel is wired blue-green-red.
     */
    async setColorOrder(bgr) {
        await this._ready;
        this._bgr = !!bgr;
        await this._sendMadctl();
    }

    /**
     * Raw controller inversion state.
     * @param {boolean} on - true sends INVON, false INVOFF.
     */
    async setInversion(on) {
        await this._ready;
        await this._conn.sendCommand(on ? CMD.INVON : CMD.INVOFF);
    }

    /** Horizontal line of `length` pixels starting at (x, y). */
    async drawHline(x, y, length, color) {
        await this.fillRect(x, y, length, 1, color);
    }

    /** Vertical line of `length` pixels starting at (x, y). */
    async drawVline(x, y, length, color) {
        await this.fillRect(x, y, 1, length, color);
    }

    /**
     * Bresenham line; horizontal and vertical runs are sent as one window.
     * @param {number} x0
     * @param {number} y0
     * @param {number} x1
     * @param {number} y1
     * @param {number} color - RGB565.
     */
    async drawLine(x0, y0, x1, y1, color) {
        const dx = Math.abs(x1 - x0);
        const dy = -Math.abs(y1 - y0);
        const sx = x0 < x1 ? 1 : -1;
        const sy = y0 < y1 ? 1 : -1;
        const xMajor = dx >= -dy;
        let err = dx + dy;
        let x = x0, y = y0, runX = x0, runY = y0;
        for (;;) {
            const done = x === x1 && y === y1;
            let nx = x, ny = y;
            if (!done) {
                const e2 = 2 * err;
                if (e2 >= dy) { err += dy; nx += sx; }
                if (e2 <= dx) { err += dx; ny += sy; }
            }
            if (done || (xMajor ? ny !== y : nx !== x)) {
                await this.fillRect(Math.min(runX, x), Math.min(runY, y), Math.abs(x - runX) + 1, Math.abs(y - runY) + 1, color);
                runX = nx;
                runY = ny;
            }
            if (done) return;
            x = nx;
            y = ny;
        }
    }

    /**
     * Rectangle outline, or filled.
     * @param {number} x
     * @param {number} y
     * @param {number} w
     * @param {number} h
     * @param {number} color - RGB565.
     * @param {boolean} [fill=false]
     */
    async drawRect(x, y, w, h, color, fill = false) {
        if (fill) return this.fillRect(x, y, w, h, color);
        if (!(w > 0 && h > 0)) return;
        await this.fillRect(x, y, w, 1, color);
        if (h > 1) await this.fillRect(x, y + h - 1, w, 1, color);
        if (h > 2) {
            await this.fillRect(x, y + 1, 1, h - 2, color);
            if (w > 1) await this.fillRect(x + w - 1, y + 1, 1, h - 2, color);
        }
    }

    /**
     * Set the window and open a memory write; no other driver call until endPixels().
     * @throws {RangeError} The window does not lie inside the screen.
     */
    async beginPixels(x, y, w, h) {
        await this._ready;
        if (!(x >= 0 && y >= 0 && w >= 1 && h >= 1 && x + w <= this._width && y + h <= this._height)) {
            throw new RangeError('window must lie inside the screen');
        }
        await this._setWindow(x, y, w, h);
        await this._conn.beginWrite(CMD.RAMWR);
    }

    /**
     * Append pixels to the open memory write.
     * @param {Buffer|Uint8Array|number[]|Uint16Array} data - Big-endian bytes, or 16-bit values.
     */
    async writePixels(data) {
        await this._conn.sendPixels(data, this.constructor.PIXEL_FORMAT);
    }

    /** Close the memory write opened by beginPixels(). */
    async endPixels() {
        await this._conn.endWrite();
    }

    _requireRotation0() {
        if (this._rotation !== 0) throw new RangeError('only available in rotation 0');
    }

    /**
     * Define fixed rows at the top and bottom; the rows between them scroll.
     * @param {number} [top=0]
     * @param {number} [bottom=0]
     * @throws {RangeError} Not in rotation 0, or no scrolling row remains.
     */
    async setScrollArea(top = 0, bottom = 0) {
        await this._ready;
        this._requireRotation0();
        const rows = this._height - top - bottom;
        if (!(top >= 0 && bottom >= 0 && rows >= 1)) {
            throw new RangeError('top and bottom must leave at least one scrolling row');
        }
        const tfa = this._y0 + top;
        this._scrollTop = top;
        this._scrollRows = rows;
        await this._command16(CMD.VSCRDEF, tfa, rows, this._ramHeight - tfa - rows);
    }

    /**
     * Scroll the scroll area by `offset` rows (wraps).
     * @param {number} offset
     * @throws {RangeError} Not in rotation 0.
     */
    async scroll(offset) {
        await this._ready;
        this._requireRotation0();
        const rows = this._scrollRows || this._height;
        await this._command16(CMD.VSCSAD, this._y0 + (this._scrollTop || 0) + ((offset % rows) + rows) % rows);
    }

    /** Leave scroll mode. */
    async scrollOff() {
        await this._ready;
        await this._conn.sendCommand(CMD.NORON);
        await this._command16(CMD.VSCSAD, 0);
    }

    /**
     * Partial mode showing only the panel rows firstRow..lastRow.
     * @throws {RangeError} Not in rotation 0, or the rows are outside the panel or reversed.
     */
    async setPartialArea(firstRow, lastRow) {
        await this._ready;
        this._requireRotation0();
        if (!(firstRow >= 0 && lastRow < this._height && firstRow <= lastRow)) {
            throw new RangeError('rows must satisfy 0 <= firstRow <= lastRow < height');
        }
        await this._command16(CMD.PTLAR, this._y0 + firstRow, this._y0 + lastRow);
        await this._conn.sendCommand(CMD.PTLON);
    }

    /** Return to normal display mode. */
    async partialOff() {
        await this._ready;
        await this._conn.sendCommand(CMD.NORON);
    }

    /** @param {boolean} on - Idle mode (8 colours). */
    async setIdle(on) {
        await this._ready;
        await this._conn.sendCommand(on ? CMD.IDMON : CMD.IDMOFF);
    }

    /**
     * Tearing-effect output.
     * @param {boolean} on
     * @param {boolean} [hblank=false] - Also pulse on every H-blank.
     */
    async setTearing(on, hblank = false) {
        await this._ready;
        if (on) await this._conn.sendCommand(CMD.TEON, [hblank ? 1 : 0]);
        else await this._conn.sendCommand(CMD.TEOFF);
    }

    /**
     * Select a built-in gamma curve.
     * @param {number} curve - 1..4.
     * @throws {RangeError} curve is not 1..4.
     */
    async setGammaCurve(curve) {
        await this._ready;
        if (![1, 2, 3, 4].includes(curve)) throw new RangeError('curve must be 1..4');
        await this._conn.sendCommand(CMD.GAMSET, [1 << (curve - 1)]);
    }

    /** Backlight off, display off, then sleep mode. */
    async sleep() {
        await this._ready;
        const c = this._conn;
        await c.setBacklight(false);
        await c.sendCommand(CMD.DISPOFF);
        await c.sendCommand(CMD.SLPIN);
        await c.delayMs(this.constructor.SLPIN_WAIT_MS);
    }

    /** Leave sleep mode, display on, backlight on. */
    async wake() {
        await this._ready;
        const c = this._conn;
        await c.sendCommand(CMD.SLPOUT);
        await c.delayMs(this.constructor.SLPOUT_WAIT_MS);
        await c.sendCommand(CMD.DISPON);
        await c.setBacklight(true);
    }

    /**
     * Read RDID1..RDID3. Needs a half-duplex wire mode.
     * @returns {Promise<number[]>} [ID1, ID2, ID3].
     */
    async readId() {
        await this._ready;
        const ids = [];
        for (let i = 0; i < 3; i++) {
            await this._conn.sendCommand(CMD.RDID1 + i);
            ids.push((await this._conn.readData(1))[0]);
        }
        return ids;
    }

    /**
     * Send a raw command (escape hatch).
     * @param {number} command
     * @param {Buffer|number[]} [params=[]]
     */
    async sendCommand(command, params = []) {
        await this._ready;
        await this._conn.sendCommand(command, params);
    }
};

module.exports = {
    MipiTftMinimal, MipiTftFullOps, color565, PixelFormat,
    BLACK, WHITE, RED, GREEN, BLUE, YELLOW, CYAN, MAGENTA,
};
