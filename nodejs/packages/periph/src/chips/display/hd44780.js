'use strict';

const _CMD_CLEAR    = 0x01;
const _CMD_HOME     = 0x02;
const _CMD_ENTRY    = 0x04;
const _CMD_DISPLAY  = 0x08;
const _CMD_SHIFT    = 0x10;
const _CMD_FUNCTION = 0x20;
const _CMD_CGRAM    = 0x40;
const _CMD_DDRAM    = 0x80;

const _A00 = new Map([
    [0x00A5, 0x5C], [0x2192, 0x7E], [0x2190, 0x7F], [0x00B0, 0xDF], [0x03B1, 0xE0], [0x00E4, 0xE1],
    [0x03B2, 0xE2], [0x00DF, 0xE2], [0x03B5, 0xE3], [0x00B5, 0xE4], [0x03BC, 0xE4], [0x03C3, 0xE5],
    [0x03C1, 0xE6], [0x221A, 0xE8], [0x00A2, 0xEC], [0x00F1, 0xEE], [0x00F6, 0xEF], [0x03B8, 0xF2],
    [0x221E, 0xF3], [0x03A9, 0xF4], [0x00FC, 0xF5], [0x03A3, 0xF6], [0x03C0, 0xF7], [0x00F7, 0xFD],
    [0x2588, 0xFF],
]);

const _A02 = new Map([
    [0x2302, 0x7F], [0x2191, 0x18], [0x2193, 0x19], [0x2192, 0x1A], [0x2190, 0x1B], [0x2264, 0x1C],
    [0x2265, 0x1D], [0x03B1, 0x90], [0x03C0, 0x93], [0x03A3, 0x94], [0x03C3, 0x95], [0x03C4, 0x97],
    [0x0398, 0x99], [0x03A9, 0x9A], [0x03B4, 0x9B], [0x221E, 0x9C], [0x2665, 0x9D], [0x03B5, 0x9E],
    [0x0192, 0xA8], [0x03C9, 0xB8], [0x03BC, 0xB5],
]);

const _a02Latin1 = (cp) => (cp >= 0xA1 && cp <= 0xA7) || (cp >= 0xA9 && cp <= 0xAB) || cp === 0xAE ||
    (cp >= 0xB0 && cp <= 0xB3) || (cp >= 0xB5 && cp <= 0xB7) || (cp >= 0xB9 && cp <= 0xFF);

/** Map a Unicode code point to the character code of the ROM variant ('?' if unmapped). */
function _charCode(cp, rom) {
    if (cp <= 0x0F) return cp;
    if (rom === 'A00') {
        if (cp >= 0x20 && cp <= 0x7D && cp !== 0x5C) return cp;
        if (cp >= 0xFF61 && cp <= 0xFF9F) return cp - 0xFEC0;
        return _A00.has(cp) ? _A00.get(cp) : 0x3F;
    }
    if ((cp >= 0x20 && cp <= 0x7E) || _a02Latin1(cp)) return cp;
    return _A02.has(cp) ? _A02.get(cp) : 0x3F;
}

/**
 * HD44780 character LCD (and SPLC780D, AiP31068, RW1063) — minimal interface.
 *
 * Prints text on a 16 x 2 (or 20 x 4) module through any CharLcdConnection: a PCF8574 I2C
 * backpack, a 4-bit parallel GPIO bus or a native I2C controller. The driver is write-only;
 * every instruction is followed by a fixed wait. The constructor starts the initialisation
 * sequence (interface reset, backlight on, function set, display off, clear, entry mode, display
 * on); every method waits for it and `ready()` resolves (or rejects) when it is done. Calls must
 * not overlap: await each one.
 *
 * Contrast is set by the module's V0 potentiometer, not by software: a blank or solid-block
 * display is almost always contrast.
 */
