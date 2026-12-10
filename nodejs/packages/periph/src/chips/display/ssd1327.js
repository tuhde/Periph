'use strict';

const { I2cOledBus, SpiOledBus } = require('./mono_oled');

const WIDTH = 128;
const HEIGHT = 128;
const GRAY_MIN = 0;
const GRAY_MAX = 15;
const I2C_CHUNK = 32;       // largest write in bytes including the control byte
const SPI_CHUNK = 128;

const _CMD_COLUMN = 0x15;
const _CMD_ROW = 0x75;
const _CMD_CONTRAST = 0x81;
const _CMD_REMAP = 0xA0;
const _CMD_START_LINE = 0xA1;
const _CMD_OFFSET = 0xA2;
const _CMD_MODE_NORMAL = 0xA4;
const _CMD_MULTIPLEX = 0xA8;
const _CMD_FUNCTION_A = 0xAB;
const _CMD_DISPLAY_OFF = 0xAE;
const _CMD_DISPLAY_ON = 0xAF;
const _CMD_PHASE = 0xB1;
const _CMD_CLOCK = 0xB3;
const _CMD_GPIO = 0xB5;
const _CMD_PRECHARGE2 = 0xB6;
const _CMD_GRAY_TABLE = 0xB8;
const _CMD_GRAY_LINEAR = 0xB9;
const _CMD_PRECHARGE_V = 0xBC;
const _CMD_VCOMH = 0xBE;
const _CMD_FUNCTION_B = 0xD5;
const _CMD_LOCK = 0xFD;

const sleepMs = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

/**
 * SSD1327 128 x 128 16-gray OLED controller-driver — minimal interface (I²C).
 *
 * Drives a 4-bit gray-scale SSD1327 OLED panel (e.g. a 1.5" 128 x 128 module) over I²C at 0x3C
 * (SA0 = VSS) or 0x3D (SA0 = VCI). The OLED supply VCC (8-18 V) is external.
 *
 * All drawing goes into a framebuffer of (width / 2) * height bytes in RAM order (row-major; one
 * byte holds two horizontally adjacent pixels, the LOW nibble is the left pixel). A pixel value
 * 0..15 is the gray-scale table index. `show()` sends the framebuffer to the display RAM. The
 * initialization follows the datasheet power-on flow: reset, 300 ms wait, setup stream, RAM clear,
 * display on + 200 ms. The constructor starts the initialisation; every method that talks to the
 * chip waits for it, and `ready()` resolves (or rejects) when done.
 *
 * @param {object} connection - I2CConnection at 0x3C or 0x3D.
 * @param {number} [width=128] - Visible columns, even, 2..128.
 * @param {number} [height=128] - Rows, 16..128.
 * @param {number} [remap=0x00] - Value for the 0xA0 re-map command.
 * @param {object} [bus] - Internal: transport override used by the SPI classes.
 */
