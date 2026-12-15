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

const LAYOUT_2_LINES = 0;
const LAYOUT_1_LINE = 1;
const LAYOUT_1_LINE_MUX9 = 2;

const _CHARSETS = { 2119: 'ADFIRS', 2113: 'ADEW' };
const _TC_CODE = [0, 2, 1, 3];

const _sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

function _vlcdCode(volts) {
    if (!(volts >= 2.2 && volts <= 6.5)) throw new RangeError('vlcd must be 2.2 .. 6.5 V');
    return Math.min(58, Math.round((volts - 1.82) / 0.08));
}

/**
 * PCF2119x / PCF2113x character LCD controller/driver with icons — minimal interface.
 *
 * Drives a 2 x 16 (PCF2119x) or 2 x 12 (PCF2113x) character LCD. The chip is the successor of
 * the PCF2116 (HD44780-style instructions, control-byte framing) with an extended instruction
 * table (H = 1) for icons, software-set LCD voltage, temperature compensation and display
 * mirroring. Every I2C transaction starts with a control byte (Co RS 000000); the driver uses the
 * plain connection `write` call with Co = 0: `0x00` followed by an instruction byte, or `0x40`
 * followed by data bytes. It never reads the busy flag; every instruction is followed by a fixed
 * wait (at least 40 us, 2 ms after Clear / Return Home). The I2C address is 0x3A (SA0 = VSS) or
 * 0x3B (SA0 = VDD); 400 kHz at most.
 *
 * The PCF2119 needs an external reset on its POR pin, which the driver does not drive. The
 * constructor starts the initialisation by instruction (works with and without it), zeroes the
 * CGRAM (it also holds the icons), clears the display and switches it on; every method waits for
 * it and `ready()` resolves (or rejects) when it is done.
 *
 * LCD voltage: with `vlcd = null` the internal voltage generator stays OFF, which is right for
 * modules with an external VLCD supply (switching the generator on against an external supply
 * damages the chip). A module without an external supply shows nothing until `vlcd` (volts,
 * 2.2 .. 6.5) is given.
 *
 * @param {import('../../connection/connection').Connection} connection - Configured I2C
 *   connection pointing at the device (400 kHz maximum).
 * @param {number} [variant=2119] - 2119 or 2113.
 * @param {string} [charset='A'] - Character ROM of the type number: A, D, F, I, R, S (PCF2119)
 *   or A, D, E, W (PCF2113).
 * @param {number|null} [vlcd=null] - Internal LCD voltage in volts (2.2 .. 6.5), or null for
 *   generator off.
 * @throws {RangeError} Unknown variant, character set not available for the variant, or vlcd
 *   out of range.
 */
class PCF2119Minimal {
    constructor(connection, variant = 2119, charset = 'A', vlcd = null) {
        if (!(variant in _CHARSETS)) throw new RangeError('variant must be 2119 or 2113');
        const cs = String(charset).toUpperCase();
        if (cs.length !== 1 || !_CHARSETS[variant].includes(cs)) {
            throw new RangeError('charset not available for this variant');
        }
        this._conn = connection;
        this._variant = variant;
        this._charset = cs;
        this._offset = 'EFRS'.includes(cs) ? 0x80 : 0;
        this._fullcols = variant === 2119 ? 16 : 12;
        this._nicons = variant === 2119 ? 160 : 120;
        this._iaddr = this._nicons / 5;
        this._layout = 0;
        this._applyLayout();
        this._va = vlcd === null || vlcd === undefined ? 0 : _vlcdCode(vlcd);
        this._vb = 0;
        this._stages = 4;
        this._tc = 0;
        this._screen = 0;
        this._dispCfg = 0;
        this._iconCtl = 0;
        this._icons = new Uint8Array(32);
        this._iblink = new Uint8Array(32);
        this._display = 0x0C;
        this._entry = 0x06;
        this._addr = 0;
        this._ready = this._init();
        this._ready.catch(() => {}); // surfaced through ready() and the first awaited call
    }

    /**
     * Resolves when the initialisation sequence is finished (rejects if it failed).
     * @returns {Promise<void>}
     */
    ready() { return this._ready; }

    _applyLayout() {
        if (this._layout === 1) {
            this._columns = 2 * this._fullcols;
            this._starts = [0x00];
        } else if (this._layout === 2) {
            this._columns = this._fullcols;
            this._starts = [0x00];
        } else {
            this._columns = this._fullcols;
            this._starts = [0x00, 0x40];
        }
    }

    _functionByte(h) {
        const m = this._layout === 1 ? 0 : 1;
        const sl = this._layout === 2 ? 1 : 0;
        return _CMD_FUNCTION | 0x10 | (m << 2) | (sl << 1) | h;
    }

