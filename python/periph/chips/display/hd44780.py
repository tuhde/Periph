_A00 = {
    0x00A5: 0x5C, 0x2192: 0x7E, 0x2190: 0x7F, 0x00B0: 0xDF, 0x03B1: 0xE0, 0x00E4: 0xE1, 0x03B2: 0xE2,
    0x00DF: 0xE2, 0x03B5: 0xE3, 0x00B5: 0xE4, 0x03BC: 0xE4, 0x03C3: 0xE5, 0x03C1: 0xE6, 0x221A: 0xE8,
    0x00A2: 0xEC, 0x00F1: 0xEE, 0x00F6: 0xEF, 0x03B8: 0xF2, 0x221E: 0xF3, 0x03A9: 0xF4, 0x00FC: 0xF5,
    0x03A3: 0xF6, 0x03C0: 0xF7, 0x00F7: 0xFD, 0x2588: 0xFF,
}

_A02 = {
    0x2302: 0x7F, 0x2191: 0x18, 0x2193: 0x19, 0x2192: 0x1A, 0x2190: 0x1B, 0x2264: 0x1C, 0x2265: 0x1D,
    0x03B1: 0x90, 0x03C0: 0x93, 0x03A3: 0x94, 0x03C3: 0x95, 0x03C4: 0x97, 0x0398: 0x99, 0x03A9: 0x9A,
    0x03B4: 0x9B, 0x221E: 0x9C, 0x2665: 0x9D, 0x03B5: 0x9E, 0x0192: 0xA8, 0x03C9: 0xB8, 0x03BC: 0xB5,
}


def _a02_latin1(cp):
    return (0xA1 <= cp <= 0xA7 or 0xA9 <= cp <= 0xAB or cp == 0xAE or 0xB0 <= cp <= 0xB3
            or 0xB5 <= cp <= 0xB7 or 0xB9 <= cp <= 0xFF)


def _char_code(cp, rom):
    """Map a Unicode code point to the character code of the ROM variant ('?' if unmapped)."""
    if cp <= 0x0F:
        return cp
    if rom == 'A00':
        if 0x20 <= cp <= 0x7D and cp != 0x5C:
            return cp
        if 0xFF61 <= cp <= 0xFF9F:
            return cp - 0xFEC0
        return _A00.get(cp, 0x3F)
    if 0x20 <= cp <= 0x7E or _a02_latin1(cp):
        return cp
    return _A02.get(cp, 0x3F)