class HD44780Minimal {
    /**
     * @param {import('../../connection/charlcd').CharLcdConnection} connection - Link to the controller.
     * @param {number} [columns=16] - Characters per row.
     * @param {number} [rows=2] - 1, 2 or 4; columns * rows must not exceed 80.
     * @param {string} [rom='A00'] - Character ROM of the module, 'A00' or 'A02'.
     * @param {boolean} [tallFont=false] - 5 x 10 font (used by HD44780Full).
     * @throws {RangeError} Unsupported geometry or ROM variant.
     */
    constructor(connection, columns = 16, rows = 2, rom = 'A00', tallFont = false) {
        if (![1, 2, 4].includes(rows) || !Number.isInteger(columns) || columns < 1 || columns * rows > 80) {
            throw new RangeError('unsupported geometry: rows 1, 2 or 4 and columns * rows <= 80');
        }
        if (rom !== 'A00' && rom !== 'A02') throw new RangeError("rom must be 'A00' or 'A02'");
        this._conn = connection;
        this._columns = columns;
        this._starts = [0x00, 0x40, columns, 0x40 + columns].slice(0, rows);
        this._twoLines = rows > 1;
        this._rom = rom;
        this._tall = !!tallFont && rows === 1;
        this._display = 0x0C;    // Display ON/OFF byte: D, C, B
        this._address = 0;       // tracked DDRAM address counter
        this._increment = true;  // entry mode I/D
        this._ready = this._init();
        this._ready.catch(() => {}); // surfaced through ready() and the first awaited call
    }

    /**
     * Resolves when the initialisation sequence is finished (rejects if it failed).
     * @returns {Promise<void>}
     */
    ready() { return this._ready; }

    async _init() {
        await this._conn.resetInterface();
        await this._conn.setBacklight(true);
        let functionSet = _CMD_FUNCTION;
        if (this._conn.interfaceBits === 8) functionSet |= 0x10;
        if (this._twoLines) functionSet |= 0x08;
        if (this._tall) functionSet |= 0x04;
        await this._command(functionSet);
        await this._command(_CMD_DISPLAY);
        await this._conn.write(_CMD_CLEAR, false);
        await this._conn.delayMs(10);
        await this._command(_CMD_ENTRY | 0x02);
        await this._command(this._display);
    }

    async _command(value) {
        await this._conn.write(value, false);
        if (value <= 0x03) await this._conn.delayMs(5);
        else await this._conn.delayUs(100);
    }

    async _data(value) {
        await this._conn.write(value, true);
        await this._conn.delayUs(100);
    }

    /** Move the tracked address counter one cell, wrapping as the controller does. */
    _step(forward) {
        let address = this._address + (forward ? 1 : -1);
        if (this._twoLines) {
            if (address === 0x28) address = 0x40;
            else if (address === 0x68 || address < 0) address = forward ? 0x00 : 0x67;
            else if (address === 0x3F) address = 0x27;
        } else if (address >= 0x50) {
            address = 0x00;
        } else if (address < 0) {
            address = 0x4F;
        }
        this._address = address;
    }

    /**
     * Clear the display (spaces, address 0, shift undone, entry direction increment).
     * @returns {Promise<void>}
     */
    async clear() {
        await this._ready;
        await this._command(_CMD_CLEAR);
        this._address = 0;
        this._increment = true;
    }

    /**
     * Return the cursor to address 0 and undo a display shift; DDRAM is kept.
     * @returns {Promise<void>}
     */
    async home() {
        await this._ready;
        await this._command(_CMD_HOME);
        this._address = 0;
    }

    /**
     * Move the cursor. Out-of-range positions are ignored.
     * @param {number} col - Column, 0 .. columns - 1.
     * @param {number} row - Row, 0 .. rows - 1.
     * @returns {Promise<void>}
     */
    async setCursor(col, row) {
        await this._ready;
        if (col < 0 || row < 0 || col >= this._columns || row >= this._starts.length) return;
        this._address = this._starts[row] + col;
        await this._command(_CMD_DDRAM | this._address);
    }

    /**
     * Write text at the cursor, one cell per code point, mapped to the ROM variant. Code points
     * 0x00 .. 0x0F pass through (CGRAM characters; newline and tab are not interpreted);
     * characters the ROM does not have become '?'.
     * @param {string} text - Text to write.
     * @returns {Promise<void>}
     */
    async write(text) {
        await this._ready;
        for (const char of String(text)) await this.writeChar(_charCode(char.codePointAt(0), this._rom));
    }

