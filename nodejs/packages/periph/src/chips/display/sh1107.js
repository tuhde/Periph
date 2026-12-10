'use strict';

const { MonoFramebuffer, I2cOledBus, SpiOledBus } = require('./mono_oled');

const WIDTH = 128;
const HEIGHT = 128;
const I2C_CHUNK = 32;       // largest write in bytes including the control byte
const SPI_CHUNK = 128;

const _CMD_COL_LO = 0x00;       // | A[3:0]
const _CMD_COL_HI = 0x10;       // | A[7:4]
const _CMD_ADDRESSING = 0x20;   // | mode (0 page, 1 vertical)
const _CMD_START_LINE = 0xDC;
const _CMD_CONTRAST = 0x81;
const _CMD_SEG_REMAP = 0xA0;    // | ADC
const _CMD_ALL_ON = 0xA4;       // | 1
const _CMD_INVERT = 0xA6;       // | 1
const _CMD_MULTIPLEX = 0xA8;
const _CMD_DCDC = 0xAD;
const _CMD_DISPLAY = 0xAE;      // | 1
const _CMD_PAGE = 0xB0;         // | A[3:0]
const _CMD_SCAN = 0xC0;         // | (scan << 3)
const _CMD_OFFSET = 0xD3;
const _CMD_CLOCK = 0xD5;
const _CMD_PRECHARGE = 0xD9;
const _CMD_VCOM = 0xDB;

const sleepMs = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

/**
 * SH1107 128 x 128 OLED controller-driver — minimal interface (I²C).
 *
 * Drives a monochrome SH1107 OLED panel (typically a 1.5" 128 x 128 module) over I²C at 0x3C
 * (SA0 = VSS) or 0x3D (SA0 = VDD1). The chip has 128 RAM columns and 16 pages, so there is no
 * column offset.
 *
 * All drawing goes into a framebuffer of width * height / 8 bytes (page-major, bit 0 = top pixel of
 * the page); `show()` sends it page by page (page addressing; vertical addressing is selectable in the full class). The initialization
 * follows the datasheet power-on flow with the internal DC-DC: setup stream with the display off,
 * DC-DC on, RAM cleared, display on + 100 ms. The constructor starts the initialisation;
 * every method that talks to the chip waits for it, and `ready()` resolves (or rejects) when done.
 *
 * @param {object} connection - I2CConnection at 0x3C or 0x3D.
 * @param {number} [width=128] - Visible columns, 1..128.
 * @param {number} [height=128] - Rows, a multiple of 8 and at most 128.
 * @param {boolean} [internalDcdc=true] - True for the internal charge pump, false for an external VPP.
 * @param {object} [bus] - Internal: transport override used by the SPI classes.
 */