class SSD1327Minimal {
    constructor(connection, width = 128, height = 128, remap = 0x00, bus = null) {
        if (!(width >= 2 && width <= WIDTH && width % 2 === 0)) throw new RangeError('width must be even, 2..128');
        if (!(height >= 16 && height <= HEIGHT)) throw new RangeError('height must be 16..128');
        this._bus = bus || new I2cOledBus(connection);
        this.width = width;
        this.height = height;
        this._remap = remap & 0xFF;
        this._rowBytes = width / 2;
        this._fb = Buffer.alloc(this._rowBytes * height);
        this._deep = false;
        this._secondPrecharge = false;
        this._extVsl = false;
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

    _setWindow(col0, col1, row0, row1) {
        return this._command(_CMD_COLUMN, col0, col1, _CMD_ROW, row0, row1);
    }

    /** Datasheet power-on flow: reset, wait, setup stream, RAM clear, display on. */
    async _initSequence() {
        await this._bus.hardwareReset();
        await sleepMs(300);
        await this._command(_CMD_LOCK, 0x12,
            _CMD_DISPLAY_OFF,
            _CMD_MULTIPLEX, this.height - 1,
            _CMD_START_LINE, 0x00,
            _CMD_OFFSET, 0x00,
            _CMD_REMAP, this._remap,
            _CMD_FUNCTION_A, 0x01,
            _CMD_CONTRAST, 0x7F,
            _CMD_PHASE, 0x74,
            _CMD_CLOCK, 0x00,
            _CMD_GRAY_LINEAR,
            _CMD_PRECHARGE_V, 0x05,
            _CMD_VCOMH, 0x05,
            _CMD_MODE_NORMAL);
        await this._setWindow(0, this._rowBytes - 1, 0, this.height - 1);
        await this._bus.writeData(Buffer.alloc(this._fb.length));
        await this._command(_CMD_DISPLAY_ON);
        await sleepMs(200);
    }

    // ---- public API ------------------------------------------------------------------------

    /**
     * Fill the framebuffer with a gray level. Call `show()` to update the panel.
     * @param {number} [gray=0] - Gray level 0..15.
     */
    clear(gray = 0) {
        const g = gray & 0x0F;
        this._fb.fill(g | (g << 4));
    }

    /**
     * Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
     * @param {number} x - Column, 0 .. width - 1.
     * @param {number} y - Row, 0 .. height - 1.
     * @param {number} [gray=15] - Gray level 0..15.
     */
    setPixel(x, y, gray = 15) {
        if (x < 0 || y < 0 || x >= this.width || y >= this.height) return;
        const i = y * this._rowBytes + (x >> 1);
        const g = gray & 0x0F;
        this._fb[i] = (x & 1) ? ((this._fb[i] & 0x0F) | (g << 4)) : ((this._fb[i] & 0xF0) | g);
    }

    /**
     * Write the whole framebuffer to the display RAM.
     * @returns {Promise<void>}
     */
    async show() {
        await this._ready;
        await this._setWindow(0, this._rowBytes - 1, 0, this.height - 1);
        await this._bus.writeData(this._fb);
    }
}

/**
 * SSD1327 OLED controller-driver — full interface (I²C).
 *
 * Extends SSD1327Minimal with drawing primitives, bitmaps, partial updates, contrast, sleep,
 * invert / all-on tests, flip and remap, start line, offset, multiplex ratio, clock, phase length,
 * second pre-charge, pre-charge voltage, VCOMH, gray table, VDD regulator, external VSL, GPIO,
 * command lock, hardware horizontal scroll and raw commands.
 *
 * @param {object} connection - I2CConnection at 0x3C or 0x3D.
 * @param {number} [width=128] - Visible columns, even, 2..128.
 * @param {number} [height=128] - Rows, 16..128.
 * @param {number} [remap=0x00] - Value for the 0xA0 re-map command.
 * @param {object} [bus] - Internal: transport override used by the SPI classes.
 */
class SSD1327Full extends SSD1327Minimal {
    // ---- framebuffer -----------------------------------------------------------------------

    /**
     * Return a framebuffer pixel; out-of-range coordinates read as 0.
     * @param {number} x - Column.
     * @param {number} y - Row.
     * @returns {number} Gray level 0..15.
     */
    getPixel(x, y) {
        if (x < 0 || y < 0 || x >= this.width || y >= this.height) return 0;
        return (this._fb[y * this._rowBytes + (x >> 1)] >> (4 * (x & 1))) & 0x0F;
    }

    /** Set the whole framebuffer to a gray level. @param {number} [gray=15] */
    fill(gray = 15) {
        this.clear(gray);
    }

    /**
     * Draw a Bresenham line into the framebuffer.
     * @param {number} x0 - Start column.
     * @param {number} y0 - Start row.
     * @param {number} x1 - End column.
     * @param {number} y1 - End row.
     * @param {number} [gray=15] - Gray level 0..15.
     */
    drawLine(x0, y0, x1, y1, gray = 15) {
        const dx = Math.abs(x1 - x0);
        const dy = -Math.abs(y1 - y0);
        const sx = x0 < x1 ? 1 : -1;
        const sy = y0 < y1 ? 1 : -1;
        let err = dx + dy;
        for (;;) {
            this.setPixel(x0, y0, gray);
            if (x0 === x1 && y0 === y1) break;
            const e2 = 2 * err;
            if (e2 >= dy) { err += dy; x0 += sx; }
            if (e2 <= dx) { err += dx; y0 += sy; }
        }
    }

    /**
     * Draw a rectangle outline or a filled rectangle into the framebuffer.
     * @param {number} x - Left column.
     * @param {number} y - Top row.
     * @param {number} w - Width in pixels.
     * @param {number} h - Height in pixels.
     * @param {number} [gray=15] - Gray level 0..15.
     * @param {boolean} [fill=false] - True for a filled rectangle.
     */
    drawRect(x, y, w, h, gray = 15, fill = false) {
        if (w <= 0 || h <= 0) return;
        if (fill) {
            for (let yy = y; yy < y + h; yy++) for (let xx = x; xx < x + w; xx++) this.setPixel(xx, yy, gray);
            return;
        }
        this.drawLine(x, y, x + w - 1, y, gray);
        this.drawLine(x, y + h - 1, x + w - 1, y + h - 1, gray);
        this.drawLine(x, y, x, y + h - 1, gray);
        this.drawLine(x + w - 1, y, x + w - 1, y + h - 1, gray);
    }

