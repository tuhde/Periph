'use strict';

const _ADDR_SA0_LOW  = 0x3A;
const _ADDR_SA0_HIGH = 0x3B;

const _CTRL_INSTR = 0x00;
const _CTRL_DATA  = 0x40;

const _CMD_CLEAR    = 0x01;
const _CMD_HOME     = 0x02;
const _CMD_ENTRY    = 0x04;
const _CMD_DISPLAY  = 0x08;
const _CMD_SHIFT    = 0x10;
const _CMD_FUNCTION = 0x20;
const _CMD_CGRAM    = 0x40;
const _CMD_DDRAM    = 0x80;

const LAYOUT_1X24 = 0;
const LAYOUT_2X12 = 1;
const LAYOUT_2X24 = 2;
const LAYOUT_4X12 = 3;

// layout -> N, M, columns, DDRAM line start addresses
const _LAYOUTS = [
    { n: 0, m: 0, columns: 24, starts: [0x00] },
    { n: 0, m: 0, columns: 12, starts: [0x00, 0x40] },
    { n: 1, m: 0, columns: 24, starts: [0x00, 0x40] },
    { n: 1, m: 1, columns: 12, starts: [0x00, 0x20, 0x40, 0x60] },
];

const _sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

/**
 * PCF2116 character LCD controller/driver — minimal interface.
 *
 * Drives a 2 x 24 character LCD (PCF2116x, MUX 1:32, G = 0: the LCD voltage is set by the
 * external V0 input) out of the box. The chip has an HD44780-style instruction set but no
 * register map: every I2C transaction starts with a control byte (Co RS R/W 0 0 0 0 0). The
 * driver uses the plain connection `write` call with Co = 0: `0x00` followed by an instruction
 * byte, or `0x40` followed by data bytes. It never reads the busy flag; every instruction is
 * followed by a fixed wait (at least 40 us, 2 ms after Clear / Return Home). The I2C address is
 * 0x3A (SA0 = VSS) or 0x3B (SA0 = VDD); the chip supports 100 kHz at most.
 *
 * The constructor starts the initialisation (waits 2 ms for the internal power-up reset, then
 * sends Function set, Display control with the display on and the cursor off, Clear display and
 * Entry mode with increment and no shift); every method waits for it and `ready()` resolves
 * (or rejects) when it is done.
 *
 * @param {import('../../connection/connection').Connection} connection - Configured I2C
 *   connection pointing at the device (100 kHz maximum).
 */
class PCF2116Minimal {
    constructor(connection, layout = LAYOUT_2X24, generator = false) {
        this._conn = connection;
        this._display = 0x0C;
        this._entry = 0x06;
        this._setLayout(layout, generator);
        this._ready = this._init();
        this._ready.catch(() => {}); // surfaced through ready() and the first awaited call
    }

    /**
     * Resolves when the initialisation sequence is finished (rejects if it failed).
     * @returns {Promise<void>}
     */
    ready() { return this._ready; }

    _setLayout(layout, generator) {
        if (!Number.isInteger(layout) || layout < 0 || layout >= _LAYOUTS.length) {
            throw new RangeError('layout must be one of the LAYOUT_* constants');
        }
        const l = _LAYOUTS[layout];
        this._n = l.n;
        this._m = l.m;
        this._columns = l.columns;
        this._starts = l.starts;
        this._g = generator ? 1 : 0;
    }

    _functionByte() {
        return _CMD_FUNCTION | (this._n << 3) | (this._m << 2) | (this._g << 1);
    }

    async _instr(byte, waitMs = 1) {
        await this._conn.write(Buffer.from([_CTRL_INSTR, byte & 0xFF]));
        await _sleep(waitMs);
    }

    async _data(codes) {
        await this._conn.write(Buffer.concat([Buffer.from([_CTRL_DATA]), Buffer.from(codes)]));
        await _sleep(1);
    }

    async _init() {
        await _sleep(2);
        await this._instr(this._functionByte());
        await this._instr(this._display);
        await this._instr(_CMD_CLEAR, 2);
        await this._instr(this._entry);
    }