class SH1107Minimal {
    constructor(connection, width = 128, height = 128, internalDcdc = true, bus = null) {
        if (!(width >= 1 && width <= WIDTH)) throw new RangeError('width must be 1..128');
        if (!(height >= 8 && height <= HEIGHT && height % 8 === 0)) throw new RangeError('height must be a multiple of 8, 8..128');
        this._bus = bus || new I2cOledBus(connection);
        this.width = width;
        this.height = height;
        this._vertical = false;
        this._dcdc = internalDcdc;
        this._pages = height / 8;
        this._canvas = new MonoFramebuffer(width, height);
        this._adc = 0;
        this._scan = 0;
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

    _addressBytes(page, column) {
        return Buffer.from([_CMD_PAGE | (page & 0x0F), _CMD_COL_LO | (column & 0x0F), _CMD_COL_HI | ((column >> 4) & 0x0F)]);
    }

    async _writePage(page, data) {
        await this._bus.writeCommands(this._addressBytes(page, 0));
        await this._bus.writeData(data);
    }

    /** Datasheet power-on flow: setup stream, DC-DC, RAM clear, display on. */
    async _initSequence() {
        await this._bus.hardwareReset();
        await sleepMs(1);
        await this._command(_CMD_DISPLAY,
            _CMD_CLOCK, 0x50,
            _CMD_MULTIPLEX, this.height - 1,
            _CMD_OFFSET, 0x00,
            _CMD_START_LINE, 0x00,
            _CMD_SEG_REMAP | this._adc,
            _CMD_SCAN | (this._scan << 3),
            _CMD_CONTRAST, 0x80,
            _CMD_PRECHARGE, 0x22,
            _CMD_VCOM, 0x35,
            _CMD_ADDRESSING,
            _CMD_ALL_ON,
            _CMD_INVERT);
        await this._command(_CMD_DCDC, this._dcdc ? 0x81 : 0x80);
        const blank = Buffer.alloc(WIDTH);
        for (let page = 0; page < this.height / 8; page++) {
            await this._bus.writeCommands(this._addressBytes(page, 0));
            await this._bus.writeData(blank);
        }
        await this._command(_CMD_DISPLAY | 1);
        await sleepMs(100);
    }

    _showPage(page) {
        return this._writePage(page, this._canvas.page(page));
    }

    // ---- public API ------------------------------------------------------------------------

    /** Zero the framebuffer. Call `show()` to update the panel. */
    clear() {
        this._canvas.clear();
    }

    /**
     * Set or clear one pixel in the framebuffer. Out-of-range coordinates are ignored.
     * @param {number} x - Column, 0 .. width - 1.
     * @param {number} y - Row, 0 .. height - 1.
     * @param {boolean} [on=true] - True to set the pixel, false to clear it.
     */
    setPixel(x, y, on = true) {
        this._canvas.setPixel(x, y, on);
    }

    /**
     * Write the whole framebuffer to the display RAM (page + column command, then width data bytes per page).
     * @returns {Promise<void>}
     */
    async show() {
        await this._ready;
        if (this._vertical) {
            for (let column = 0; column < this.width; column++) {
                const bytes = Buffer.alloc(this._pages);
                for (let p = 0; p < this._pages; p++) bytes[p] = this._canvas.page(p)[column];
                await this._bus.writeCommands(this._addressBytes(0, column));
                await this._bus.writeData(bytes);
            }
            return;
        }
        for (let page = 0; page < this._pages; page++) await this._showPage(page);
    }
}

/**
 * SH1107 OLED controller-driver — full interface (I²C).
 *
 * Extends SH1107Minimal with drawing primitives, contrast, sleep, invert, all-on test, flip,
 * hardware scroll (display start line), display offset, multiplex ratio, clock / oscillator,
 * pre-charge, COM configuration, VCOM level, pump voltage, DC-DC control, status and RAM reads
 * (I²C only) and raw commands.
 *
 * @param {object} connection - I2CConnection at 0x3C or 0x3D.
 * @param {number} [width=128] - Visible columns, 1..128.
 * @param {number} [height=128] - Rows, a multiple of 8 and at most 128.
 * @param {boolean} [internalDcdc=true] - True for the internal charge pump.
 * @param {object} [bus] - Internal: transport override used by the SPI classes.
 */
class SH1107Full extends SH1107Minimal {
    // ---- framebuffer -----------------------------------------------------------------------

    /**
     * Return a framebuffer pixel; out-of-range coordinates read as false.
     * @param {number} x - Column.
     * @param {number} y - Row.
     * @returns {boolean} True if the pixel is set.
     */
    getPixel(x, y) {
        return this._canvas.getPixel(x, y);
    }

    /** Set (or clear) the whole framebuffer. @param {boolean} [on=true] */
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
     * Copy a column-major bitmap (8 pixels per byte, bit 0 = top) into the framebuffer. `columns`
     * holds `heightPages` groups of columns, page by page: byte p * n + c is column c of page row p
     * (n = length / heightPages). The bitmap is clipped to the framebuffer; y must be a multiple of 8.
     * @param {number} x - Left column of the bitmap.
     * @param {number} y - Top row, a multiple of 8.
     * @param {Buffer|number[]} columns - Bitmap bytes.
     * @param {number} [heightPages=1] - Number of 8-pixel-high rows of the bitmap.
     */
    blit(x, y, columns, heightPages = 1) {
        this._canvas.blit(x, y, columns, heightPages);
    }