    /**
     * Copy a 1-bit-per-pixel bitmap: 1 bits are drawn at `gray`, 0 bits are left unchanged.
     * @param {number} x - Left column.
     * @param {number} y - Top row.
     * @param {Buffer|number[]} data - Row-major, MSB-first bitmap, rows padded to whole bytes.
     * @param {number} w - Bitmap width in pixels.
     * @param {number} h - Bitmap height in pixels.
     * @param {number} [gray=15] - Gray level for set bits.
     */
    blit(x, y, data, w, h, gray = 15) {
        const stride = (w + 7) >> 3;
        for (let j = 0; j < h; j++) {
            for (let i = 0; i < w; i++) {
                if (data[j * stride + (i >> 3)] & (0x80 >> (i & 7))) this.setPixel(x + i, y + j, gray);
            }
        }
    }

    /**
     * Copy a 4-bit-per-pixel bitmap in RAM layout (two pixels per byte, low nibble first).
     * @param {number} x - Left column.
     * @param {number} y - Top row.
     * @param {Buffer|number[]} data - Row-major bitmap, rows padded to whole bytes.
     * @param {number} w - Bitmap width in pixels.
     * @param {number} h - Bitmap height in pixels.
     */
    blitGray(x, y, data, w, h) {
        const stride = (w + 1) >> 1;
        for (let j = 0; j < h; j++) {
            for (let i = 0; i < w; i++) this.setPixel(x + i, y + j, (data[j * stride + (i >> 1)] >> (4 * (i & 1))) & 0x0F);
        }
    }

    /**
     * Write only a window of the framebuffer (x and w are widened to even values).
     * @param {number} x - Left column.
     * @param {number} y - Top row.
     * @param {number} w - Width in pixels.
     * @param {number} h - Height in pixels.
     * @returns {Promise<void>}
     */
    async showRegion(x, y, w, h) {
        await this._ready;
        const x0 = Math.max(0, x) & ~1;
        const x1 = (Math.min(this.width, x + w) + 1) & ~1;
        const y0 = Math.max(0, y);
        const y1 = Math.min(this.height, y + h);
        if (x1 <= x0 || y1 <= y0) return;
        await this._setWindow(x0 >> 1, (x1 >> 1) - 1, y0, y1 - 1);
        const rows = [];
        for (let r = y0; r < y1; r++) rows.push(this._fb.subarray(r * this._rowBytes + (x0 >> 1), r * this._rowBytes + (x1 >> 1)));
        await this._bus.writeData(Buffer.concat(rows));
    }

    // ---- chip settings ---------------------------------------------------------------------

    /** Set the segment current. @param {number} value - 0..255. @returns {Promise<void>} */
    async setContrast(value) {
        await this._ready;
        await this._command(_CMD_CONTRAST, value & 0xFF);
    }

    /** Switch the display on or off (RAM kept). @param {boolean} on @returns {Promise<void>} */
    async setDisplay(on) {
        await this._ready;
        await this._command(on ? _CMD_DISPLAY_ON : _CMD_DISPLAY_OFF);
    }

    /**
     * Display off and, when `deep`, the internal VDD regulator off (RAM kept but not accessible).
     * @param {boolean} [deep=true]
     * @returns {Promise<void>}
     */
    async sleep(deep = true) {
        await this._ready;
        await this._command(_CMD_DISPLAY_OFF);
        if (deep) {
            await this._command(_CMD_FUNCTION_A, 0x00);
            this._deep = true;
        }
    }

    /** Leave sleep: re-enable the VDD regulator if needed, display on, wait 200 ms. @returns {Promise<void>} */
    async wake() {
        await this._ready;
        if (this._deep) {
            await this._command(_CMD_FUNCTION_A, 0x01);
            this._deep = false;
            await sleepMs(1);
        }
        await this._command(_CMD_DISPLAY_ON);
        await sleepMs(200);
    }

    /** Invert the gray levels (GS0 <-> GS15). @param {boolean} on @returns {Promise<void>} */
    async setInvert(on) {
        await this._ready;
        await this._command(on ? 0xA7 : 0xA4);
    }

    /**
     * Test modes with the RAM kept.
     * @param {number} [mode=0] - 0 normal, 1 all pixels GS15, 2 all pixels GS0.
     * @returns {Promise<void>}
     */
    async setAllOn(mode = 0) {
        await this._ready;
        if (![0, 1, 2].includes(mode)) throw new RangeError('mode must be 0..2');
        await this._command(0xA4 + mode);
    }

