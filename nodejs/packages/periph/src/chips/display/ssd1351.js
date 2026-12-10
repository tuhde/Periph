'use strict';

const WIDTH = 128;
const HEIGHT = 128;
const BUFFER_SIZE = WIDTH * HEIGHT * 2;

const BLACK = 0x0000;
const WHITE = 0xFFFF;
const RED = 0xF800;
const GREEN = 0x07E0;
const BLUE = 0x001F;
const YELLOW = 0xFFE0;
const CYAN = 0x07FF;
const MAGENTA = 0xF81F;

const MODE_OFF = 0;
const MODE_ON = 1;
const MODE_NORMAL = 2;
const MODE_INVERSE = 3;

const _CMD_COLUMN = 0x15;
const _CMD_ROW = 0x75;
const _CMD_WRITE_RAM = 0x5C;
const _CMD_REMAP = 0xA0;
const _CMD_START_LINE = 0xA1;
const _CMD_OFFSET = 0xA2;
const _CMD_MODE = 0xA4;
const _CMD_MODE_NORMAL = 0xA6;
const _CMD_FUNCTION = 0xAB;
const _CMD_DISPLAY_OFF = 0xAE;
const _CMD_DISPLAY_ON = 0xAF;
const _CMD_PHASE = 0xB1;
const _CMD_CLOCK = 0xB3;
const _CMD_VSL = 0xB4;
const _CMD_GPIO = 0xB5;
const _CMD_PRECHARGE2 = 0xB6;
const _CMD_GRAY_TABLE = 0xB8;
const _CMD_GRAY_LINEAR = 0xB9;
const _CMD_PRECHARGE_V = 0xBB;
const _CMD_VCOMH = 0xBE;
const _CMD_CONTRAST = 0xC1;
const _CMD_MASTER = 0xC7;
const _CMD_MUX = 0xCA;
const _CMD_LOCK = 0xFD;
const _CMD_SCROLL_SETUP = 0x96;
const _CMD_SCROLL_STOP = 0x9E;
const _CMD_SCROLL_START = 0x9F;

/**
 * Pack 8-bit R, G, B into an RGB565 value.
 * @param {number} r - Red 0..255.
 * @param {number} g - Green 0..255.
 * @param {number} b - Blue 0..255.
 * @returns {number} RGB565.
 */
function rgb(r, g, b) {
    return ((r & 0xF8) << 8) | ((g & 0xFC) << 3) | ((b & 0xFF) >> 3);
}

/**
 * SSD1351 128 x 128 RGB OLED controller — minimal interface.
 *
 * Drives a 128 x 128 (or 128 x 96) 65k-colour OLED module over 4-wire SPI. The
 * picture is kept in a width x height RGB565 framebuffer (32 768 bytes at
 * 128 x 128, high byte first) and sent to the display RAM by show().
 *
 * The connection is a DisplayConnection (see specs/transport_display.md) with
 * no BUSY pin. Unlike the SSD1331, the SSD1351 takes command parameters with
 * D/C# high, so the driver sends `sendCommand(cmd, params)` and writes RAM as
 * `sendCommand(0x5C, pixels)`. After reset the commands 0xA2, 0xB1, 0xB3,
 * 0xBB and 0xBE are locked; the initialisation unlocks them with 0xFD 0xB1.
 *
 * The constructor starts the initialisation sequence; every method waits for
 * it, and `ready()` resolves (or rejects) when it is done.
 *
 * @param {object} connection - A DisplayConnection (SIMPLEX wiring, no BUSY pin).
 * @param {number} [width=128] - Visible columns, 1..128.
 * @param {number} [height=128] - Visible rows, 16..128 (96 for the 1.27inch module).
 * @param {number} [remap=0x44] - Re-map / colour depth byte (65k, colour sequence swapped).
 * @throws {RangeError} If width or height is out of range.
 */
class SSD1351Minimal {
    constructor(connection, width = WIDTH, height = HEIGHT, remap = 0x44) {
        if (!(width >= 1 && width <= 128)) throw new RangeError('width must be 1..128');
        if (!(height >= 16 && height <= 128)) throw new RangeError('height must be 16..128');
        this._conn = connection;
        this._width = width;
        this._height = height;
        this._remap = remap & 0xFF;
        this._deep = false;
        this._fb = Buffer.alloc(width * height * 2);
        this._ready = this._initSequence();
        this._ready.catch(() => {}); // surfaced through ready() and the first awaited call
    }

