'use strict';

const COLUMNS = 16;
const ROWS = 2;
const SUPPLY_3V3 = 0;
const SUPPLY_5V = 1;

const _CMD_CLEAR    = 0x01;
const _CMD_HOME     = 0x02;
const _CMD_ENTRY    = 0x04;
const _CMD_DISPLAY  = 0x08;
const _CMD_SHIFT    = 0x10;
const _CMD_FUNCTION = 0x20;
const _CMD_CGRAM    = 0x40;
const _CMD_DDRAM    = 0x80;
const _CMD_BIAS     = 0x10;   // table 1: 0x10 | BS << 3 | F2..F0
const _CMD_ICONADDR = 0x40;   // table 1
const _CMD_POWER    = 0x50;   // table 1: | Ion << 3 | Bon << 2 | C5 << 1 | C4
const _CMD_FOLLOWER = 0x60;   // table 1: | Fon << 3 | Rab2..0
const _CMD_CONTRAST = 0x70;   // table 1: | C3..C0

/**
 * ST7032 character LCD controller (I2C, 3.3 V) — minimal interface.
 *
 * Prints text on a 2 x 16 module such as the Newhaven NHD-C0216CiZ through an
 * I2CCharLcdConnection (specs/transport_charlcd.md). The HD44780-compatible instruction set has
 * an extension table (Function Set IS = 1) for bias / oscillator, booster, follower and contrast;
 * the 3.3 V preset is sent at initialisation. The driver is write-only: every instruction and
 * data byte is followed by a fixed wait (30 us, 2 ms after Clear / Return Home).
 *
 * The constructor starts the initialisation sequence; every method waits for it, and `ready()`
 * resolves (or rejects) when it is done. Calls must not overlap: await each one.
 */
class ST7032Minimal {
    /**
     * @param {object} connection - A CharLcdConnection (I2CCharLcdConnection, address 0x3E, <= 400 kHz).
     * @param {number} [lines=2] - 1 or 2 (ST7032Full passes its own).
     * @param {number} [columns=16] - 8 or 16.
     * @param {number} [supply=SUPPLY_3V3] - SUPPLY_3V3 (booster on) or SUPPLY_5V (booster off).
     * @param {?number} [contrast=null] - Contrast C5..C0 0..63, or null for the preset of the supply.
     * @throws {RangeError} Unsupported lines, columns or supply.
     */
    constructor(connection, lines = ROWS, columns = COLUMNS, supply = SUPPLY_3V3, contrast = null) {
        if (lines !== 1 && lines !== 2) throw new RangeError('lines must be 1 or 2');
        if (columns !== 8 && columns !== 16) throw new RangeError('columns must be 8 or 16');
        if (supply !== SUPPLY_3V3 && supply !== SUPPLY_5V) throw new RangeError('supply must be SUPPLY_3V3 or SUPPLY_5V');
        this._conn = connection;
        this._lines = lines;
        this._columns = columns;
        this._physN = lines === 2 ? 1 : 0;
        this._n = this._physN;          // Function Set N
        this._dh = 0;                   // Function Set DH
        this._bon = supply === SUPPLY_3V3 ? 1 : 0;
        this._contrast = supply === SUPPLY_3V3 ? 40 : 9;   // C5..C0
        if (contrast !== null && contrast !== undefined) this._contrast = contrast & 0x3F;
        this._ion = 0;
        this._fon = 1;
        this._rab = 4;
        this._bs = 0;                   // bias 1/5
        this._f = 4;                    // oscillator F2..F0
        this._display = 0x0C;           // Display ON/OFF byte
        this._entry = 0x06;             // Entry Mode byte
        this._addr = 0;                 // cached DDRAM address
        this._ready = this._initSequence();
        this._ready.catch(() => {}); // surfaced through ready() and the first awaited call
    }

    /** Characters per line. @returns {number} */
    get columns() { return this._columns; }

    /** Number of lines. @returns {number} */
    get rows() { return this._lines; }

    /**
     * Resolves when the initialisation sequence is finished (rejects if it failed).
     * @returns {Promise<void>}
     */
    ready() { return this._ready; }

