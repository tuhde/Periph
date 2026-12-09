'use strict';

const BLACK = 0;
const WHITE = 1;
const RED = 2;

const MODE_COLOR = 0;
const MODE_BW = 1;

const _CMD_DRIVER_OUTPUT = 0x01;
const _CMD_GATE_VOLTAGE = 0x03;
const _CMD_SOURCE_VOLTAGE = 0x04;
const _CMD_SOFT_START = 0x0C;
const _CMD_DEEP_SLEEP = 0x10;
const _CMD_DATA_ENTRY = 0x11;
const _CMD_SW_RESET = 0x12;
const _CMD_TEMP_SENSOR = 0x18;
const _CMD_WRITE_TEMP = 0x1A;
const _CMD_ACTIVATE = 0x20;
const _CMD_UPDATE_CTRL2 = 0x22;
const _CMD_RAM_BW = 0x24;
const _CMD_RAM_RED = 0x26;
const _CMD_VCOM = 0x2C;
const _CMD_LUT = 0x32;
const _CMD_BORDER = 0x3C;
const _CMD_RAM_X = 0x44;
const _CMD_RAM_Y = 0x45;
const _CMD_COUNTER_X = 0x4E;
const _CMD_COUNTER_Y = 0x4F;

const MAX_WIDTH = 960;
const MAX_HEIGHT = 680;

const _clamp = (v, lo, hi) => Math.max(lo, Math.min(hi, v));
// round half up for the non-negative voltage step counts
const _round = (v) => Math.floor(v + 0.5);

function _reverseBits(v) {
    v = ((v & 0xF0) >> 4) | ((v & 0x0F) << 4);
    v = ((v & 0xCC) >> 2) | ((v & 0x33) << 2);
    return ((v & 0xAA) >> 1) | ((v & 0x55) << 1);
}

function _vshCode(volts) {
    const v = _clamp(volts, 2.4, 17.0);
    if (v < 8.9) return 0x8E + _round((Math.min(v, 8.8) - 2.4) / 0.1);
    return 0x23 + _round((Math.max(v, 9.0) - 9.0) / 0.2);
}

/**
 * SSD1677 black/white/red e-paper controller — minimal interface.
 *
 * Drives an electrophoretic panel of up to 960 source x 680 gate outputs
 * (default 800 x 480). The
 * driver keeps the picture in framebuffers and sends it on show(), which writes
 * both RAM planes and runs a full update (0x22 + 0x20) with the OTP waveform.
 * show() resolves when BUSY is low again (several seconds, longer for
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
 * @param {number} [options.width=800] - Pixels per row, a multiple of 8, 8..960.
 * @param {number} [options.height=480] - Rows, 1..680.
 * @param {number|null} [options.busyTimeoutMs=60000] - Limit for every BUSY wait in
 *   milliseconds, or null for no limit.
 * @throws {RangeError} If width or height is out of range.
 */
class SSD1677Minimal {
    constructor(connection, { width = 800, height = 480, busyTimeoutMs = 60000 } = {}) {
        if (!Number.isInteger(width) || width < 8 || width > MAX_WIDTH || width % 8 !== 0) {
            throw new RangeError(`width must be a multiple of 8 in 8..${MAX_WIDTH}`);
        }
        if (!Number.isInteger(height) || height < 1 || height > MAX_HEIGHT) {
            throw new RangeError(`height must be in 1..${MAX_HEIGHT}`);
        }
        this._conn = connection;
        this._width = width;
        this._height = height;
        this._timeout = busyTimeoutMs;
        this._rowBytes = width / 8;
        this._size = this._rowBytes * height;
        this._bw = Buffer.alloc(this._size, 0xFF);
        this._red = null;
        this._mode = MODE_COLOR;
        this._userLut = false;
        this._flipH = false;
        this._flipV = false;
        this._gateScan = 0;
        this._asleep = false;
        this._ready = this._initSequence();
        this._ready.catch(() => {}); // surfaced through ready() and the first awaited call
    }

    /** @returns {number} Panel width in pixels. */
    get width() { return this._width; }

    /** @returns {number} Panel height in pixels. */
    get height() { return this._height; }