    /**
     * Write one framebuffer page to the display RAM (cheaper partial update).
     * @param {number} page - Page 0 .. height / 8 - 1.
     * @returns {Promise<void>}
     */
    async showPage(page) {
        await this._ready;
        if (page >= 0 && page < this._pages && !this._vertical) await this._showPage(page);
    }

    // ---- display control -------------------------------------------------------------------

    /** Set the segment output current (contrast). @param {number} value - 0..255 (reset 0x80). @returns {Promise<void>} */
    async setContrast(value) {
        await this._ready;
        await this._command(_CMD_CONTRAST, value & 0xFF);
    }

    /** Switch the display on or off (RAM and settings are kept). @param {boolean} on @returns {Promise<void>} */
    async setDisplay(on) {
        await this._ready;
        await this._command(_CMD_DISPLAY | (on ? 1 : 0));
    }

    /** Display off; the DC-DC stops, RAM and settings are kept and stay writable. @returns {Promise<void>} */
    sleep() { return this.setDisplay(false); }

    /** Display on, then wait 100 ms for VPP when the internal DC-DC is used. @returns {Promise<void>} */
    async wake() {
        await this.setDisplay(true);
        await sleepMs(this._dcdc ? 100 : 50);
    }

    /** Invert the displayed image without changing RAM. @param {boolean} on @returns {Promise<void>} */
    async setInvert(on) {
        await this._ready;
        await this._command(_CMD_INVERT | (on ? 1 : 0));
    }

    /** Force all pixels on (test mode, RAM unchanged). @param {boolean} on @returns {Promise<void>} */
    async setAllOn(on) {
        await this._ready;
        await this._command(_CMD_ALL_ON | (on ? 1 : 0));
    }

    /**
     * Mirror columns (segment re-map) and/or rows (COM scan direction); the framebuffer is unchanged.
     * @param {boolean} horizontal - True to reverse the segment mapping (ADC = 1).
     * @param {boolean} vertical - True to reverse the COM scan direction (0xC8).
     * @returns {Promise<void>}
     */
    async setFlip(horizontal, vertical) {
        await this._ready;
        this._adc = horizontal ? 1 : 0;
        this._scan = vertical ? 1 : 0;
        await this._command(_CMD_SEG_REMAP | this._adc, _CMD_SCAN | (this._scan << 3));
    }

    /** Set the RAM line shown at COM0 (hardware vertical scroll). @param {number} line - 0..127. @returns {Promise<void>} */
    async setStartLine(line) {
        await this._ready;
        await this._command(_CMD_START_LINE, line & 0x7F);
    }

    /** Shift the COM mapping. @param {number} offset - 0..127. @returns {Promise<void>} */
    async setDisplayOffset(offset) {
        await this._ready;
        await this._command(_CMD_OFFSET, offset & 0x7F);
    }

    /** Set the multiplex ratio. @param {number} ratio - 1..128. @returns {Promise<void>} */
    async setMultiplex(ratio) {
        await this._ready;
        await this._command(_CMD_MULTIPLEX, (ratio - 1) & 0x7F);
    }

    /**
     * Set the clock divide ratio and oscillator frequency.
     * @param {number} divide - Divide ratio, 1..16.
     * @param {number} osc - Oscillator setting, 0..15 (5 = nominal).
     * @returns {Promise<void>}
     */
    async setClock(divide, osc) {
        await this._ready;
        await this._command(_CMD_CLOCK, ((osc & 0x0F) << 4) | ((divide - 1) & 0x0F));
    }

    /**
     * Set the pre-charge and discharge periods in display clocks.
     * @param {number} precharge - 0..15 (0 = none).
     * @param {number} discharge - 1..15.
     * @returns {Promise<void>}
     */
    async setPrecharge(precharge, discharge) {
        await this._ready;
        await this._command(_CMD_PRECHARGE, ((discharge & 0x0F) << 4) | (precharge & 0x0F));
    }

    /** Set the VCOM deselect level. @param {number} value - 0..255 (reset 0x35). @returns {Promise<void>} */
    async setVcomDeselect(value) {
        await this._ready;
        await this._command(_CMD_VCOM, value & 0xFF);
    }

