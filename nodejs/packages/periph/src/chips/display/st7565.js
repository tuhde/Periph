'use strict';

const { MonoFramebuffer, I2cOledBus, SpiOledBus } = require('./mono_oled');

const WIDTH = 132;
const HEIGHT = 64;
const ICON_PAGE = 8;
const SPI_CHUNK = 132;

const BOOSTERS_ST7565 = Object.freeze({ 4: 0x00, 5: 0x01, 6: 0x03 });
const BOOSTERS_ST7567 = Object.freeze({ 4: 0x00, 5: 0x01 });

const _CMD_DISPLAY = 0xAE;      // | on
const _CMD_START_LINE = 0x40;   // | line
const _CMD_PAGE = 0xB0;         // | page
const _CMD_COL_HI = 0x10;       // | column[7:4]
const _CMD_COL_LO = 0x00;       // | column[3:0]
const _CMD_SEG = 0xA0;          // | reversed
const _CMD_BIAS = 0xA2;         // | (1 for 1/7)
const _CMD_ALL_ON = 0xA4;       // | on
const _CMD_INVERT = 0xA6;       // | on
const _CMD_COM = 0xC0;          // | (reversed << 3)
const _CMD_RESET = 0xE2;
const _CMD_POWER = 0x28;        // | booster << 2 | regulator << 1 | follower
const _CMD_RATIO = 0x20;        // | RR
const _CMD_VOLUME = 0x81;       // + EV
const _CMD_BOOSTER = 0xF8;      // + level

const sleepMs = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

function checkBias(bias) {
    if (bias !== 7 && bias !== 9) throw new RangeError('bias must be 7 or 9');
    return bias;
}

function checkRatio(ratio) {
    if (!(ratio >= 3.0 && ratio <= 6.5) || !Number.isInteger(ratio * 2)) {
        throw new RangeError('regulationRatio must be 3.0..6.5 in steps of 0.5');
    }
    return (ratio - 3.0) * 2;
}

function checkContrast(value) {
    if (!(value >= 0 && value <= 63)) throw new RangeError('contrast must be 0..63');
    return value;
}

const spiVariant = (connection, boosters) => ({ bus: new SpiOledBus(connection, SPI_CHUNK), boosters });
const i2cVariant = (connection) => ({ bus: new I2cOledBus(connection), boosters: BOOSTERS_ST7567 });

/**
 * Framebuffer, settings cache, column mapping and initialization of the ST7565 command set family
 * (also the base of the uc1701 module). Not used directly. Subclasses may override `_checkDrive`,
 * `_driveCommands`, `_refreshExtra` and `_resetWaitMs`; `state` holds their own fields, which must
 * exist before the initialisation starts.
 */
class ST756xCore {
    constructor(bus, width, height, columnOffset, bias, ratioCode, contrast, segReverse, comReverse, state = {}) {
        if (!(width >= 1 && width <= WIDTH)) throw new RangeError('width must be 1..132');
        if (!(height >= 8 && height <= HEIGHT && height % 8 === 0)) throw new RangeError('height must be a multiple of 8, 8..64');
        if (!(columnOffset >= 0 && columnOffset + width <= WIDTH)) throw new RangeError('columnOffset + width must be at most 132');
        Object.assign(this, state);
        this._bus = bus;
        this.width = width;
        this.height = height;
        this._offset = columnOffset;
        this._bias = checkBias(bias);
        this._rr = ratioCode;
        this._contrast = checkContrast(contrast);
        this._checkDrive(this._rr, this._contrast);
        this._segReverse = !!segReverse;
        this._comReverse = !!comReverse;
        this._mx = this._segReverse;
        this._my = this._comReverse;
        this._pages = height / 8;
        this._canvas = new MonoFramebuffer(width, height);
        this._startLine = 0;
        this._invert = false;
        this._allOn = false;
        this._displayOn = false;
        this._sleeping = false;
        this._power = 0x07;
        this._ready = this._initSequence();
        this._ready.catch(() => {}); // surfaced through ready() and the first awaited call
    }

    /**
     * Resolves when initialisation has finished; rejects if it failed.
     * @returns {Promise<void>}
     */
    ready() { return this._ready; }

    // ---- internals -------------------------------------------------------------------------

    /** Hook: reject a ratio / contrast combination the chip must not be driven with. */
    _checkDrive() {}

    /** Hook: the LCD drive settings as one command stream. */
    _driveCommands() {
        return [_CMD_RATIO | this._rr, _CMD_VOLUME, this._contrast];
    }

    /** Hook: settings outside the common stream that a software reset may lose. */
    async _refreshExtra() {}