class HD44780Minimal:
    """HD44780 character LCD (and SPLC780D, AiP31068, RW1063) — minimal interface.

    Prints text on a 16 x 2 (or 20 x 4) module through any CharLcdConnection: a PCF8574 I2C
    backpack, a 4-bit parallel GPIO bus or a native I2C controller. The driver is write-only;
    every instruction is followed by a fixed wait. The constructor runs the initialisation
    sequence: interface reset, backlight on, function set, display off, clear, entry mode
    (increment, no shift), display on with cursor and blink off.

    Contrast is set by the module's V0 potentiometer, not by software: a blank or solid-block
    display is almost always contrast.

    Args:
        connection: A CharLcdConnection.
        columns: Characters per row.
        rows: 1, 2 or 4; columns * rows must not exceed 80.
        rom: Character ROM of the module, 'A00' (Japanese) or 'A02' (European).

    Raises:
        ValueError: Unsupported geometry or ROM variant.
    """

    _CMD_CLEAR = 0x01
    _CMD_HOME = 0x02
    _CMD_ENTRY = 0x04
    _CMD_DISPLAY = 0x08
    _CMD_SHIFT = 0x10
    _CMD_FUNCTION = 0x20
    _CMD_CGRAM = 0x40
    _CMD_DDRAM = 0x80

    _WAIT_US = 100
    _WAIT_CLEAR_MS = 5

    def __init__(self, connection, columns=16, rows=2, rom='A00'):
        self._setup(connection, columns, rows, rom, False)

    # ---- internals -----------------------------------------------------------------------

    def _setup(self, connection, columns, rows, rom, tall_font):
        if rows not in (1, 2, 4) or columns < 1 or columns * rows > 80:
            raise ValueError('unsupported geometry: rows 1, 2 or 4 and columns * rows <= 80')
        if rom not in ('A00', 'A02'):
            raise ValueError("rom must be 'A00' or 'A02'")
        self._connection = connection
        self._columns = columns
        self._starts = (0x00, 0x40, columns, 0x40 + columns)[:rows]
        self._two_lines = rows > 1
        self._rom = rom
        self._tall = bool(tall_font) and rows == 1
        self._display = 0x0C        # Display ON/OFF byte: D, C, B
        self._address = 0           # tracked DDRAM address counter
        self._increment = True      # entry mode I/D

        connection.reset_interface()
        connection.set_backlight(True)
        function = self._CMD_FUNCTION
        if connection.interface_bits == 8:
            function |= 0x10
        if self._two_lines:
            function |= 0x08
        if self._tall:
            function |= 0x04
        self._command(function)
        self._command(self._CMD_DISPLAY)
        self._connection.write(self._CMD_CLEAR, False)
        self._connection.delay_ms(10)
        self._command(self._CMD_ENTRY | 0x02)
        self._command(self._display)

    def _command(self, byte):
        """Send one instruction and wait 100 us (5 ms for Clear and Return Home)."""
        self._connection.write(byte, False)
        if byte <= 0x03:
            self._connection.delay_ms(self._WAIT_CLEAR_MS)
        else:
            self._connection.delay_us(self._WAIT_US)

    def _data(self, byte):
        self._connection.write(byte, True)
        self._connection.delay_us(self._WAIT_US)

    def _step(self, forward):
        """Move the tracked address counter one cell, wrapping as the controller does."""
        address = self._address + (1 if forward else -1)
        if self._two_lines:
            if address == 0x28:
                address = 0x40
            elif address == 0x68 or address < 0:
                address = 0x00 if forward else 0x67
            elif address == 0x3F:
                address = 0x27
        elif address >= 0x50:
            address = 0x00
        elif address < 0:
            address = 0x4F
        self._address = address

    # ---- public API ----------------------------------------------------------------------

    def clear(self):
        """Clear the display (spaces, address 0, shift undone, entry direction increment)."""
        self._command(self._CMD_CLEAR)
        self._address = 0
        self._increment = True

    def home(self):
        """Return the cursor to address 0 and undo a display shift; DDRAM is kept."""
        self._command(self._CMD_HOME)
        self._address = 0

    def set_cursor(self, col, row):
        """Move the cursor to (`col`, `row`). Out-of-range positions are ignored.

        Args:
            col: Column, 0 .. columns - 1.
            row: Row, 0 .. rows - 1.
        """
        if col < 0 or row < 0 or col >= self._columns or row >= len(self._starts):
            return
        self._address = self._starts[row] + col
        self._command(self._CMD_DDRAM | self._address)

    def write(self, text):
        """Write text at the cursor, one cell per code point, mapped to the ROM variant.

        Code points 0x00 .. 0x0F pass through (CGRAM characters; newline and tab are not
        interpreted); characters the ROM does not have become '?'.

        Args:
            text: A str.
        """
        for char in text:
            self.write_char(_char_code(ord(char), self._rom))

    def write_char(self, code):
        """Write one raw character code at the cursor.

        Args:
            code: Character code 0x00 .. 0xFF.
        """
        self._data(code & 0xFF)
        self._step(self._increment)

    def print_at(self, col, row, text):
        """Move the cursor to (`col`, `row`) and write `text`.

        Args:
            col: Column.
            row: Row.
            text: Text to write.
        """
        self.set_cursor(col, row)
        self.write(text)