    /**
     * Switch the internal DC-DC on or off (external VPP) and set its switching frequency; call with the display off.
     * @param {boolean} on - True for the internal DC-DC.
     * @param {number} [freq=0] - Switching frequency 0..7 (0.6 .. 1.3 x SF).
     * @returns {Promise<void>}
     */
    async setDcdc(on, freq = 0) {
        await this._ready;
        if (!(freq >= 0 && freq <= 7)) throw new RangeError('freq must be 0..7');
        this._dcdc = !!on;
        await this._command(_CMD_DCDC, 0x80 | (freq << 1) | (on ? 1 : 0));
    }

    /**
     * Select page or vertical addressing; show() then uses the matching write procedure.
     * @param {string} mode - 'page' (reset) or 'vertical'.
     * @returns {Promise<void>}
     */
    async setAddressingMode(mode) {
        await this._ready;
        if (mode !== 'page' && mode !== 'vertical') throw new RangeError("mode must be 'page' or 'vertical'");
        this._vertical = mode === 'vertical';
        await this._command(_CMD_ADDRESSING | (this._vertical ? 1 : 0));
    }

    // ---- reads and raw access --------------------------------------------------------------

    /**
     * Read the status byte (I²C only).
     * @returns {Promise<number>} Bit 7 BUSY, bit 6 = 1 when the display is off, bits 5..0 the chip ID 0x07.
     */
    async readStatus() {
        await this._ready;
        if (!this._bus.canRead) throw new Error('the SPI interface is write-only');
        return this._bus.readStatus();
    }

    /**
     * Read `n` bytes of display RAM (I²C only); the dummy byte after an address change is discarded.
     * @param {number} page - RAM page 0..15.
     * @param {number} column - Start RAM column.
     * @param {number} n - Number of bytes.
     * @returns {Promise<Buffer>} The RAM bytes.
     */
    async readPage(page, column, n) {
        await this._ready;
        if (!this._bus.canRead) throw new Error('the SPI interface is write-only');
        await this._bus.writeCommands(this._addressBytes(page, column));
        return this._bus.readRam(n);
    }

    /** Send raw bytes as one command stream. @param {...number} bytes @returns {Promise<void>} */
    async sendCommand(...bytes) {
        await this._ready;
        await this._command(...bytes);
    }
}

/**
 * SH1107 over 4-wire SPI — minimal interface.
 *
 * Same framebuffer, drawing and initialization as SH1107Minimal, driven through a display connection
 * (CS, D/C = A0, RES optional, no BUSY). The chip must be strapped for 4-wire SPI. SPI mode 0, up to
 * 2 MHz. Every command byte is sent with D/C low, RAM data with D/C high. SPI cannot read:
 * `readStatus()` / `readPage()` of the full class reject.
 *
 * @param {object} connection - DisplayConnection.
 * @param {number} [width=128] - Visible columns, 1..128.
 * @param {number} [height=128] - Rows, a multiple of 8 and at most 128.
 * @param {boolean} [internalDcdc=true] - True for the internal charge pump.
 */
class SH1107SpiMinimal extends SH1107Minimal {
    constructor(connection, width = 128, height = 128, internalDcdc = true) {
        super(null, width, height, internalDcdc, new SpiOledBus(connection, SPI_CHUNK));
    }
}

/**
 * SH1107 over 4-wire SPI — full interface (see SH1107Full; `readStatus()` and `readPage()` reject).
 *
 * @param {object} connection - DisplayConnection.
 * @param {number} [width=128] - Visible columns, 1..128.
 * @param {number} [height=128] - Rows, a multiple of 8 and at most 128.
 * @param {boolean} [internalDcdc=true] - True for the internal charge pump.
 */
class SH1107SpiFull extends SH1107Full {
    constructor(connection, width = 128, height = 128, internalDcdc = true) {
        super(null, width, height, internalDcdc, new SpiOledBus(connection, SPI_CHUNK));
    }
}

module.exports = { SH1107Minimal, SH1107Full, SH1107SpiMinimal, SH1107SpiFull, WIDTH, HEIGHT, I2C_CHUNK, SPI_CHUNK };