    async _instr(byte, waitMs = 1) {
        await this._conn.write(Buffer.from([_CTRL_INSTR, byte & 0xFF]));
        await _sleep(waitMs);
    }

    async _data(codes) {
        await this._conn.write(Buffer.concat([Buffer.from([_CTRL_DATA]), Buffer.from(codes)]));
        await _sleep(1);
    }

    async _extRestore() {
        await this._instr(0x02 | this._screen);
        await this._instr(0x04 | this._dispCfg);
        await this._instr(0x08 | this._iconCtl);
        await this._instr(0x10 | _TC_CODE[this._tc]);
        await this._instr(0x40 | (this._stages - 2));
        await this._instr(0x80 | this._va);
        await this._instr(0xC0 | this._vb);
    }

    async _init() {
        await _sleep(2);
        await this._instr(0x30, 2);
        await this._instr(0x30, 2);
        await this._instr(0x30);
        await this._instr(this._functionByte(1));
        await this._extRestore();
        await this._instr(this._functionByte(0));
        await this._instr(_CMD_DISPLAY);
        await this._instr(_CMD_DDRAM);
        await this._instr(_CMD_CGRAM);
        await this._data(Buffer.alloc(128));
        this._entry = 0x06;
        await this._clearDisplay();
        await this._instr(this._entry);
        this._display = 0x0C;
        await this._instr(this._display);
    }

    async _clearDisplay() {
        if (this._charset === 'R') {
            // Clear display would leave the 0x20 glyph; fill the DDRAM with the blank 0xA0.
            await this._instr(0x06);
            await this._instr(_CMD_DDRAM);
            await this._data(Buffer.alloc(80, 0xA0));
            await this._instr(_CMD_HOME, 2);
            this._entry = 0x06 | (this._entry & 1);
            await this._instr(this._entry);
        } else {
            await this._instr(_CMD_CLEAR, 2);
        }
        this._addr = 0;
    }

    _advance(n) {
        this._addr = ((this._entry & 2) ? this._addr + n : this._addr - n) & 0x7F;
    }

    /**
     * Clear the display (2 ms); the cursor goes to the top left. Set R shows the 0x20 glyph after
     * Clear display, so the driver fills the DDRAM with the blank 0xA0 instead.
     * @returns {Promise<void>}
     */
    async clear() {
        await this._ready;
        await this._clearDisplay();
    }

    /**
     * Return the cursor (and a shifted display) to the home position (waits 2 ms).
     * @returns {Promise<void>}
     */
    async home() {
        await this._ready;
        await this._instr(_CMD_HOME, 2);
        this._addr = 0;
    }

    /**
     * Move the cursor to (col, row). Out-of-range positions are ignored.
     * @param {number} col - Column, 0 .. columns - 1.
     * @param {number} row - Row, 0 .. rows - 1.
     * @returns {Promise<void>}
     */
    async setCursor(col, row) {
        await this._ready;
        if (col < 0 || row < 0 || col >= this._columns || row >= this._starts.length) return;
        this._addr = this._starts[row] + col;
        await this._instr(_CMD_DDRAM | this._addr);
    }

    /**
     * Write text at the cursor in one data transaction. ASCII 0x20 .. 0x7E is written as is
     * (offset by 0x80 for the character sets E, F, R and S, whose ROM holds ASCII at
     * 0xA0 .. 0xFF); any other character becomes '?'. The cursor does not wrap to the next line.
     * @param {string|Buffer|number[]} text - Text, or bytes, to write.
     * @returns {Promise<void>}
     */
    async write(text) {
        await this._ready;
        const codes = [];
        for (const c of (typeof text === 'string' ? Array.from(text, (ch) => ch.codePointAt(0)) : text)) {
            codes.push((c >= 0x20 && c <= 0x7E ? c : 0x3F) | this._offset);
        }
        if (codes.length) {
            await this._data(codes);
            this._advance(codes.length);
        }
    }