    /**
     * Mirror the picture through the re-map register (the framebuffer is unchanged). Horizontal sets
     * the column and nibble remap bits together (A[1:0] = 11).
     * @param {boolean} horizontal - True to mirror left-right.
     * @param {boolean} vertical - True to mirror top-bottom (COM remap A[4]).
     * @returns {Promise<void>}
     */
    setFlip(horizontal, vertical) {
        let r = this._remap & ~0x13;
        if (horizontal) r |= 0x03;
        if (vertical) r |= 0x10;
        return this.setRemap(r);
    }

    /** Write the raw re-map byte (0xA0); the framebuffer layout assumes A[2] = 0. @param {number} value @returns {Promise<void>} */
    async setRemap(value) {
        await this._ready;
        this._remap = value & 0xFF;
        await this._command(_CMD_REMAP, this._remap);
    }

    /** Set the display start line (hardware vertical scroll). @param {number} line - 0..127. @returns {Promise<void>} */
    async setStartLine(line) {
        await this._ready;
        await this._command(_CMD_START_LINE, line & 0x7F);
    }

    /** Set the vertical display offset. @param {number} offset - 0..127. @returns {Promise<void>} */
    async setDisplayOffset(offset) {
        await this._ready;
        await this._command(_CMD_OFFSET, offset & 0x7F);
    }

    /** Set the multiplex ratio. @param {number} ratio - 16..128. @returns {Promise<void>} */
    async setMultiplex(ratio) {
        await this._ready;
        if (!(ratio >= 16 && ratio <= 128)) throw new RangeError('ratio must be 16..128');
        await this._command(_CMD_MULTIPLEX, ratio - 1);
    }

    /**
     * Set the front clock divider and oscillator frequency.
     * @param {number} divide - 1..16.
     * @param {number} osc - 0..15 (higher = faster).
     * @returns {Promise<void>}
     */
    async setClock(divide, osc) {
        await this._ready;
        if (!(divide >= 1 && divide <= 16 && osc >= 0 && osc <= 15)) throw new RangeError('divide 1..16, osc 0..15');
        await this._command(_CMD_CLOCK, (osc << 4) | (divide - 1));
    }

    /**
     * Set the phase 1 / phase 2 lengths in DCLKs.
     * @param {number} phase1 - 1..15.
     * @param {number} phase2 - 1..15.
     * @returns {Promise<void>}
     */
    async setPhaseLength(phase1, phase2) {
        await this._ready;
        if (!(phase1 >= 1 && phase1 <= 15 && phase2 >= 1 && phase2 <= 15)) throw new RangeError('phases must be 1..15');
        await this._command(_CMD_PHASE, (phase2 << 4) | phase1);
    }

    _functionB() {
        return this._command(_CMD_FUNCTION_B, 0x60 | (this._secondPrecharge ? 0x02 : 0) | (this._extVsl ? 0x01 : 0));
    }

    /**
     * Enable the second pre-charge and set its period.
     * @param {boolean} enable - True to enable.
     * @param {number} [period=4] - 1..15 DCLKs.
     * @returns {Promise<void>}
     */
    async setSecondPrecharge(enable, period = 4) {
        await this._ready;
        if (!(period >= 1 && period <= 15)) throw new RangeError('period must be 1..15');
        this._secondPrecharge = !!enable;
        await this._functionB();
        await this._command(_CMD_PRECHARGE2, period);
    }

    /** Set the pre-charge voltage level. @param {number} value - 0..8. @returns {Promise<void>} */
    async setPrechargeVoltage(value) {
        await this._ready;
        if (!(value >= 0 && value <= 8)) throw new RangeError('value must be 0..8');
        await this._command(_CMD_PRECHARGE_V, value);
    }

    /** Set the VCOMH deselect level. @param {number} value - 0..7. @returns {Promise<void>} */
    async setVcomh(value) {
        await this._ready;
        if (!(value >= 0 && value <= 7)) throw new RangeError('value must be 0..7');
        await this._command(_CMD_VCOMH, value);
    }

    /**
     * Set the gray-scale table (GS1..GS15 pulse widths) or restore the linear table.
     * @param {number[]|Buffer|null} [widths=null] - 15 values 1..63, strictly increasing, or null for linear.
     * @returns {Promise<void>}
     */
    async setGrayTable(widths = null) {
        await this._ready;
        if (widths === null || widths === undefined) {
            await this._command(_CMD_GRAY_LINEAR);
            return;
        }
        const w = Array.from(widths);
        if (w.length !== 15) throw new RangeError('gray table needs 15 values');
        let prev = 0;
        for (const v of w) {
            if (!(v > prev && v <= 63)) throw new RangeError('gray table must be strictly increasing, 1..63');
            prev = v;
        }
        await this._command(_CMD_GRAY_TABLE, ...w);
    }