    // ---- internals -------------------------------------------------------------------------

    /** Send one instruction byte and wait `waitUs` microseconds. */
    async _instr(byte, waitUs = 30) {
        await this._conn.write(byte & 0xFF, false);
        if (waitUs >= 1000) await this._conn.delayMs(Math.ceil(waitUs / 1000));
        else await this._conn.delayUs(waitUs);
    }

    /** Send one data byte and wait 30 us. */
    async _data(byte) {
        await this._conn.write(byte & 0xFF, true);
        await this._conn.delayUs(30);
    }

    async _setDdram(addr) {
        this._addr = addr & 0x7F;
        await this._instr(_CMD_DDRAM | this._addr);
    }

    /** Function Set byte (DL = 1) for the cached N / DH and instruction table 0 or 1. */
    _function(table) {
        return _CMD_FUNCTION | 0x10 | (this._n << 3) | (this._dh << 2) | (table & 1);
    }

    /** Power/ICON/Contrast high byte from the cached Ion, Bon and contrast. */
    _powerByte() {
        return _CMD_POWER | (this._ion << 3) | (this._bon << 2) | ((this._contrast >> 4) & 3);
    }

    _biasByte() { return _CMD_BIAS | (this._bs << 3) | this._f; }

    /** Power-up wait and the initialisation sequence of the spec. */
    async _initSequence() {
        await this._conn.resetInterface();
        await this._instr(this._function(1));
        await this._instr(this._biasByte());
        await this._instr(_CMD_CONTRAST | (this._contrast & 0x0F));
        await this._instr(this._powerByte());
        await this._instr(_CMD_FOLLOWER | (this._fon << 3) | this._rab);
        await this._conn.delayMs(200);           // booster / V0 settle
        await this._instr(this._function(0));
        await this._instr(this._display);
        await this._instr(_CMD_CLEAR, 2000);
        await this._instr(this._entry);
        this._addr = 0;
    }

    // ---- public API ------------------------------------------------------------------------

    /**
     * Clear the display (Clear Display, 2 ms); the cursor goes to the top left.
     * @returns {Promise<void>}
     */
    async clear() {
        await this._ready;
        await this._instr(_CMD_CLEAR, 2000);
        this._addr = 0;
    }

    /**
     * Return the cursor (and a shifted display) to the home position (Return Home, 2 ms).
     * @returns {Promise<void>}
     */
    async home() {
        await this._ready;
        await this._instr(_CMD_HOME, 2000);
        this._addr = 0;
    }

    /**
     * Move the cursor. Out-of-range positions are ignored.
     * @param {number} col - Column, 0 .. columns - 1.
     * @param {number} row - Row, 0 .. rows - 1.
     * @returns {Promise<void>}
     */
    async setCursor(col, row) {
        await this._ready;
        const rows = this._dh ? 1 : this._lines;
        if (col < 0 || row < 0 || col >= this._columns || row >= rows) return;
        await this._setDdram(row * 0x40 + col);
    }

    /**
     * Write text at the cursor, one data byte per character with a 30 us gap. ASCII
     * 0x20 .. 0x7D is written as is; any other character becomes '?'. The cursor does not wrap
     * to the next line.
     * @param {string} text - Text to write.
     * @returns {Promise<void>}
     */
    async write(text) {
        await this._ready;
        for (const char of String(text)) {
            const c = char.codePointAt(0);
            await this.writeChar(c >= 0x20 && c <= 0x7D ? c : 0x3F);
        }
    }

    /**
     * Write one raw character code (including the CGRAM codes 0..7) at the cursor.
     * @param {number} code - Character code 0..255.
     * @returns {Promise<void>}
     */
    async writeChar(code) {
        await this._ready;
        await this._data(code);
        this._addr = (this._addr + 1) & 0x7F;
    }

    /**
     * Move the cursor to (col, row) and write text.
     * @param {number} col - Column.
     * @param {number} row - Row.
     * @param {string} text - Text to write.
     * @returns {Promise<void>}
     */
    async printAt(col, row, text) {
        await this.setCursor(col, row);
        await this.write(text);
    }
}

