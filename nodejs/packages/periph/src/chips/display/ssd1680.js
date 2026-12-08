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
const _CMD_UPDATE_CTRL1 = 0x21;
const _CMD_UPDATE_CTRL2 = 0x22;
const _CMD_RAM_BW = 0x24;
const _CMD_RAM_RED = 0x26;
const _CMD_VCOM = 0x2C;
const _CMD_LUT = 0x32;
const _CMD_BORDER = 0x3C;
const _CMD_END_OPTION = 0x3F;
const _CMD_RAM_X = 0x44;
const _CMD_RAM_Y = 0x45;
const _CMD_COUNTER_X = 0x4E;
const _CMD_COUNTER_Y = 0x4F;

const MAX_WIDTH = 176;
const MAX_HEIGHT = 296;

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
 * SSD1680 black/white/red e-paper controller — minimal interface.
 *
 * Drives an electrophoretic panel of up to 176 source x 296 gate outputs. The
 * driver keeps the picture in framebuffers and sends it on show(), which writes
 * both RAM planes and runs a full update (0x22 + 0x20) with the OTP waveform.
 * show() resolves when BUSY is low again (several seconds, about 15 s for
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
 * @param {number} [options.width=176] - Pixels per row, a multiple of 8, 8..176.
 * @param {number} [options.height=296] - Rows, 1..296 (264 for the 2.7inch e-Paper (B) V2).
 * @param {number|null} [options.busyTimeoutMs=30000] - Limit for every BUSY wait in
 *   milliseconds, or null for no limit.
 * @throws {RangeError} If width or height is out of range.
 */
class SSD1680Minimal {
    constructor(connection, { width = MAX_WIDTH, height = MAX_HEIGHT, busyTimeoutMs = 30000 } = {}) {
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
     * Enter deep sleep mode 1 (RAM retained). Only a hardware reset restores
     * communication; show() and Full.wake() do that. The panel keeps its image.
     * @returns {Promise<void>}
     */
    async sleep() {
        await this._ready;
        await this._deepSleep(0x01);
    }

    // -- internals --------------------------------------------------------

    async _command(command, data = []) {
        await this._conn.sendCommand(command, data, true);
    }

    async _waitReady(timeoutMs = this._timeout) {
        if (!(await this._conn.waitBusy(true, timeoutMs))) {
            throw new Error(`SSD1680: BUSY did not go low within ${timeoutMs} ms`);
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
        await this._command(_CMD_SOFT_START, [0x8B, 0x9C, 0x96, 0x0F]);
        await this._setCounters(0, 0);
        await this._waitReady();
    }

    async _wake() {
        this._asleep = false;
        this._userLut = false; // the waveform registers do not survive the reset
        await this._initSequence();
    }

    async _deepSleep(mode) {
        // BUSY stays high until the next hardware reset, so there is no wait here
        await this._command(_CMD_DEEP_SLEEP, [mode]);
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

    _ramX(columnByte) { return this._flipH ? this._rowBytes - 1 - columnByte : columnByte; }

    _ramY(row) { return this._flipV ? this._height - 1 - row : row; }

    async _setWindow(bx0, bx1, y0, y1) {
        const ys = this._ramY(y0);
        const ye = this._ramY(y1);
        await this._command(_CMD_RAM_X, [this._ramX(bx0), this._ramX(bx1)]);
        await this._command(_CMD_RAM_Y, [ys & 0xFF, ys >> 8, ye & 0xFF, ye >> 8]);
    }

    async _setCounters(columnByte, row) {
        const y = this._ramY(row);
        await this._command(_CMD_COUNTER_X, [this._ramX(columnByte)]);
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

module.exports = { SSD1680Minimal, BLACK, WHITE, RED, MODE_COLOR, MODE_BW };