    /** Select the internal VDD regulator (needs VCI > 2.6 V) or an external VDD. @param {boolean} internal @returns {Promise<void>} */
    async setVddRegulator(internal) {
        await this._ready;
        await this._command(_CMD_FUNCTION_A, internal ? 1 : 0);
    }

    /** Select an external VSL. @param {boolean} external @returns {Promise<void>} */
    async setExternalVsl(external) {
        await this._ready;
        this._extVsl = !!external;
        await this._functionB();
    }

    /** Set the GPIO pins. @param {number} mode - 0 input disabled, 1 input enabled, 2 output low, 3 output high. @returns {Promise<void>} */
    async setGpio(mode) {
        await this._ready;
        if (!(mode >= 0 && mode <= 3)) throw new RangeError('mode must be 0..3');
        await this._command(_CMD_GPIO, mode);
    }

    /** Lock (0x16) or unlock (0x12) the command interface. @param {boolean} lock @returns {Promise<void>} */
    async setCommandLock(lock) {
        await this._ready;
        await this._command(_CMD_LOCK, lock ? 0x16 : 0x12);
    }

    /**
     * Configure the continuous horizontal scroll (one column per step); start it with `scrollStart()`.
     * @param {boolean} right - True to scroll right, false for left.
     * @param {number} startRow - First row, 0..127.
     * @param {number} endRow - Last row, startRow..127.
     * @param {number} interval - Step interval code 0..7 (0 = 6 frames, 1 = 32, 2 = 64, 3 = 256, 4 = 3, 5 = 4, 6 = 5, 7 = 2 frames).
     * @param {number} [startCol=0] - First column byte, 0..63.
     * @param {number} [endCol=63] - Last column byte, startCol..63.
     * @returns {Promise<void>}
     */
    async setScrollHorizontal(right, startRow, endRow, interval, startCol = 0, endCol = 63) {
        await this._ready;
        if (!(interval >= 0 && interval <= 7)) throw new RangeError('interval must be 0..7');
        await this._command(right ? 0x26 : 0x27, 0x00, startRow, interval, endRow, startCol, endCol, 0x00);
    }

    /** Activate the scroll (0x2F). @returns {Promise<void>} */
    async scrollStart() {
        await this._ready;
        await this._command(0x2F);
    }

    /** Deactivate the scroll (0x2E) and rewrite the RAM from the framebuffer. @returns {Promise<void>} */
    async scrollStop() {
        await this._ready;
        await this._command(0x2E);
        await this.show();
    }

    /** Send raw bytes as one command stream. @param {...number} values @returns {Promise<void>} */
    async sendCommand(...values) {
        await this._ready;
        await this._command(...values);
    }
}

/**
 * SSD1327 over 4-wire SPI — minimal interface. Same framebuffer and initialization as
 * SSD1327Minimal, driven through a display connection (CS, D/C, RES optional, no BUSY). The chip must
 * be strapped for 4-wire SPI (BS[2:0] = 000); SPI mode 0, up to 4 MHz. Every command byte, including
 * its parameters, is sent with D/C low, RAM data with D/C high.
 *
 * @param {object} connection - DisplayConnection.
 * @param {number} [width=128] - Visible columns, even, 2..128.
 * @param {number} [height=128] - Rows, 16..128.
 * @param {number} [remap=0x00] - Value for the 0xA0 re-map command.
 */
class SSD1327SpiMinimal extends SSD1327Minimal {
    constructor(connection, width = 128, height = 128, remap = 0x00) {
        super(null, width, height, remap, new SpiOledBus(connection, SPI_CHUNK));
    }
}

/**
 * SSD1327 over 4-wire SPI — full interface (see SSD1327Full).
 *
 * @param {object} connection - DisplayConnection.
 * @param {number} [width=128] - Visible columns, even, 2..128.
 * @param {number} [height=128] - Rows, 16..128.
 * @param {number} [remap=0x00] - Value for the 0xA0 re-map command.
 */
class SSD1327SpiFull extends SSD1327Full {
    constructor(connection, width = 128, height = 128, remap = 0x00) {
        super(null, width, height, remap, new SpiOledBus(connection, SPI_CHUNK));
    }
}

module.exports = { SSD1327Minimal, SSD1327Full, SSD1327SpiMinimal, SSD1327SpiFull, WIDTH, HEIGHT, GRAY_MIN, GRAY_MAX, I2C_CHUNK, SPI_CHUNK };