    /**
     * Write one raw character code (including the CGRAM codes 0..15) at the cursor.
     * @param {number} code - Character code 0..255.
     * @returns {Promise<void>}
     */
    async writeChar(code) {
        await this._ready;
        await this._data([code & 0xFF]);
        this._advance(1);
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

    /** Number of display rows of the current layout. @returns {number} */
    get rows() { return this._starts.length; }

    /** Number of characters per line of the current layout. @returns {number} */
    get columns() { return this._columns; }
}

PCF2119Minimal.ROWS = 2;

/**
 * PCF2119x / PCF2113x character LCD controller/driver with icons — full interface.
 *
 * Extends PCF2119Minimal with the display layouts, display control (on/off, cursor, blink, entry
 * mode, shifts), the LCD voltage generator (character and icon voltage, stages, temperature
 * coefficient), 160 / 120 icons with blink, mirroring, 16 user characters (CGRAM), raw character
 * writes, re-initialisation and the optional busy-flag read-back.
 *
 * Characters 0..3 (PCF2113: 0..2) of the CGRAM are the icon patterns, 4..7 (4..6) the blink phase
 * of the icons; `createChar` on these codes overwrites icons.
 *
 * Constructor arguments are those of PCF2119Minimal (connection, variant, charset, vlcd).
 */
class PCF2119Full extends PCF2119Minimal {
    /**
     * Select the display layout (Function set); updates `rows` and `columns`.
     * @param {number} layout - LAYOUT_2_LINES, LAYOUT_1_LINE or LAYOUT_1_LINE_MUX9.
     * @returns {Promise<void>}
     */
    async configure(layout) {
        await this._ready;
        if (![0, 1, 2].includes(layout)) throw new RangeError('layout must be one of the LAYOUT_* constants');
        this._layout = layout;
        this._applyLayout();
        await this._instr(this._functionByte(0));
    }

    /**
     * Run the initialisation sequence again with the current layout and voltage settings. Clears
     * the text, the CGRAM and the icons.
     * @returns {Promise<void>}
     */
    async resetByInstruction() {
        await this._ready;
        this._icons = new Uint8Array(32);
        this._iblink = new Uint8Array(32);
        await this._init();
    }

    async _setDisplayBit(mask, on) {
        this._display = on ? (this._display | mask) : (this._display & ~mask);
        this._display = (this._display & 0x07) | _CMD_DISPLAY;
        await this._instr(this._display);
    }

    /**
     * Turn the display on or off (the DDRAM content is kept; the voltage generator stops).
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
        this._addr = (this._addr + (right ? 1 : -1)) & 0x7F;
        await this._instr(_CMD_SHIFT | (right ? 0x04 : 0));
    }

    async _ext(...instructions) {
        await this._instr(this._functionByte(1));
        for (const b of instructions) await this._instr(b);
        await this._instr(this._functionByte(0));
    }

    /**
     * Set the LCD voltage VA of the character mode.
     * @param {number|null} [volts=null] - 2.2 .. 6.5 V (never above 6.5 V), or null to switch the
     *   generator off (external VLCD supply).
     * @returns {Promise<void>}
     */
    async setVlcd(volts = null) {
        await this._ready;
        this._va = volts === null ? 0 : _vlcdCode(volts);
        await this._ext(0x80 | this._va);
    }

    /**
     * Set the LCD voltage VB used in the icon mode.
     * @param {number|null} [volts=null] - 2.2 .. 6.5 V, or null for generator off.
     * @returns {Promise<void>}
     */
    async setIconVlcd(volts = null) {
        await this._ready;
        this._vb = volts === null ? 0 : _vlcdCode(volts);
        await this._ext(0xC0 | this._vb);
    }

    /**
     * Set the number of stages of the high-voltage generator.
     * @param {number} stages - 2, 3 or 4 (reset value 4).
     * @returns {Promise<void>}
     */
    async setVoltageMultiplier(stages) {
        await this._ready;
        if (![2, 3, 4].includes(stages)) throw new RangeError('stages must be 2, 3 or 4');
        this._stages = stages;
        await this._ext(0x40 | (stages - 2));
    }

    /**
     * Set the temperature coefficient of the LCD voltage.
     * @param {number} level - 0..3 = -0.16, -0.18, -0.21, -0.24 %/K.
     * @returns {Promise<void>}
     */
    async setTemperatureCoefficient(level) {
        await this._ready;
        if (!Number.isInteger(level) || level < 0 || level > 3) throw new RangeError('level must be 0..3');
        this._tc = level;
        await this._ext(0x10 | _TC_CODE[level]);
    }

    /**
     * Mirror the display columns and/or rows (both = rotate by 180 degrees).
     * @param {boolean} mirrorColumns - true = mirror the columns (P).
     * @param {boolean} mirrorRows - true = mirror the rows (Q).
     * @returns {Promise<void>}
     */
    async setOrientation(mirrorColumns, mirrorRows) {
        await this._ready;
        this._dispCfg = (mirrorColumns ? 2 : 0) | (mirrorRows ? 1 : 0);
        await this._ext(0x04 | this._dispCfg);
    }

    /**
     * Select the split-screen column connection (L bit).
     * @param {boolean} mirrored - true = mirrored connection, false = standard.
     * @returns {Promise<void>}
     */
    async setScreen(mirrored) {
        await this._ready;
        this._screen = mirrored ? 1 : 0;
        await this._ext(0x02 | this._screen);
    }