    /**
     * Resolves when initialisation has finished; rejects if it failed.
     * @returns {Promise<void>}
     */
    ready() { return this._ready; }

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
    }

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
    }

    /**
     * Write both planes to the controller RAM and run a full display update.
     * A sleeping controller is woken (hardware reset + initialisation) first.
     * @returns {Promise<void>}
     * @throws {Error} If a BUSY wait exceeds busyTimeoutMs.
     */
    async show() {
        await this._ready;
        if (this._asleep) await this._wake();
        await this._writeWindow(0, this._rowBytes - 1, 0, this._height - 1);
        await this._update();
    }

    /**
     * Enter deep sleep (the controller RAM is lost). Only a hardware reset restores
     * communication; show() and Full.wake() do that. The panel keeps its image.
     * @returns {Promise<void>}
     */
    async sleep() {
        await this._ready;
        await this._deepSleep();
    }

    // -- internals --------------------------------------------------------

    async _command(command, data = []) {
        await this._conn.sendCommand(command, data, true);
    }

    async _waitReady(timeoutMs = this._timeout) {
        if (!(await this._conn.waitBusy(true, timeoutMs))) {
            throw new Error(`SSD1677: BUSY did not go low within ${timeoutMs} ms`);
        }
    }

    async _initSequence() {
        if (typeof this._conn.ready === 'function') await this._conn.ready();
        await this._conn.delayMs(10);
        await this._conn.reset();
        await this._waitReady();
        await this._command(_CMD_SW_RESET);
        await this._waitReady();
        await this._conn.delayMs(10);
        await this._writeDriverOutput();
        await this._writeDataEntry();
        await this._setWindow(0, this._rowBytes - 1, 0, this._height - 1);
        await this._command(_CMD_BORDER, [0x05]);
        await this._command(_CMD_TEMP_SENSOR, [0x80]);
        await this._command(_CMD_SOFT_START, [0xAE, 0xC7, 0xC3, 0xC0, 0x40]);
        await this._setCounters(0, 0);
        await this._waitReady();
    }

    async _wake() {
        this._asleep = false;
        this._userLut = false; // the waveform registers do not survive the reset
        await this._initSequence();
    }

    async _deepSleep() {
        // BUSY stays high until the next hardware reset, so there is no wait here
        await this._command(_CMD_DEEP_SLEEP, [0x03]);
        this._asleep = true;
    }

    async _writeDriverOutput() {
        const last = this._height - 1;
        await this._command(_CMD_DRIVER_OUTPUT, [last & 0xFF, last >> 8, this._gateScan]);
    }

    async _writeDataEntry() {
        // AM = 0 (X first); ID1/ID0 = Y/X increment, cleared when mirrored
        let mode = 0x03;
        if (this._flipH) mode &= ~0x01;
        if (this._flipV) mode &= ~0x02;
        await this._command(_CMD_DATA_ENTRY, [mode]);
    }

    // X addresses are pixels: the first pixel of the byte, or the last one when mirrored
    _xStart(columnByte) { return this._flipH ? this._width - 1 - 8 * columnByte : 8 * columnByte; }

    _xEnd(columnByte) { return this._flipH ? this._width - 1 - (8 * columnByte + 7) : 8 * columnByte + 7; }

    _ramY(row) { return this._flipV ? this._height - 1 - row : row; }

    async _setWindow(bx0, bx1, y0, y1) {
        const ys = this._ramY(y0);
        const ye = this._ramY(y1);
        const xs = this._xStart(bx0);
        const xe = this._xEnd(bx1);
        await this._command(_CMD_RAM_X, [xs & 0xFF, xs >> 8, xe & 0xFF, xe >> 8]);
        await this._command(_CMD_RAM_Y, [ys & 0xFF, ys >> 8, ye & 0xFF, ye >> 8]);
    }

    async _setCounters(columnByte, row) {
        const y = this._ramY(row);
        const x = this._xStart(columnByte);
        await this._command(_CMD_COUNTER_X, [x & 0xFF, x >> 8]);
        await this._command(_CMD_COUNTER_Y, [y & 0xFF, y >> 8]);
    }

    // The window's bytes of one plane, always as a copy.
    _windowBytes(plane, bx0, bx1, y0, y1) {
        const count = bx1 - bx0 + 1;
        const out = Buffer.alloc(count * (y1 - y0 + 1));
        if (plane === null) return out;
        for (let row = y0; row <= y1; row++) {
            const start = row * this._rowBytes + bx0;
            plane.copy(out, (row - y0) * count, start, start + count);
        }
        if (this._flipH) {
            // X decrement mirrors the byte order only; the 8 pixels of a byte are mirrored here
            for (let i = 0; i < out.length; i++) out[i] = _reverseBits(out[i]);
        }
        return out;
    }

    async _writeWindow(bx0, bx1, y0, y1) {
        for (const [command, plane] of [[_CMD_RAM_BW, this._bw], [_CMD_RAM_RED, this._red]]) {
            await this._setCounters(bx0, y0);
            await this._command(command, this._windowBytes(plane, bx0, bx1, y0, y1));
        }
    }

    _updateSequence() {
        // 0xF7 / 0xFF load temperature and OTP waveform; 0xC7 / 0xCF display only
        // and therefore keep a user waveform
        if (this._userLut) return this._mode === MODE_BW ? 0xCF : 0xC7;
        return this._mode === MODE_BW ? 0xFF : 0xF7;
    }

    async _update() {
        await this._command(_CMD_UPDATE_CTRL2, [this._updateSequence()]);
        await this._command(_CMD_ACTIVATE);
        await this._waitReady();
    }
}