/**
 * ST7032 character LCD controller — full interface.
 *
 * Extends ST7032Minimal with 1 or 2 lines of 8 or 16 columns at 3.3 V or 5 V, display control
 * (on/off, cursor, blink, entry mode, shift), contrast, booster, follower, bias, oscillator
 * frequency, custom characters (CGRAM), double height, ICON RAM and raw instructions.
 *
 * Constructor: `new ST7032Full(connection, lines = 2, columns = 16, supply = SUPPLY_3V3,
 * contrast = null)`; unsupported values throw a RangeError.
 */
class ST7032Full extends ST7032Minimal {
    async _setDisplayBit(mask, on) {
        this._display = on ? (this._display | mask) : (this._display & ~mask);
        this._display = (this._display & 0x07) | _CMD_DISPLAY;
        await this._instr(this._display);
    }

    /**
     * Turn the display on or off (the DDRAM content is kept).
     * @param {boolean} on - true = display on.
     * @returns {Promise<void>}
     */
    async display(on) { await this._ready; await this._setDisplayBit(0x04, on); }

    /**
     * Show or hide the cursor and its blinking block.
     * @param {boolean} on - Underline cursor.
     * @param {boolean} [blink=false] - Blinking character block.
     * @returns {Promise<void>}
     */
    async cursor(on, blink = false) {
        await this._ready;
        await this._setDisplayBit(0x02, on);
        await this._setDisplayBit(0x01, blink);
    }

    /**
     * Set the entry mode: cursor direction and display shift on write.
     * @param {boolean} increment - true = cursor moves right (address + 1), false = left.
     * @param {boolean} [shift=false] - true = shift the display on every write.
     * @returns {Promise<void>}
     */
    async setEntryMode(increment, shift = false) {
        await this._ready;
        this._entry = _CMD_ENTRY | (increment ? 2 : 0) | (shift ? 1 : 0);
        await this._instr(this._entry);
    }

    /**
     * Shift the cursor one position.
     * @param {boolean} right - true = right, false = left.
     * @returns {Promise<void>}
     */
    async shiftCursor(right) { await this._ready; await this._instr(_CMD_SHIFT | (right ? 0x04 : 0)); }

    /**
     * Shift the whole display one position (the cursor follows).
     * @param {boolean} right - true = right, false = left.
     * @returns {Promise<void>}
     */
    async shiftDisplay(right) { await this._ready; await this._instr(_CMD_SHIFT | 0x08 | (right ? 0x04 : 0)); }

    /**
     * Return the cursor and a shifted display to the home position (2 ms).
     * @returns {Promise<void>}
     */
    async returnHome() { await this.home(); }

    /**
     * Set a raw DDRAM address (for use with display shift).
     * @param {number} address - DDRAM address 0..0x7F.
     * @returns {Promise<void>}
     */
    async setDdramAddress(address) { await this._ready; await this._setDdram(address); }

    // ---- contrast and supply ---------------------------------------------------------------

    async _extBegin() { await this._instr(this._function(1)); }
    async _extEnd() { await this._instr(this._function(0)); }

    /**
     * Set the contrast C5..C0.
     * @param {number} value - Contrast 0..63.
     * @returns {Promise<void>}
     */
    async setContrast(value) {
        await this._ready;
        this._contrast = value & 0x3F;
        await this._extBegin();
        await this._instr(this._powerByte());
        await this._instr(_CMD_CONTRAST | (this._contrast & 0x0F));
        await this._extEnd();
    }

    /**
     * Switch the voltage booster on or off (needed at 3.3 V).
     * @param {boolean} on - true = booster on.
     * @returns {Promise<void>}
     */
    async setBooster(on) {
        await this._ready;
        this._bon = on ? 1 : 0;
        await this._extBegin();
        await this._instr(this._powerByte());
        await this._extEnd();
    }