    /**
     * Clear the display (Clear display, 2 ms); the cursor goes to the top left.
     * @returns {Promise<void>}
     */
    async clear() {
        await this._ready;
        await this._instr(_CMD_CLEAR, 2);
    }

    /**
     * Return the cursor (and a shifted display) to the home position (waits 2 ms).
     * @returns {Promise<void>}
     */
    async home() {
        await this._ready;
        await this._instr(_CMD_HOME, 2);
    }

    /**
     * Move the cursor to (col, row). Out-of-range positions are ignored.
     * @param {number} col - Column, 0 .. columns - 1.
     * @param {number} row - Row, 0 .. lines - 1.
     * @returns {Promise<void>}
     */
    async setCursor(col, row) {
        await this._ready;
        if (col < 0 || row < 0 || col >= this._columns || row >= this._starts.length) return;
        await this._instr(_CMD_DDRAM | (this._starts[row] + col));
    }

    /**
     * Write text at the cursor in one data transaction. ASCII 0x20 .. 0x7E is written as is; any
     * other character becomes '?'. The cursor does not wrap to the next line (the DDRAM lines are
     * not consecutive).
     * @param {string|Buffer|number[]} text - Text, or bytes, to write.
     * @returns {Promise<void>}
     */
    async write(text) {
        await this._ready;
        const codes = [];
        for (const c of (typeof text === 'string' ? Array.from(text, (ch) => ch.codePointAt(0)) : text)) {
            codes.push(c >= 0x20 && c <= 0x7E ? c : 0x3F);
        }
        if (codes.length) await this._data(codes);
    }

