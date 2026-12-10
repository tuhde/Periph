'use strict';

/**
 * Shared drawing code of the e-paper display drivers.
 *
 * `EpdPixel` (`clear`, `setPixel`) and `EpdDraw` (`getPixel`, `drawLine`, `drawRect`, `blit`) implement the
 * framebuffer for the 1 bit per pixel drivers: row-major, MSB first, 1 = white, plus an optional red plane
 * that is allocated on the first red pixel. A driver mixes them into its classes with `mixin()` and provides
 * the fields `_width`, `_height`, `_rowBytes`, `_size`, `_bw` and `_red`. Drivers whose framebuffer differs
 * (several planes, inverted planes, more colours) define their own `clear`, `setPixel` or `getPixel`; the
 * line, rectangle and bitmap code is the same for every driver because it only calls `setPixel`.
 */

const BLACK = 0;
const WHITE = 1;
const RED = 2;

/** `clear` and `setPixel` for a black/white plane plus an optional red plane. */
const EpdPixel = {

    /**
     * Fill the framebuffers with one colour. The panel is unchanged until show().
     * @param {number} [color=WHITE] - WHITE, BLACK or RED.
     */
    clear(color = WHITE) {
        this._bw.fill(color === WHITE ? 0xFF : 0x00);
        if (color === RED) {
            this._red = Buffer.alloc(this._size, 0xFF);
        } else if (this._red !== null) {
            this._red.fill(0);
        }
    },

    /**
     * Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
     * The red plane is allocated on the first RED pixel.
     * @param {number} x - Column, 0 <= x < width.
     * @param {number} y - Row, 0 <= y < height.
     * @param {number} [color=BLACK] - BLACK, WHITE or RED.
     */
    setPixel(x, y, color = BLACK) {
        if (x < 0 || y < 0 || x >= this._width || y >= this._height) return;
        const index = y * this._rowBytes + (x >> 3);
        const mask = 0x80 >> (x & 7);
        if (color === WHITE) this._bw[index] |= mask;
        else this._bw[index] &= ~mask & 0xFF;
        if (color === RED) {
            if (this._red === null) this._red = Buffer.alloc(this._size);
            this._red[index] |= mask;
        } else if (this._red !== null) {
            this._red[index] &= ~mask & 0xFF;
        }
    },
};

/** `getPixel`, `drawLine`, `drawRect` and `blit` on top of `setPixel`. */
const EpdDraw = {

    /**
     * Colour of one framebuffer pixel.
     * @param {number} x - Column.
     * @param {number} y - Row.
     * @returns {number} BLACK, WHITE or RED (BLACK when out of range).
     */
    getPixel(x, y) {
        if (x < 0 || y < 0 || x >= this._width || y >= this._height) return BLACK;
        const index = y * this._rowBytes + (x >> 3);
        const mask = 0x80 >> (x & 7);
        if (this._red !== null && (this._red[index] & mask)) return RED;
        return (this._bw[index] & mask) ? WHITE : BLACK;
    },

    /**
     * Bresenham line into the framebuffer.
     * @param {number} x0 - Start column.
     * @param {number} y0 - Start row.
     * @param {number} x1 - End column.
     * @param {number} y1 - End row.
     * @param {number} [color=BLACK] - BLACK, WHITE or RED.
     */
    drawLine(x0, y0, x1, y1, color = BLACK) {
        const dx = Math.abs(x1 - x0);
        const dy = -Math.abs(y1 - y0);
        const sx = x0 < x1 ? 1 : -1;
        const sy = y0 < y1 ? 1 : -1;
        let err = dx + dy;
        for (;;) {
            this.setPixel(x0, y0, color);
            if (x0 === x1 && y0 === y1) break;
            const e2 = 2 * err;
            if (e2 >= dy) { err += dy; x0 += sx; }
            if (e2 <= dx) { err += dx; y0 += sy; }
        }
    },

    /**
     * Rectangle outline or filled rectangle into the framebuffer.
     * @param {number} x - Left column.
     * @param {number} y - Top row.
     * @param {number} w - Width in pixels.
     * @param {number} h - Height in pixels.
     * @param {number} [color=BLACK] - BLACK, WHITE or RED.
     * @param {boolean} [fill=false] - true fills the rectangle.
     */
    drawRect(x, y, w, h, color = BLACK, fill = false) {
        if (w <= 0 || h <= 0) return;
        if (fill) {
            for (let j = 0; j < h; j++) {
                for (let i = 0; i < w; i++) this.setPixel(x + i, y + j, color);
            }
            return;
        }
        this.drawLine(x, y, x + w - 1, y, color);
        this.drawLine(x, y + h - 1, x + w - 1, y + h - 1, color);
        this.drawLine(x, y, x, y + h - 1, color);
        this.drawLine(x + w - 1, y, x + w - 1, y + h - 1, color);
    },

    /**
     * Copy a 1-bit-per-pixel bitmap into the framebuffer. Row-major, MSB-first,
     * rows padded to whole bytes. Set bits are drawn in color, clear bits leave
     * the framebuffer unchanged.
     * @param {number} x - Left column.
     * @param {number} y - Top row.
     * @param {Buffer|Uint8Array|number[]} data - Bitmap bytes.
     * @param {number} w - Bitmap width in pixels.
     * @param {number} h - Bitmap height in pixels.
     * @param {number} [color=BLACK] - BLACK, WHITE or RED.
     */
    blit(x, y, data, w, h, color = BLACK) {
        if (w <= 0 || h <= 0) return;
        const rowBytes = Math.ceil(w / 8);
        for (let j = 0; j < h; j++) {
            for (let i = 0; i < w; i++) {
                if (data[j * rowBytes + (i >> 3)] & (0x80 >> (i & 7))) this.setPixel(x + i, y + j, color);
            }
        }
    },
};

/**
 * Copy the methods of the given mixins onto a class prototype (own methods of the class win: call this
 * only for methods the class does not define itself).
 * @param {Function} cls - Target class.
 * @param {...object} mixins - EpdPixel and/or EpdDraw.
 * @returns {Function} cls.
 */
function mixin(cls, ...mixins) {
    for (const m of mixins) {
        for (const name of Object.keys(m)) {
            if (!Object.prototype.hasOwnProperty.call(cls.prototype, name)) cls.prototype[name] = m[name];
        }
    }
    return cls;
}

module.exports = { EpdPixel, EpdDraw, mixin };