    /**
     * Set the voltage follower and the V0 amplification.
     * @param {boolean} on - true = follower on.
     * @param {number} ratio - Rab2..Rab0 0..7: 1 + Rb/Ra = 1, 1.25, 1.5, 1.8, 2, 2.5, 3, 3.75.
     * @returns {Promise<void>}
     */
    async setFollower(on, ratio) {
        await this._ready;
        this._fon = on ? 1 : 0;
        this._rab = ratio & 7;
        await this._extBegin();
        await this._instr(_CMD_FOLLOWER | (this._fon << 3) | this._rab);
        await this._extEnd();
    }

    /**
     * Set the LCD bias: 1/5 (default) or 1/4. The oscillator frequency is kept.
     * @param {boolean} quarter - true = 1/4 bias, false = 1/5 bias.
     * @returns {Promise<void>}
     */
    async setBias(quarter) {
        await this._ready;
        this._bs = quarter ? 1 : 0;
        await this._extBegin();
        await this._instr(this._biasByte());
        await this._extEnd();
    }

    /**
     * Set the internal oscillator frequency F2..F0; the bias is kept.
     * @param {number} value - 0..7 (about 120 Hz at 0 to 347 Hz at 7 frame frequency, 4 = 183 Hz).
     * @returns {Promise<void>}
     */
    async setOscFrequency(value) {
        await this._ready;
        this._f = value & 7;
        await this._extBegin();
        await this._instr(this._biasByte());
        await this._extEnd();
    }

    // ---- custom characters and special modes -----------------------------------------------

    /**
     * Define a user character (CGRAM) and restore the DDRAM address.
     * @param {number} index - Character code 0..7.
     * @param {number[]} rows - 8 row patterns, 5 bits each (bit 4 = leftmost pixel).
     * @returns {Promise<void>}
     */
    async createChar(index, rows) {
        await this._ready;
        const saved = this._addr;
        await this._instr(_CMD_CGRAM | ((index & 7) << 3));
        for (let i = 0; i < 8; i++) await this._data(rows[i] & 0x1F);
        await this._setDdram(saved);
    }

    /**
     * Double-height font: one line of `columns` characters, only row 0 addressable. On switches
     * to 1-line mode (N = 0, DH = 1); off restores N for the line count and DH = 0. The cursor
     * goes to (0, 0); DDRAM is not cleared.
     * @param {boolean} on - Double height on.
     * @returns {Promise<void>}
     */
    async setDoubleHeight(on) {
        await this._ready;
        if (on) { this._n = 0; this._dh = 1; }
        else { this._n = this._physN; this._dh = 0; }
        await this._instr(this._function(0));
        await this._setDdram(0);
    }

    /**
     * Turn the ICON display on or off (the reference module has no icons).
     * @param {boolean} on - true = ICON display on.
     * @returns {Promise<void>}
     */
    async icon(on) {
        await this._ready;
        this._ion = on ? 1 : 0;
        await this._extBegin();
        await this._instr(this._powerByte());
        await this._extEnd();
    }

    /**
     * Write one ICON RAM byte.
     * @param {number} address - ICON RAM address 0..15.
     * @param {number} value - Byte to store.
     * @returns {Promise<void>}
     */
    async writeIcon(address, value) {
        await this._ready;
        const saved = this._addr;
        await this._extBegin();
        await this._instr(_CMD_ICONADDR | (address & 0x0F));
        await this._data(value);
        await this._extEnd();
        await this._setDdram(saved);
    }

    /**
     * Send any instruction byte; waits 2 ms for 0x01..0x03, else 30 us.
     * @param {number} instruction - Instruction byte.
     * @returns {Promise<void>}
     */
    async sendCommand(instruction) {
        await this._ready;
        const b = instruction & 0xFF;
        await this._instr(b, b >= 1 && b <= 3 ? 2000 : 30);
    }

    /**
     * Send any data byte and wait 30 us.
     * @param {number} value - Data byte.
     * @returns {Promise<void>}
     */
    async sendData(value) { await this.writeChar(value); }
}

module.exports = { ST7032Minimal, ST7032Full, COLUMNS, ROWS, SUPPLY_3V3, SUPPLY_5V };