    /**
     * Write one raw character code (including the CGRAM codes 0..15) at the cursor.
     * @param {number} code - Character code 0..255.
     * @returns {Promise<void>}
     */
    async writeChar(code) {
        await this._ready;
        await this._data([code & 0xFF]);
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

PCF2116Minimal.COLUMNS = 24;
PCF2116Minimal.ROWS = 2;

/**
 * PCF2116 character LCD controller/driver — full interface.
 *
 * Extends PCF2116Minimal with the four layouts of the PCF2116x / PCF2114x family, the voltage
 * generator bit, display control (on/off, cursor, blink, entry mode, shifts), 16 user characters
 * (CGRAM), raw character writes, the initialisation-by-instruction sequence and the optional
 * busy-flag read-back.
 *
 * @param {import('../../connection/connection').Connection} connection - Configured I2C
 *   connection pointing at the device (100 kHz maximum).
 * @param {number} [layout=LAYOUT_2X24] - LAYOUT_1X24, LAYOUT_2X12, LAYOUT_2X24 or LAYOUT_4X12.
 * @param {boolean} [generator=false] - Function set G bit (VLCD = V0 - 0.8 VDD).
 */
class PCF2116Full extends PCF2116Minimal {
    constructor(connection, layout = LAYOUT_2X24, generator = false) {
        super(connection, layout, generator);
        this._cgram = Buffer.alloc(128); // shadow of the 16 user characters
    }

    /**
     * Select the display layout and the voltage generator (Function set).
     * @param {number} layout - LAYOUT_1X24, LAYOUT_2X12, LAYOUT_2X24 or LAYOUT_4X12.
     * @param {boolean} [generator=false] - true = G bit set (VLCD = V0 - 0.8 VDD).
     * @returns {Promise<void>}
     */
    async configure(layout, generator = false) {
        await this._ready;
        this._setLayout(layout, generator);
        await this._instr(this._functionByte());
    }

    /** Number of display lines of the current layout. @returns {number} */
    get lines() { return this._starts.length; }

    /** Number of characters per line of the current layout. @returns {number} */
    get columns() { return this._columns; }

    /**
     * Initialise by instruction (datasheet Table 9) for a supply that misses the reset: three
     * function sets with the required waits, then the configured function set, display control,
     * clear and entry mode.
     * @returns {Promise<void>}
     */
    async resetByInstruction() {
        await this._ready;
        await _sleep(2);
        await this._instr(0x30, 2);
        await this._instr(0x30);
        await this._instr(0x30);
        await this._init();
    }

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
    async display(on) {
        await this._ready;
        await this._setDisplayBit(0x04, on);
    }

    /**
     * Show or hide the cursor (underline) and its blinking.
     * @param {boolean} on - Cursor on.
     * @param {boolean} [blink=false] - Blink on.
     * @returns {Promise<void>}
     */
    async cursor(on, blink = false) {
        await this._ready;
        await this._setDisplayBit(0x02, on);
        await this._setDisplayBit(0x01, blink);
    }

    /**
     * Set the entry mode: cursor direction and display shift on write.
     * @param {boolean} increment - true = address + 1 after a write, false = address - 1.
     * @param {boolean} [shift=false] - true = shift the display on every write.
     * @returns {Promise<void>}
     */
    async setEntryMode(increment, shift = false) {
        await this._ready;
        this._entry = _CMD_ENTRY | (increment ? 2 : 0) | (shift ? 1 : 0);
        await this._instr(this._entry);
    }

    /**
     * Shift the whole display one position (the cursor follows).
     * @param {boolean} right - true = right, false = left.
     * @returns {Promise<void>}
     */
    async shiftDisplay(right) {
        await this._ready;
        await this._instr(_CMD_SHIFT | 0x08 | (right ? 0x04 : 0));
    }

    /**
     * Shift the cursor one position.
     * @param {boolean} right - true = right, false = left.
     * @returns {Promise<void>}
     */
    async shiftCursor(right) {
        await this._ready;
        await this._instr(_CMD_SHIFT | (right ? 0x04 : 0));
    }

    /**
     * Define a user character (CGRAM) and set the address counter back to DDRAM address 0.
     * Characters 8..15 lie beyond the 6-bit Set CGRAM address, so they are reached by writing the
     * shadowed pattern of the characters below them first (the CGRAM address auto-increments
     * past 0x3F).
     * @param {number} index - Character code 0..15.
     * @param {number[]} rows - 8 row patterns, 5 bits each (bit 4 = leftmost pixel); the 8th row
     *   is ORed with the cursor.
     * @returns {Promise<void>}
     */
    async createChar(index, rows) {
        await this._ready;
        if (!Number.isInteger(index) || index < 0 || index > 15) throw new RangeError('index must be 0..15');
        if (rows.length !== 8) throw new RangeError('rows must have 8 entries');
        const base = index * 8;
        for (let i = 0; i < 8; i++) this._cgram[base + i] = rows[i] & 0x1F;
        if (index < 8) {
            await this._instr(_CMD_CGRAM | base);
            await this._data(this._cgram.subarray(base, base + 8));
        } else {
            await this._instr(_CMD_CGRAM);
            await this._data(this._cgram.subarray(0, base + 8));
        }
        await this._instr(_CMD_DDRAM);
    }

    /**
     * Write raw character codes at the cursor in one data transaction.
     * @param {Buffer|number[]} codes - Character codes (0..255).
     * @returns {Promise<void>}
     */
    async writeChars(codes) {
        await this._ready;
        if (codes.length) await this._data(codes);
    }

    /**
     * Read the busy flag and the address counter (needs a connection that can read): sends the
     * control byte with R/W = 1, then reads one byte.
     * @returns {Promise<{busy: boolean, address: number}>}
     */
    async readBusy() {
        await this._ready;
        await this._conn.write(Buffer.from([0x20]));
        const value = (await this._conn.read(1))[0];
        return { busy: (value & 0x80) !== 0, address: value & 0x7F };
    }
}

PCF2116Full.LAYOUT_1X24 = LAYOUT_1X24;
PCF2116Full.LAYOUT_2X12 = LAYOUT_2X12;
PCF2116Full.LAYOUT_2X24 = LAYOUT_2X24;
PCF2116Full.LAYOUT_4X12 = LAYOUT_4X12;

module.exports = { PCF2116Minimal, PCF2116Full };