    /** Hook: wait after the hardware reset, in milliseconds. */
    get _resetWaitMs() { return 1; }

    _command(...values) {
        return this._bus.writeCommands(Buffer.from(values));
    }

    _biasCommand() {
        return _CMD_BIAS | (this._bias === 7 ? 1 : 0);
    }

    _ramColumn() {
        return this._mx ? WIDTH - this.width - this._offset : this._offset;
    }

    async _writePage(page, column, data) {
        await this._command(_CMD_PAGE | page, _CMD_COL_HI | (column >> 4), _CMD_COL_LO | (column & 0x0F));
        await this._bus.writeData(data);
    }

    /** The cached settings as one command stream, without display on/off and power control. */
    _settingCommands() {
        return [this._biasCommand(),
            _CMD_SEG | (this._mx ? 1 : 0),
            _CMD_COM | (this._my ? 8 : 0),
            _CMD_START_LINE | this._startLine,
            _CMD_INVERT | (this._invert ? 1 : 0),
            _CMD_ALL_ON | (this._allOn || this._sleeping ? 1 : 0),
            ...this._driveCommands()];
    }

    /** Reset, setup stream, power circuits, 100 ms, RAM clear, display on. */
    async _initSequence() {
        if (this._bus.canRead) {          // I²C: no reset line
            await this._command(_CMD_RESET);
        } else {
            await this._bus.hardwareReset();
            await sleepMs(this._resetWaitMs);
        }
        await this._command(_CMD_DISPLAY, ...this._settingCommands());
        await this._command(_CMD_POWER | 0x04, _CMD_POWER | 0x06, _CMD_POWER | 0x07);
        await sleepMs(100);
        const blank = Buffer.alloc(WIDTH);
        for (let page = 0; page <= ICON_PAGE; page++) await this._writePage(page, 0, blank);
        this._displayOn = true;
        await this._command(_CMD_DISPLAY | 1);
    }

    _showPage(page) {
        return this._writePage(page, this._ramColumn(), this._canvas.page(page));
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
        for (let page = 0; page < this._pages; page++) await this._showPage(page);
    }
}

/**
 * ST7565R 132 x 65 LCD controller-driver — minimal interface (4-wire SPI).
 *
 * Drives a monochrome LCD (typically a 128 x 64 module such as the EA DOGM128) through a display
 * connection. All drawing goes into a framebuffer of width * height / 8 bytes (page-major, bit 0 =
 * top pixel of the page); `show()` sends it page by page. The chip cannot be read. The LCD drive
 * voltage is V0 = regulationRatio * (99 + contrast) / 162 * 2.1 V. The constructor starts the
 * initialisation; every method that talks to the chip waits for it, and `ready()` resolves when done.
 *
 * @param {object} connection - DisplayConnection (4-wire, D/C = A0, RES = RSTB).
 * @param {number} [width=128] - Visible columns, 1..132.
 * @param {number} [height=64] - Rows, a multiple of 8 and at most 64.
 * @param {number} [columnOffset=4] - First SEG output wired to the panel.
 * @param {number} [bias=9] - LCD bias, 7 or 9.
 * @param {number} [regulationRatio=6.5] - 3.0..6.5 in steps of 0.5.
 * @param {number} [contrast=22] - Electronic volume 0..63.
 * @param {number} [booster=4] - Booster level 4, 5 or 6; must match the capacitor wiring.
 * @param {boolean} [segReverse=false] - Reverse the SEG direction.
 * @param {boolean} [comReverse=true] - Reverse the COM direction.
 * @param {object} [variant] - Internal: transport and booster table used by the subclasses.
 */
class ST7565Minimal extends ST756xCore {
    constructor(connection, width = 128, height = 64, columnOffset = 4, bias = 9, regulationRatio = 6.5, contrast = 22,
                booster = 4, segReverse = false, comReverse = true, variant = null) {
        const { bus, boosters } = variant || spiVariant(connection, BOOSTERS_ST7565);
        const ratioCode = checkRatio(regulationRatio);
        if (boosters[booster] === undefined) {
            throw new RangeError(`booster must be one of ${Object.keys(boosters).join(', ')}`);
        }
        super(bus, width, height, columnOffset, bias, ratioCode, contrast, segReverse, comReverse,
              { _boosters: boosters, _booster: booster, _nLine: 0, _highPower: false });
    }

    _checkBooster(level) {
        if (this._boosters[level] === undefined) {
            throw new RangeError(`booster must be one of ${Object.keys(this._boosters).join(', ')}`);
        }
        return level;
    }

    _driveCommands() {
        return [_CMD_BOOSTER, this._boosters[this._booster], ...super._driveCommands()];
    }