    /**
     * Write one raw character code at the cursor.
     * @param {number} code - Character code 0x00 .. 0xFF.
     * @returns {Promise<void>}
     */
    async writeChar(code) {
        await this._ready;
        await this._data(code & 0xFF);
        this._step(this._increment);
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
 * HD44780 character LCD — full interface.
 *
 * Extends HD44780Minimal with the 5 x 10 font, display / cursor / blink control, the backlight,
 * entry mode, cursor and display shift, raw DDRAM addressing, user characters (CGRAM) and raw
 * instruction / data access. The constructor arguments are those of HD44780Minimal; `tallFont`
 * is only used with rows == 1.
 */
class HD44780Full extends HD44780Minimal {
    /**
     * Turn the display on or off (the DDRAM content is kept).
     * @param {boolean} on - true = display on.
     * @returns {Promise<void>}
     */
    async display(on) {
        await this._ready;
        this._display = on ? (this._display | 0x04) : (this._display & ~0x04);
        await this._command(this._display);
    }

    /**
     * Show or hide the underline cursor and the blinking block.
     * @param {boolean} on - Cursor on.
     * @param {boolean} [blink=false] - Blink on.
     * @returns {Promise<void>}
     */
    async cursor(on, blink = false) {
        await this._ready;
        this._display = (this._display & 0x0C) | (on ? 0x02 : 0) | (blink ? 0x01 : 0);
        await this._command(this._display);
    }

    /**
     * Switch the backlight; ignored where the link has none.
     * @param {boolean} on - true = backlight on.
     * @returns {Promise<void>}
     */
    async backlight(on) {
        await this._ready;
        await this._conn.setBacklight(!!on);
    }

    /**
     * Set the cursor direction and the display shift on write.
     * @param {boolean} increment - true = address + 1 after a write, false = address - 1.
     * @param {boolean} shift - true = shift the display on every write.
     * @returns {Promise<void>}
     */
    async setEntryMode(increment, shift) {
        await this._ready;
        this._increment = !!increment;
        await this._command(_CMD_ENTRY | (increment ? 0x02 : 0) | (shift ? 0x01 : 0));
    }

    /**
     * Move the cursor one position without writing.
     * @param {boolean} right - true = right, false = left.
     * @returns {Promise<void>}
     */
    async shiftCursor(right) {
        await this._ready;
        await this._command(_CMD_SHIFT | (right ? 0x04 : 0));
        this._step(!!right);
    }

    /**
     * Shift every row of the display one position; DDRAM is unchanged.
     * @param {boolean} right - true = right, false = left.
     * @returns {Promise<void>}
     */
    async shiftDisplay(right) {
        await this._ready;
        await this._command(_CMD_SHIFT | 0x08 | (right ? 0x04 : 0));
    }

    /**
     * Set the raw DDRAM address, for text beyond the visible window.
     * @param {number} address - 0x00 .. 0x7F.
     * @returns {Promise<void>}
     */
    async setDdramAddress(address) {
        await this._ready;
        this._address = address & 0x7F;
        await this._command(_CMD_DDRAM | this._address);
    }

    /**
     * Define a user character in CGRAM and restore the DDRAM address. It is shown by character
     * code `index` (tall font: index * 2).
     * @param {number} index - 0 .. 7 (tall font: 0 .. 3).
     * @param {number[]} rows - 8 row patterns of 5 bits, bit 4 = leftmost (tall font: 10 rows).
     * @returns {Promise<void>}
     * @throws {RangeError} Bad index or row count.
     */
    async createChar(index, rows) {
        await this._ready;
        const count = this._tall ? 10 : 8;
        if (!Number.isInteger(index) || index < 0 || index >= (this._tall ? 4 : 8)) {
            throw new RangeError('index out of range');
        }
        if (rows.length !== count) throw new RangeError(`rows must have ${count} entries`);
        const base = index * (this._tall ? 16 : 8);
        // With a decrementing address counter the pattern is written from its last row.
        const order = Array.from({ length: count }, (_, i) => (this._increment ? i : count - 1 - i));
        await this._command(_CMD_CGRAM | (base + order[0]));
        for (const i of order) await this._data(rows[i] & 0x1F);
        await this._command(_CMD_DDRAM | this._address);
    }

    /**
     * Send a raw instruction; waits 5 ms for 0x01 .. 0x03, else 100 us. Bypasses the address
     * tracking: call setCursor() afterwards.
     * @param {number} value - Instruction byte.
     * @returns {Promise<void>}
     */
    async sendCommand(value) {
        await this._ready;
        await this._command(value & 0xFF);
    }

    /**
     * Send a raw data byte. Bypasses the address tracking: call setCursor() afterwards.
     * @param {number} value - Data byte.
     * @returns {Promise<void>}
     */
    async sendData(value) {
        await this._ready;
        await this._data(value & 0xFF);
    }
}

module.exports = { HD44780Minimal, HD44780Full };