    async _cgramWrite(address, data) {
        const fix = (this._entry & 3) !== 2;
        if (fix) await this._instr(0x06);
        await this._instr(_CMD_DDRAM | (address & 0x40));
        await this._instr(_CMD_CGRAM | (address & 0x3F));
        await this._data(data);
        await this._instr(_CMD_DDRAM | this._addr);
        if (fix) await this._instr(this._entry);
    }

    async _writeOddPhase(start, count) {
        const buf = Buffer.alloc(count);
        for (let i = 0; i < count; i++) buf[i] = this._icons[start + i] & ~this._iblink[start + i] & 0x1F;
        await this._cgramWrite(32 + start, buf);
    }

    /**
     * Define a user character (CGRAM) and restore the DDRAM address.
     * @param {number} index - Character code 0..15 (0..3 / 4..7 double as icon patterns).
     * @param {number[]} rows - 8 row patterns, 5 bits each (bit 4 = leftmost pixel); the 8th row
     *   is ORed with the cursor.
     * @returns {Promise<void>}
     */
    async createChar(index, rows) {
        await this._ready;
        if (!Number.isInteger(index) || index < 0 || index > 15) throw new RangeError('index must be 0..15');
        if (rows.length !== 8) throw new RangeError('rows must have 8 entries');
        await this._cgramWrite(index * 8, Buffer.from(Array.from(rows, (r) => r & 0x1F)));
    }

    /**
     * Set the icon control bits IM, IB and DM. Switching the blink on writes the blink-phase icon
     * bytes. `direct = true` sets VLCD = VDD2 and must NOT be used with an external VLCD supply.
     * @param {boolean} iconsOnly - true = icon-only mode (MUX 1:2).
     * @param {boolean} [blink=false] - true = icon blink enabled.
     * @param {boolean} [direct=false] - true = direct mode.
     * @returns {Promise<void>}
     */
    async setIconMode(iconsOnly, blink = false, direct = false) {
        await this._ready;
        const wasBlinking = (this._iconCtl & 2) !== 0;
        this._iconCtl = (iconsOnly ? 4 : 0) | (blink ? 2 : 0) | (direct ? 1 : 0);
        await this._ext(0x08 | this._iconCtl);
        if (blink && !wasBlinking) await this._writeOddPhase(0, this._iaddr);
    }

    /**
     * Switch one icon on or off.
     * @param {number} index - Icon 0..159 (PCF2113: 0..119).
     * @param {boolean} on - true = icon on.
     * @param {boolean} [blink=false] - true = the icon blinks while the icon blink is enabled.
     * @returns {Promise<void>}
     */
    async setIcon(index, on, blink = false) {
        await this._ready;
        if (!Number.isInteger(index) || index < 0 || index >= this._nicons) {
            throw new RangeError('icon index out of range');
        }
        const a = Math.floor(index / 5);
        const bit = 1 << (4 - (index % 5));
        if (on) this._icons[a] |= bit; else this._icons[a] &= ~bit;
        if (on && blink) this._iblink[a] |= bit; else this._iblink[a] &= ~bit;
        await this._cgramWrite(a, Buffer.from([this._icons[a]]));
        if (this._iconCtl & 2) await this._writeOddPhase(a, 1);
    }

    /**
     * Switch all icons off.
     * @returns {Promise<void>}
     */
    async clearIcons() {
        await this._ready;
        this._icons = new Uint8Array(32);
        this._iblink = new Uint8Array(32);
        await this._cgramWrite(0, Buffer.alloc(this._iaddr));
        if (this._iconCtl & 2) await this._writeOddPhase(0, this._iaddr);
    }

    /**
     * Write raw character codes at the cursor in one data transaction.
     * @param {Buffer|number[]} codes - Character codes (0..255).
     * @returns {Promise<void>}
     */
    async writeChars(codes) {
        await this._ready;
        if (codes.length) {
            await this._data(codes);
            this._advance(codes.length);
        }
    }

    /**
     * Read the busy flag and the address counter (needs a connection that can read): write of
     * the control byte 0x00, then one byte read without releasing the bus.
     * @returns {Promise<{busy: boolean, address: number}>}
     */
    async readBusy() {
        await this._ready;
        const value = (await this._conn.writeRead(Buffer.from([0x00]), 1))[0];
        return { busy: (value & 0x80) !== 0, address: value & 0x7F };
    }
}

PCF2119Full.LAYOUT_2_LINES = LAYOUT_2_LINES;
PCF2119Full.LAYOUT_1_LINE = LAYOUT_1_LINE;
PCF2119Full.LAYOUT_1_LINE_MUX9 = LAYOUT_1_LINE_MUX9;

module.exports = { PCF2119Minimal, PCF2119Full };