    async _refreshExtra() {
        if (this._nLine) await this._command(0x85, this._nLine - 1);
        if (this._highPower) await this._command(0xFF, 0x6B, 0xFE);
    }
}

/**
 * Mixin with the Full-interface methods shared by the family.
 * @param {typeof ST756xCore} Base - A Minimal class.
 * @returns {typeof ST756xCore} The class extended with the Full methods.
 */
const withFull = (Base) => class extends Base {
    /** Hook: wait after the software reset of `refresh()`, in milliseconds. */
    get _refreshWaitMs() { return 0; }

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
     * Copy a column-major bitmap (8 pixels per byte, bit 0 = top) into the framebuffer.
     * @param {number} x - Left column of the bitmap.
     * @param {number} y - Top row, a multiple of 8.
     * @param {Buffer|number[]} columns - Bitmap bytes, page row by page row.
     * @param {number} [heightPages=1] - Number of 8-pixel-high rows of the bitmap.
     */
    blit(x, y, columns, heightPages = 1) {
        this._canvas.blit(x, y, columns, heightPages);
    }

    /**
     * Write one framebuffer page to the display RAM (cheaper partial update).
     * @param {number} page - Page 0 .. height / 8 - 1; other values are ignored.
     * @returns {Promise<void>}
     */
    async showPage(page) {
        await this._ready;
        if (page >= 0 && page < this._pages) await this._showPage(page);
    }

    /**
     * Write the icon line (RAM page 8), at the same column mapping as `show()`.
     * @param {Buffer|number[]} columns - `width` bytes; bit 0 of each switches the icon at that column.
     * @returns {Promise<void>}
     */
    async writeIcons(columns) {
        if (columns.length !== this.width) throw new RangeError('columns must hold width bytes');
        await this._ready;
        await this._writePage(ICON_PAGE, this._ramColumn(), Buffer.from(Array.from(columns, (b) => b & 0x01)));
    }

    // ---- LCD drive -------------------------------------------------------------------------

    /**
     * Set the electronic volume (fine contrast). Note that the OLED drivers use 0..255.
     * @param {number} value - 0..63.
     * @returns {Promise<void>}
     */
    async setContrast(value) {
        checkContrast(value);
        this._checkDrive(this._rr, value);
        this._contrast = value;
        await this._ready;
        await this._command(_CMD_VOLUME, value);
    }

    /** Set the LCD bias. @param {number} bias - 7 (1/7) or 9 (1/9). @returns {Promise<void>} */
    async setBias(bias) {
        this._bias = checkBias(bias);
        await this._ready;
        await this._command(this._biasCommand());
    }

    /**
     * Switch the internal power circuits, for external LCD supplies.
     * @param {boolean} booster - Voltage booster.
     * @param {boolean} regulator - Voltage regulator.
     * @param {boolean} follower - Voltage follower.
     * @returns {Promise<void>}
     */
    async setPower(booster, regulator, follower) {
        await this._ready;
        this._power = (booster ? 4 : 0) | (regulator ? 2 : 0) | (follower ? 1 : 0);
        await this._command(_CMD_POWER | this._power);
    }

    // ---- display control -------------------------------------------------------------------

    /** Switch the display on or off (RAM and settings are kept). @param {boolean} on @returns {Promise<void>} */
    async setDisplay(on) {
        await this._ready;
        this._displayOn = !!on;
        await this._command(_CMD_DISPLAY | (on ? 1 : 0));
    }

    /** Enter power save (display off, then all pixels on). Allow 250 ms before removing power. @returns {Promise<void>} */
    async sleep() {
        await this._ready;
        this._displayOn = false;
        this._sleeping = true;
        await this._command(_CMD_DISPLAY, _CMD_ALL_ON | 1);
    }

    /** Leave power save, switch the display on and wait 100 ms. @returns {Promise<void>} */
    async wake() {
        await this._ready;
        this._displayOn = true;
        this._sleeping = false;
        await this._command(_CMD_ALL_ON | (this._allOn ? 1 : 0), _CMD_DISPLAY | 1);
        await sleepMs(100);
    }

    /** Invert the displayed image without changing RAM. @param {boolean} on @returns {Promise<void>} */
    async setInvert(on) {
        await this._ready;
        this._invert = !!on;
        await this._command(_CMD_INVERT | (on ? 1 : 0));
    }

    /** Force all pixels on (RAM unchanged). @param {boolean} on @returns {Promise<void>} */
    async setAllOn(on) {
        await this._ready;
        this._allOn = !!on;
        await this._command(_CMD_ALL_ON | (on ? 1 : 0));
    }

    /**
     * Mirror the picture relative to the constructor orientation, then rewrite it (changing the SEG
     * direction only affects data written afterwards). The icon line is not rewritten.
     * @param {boolean} horizontal - True to mirror the columns.
     * @param {boolean} vertical - True to mirror the rows.
     * @returns {Promise<void>}
     */
    async setFlip(horizontal, vertical) {
        await this._ready;
        this._mx = this._segReverse !== !!horizontal;
        this._my = this._comReverse !== !!vertical;
        await this._command(_CMD_SEG | (this._mx ? 1 : 0), _CMD_COM | (this._my ? 8 : 0));
        await this.show();
    }

    /** Set the RAM line shown at COM0 (hardware vertical scroll). @param {number} line - 0..63. @returns {Promise<void>} */
    async setStartLine(line) {
        await this._ready;
        this._startLine = line & 0x3F;
        await this._command(_CMD_START_LINE | this._startLine);
    }

    /** Periodic refresh: software reset, every cached setting and power control, the picture. @returns {Promise<void>} */
    async refresh() {
        await this._ready;
        await this._command(_CMD_RESET);
        if (this._refreshWaitMs) await sleepMs(this._refreshWaitMs);
        await this._command(...this._settingCommands());
        await this._refreshExtra();
        await this._command(_CMD_POWER | this._power);
        await this.show();
        await this._command(_CMD_DISPLAY | (this._displayOn ? 1 : 0));
    }

    /** Send raw bytes as one command stream. @param {...number} bytes @returns {Promise<void>} */
    async sendCommand(...bytes) {
        await this._ready;
        await this._command(...bytes);
    }
};