    /** @returns {number} Visible columns of the framebuffer. */
    get width() { return this._width; }

    /** @returns {number} Visible rows of the framebuffer. */
    get height() { return this._height; }

    /**
     * Resolves when initialisation has finished; rejects if it failed.
     * @returns {Promise<void>}
     */
    ready() { return this._ready; }

    /**
     * Fill the framebuffer with one colour. The display is unchanged until show().
     * @param {number} [color=BLACK] - RGB565 colour.
     */
    clear(color = BLACK) {
        const hi = (color >> 8) & 0xFF;
        const lo = color & 0xFF;
        for (let i = 0; i < this._fb.length; i += 2) {
            this._fb[i] = hi;
            this._fb[i + 1] = lo;
        }
    }

    /**
     * Set one framebuffer pixel. Out-of-range coordinates are ignored.
     * @param {number} x - Column 0..width - 1.
     * @param {number} y - Row 0..height - 1.
     * @param {number} [color=WHITE] - RGB565 colour.
     */
    setPixel(x, y, color = WHITE) {
        if (x < 0 || y < 0 || x >= this._width || y >= this._height) return;
        const i = (y * this._width + x) * 2;
        this._fb[i] = (color >> 8) & 0xFF;
        this._fb[i + 1] = color & 0xFF;
    }

    /**
     * Send the whole framebuffer to the display RAM: the column and row
     * windows, then one Write RAM (0x5C) command with the whole framebuffer.
     * @returns {Promise<void>}
     */
    async show() {
        await this._ready;
        await this._window(0, 0, this._width - 1, this._height - 1);
        await this._conn.sendCommand(_CMD_WRITE_RAM, this._fb);
    }

    /** Switch the display on (0xAF); the RAM content is shown. @returns {Promise<void>} */
    async displayOn() { await this._ready; await this._cmd(_CMD_DISPLAY_ON); }

    /** Switch the display off (0xAE); the RAM content is kept. @returns {Promise<void>} */
    async displayOff() { await this._ready; await this._cmd(_CMD_DISPLAY_OFF); }

    // ---- internals ------------------------------------------------------------------------

    async _cmd(command, params = []) {
        await this._conn.sendCommand(command & 0xFF, Buffer.from(params));
    }

    async _window(x0, y0, x1, y1) {
        await this._cmd(_CMD_COLUMN, [x0, x1]);
        await this._cmd(_CMD_ROW, [y0, y1]);
    }

    async _initSequence() {
        if (typeof this._conn.ready === 'function') await this._conn.ready();
        await this._conn.reset();
        await this._conn.delayMs(100);
        await this._cmd(_CMD_LOCK, [0x12]);
        await this._cmd(_CMD_LOCK, [0xB1]);
        await this._cmd(_CMD_DISPLAY_OFF);
        await this._cmd(_CMD_MUX, [this._height - 1]);
        await this._cmd(_CMD_START_LINE, [0x00]);
        await this._cmd(_CMD_OFFSET, [0x00]);
        await this._cmd(_CMD_REMAP, [this._remap]);
        await this._cmd(_CMD_GRAY_LINEAR);
        await this._cmd(_CMD_CONTRAST, [0x8A, 0x51, 0x8A]);
        await this._cmd(_CMD_MASTER, [0x0F]);
        await this._cmd(_CMD_MODE_NORMAL);
        await this._window(0, 0, 127, 127);
        const zeros = Buffer.alloc(2048);
        await this._conn.sendCommand(_CMD_WRITE_RAM, zeros);
        for (let i = 1; i < 16; i++) await this._conn.sendData(zeros);
        await this._cmd(_CMD_DISPLAY_ON);
        await this._conn.delayMs(200);
    }
}