class HD44780Full(HD44780Minimal):
    """HD44780 character LCD — full interface.

    Extends HD44780Minimal with the 5 x 10 font, display / cursor / blink control, the
    backlight, entry mode, cursor and display shift, raw DDRAM addressing, user characters
    (CGRAM) and raw instruction / data access.

    Args:
        connection: A CharLcdConnection.
        columns: Characters per row.
        rows: 1, 2 or 4; columns * rows must not exceed 80.
        rom: 'A00' or 'A02'.
        tall_font: 5 x 10 dot font; only used with rows == 1.
    """

    def __init__(self, connection, columns=16, rows=2, rom='A00', tall_font=False):
        self._setup(connection, columns, rows, rom, tall_font)

    def display(self, on):
        """Turn the display on or off (the DDRAM content is kept).

        Args:
            on: True = display on.
        """
        self._display = (self._display | 0x04) if on else (self._display & ~0x04)
        self._command(self._display)

    def cursor(self, on, blink=False):
        """Show or hide the underline cursor and the blinking block.

        Args:
            on: Cursor on.
            blink: Blink on.
        """
        self._display = (self._display & 0x0C) | (0x02 if on else 0) | (0x01 if blink else 0)
        self._command(self._display)

    def backlight(self, on):
        """Switch the backlight; ignored where the link has none.

        Args:
            on: True = backlight on.
        """
        self._connection.set_backlight(on)

    def set_entry_mode(self, increment, shift):
        """Set the cursor direction and the display shift on write.

        Args:
            increment: True = address + 1 after a write, False = address - 1.
            shift: True = shift the display on every write.
        """
        self._increment = bool(increment)
        self._command(self._CMD_ENTRY | (0x02 if increment else 0) | (0x01 if shift else 0))

    def shift_cursor(self, right):
        """Move the cursor one position without writing.

        Args:
            right: True = right, False = left.
        """
        self._command(self._CMD_SHIFT | (0x04 if right else 0))
        self._step(bool(right))

    def shift_display(self, right):
        """Shift every row of the display one position; DDRAM is unchanged.

        Args:
            right: True = right, False = left.
        """
        self._command(self._CMD_SHIFT | 0x08 | (0x04 if right else 0))

    def set_ddram_address(self, address):
        """Set the raw DDRAM address, for text beyond the visible window.

        Args:
            address: 0x00 .. 0x7F.
        """
        self._address = address & 0x7F
        self._command(self._CMD_DDRAM | self._address)

    def create_char(self, index, rows):
        """Define a user character in CGRAM and restore the DDRAM address.

        It is shown by character code `index` (tall font: `index * 2`).

        Args:
            index: 0 .. 7 (tall font: 0 .. 3).
            rows: 8 row patterns of 5 bits, bit 4 = leftmost (tall font: 10 rows).

        Raises:
            ValueError: Bad index or row count.
        """
        count = 10 if self._tall else 8
        if index < 0 or index >= (4 if self._tall else 8):
            raise ValueError('index out of range')
        if len(rows) != count:
            raise ValueError('rows must have %d entries' % count)
        base = index * (16 if self._tall else 8)
        order = range(count) if self._increment else range(count - 1, -1, -1)
        self._command(self._CMD_CGRAM | (base + order[0]))
        for i in order:
            self._data(rows[i] & 0x1F)
        self._command(self._CMD_DDRAM | self._address)

    def send_command(self, byte):
        """Send a raw instruction; waits 5 ms for 0x01 .. 0x03, else 100 us.

        Bypasses the address tracking: call set_cursor() afterwards.

        Args:
            byte: Instruction byte.
        """
        self._command(byte & 0xFF)

    def send_data(self, byte):
        """Send a raw data byte.

        Bypasses the address tracking: call set_cursor() afterwards.

        Args:
            byte: Data byte.
        """
        self._data(byte & 0xFF)