/**
 * ST7565R LCD controller-driver — full interface (4-wire SPI).
 *
 * Extends ST7565Minimal with drawing primitives, the icon line, contrast and drive settings, power
 * control, sleep, invert, all-on test, flip, hardware scroll, periodic refresh and raw commands.
 * Every setting sent is cached. Constructor arguments are those of ST7565Minimal.
 */
class ST7565Full extends withFull(ST7565Minimal) {
    /**
     * Set the voltage regulator resistor ratio (coarse contrast).
     * @param {number} ratio - 3.0..6.5 in steps of 0.5.
     * @returns {Promise<void>}
     */
    async setRegulationRatio(ratio) {
        this._rr = checkRatio(ratio);
        await this._ready;
        await this._command(_CMD_RATIO | this._rr);
    }

    /**
     * Set the booster level.
     * @param {number} level - ST7565: 4, 5 or 6 (must match the capacitor wiring). ST7567: 4 or 5.
     * @returns {Promise<void>}
     */
    async setBooster(level) {
        this._booster = this._checkBooster(level);
        await this._ready;
        await this._command(_CMD_BOOSTER, this._boosters[level]);
    }
}

/**
 * ST7567A / ST7567S LCD controller-driver — minimal interface (I²C).
 *
 * There is no reset line on I²C: initialization starts with a software reset, and RSTB must be tied
 * to a board reset or RC circuit. The plain ST7567 has no I²C interface; use ST7567SpiMinimal.
 *
 * @param {object} connection - I2CConnection at 0x3C..0x3F (modules usually use 0x3F).
 * @param {number} [width=128] - Visible columns, 1..132.
 * @param {number} [height=64] - Rows, a multiple of 8 and at most 64.
 * @param {number} [columnOffset=0] - First SEG output wired to the panel.
 * @param {number} [bias=9] - LCD bias, 7 or 9.
 * @param {number} [regulationRatio=5.0] - 3.0..6.5 in steps of 0.5.
 * @param {number} [contrast=32] - Electronic volume 0..63.
 * @param {number} [booster=4] - Booster level 4 or 5.
 * @param {boolean} [segReverse=false] - Reverse the SEG direction.
 * @param {boolean} [comReverse=true] - Reverse the COM direction.
 */
class ST7567Minimal extends ST7565Minimal {
    constructor(connection, width = 128, height = 64, columnOffset = 0, bias = 9, regulationRatio = 5.0, contrast = 32,
                booster = 4, segReverse = false, comReverse = true, variant = null) {
        super(connection, width, height, columnOffset, bias, regulationRatio, contrast, booster, segReverse, comReverse, variant || i2cVariant(connection));
    }
}