/**
 * SSD1351 128 x 128 RGB OLED controller — full interface.
 *
 * Extends SSD1351Minimal with software drawing into the framebuffer (the chip
 * has no drawing engine), partial transfers, per-colour and master contrast,
 * display mode, re-map / flip / colour order, start line, offset, MUX ratio,
 * clock, phase length, pre-charge, VCOMH, gray scale table, VSL source, VDD
 * regulator, GPIO, command lock, hardware horizontal scrolling and sleep.
 */
class SSD1351Full extends SSD1351Minimal {
    // ---- framebuffer ----------------------------------------------------------------------

    /**
     * RGB565 colour of one framebuffer pixel (0 when out of range).
     * @param {number} x - Column.
     * @param {number} y - Row.
     * @returns {number} RGB565.
     */
    getPixel(x, y) {
        if (x < 0 || y < 0 || x >= this._width || y >= this._height) return 0;
        const i = (y * this._width + x) * 2;
        return (this._fb[i] << 8) | this._fb[i + 1];
    }

    /**
     * Set the whole framebuffer to one colour (same as clear(color)).
     * @param {number} color - RGB565 colour.
     */
    fill(color) { this.clear(color); }

    /**
     * Bresenham line into the framebuffer.
     * @param {number} x0 - Start column.
     * @param {number} y0 - Start row.
     * @param {number} x1 - End column.
     * @param {number} y1 - End row.
     * @param {number} [color=WHITE] - RGB565 colour.
     */
    drawLine(x0, y0, x1, y1, color = WHITE) {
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
     * @param {number} [color=WHITE] - RGB565 colour.
     * @param {boolean} [fill=false] - Fill the rectangle.
     */
    drawRect(x, y, w, h, color = WHITE, fill = false) {
        if (w <= 0 || h <= 0) return;
        for (let j = 0; j < h; j++) {
            for (let i = 0; i < w; i++) {
                if (fill || i === 0 || j === 0 || i === w - 1 || j === h - 1) this.setPixel(x + i, y + j, color);
            }
        }
    }

    /**
     * Copy an RGB565 bitmap into the framebuffer.
     * @param {number} x - Left column.
     * @param {number} y - Top row.
     * @param {Buffer|number[]} data - Two bytes per pixel (high byte first), row-major, w * h pixels.
     * @param {number} w - Bitmap width in pixels.
     * @param {number} h - Bitmap height in pixels.
     */
    blit(x, y, data, w, h) {
        for (let j = 0; j < h; j++) {
            for (let i = 0; i < w; i++) {
                const k = (j * w + i) * 2;
                this.setPixel(x + i, y + j, (data[k] << 8) | data[k + 1]);
            }
        }
    }

    /**
     * Send only a rectangle of the framebuffer (one window, one Write RAM).
     * @param {number} x - Left column.
     * @param {number} y - Top row.
     * @param {number} w - Width in pixels.
     * @param {number} h - Height in pixels; the region is clipped to the panel.
     * @returns {Promise<void>}
     */
    async showRegion(x, y, w, h) {
        await this._ready;
        if (x < 0) { w += x; x = 0; }
        if (y < 0) { h += y; y = 0; }
        w = Math.min(w, this._width - x);
        h = Math.min(h, this._height - y);
        if (w <= 0 || h <= 0) return;
        await this._window(x, y, x + w - 1, y + h - 1);
        const rows = [];
        for (let j = 0; j < h; j++) {
            const start = ((y + j) * this._width + x) * 2;
            rows.push(this._fb.subarray(start, start + w * 2));
        }
        await this._conn.sendCommand(_CMD_WRITE_RAM, Buffer.concat(rows));
    }

    // ---- settings -------------------------------------------------------------------------

    /**
     * Contrast currents of colour channels A, B, C (0xC1), each 0..255.
     * @returns {Promise<void>}
     */
    async setContrast(a, b, c) {
        await this._ready;
        await this._cmd(_CMD_CONTRAST, [a & 0xFF, b & 0xFF, c & 0xFF]);
    }

    /**
     * Master contrast (0xC7), n/16 for n = 1..16 (clamped).
     * @returns {Promise<void>}
     */
    async setMasterContrast(n) {
        await this._ready;
        await this._cmd(_CMD_MASTER, [Math.min(16, Math.max(1, n)) - 1]);
    }

    /**
     * Display mode: MODE_OFF (0xA4), MODE_ON (0xA5), MODE_NORMAL (0xA6) or MODE_INVERSE (0xA7).
     * @returns {Promise<void>}
     */
    async setDisplayMode(mode) { await this._ready; await this._cmd(_CMD_MODE + (mode & 3)); }

    /**
     * Raw re-map and colour depth byte (0xA0). The framebuffer layout assumes 65k and horizontal increment.
     * @returns {Promise<void>}
     */
    async setRemap(value) {
        await this._ready;
        this._remap = value & 0xFF;
        await this._cmd(_CMD_REMAP, [this._remap]);
    }

    /**
     * Mirror horizontally (column remap, bit 1) and/or vertically (COM scan reverse, bit 4).
     * @returns {Promise<void>}
     */
    async setFlip(horizontal, vertical) {
        let r = this._remap & ~0x12;
        if (horizontal) r |= 0x02;
        if (vertical) r |= 0x10;
        await this.setRemap(r);
    }

    /**
     * Colour sequence (remap bit 2): true = C -> B -> A (RGB565 words on RGB panels), false = A -> B -> C.
     * @returns {Promise<void>}
     */
    async setColorOrder(bgr) {
        let r = this._remap & ~0x04;
        if (bgr) r |= 0x04;
        await this.setRemap(r);
    }

    /** RAM row shown at COM0 (0xA1), 0..127: hardware vertical scroll. @returns {Promise<void>} */
    async setStartLine(line) { await this._ready; await this._cmd(_CMD_START_LINE, [line & 0x7F]); }

    /** Vertical shift by COM (0xA2), 0..127. @returns {Promise<void>} */
    async setDisplayOffset(offset) { await this._ready; await this._cmd(_CMD_OFFSET, [offset & 0x7F]); }

    /** Multiplex ratio (0xCA), 16..128 (clamped). @returns {Promise<void>} */
    async setMultiplex(ratio) {
        await this._ready;
        await this._cmd(_CMD_MUX, [Math.min(128, Math.max(16, ratio)) - 1]);
    }

    /** Clock divider code 0..10 (divide by 2 ** code) and oscillator 0..15 (0xB3). @returns {Promise<void>} */
    async setClock(divideCode, osc) {
        await this._ready;
        await this._cmd(_CMD_CLOCK, [((osc & 0x0F) << 4) | (divideCode & 0x0F)]);
    }

    /** Phase 1 (code 2..15) and phase 2 (code 3..15) lengths (0xB1). @returns {Promise<void>} */
    async setPhaseLength(phase1, phase2) {
        await this._ready;
        await this._cmd(_CMD_PHASE, [((phase2 & 0x0F) << 4) | (phase1 & 0x0F)]);
    }

    /** Second pre-charge period (0xB6), 1..15 DCLK. @returns {Promise<void>} */
    async setSecondPrecharge(period) { await this._ready; await this._cmd(_CMD_PRECHARGE2, [period & 0x0F]); }

    /** Pre-charge voltage (0xBB), 0..31. @returns {Promise<void>} */
    async setPrechargeVoltage(value) { await this._ready; await this._cmd(_CMD_PRECHARGE_V, [value & 0x1F]); }

    /** VCOMH voltage (0xBE), 0..7. @returns {Promise<void>} */
    async setVcomh(value) { await this._ready; await this._cmd(_CMD_VCOMH, [value & 0x07]); }

    /**
     * Gray scale table.
     * @param {number[]|null} [settings=null] - 63 values 0..180 (GS1..GS63; each more than 1 above the
     *   previous one) for 0xB8, or null for the built-in linear table (0xB9).
     * @returns {Promise<void>}
     * @throws {RangeError} If the table has the wrong length or violates the rules.
     */
    async setGrayTable(settings = null) {
        await this._ready;
        if (settings === null || settings === undefined) {
            await this._cmd(_CMD_GRAY_LINEAR);
            return;
        }
        if (settings.length !== 63) throw new RangeError('the gray table needs 63 values');
        for (let i = 0; i < 63; i++) {
            if (settings[i] < 0 || settings[i] > 180 || (i > 0 && settings[i] <= settings[i - 1] + 1)) {
                throw new RangeError('gray table values must be 0..180 and increase by more than 1');
            }
        }
        await this._cmd(_CMD_GRAY_TABLE, Array.from(settings));
    }

    /** Segment low voltage source (0xB4): true = internal, false = external (reset). @returns {Promise<void>} */
    async setVsl(internal) { await this._ready; await this._cmd(_CMD_VSL, [internal ? 0xA2 : 0xA0, 0xB5, 0x55]); }

    /** Internal VDD regulator (0xAB): true = enabled (reset), false = external VDD. @returns {Promise<void>} */
    async setVddRegulator(internal) { await this._ready; await this._cmd(_CMD_FUNCTION, [internal ? 1 : 0]); }

    /** GPIO0 and GPIO1 modes (0xB5), each 0..3. @returns {Promise<void>} */
    async setGpio(gpio0, gpio1) { await this._ready; await this._cmd(_CMD_GPIO, [(gpio0 & 3) | ((gpio1 & 3) << 2)]); }

    /** Command lock (0xFD): true = lock (everything but 0xFD ignored), false = unlock. @returns {Promise<void>} */
    async setCommandLock(lock) { await this._ready; await this._cmd(_CMD_LOCK, [lock ? 0x16 : 0x12]); }

    // ---- scrolling and power --------------------------------------------------------------

    /**
     * Set up horizontal scrolling (0x96); start it with scrollStart().
     * @param {boolean} right - true scrolls toward SEG127, false toward SEG0.
     * @param {number} columns - Columns per step, 1..127.
     * @param {number} startRow - First scrolled row.
     * @param {number} rows - Number of scrolled rows (startRow + rows <= 128).
     * @param {number} interval - 1 = normal, 2 = slow, 3 = slowest (0 is a test mode).
     * @returns {Promise<void>}
     */
    async scrollHorizontal(right, columns, startRow, rows, interval) {
        await this._ready;
        await this._cmd(_CMD_SCROLL_SETUP, [(columns & 0x7F) | (right ? 0 : 0x80), startRow & 0x7F, rows & 0xFF, 0x00, interval & 3]);
    }

    /** Start the scroll configured with scrollHorizontal() (0x9F). @returns {Promise<void>} */
    async scrollStart() { await this._ready; await this._cmd(_CMD_SCROLL_START); }

    /** Stop scrolling (0x9E) and rewrite the RAM from the framebuffer, as the datasheet requires. @returns {Promise<void>} */
    async scrollStop() {
        await this._ready;
        await this._cmd(_CMD_SCROLL_STOP);
        await this.show();
    }

    /**
     * Enter sleep (0xAE); with deep also disable the internal VDD regulator (0xAB).
     * @param {boolean} [deep=false] - true to switch the internal regulator off as well.
     * @returns {Promise<void>}
     */
    async sleep(deep = false) {
        await this._ready;
        await this._cmd(_CMD_DISPLAY_OFF);
        if (deep) {
            await this._cmd(_CMD_FUNCTION, [0]);
            this._deep = true;
        }
    }

    /** Leave sleep: re-enable the regulator if deep-slept (1 ms), display on (0xAF), wait 200 ms. @returns {Promise<void>} */
    async wake() {
        await this._ready;
        if (this._deep) {
            await this._cmd(_CMD_FUNCTION, [1]);
            await this._conn.delayMs(1);
            this._deep = false;
        }
        await this._cmd(_CMD_DISPLAY_ON);
        await this._conn.delayMs(200);
    }

    /**
     * Send any command with parameters (parameters with D/C# high).
     * @param {number} command - Command byte.
     * @param {number[]} [params=[]] - Parameter bytes.
     * @returns {Promise<void>}
     */
    async sendCommand(command, params = []) { await this._ready; await this._cmd(command, params); }
}

module.exports = {
    SSD1351Minimal, SSD1351Full, rgb,
    WIDTH, HEIGHT, BUFFER_SIZE,
    BLACK, WHITE, RED, GREEN, BLUE, YELLOW, CYAN, MAGENTA,
    MODE_OFF, MODE_ON, MODE_NORMAL, MODE_INVERSE,
};