/**
 * SSD1677 black/white/red e-paper controller — full interface.
 *
 * Extends SSD1677Minimal with drawing helpers, RAM-window updates, update mode,
 * mirroring and gate scan order, gate/source/VCOM voltages, border, soft start,
 * temperature sensor, a user waveform and a raw command.
 */
class SSD1677Full extends SSD1677Minimal {
    // -- framebuffer ------------------------------------------------------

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
    }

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
    }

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
    }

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
    }

    // -- updates ----------------------------------------------------------

    /**
     * Write only the RAM window covering a region, then run a full update. x and w
     * are widened to whole 8-pixel columns and the region is clipped to the panel.
     * Saves SPI time, not refresh time; call show() once first.
     * @param {number} x - Left column.
     * @param {number} y - Top row.
     * @param {number} w - Width in pixels.
     * @param {number} h - Height in pixels.
     * @returns {Promise<void>}
     * @throws {RangeError} If the region is empty or outside the panel.
     */
    async showRegion(x, y, w, h) {
        if (w <= 0 || h <= 0) throw new RangeError('empty window');
        if (x < 0) { w += x; x = 0; }
        if (y < 0) { h += y; y = 0; }
        if (x >= this._width || y >= this._height || w <= 0 || h <= 0) {
            throw new RangeError('window outside the panel');
        }
        const bx0 = x >> 3;
        const bx1 = Math.min(x + w - 1, this._width - 1) >> 3;
        const y1 = Math.min(y + h - 1, this._height - 1);
        await this._ready;
        if (this._asleep) await this._wake();
        await this._setWindow(bx0, bx1, y, y1);
        await this._writeWindow(bx0, bx1, y, y1);
        await this._setWindow(0, this._rowBytes - 1, 0, this._height - 1);
        await this._update();
    }

    /**
     * Run the display update again from the current RAM, without writing it.
     * After sleep(false) the RAM content is undefined: use show().
     * @returns {Promise<void>}
     */
    async refresh() {
        await this._ready;
        if (this._asleep) await this._wake();
        await this._update();
    }

    /**
     * Select the waveform kind used by subsequent updates.
     * @param {number} mode - MODE_COLOR (default, three-colour) or MODE_BW (black/white).
     */
    setUpdateMode(mode) {
        this._mode = mode === MODE_BW ? MODE_BW : MODE_COLOR;
    }

    /**
     * Hardware reset and initialisation (exit from deep sleep). The framebuffers,
     * update mode, flip and gate scan order are kept; other settings return to
     * the initialisation values.
     * @returns {Promise<void>}
     */
    async wake() {
        await this._ready;
        await this._wake();
    }

    /**
     * Enter deep sleep (command 0x10 0x03; the controller RAM is lost, the framebuffers are not).
     * @returns {Promise<void>}
     */
    async sleep() {
        await this._ready;
        await this._deepSleep();
    }

    /**
     * Wait for BUSY to go low.
     * @param {number|null} [timeoutMs] - Limit in milliseconds, null for no limit;
     *   the constructor's busyTimeoutMs when omitted.
     * @returns {Promise<void>}
     * @throws {Error} If BUSY stays high longer than the limit.
     */
    async waitBusy(timeoutMs = this._timeout) {
        await this._ready;
        await this._waitReady(timeoutMs);
    }

    // -- settings ---------------------------------------------------------

    /**
     * Mirror the picture; takes effect with the next show(). The data-entry
     * direction and RAM window change, the framebuffer does not.
     * @param {boolean} horizontal - Mirror left/right.
     * @param {boolean} vertical - Mirror top/bottom.
     * @returns {Promise<void>}
     */
    async setFlip(horizontal, vertical) {
        await this._ready;
        this._flipH = !!horizontal;
        this._flipV = !!vertical;
        await this._writeDataEntry();
        await this._setWindow(0, this._rowBytes - 1, 0, this._height - 1);
        await this._setCounters(0, 0);
    }

    /**
     * Gate scan order (driver output control B[2:0]; TB is always 0).
     * @param {boolean} gd - First output gate line (G1 instead of G0).
     * @param {boolean} sm - Interlaced scan order.
     * @returns {Promise<void>}
     */
    async setGateScan(gd, sm) {
        await this._ready;
        this._gateScan = (gd ? 0x04 : 0) | (sm ? 0x02 : 0);
        await this._writeDriverOutput();
    }

    /**
     * Gate driving voltage VGH.
     * @param {number} volts - 12.0..20.0 V in 0.5 V steps (clamped).
     * @returns {Promise<void>}
     */
    async setGateVoltage(volts) {
        await this._ready;
        await this._command(_CMD_GATE_VOLTAGE, [0x07 + _round((_clamp(volts, 12.0, 20.0) - 12.0) / 0.5)]);
    }

    /**
     * Source driving voltages.
     * @param {number} vsh1 - 9.0..17.0 V in 0.2 V steps (clamped), >= vsh2.
     * @param {number} vsh2 - 2.4..17.0 V (0.1 V steps up to 8.8 V, 0.2 V from 9.0 V).
     * @param {number} vsl - -9.0..-17.0 V in 0.5 V steps (clamped).
     * @returns {Promise<void>}
     * @throws {RangeError} If vsh1 is lower than vsh2.
     */
    async setSourceVoltage(vsh1, vsh2, vsl) {
        if (vsh1 < vsh2) throw new RangeError('vsh1 must not be lower than vsh2');
        await this._ready;
        const code = 0x1A + 2 * _round((-9.0 - _clamp(vsl, -17.0, -9.0)) / 0.5);
        const vsh1Code = 0x23 + _round((_clamp(vsh1, 9.0, 17.0) - 9.0) / 0.2);
        await this._command(_CMD_SOURCE_VOLTAGE, [vsh1Code, _vshCode(vsh2), code]);
    }

    /**
     * VCOM voltage.
     * @param {number} volts - -0.2..-4.0 V in 0.1 V steps (clamped).
     * @returns {Promise<void>}
     */
    async setVcom(volts) {
        await this._ready;
        await this._command(_CMD_VCOM, [0x08 + 4 * _round((-0.2 - _clamp(volts, -4.0, -0.2)) / 0.1)]);
    }

    /**
     * Border waveform control (command 0x3C).
     * @param {number} value - Raw register byte (0x05 after initialisation).
     * @returns {Promise<void>}
     */
    async setBorder(value) {
        await this._ready;
        await this._command(_CMD_BORDER, [value & 0xFF]);
    }

    /**
     * Booster soft start (command 0x0C, five bytes).
     * @param {number} a - First byte (0xAE after initialisation).
     * @param {number} b - Second byte (0xC7).
     * @param {number} c - Third byte (0xC3).
     * @param {number} d - Fourth byte (0xC0).
     * @param {number} e - Fifth byte (0x40 level 1, 0x80 level 2).
     * @returns {Promise<void>}
     */
    async setSoftStart(a, b, c, d, e) {
        await this._ready;
        await this._command(_CMD_SOFT_START, [a, b, c, d, e]);
    }

    /**
     * Select the temperature sensor used for the waveform lookup.
     * @param {boolean} internal - true for the on-chip sensor, false for an external I2C sensor.
     * @returns {Promise<void>}
     */
    async setTemperatureSensor(internal) {
        await this._ready;
        await this._command(_CMD_TEMP_SENSOR, [internal ? 0x80 : 0x48]);
    }

    /**
     * Write the temperature register (12 bit, 1/16 °C).
     * @param {number} celsius - -128.0..127.9375 °C (clamped).
     * @returns {Promise<void>}
     */
    async writeTemperature(celsius) {
        await this._ready;
        const value = (Math.floor(_clamp(celsius, -128.0, 127.9375) * 16 + 2048.5) - 2048) & 0xFFF;
        await this._command(_CMD_WRITE_TEMP, [(value >> 4) & 0xFF, (value & 0x0F) << 4]);
    }

    /**
     * Load a user waveform. Subsequent updates use the display-only sequence
     * (0xC7 / 0xCF), which keeps it; wake() returns to the OTP waveform.
     * @param {Buffer|Uint8Array|number[]} lut - 105 bytes (waveform setting), or 110
     *   bytes, where the last five set VGH, VSH1, VSH2, VSL and VCOM.
     * @returns {Promise<void>}
     * @throws {RangeError} If lut has another length.
     */
    async writeLut(lut) {
        if (lut.length !== 105 && lut.length !== 110) throw new RangeError('lut must be 105 or 110 bytes');
        const bytes = Buffer.from(lut);
        await this._ready;
        await this._command(_CMD_LUT, bytes.subarray(0, 105));
        if (bytes.length === 110) {
            await this._command(_CMD_GATE_VOLTAGE, bytes.subarray(105, 106));
            await this._command(_CMD_SOURCE_VOLTAGE, bytes.subarray(106, 109));
            await this._command(_CMD_VCOM, bytes.subarray(109, 110));
        }
        this._userLut = true;
    }

    /**
     * Send a raw command and parameters (escape hatch); no BUSY wait.
     * @param {number} command - Command byte.
     * @param {Buffer|Uint8Array|number[]} [data=[]] - Parameter bytes.
     * @returns {Promise<void>}
     */
    async sendCommand(command, data = []) {
        await this._ready;
        await this._command(command, data);
    }
}

module.exports = { SSD1677Minimal, SSD1677Full, BLACK, WHITE, RED, MODE_COLOR, MODE_BW };