/**
 * ST7567A / ST7567S LCD controller-driver — full interface (I²C): every ST7565Full method plus
 * setNLine() and setHighPower(), which only the ST7567A silicon has.
 *
 * @param {object} connection - I2CConnection at 0x3C..0x3F (modules usually use 0x3F).
 * @param {number} [width=128] - Visible columns, 1..132.
 * @param {number} [height=64] - Rows, a multiple of 8 and at most 64.
 * @param {number} [columnOffset=0] - First SEG output wired to the panel.
 * @param {number} [bias=9] - LCD bias, 7 or 9.
 * @param {number} [regulationRatio=5.0] - 3.0..6.5 in steps of 0.5.
 * @param {number} [contrast=32] - Electronic volume 0..63.
 * @param {number} [booster=4] - Booster level 4 or 5.
 * @param {boolean} [segReverse=false] - Reverse the SEG direction.
 * @param {boolean} [comReverse=true] - Reverse the COM direction.
 */
class ST7567Full extends ST7565Full {
    constructor(connection, width = 128, height = 64, columnOffset = 0, bias = 9, regulationRatio = 5.0, contrast = 32,
                booster = 4, segReverse = false, comReverse = true, variant = null) {
        super(connection, width, height, columnOffset, bias, regulationRatio, contrast, booster, segReverse, comReverse, variant || i2cVariant(connection));
    }

    /**
     * Set N-line inversion (ST7567A only).
     * @param {number} lines - 1..32 lines, or 0 for frame inversion.
     * @returns {Promise<void>}
     */
    async setNLine(lines) {
        if (!(lines >= 0 && lines <= 32)) throw new RangeError('lines must be 0..32');
        await this._ready;
        this._nLine = lines;
        if (lines) await this._command(0x85, lines - 1);
        else await this._command(0x84);
    }

    /**
     * Switch the high-power mode through the extension command set (ST7567A only).
     * @param {boolean} on - True for high-power mode.
     * @returns {Promise<void>}
     */
    async setHighPower(on) {
        await this._ready;
        this._highPower = !!on;
        await this._command(0xFF, on ? 0x6B : 0x64, 0xFE);
    }
}

/**
 * ST7567 over 4-wire SPI — minimal interface.
 *
 * @param {object} connection - DisplayConnection (4-wire, D/C = A0, RES = RSTB).
 * @param {number} [width=128] - Visible columns, 1..132.
 * @param {number} [height=64] - Rows, a multiple of 8 and at most 64.
 * @param {number} [columnOffset=0] - First SEG output wired to the panel.
 * @param {number} [bias=9] - LCD bias, 7 or 9.
 * @param {number} [regulationRatio=5.0] - 3.0..6.5 in steps of 0.5.
 * @param {number} [contrast=32] - Electronic volume 0..63.
 * @param {number} [booster=4] - Booster level 4 or 5.
 * @param {boolean} [segReverse=false] - Reverse the SEG direction.
 * @param {boolean} [comReverse=true] - Reverse the COM direction.
 */
class ST7567SpiMinimal extends ST7567Minimal {
    constructor(connection, width = 128, height = 64, columnOffset = 0, bias = 9, regulationRatio = 5.0, contrast = 32,
                booster = 4, segReverse = false, comReverse = true) {
        super(connection, width, height, columnOffset, bias, regulationRatio, contrast, booster, segReverse, comReverse, spiVariant(connection, BOOSTERS_ST7567));
    }
}

/**
 * ST7567 over 4-wire SPI — full interface (see ST7567Full).
 *
 * @param {object} connection - DisplayConnection (4-wire, D/C = A0, RES = RSTB).
 * @param {number} [width=128] - Visible columns, 1..132.
 * @param {number} [height=64] - Rows, a multiple of 8 and at most 64.
 * @param {number} [columnOffset=0] - First SEG output wired to the panel.
 * @param {number} [bias=9] - LCD bias, 7 or 9.
 * @param {number} [regulationRatio=5.0] - 3.0..6.5 in steps of 0.5.
 * @param {number} [contrast=32] - Electronic volume 0..63.
 * @param {number} [booster=4] - Booster level 4 or 5.
 * @param {boolean} [segReverse=false] - Reverse the SEG direction.
 * @param {boolean} [comReverse=true] - Reverse the COM direction.
 */
class ST7567SpiFull extends ST7567Full {
    constructor(connection, width = 128, height = 64, columnOffset = 0, bias = 9, regulationRatio = 5.0, contrast = 32,
                booster = 4, segReverse = false, comReverse = true) {
        super(connection, width, height, columnOffset, bias, regulationRatio, contrast, booster, segReverse, comReverse, spiVariant(connection, BOOSTERS_ST7567));
    }
}

module.exports = { ST756xCore, withFull, sleepMs, spiVariant,
    ST7565Minimal, ST7565Full, ST7567Minimal, ST7567Full, ST7567SpiMinimal, ST7567SpiFull, WIDTH, HEIGHT, SPI_CHUNK,
};
