import time


def _delay_us(us):
    if hasattr(time, 'sleep_us'):
        time.sleep_us(us)
    else:
        time.sleep(us / 1000000)


class PCF2119Minimal:
    """PCF2119x / PCF2113x character LCD controller/driver with icons — minimal interface.

    Drives a 2 x 16 (PCF2119x) or 2 x 12 (PCF2113x) character LCD. The chip is the successor
    of the PCF2116 (HD44780-style instructions, control-byte framing) with an extended
    instruction table (H = 1) for icons, software-set LCD voltage, temperature compensation
    and display mirroring. Every I2C transaction starts with a control byte (Co RS 000000);
    the driver uses the plain ``Connection`` ``write`` call with Co = 0: ``0x00`` followed by
    an instruction byte, or ``0x40`` followed by data bytes. It never reads the busy flag;
    every instruction is followed by a fixed wait (40 us, 2 ms after Clear / Return Home).
    The I2C address is 0x3A (SA0 = VSS) or 0x3B (SA0 = VDD); 400 kHz at most.

    The PCF2119 needs an external reset on its POR pin, which the driver does not drive. The
    constructor runs the initialisation by instruction (works with and without it), zeroes
    the CGRAM (it also holds the icons), clears the display and switches it on.

    LCD voltage: with ``vlcd=None`` the internal voltage generator stays OFF, which is right
    for modules with an external VLCD supply (switching the generator on against an external
    supply damages the chip). A module without an external supply shows nothing until ``vlcd``
    (volts, 2.2 .. 6.5) is given.

    Class attributes:
        ROWS: Display rows, 2.
        columns: Characters per line, 16 (PCF2119) or 12 (PCF2113).

    Args:
        connection: Configured I2C connection pointing at the device (400 kHz maximum).
        variant: 2119 or 2113.
        charset: Character ROM of the type number: "A", "D", "F", "I", "R", "S" (PCF2119) or
            "A", "D", "E", "W" (PCF2113).
        vlcd: Internal LCD voltage in volts (2.2 .. 6.5), or None to leave the generator off.

    Raises:
        ValueError: Unknown variant, character set not available for the variant, or vlcd
            out of range.
    """

    ROWS = 2

    _CTRL_INSTR = 0x00
    _CTRL_DATA = 0x40

    _CMD_CLEAR = 0x01
    _CMD_HOME = 0x02
    _CMD_ENTRY = 0x04
    _CMD_DISPLAY = 0x08
    _CMD_SHIFT = 0x10
    _CMD_FUNCTION = 0x20
    _CMD_CGRAM = 0x40
    _CMD_DDRAM = 0x80

    _CHARSETS = {2119: 'ADFIRS', 2113: 'ADEW'}
    _TC_CODE = (0, 2, 1, 3)

    def __init__(self, connection, variant=2119, charset='A', vlcd=None):
        self._setup(connection, variant, charset, vlcd)

    # ---- internals -----------------------------------------------------------------------

    def _setup(self, connection, variant, charset, vlcd):
        if variant not in self._CHARSETS:
            raise ValueError('variant must be 2119 or 2113')
        charset = str(charset).upper()
        if len(charset) != 1 or charset not in self._CHARSETS[variant]:
            raise ValueError('charset not available for this variant')
        self._connection = connection
        self._variant = variant
        self._charset = charset
        self._offset = 0x80 if charset in 'EFRS' else 0
        self._fullcols = 16 if variant == 2119 else 12
        self._nicons = 160 if variant == 2119 else 120
        self._iaddr = self._nicons // 5         # CGRAM bytes holding icon bits
        self._layout = 0
        self._apply_layout()
        self._va = self._vlcd_code(vlcd) if vlcd is not None else 0
        self._vb = 0
        self._stages = 4
        self._tc = 0
        self._screen = 0
        self._disp_cfg = 0
        self._icon_ctl = 0              # IM << 2 | IB << 1 | DM
        self._icons = bytearray(32)
        self._iblink = bytearray(32)
        self._display = 0x0C
        self._entry = 0x06
        self._addr = 0
        self._init_sequence()

    @staticmethod
    def _vlcd_code(volts):
        if volts < 2.2 or volts > 6.5:
            raise ValueError('vlcd must be 2.2 .. 6.5 V')
        return min(58, int(round((volts - 1.82) / 0.08)))

    def _apply_layout(self):
        # layout: 0 = 2 lines, 1 = 1 line, 2 = 1 line MUX 1:9
        if self._layout == 1:
            self.columns = 2 * self._fullcols
            self._starts = (0x00,)
        elif self._layout == 2:
            self.columns = self._fullcols
            self._starts = (0x00,)
        else:
            self.columns = self._fullcols
            self._starts = (0x00, 0x40)
        self.rows = len(self._starts)

    def _function_byte(self, h):
        m = 0 if self._layout == 1 else 1
        sl = 1 if self._layout == 2 else 0
        return self._CMD_FUNCTION | 0x10 | (m << 2) | (sl << 1) | h

    def _instr(self, byte, wait_us=40):
        """Send one instruction byte (control byte 0x00) and wait `wait_us` microseconds."""
        self._connection.write(bytes((self._CTRL_INSTR, byte & 0xFF)))
        if wait_us >= 1000:
            time.sleep(wait_us / 1000000)
        else:
            _delay_us(wait_us)

    def _data(self, codes):
        """Send data bytes (control byte 0x40) in one transaction."""
        self._connection.write(bytes((self._CTRL_DATA,)) + bytes(codes))
        _delay_us(40)

    def _ext(self, *instructions):
        """Send instructions of the extended table (H = 1) and return to H = 0."""
        self._instr(self._function_byte(1))
        for b in instructions:
            self._instr(b)
        self._instr(self._function_byte(0))

    def _ext_restore(self):
        self._instr(0x02 | self._screen)
        self._instr(0x04 | self._disp_cfg)
        self._instr(0x08 | self._icon_ctl)
        self._instr(0x10 | self._TC_CODE[self._tc])
        self._instr(0x40 | (self._stages - 2))
        self._instr(0x80 | self._va)
        self._instr(0xC0 | self._vb)

    def _init_sequence(self):
        """Initialisation by instruction, extended table values, CGRAM zeroing and clear."""
        time.sleep(0.002)
        self._instr(0x30, 2000)
        self._instr(0x30, 2000)
        self._instr(0x30)
        self._instr(self._function_byte(1))
        self._ext_restore()
        self._instr(self._function_byte(0))
        self._instr(self._CMD_DISPLAY)
        self._instr(self._CMD_DDRAM)
        self._instr(self._CMD_CGRAM)
        self._data(bytes(128))
        self._entry = 0x06
        self._clear_display()
        self._instr(self._entry)
        self._display = 0x0C
        self._instr(self._display)

    def _clear_display(self):
        if self._charset == 'R':
            # Clear display would leave the 0x20 glyph; fill the DDRAM with the blank 0xA0.
            self._instr(0x06)
            self._instr(self._CMD_DDRAM)
            self._data(bytes((0xA0,)) * 80)
            self._instr(self._CMD_HOME, 2000)
            self._entry = 0x06 | (self._entry & 1)
            self._instr(self._entry)
        else:
            self._instr(self._CMD_CLEAR, 2000)
        self._addr = 0

    # ---- public API ----------------------------------------------------------------------

    def clear(self):
        """Clear the display (2 ms); the cursor goes to the top left.

        Set R shows the 0x20 glyph after Clear display, so the driver fills the DDRAM with the
        blank 0xA0 instead.
        """
        self._clear_display()

    def home(self):
        """Return the cursor (and a shifted display) to the home position (waits 2 ms)."""
        self._instr(self._CMD_HOME, 2000)
        self._addr = 0

    def set_cursor(self, col, row):
        """Move the cursor to (`col`, `row`). Out-of-range positions are ignored.

        Args:
            col: Column, 0 .. columns - 1.
            row: Row, 0 .. rows - 1.
        """
        if col < 0 or row < 0 or col >= self.columns or row >= len(self._starts):
            return
        self._addr = self._starts[row] + col
        self._instr(self._CMD_DDRAM | self._addr)

    def _advance(self, n):
        self._addr = (self._addr + (n if self._entry & 2 else -n)) & 0x7F

    def write(self, text):
        """Write text at the cursor in one data transaction.

        ASCII 0x20 .. 0x7E is written as is (offset by 0x80 for the character sets E, F, R
        and S, whose ROM holds ASCII at 0xA0 .. 0xFF); any other character becomes '?'. The
        cursor does not wrap to the next line.

        Args:
            text: A str (or bytes) to write.
        """
        codes = bytearray()
        for c in text:
            if isinstance(c, str):
                c = ord(c)
            codes.append((c if 0x20 <= c <= 0x7E else 0x3F) | self._offset)
        if codes:
            self._data(codes)
            self._advance(len(codes))

    def write_char(self, code):
        """Write one raw character code (including the CGRAM codes 0..15) at the cursor.

        Args:
            code: Character code 0..255.
        """
        self._data((code & 0xFF,))
        self._advance(1)

    def print_at(self, col, row, text):
        """Move the cursor to (`col`, `row`) and write `text`.

        Args:
            col: Column.
            row: Row.
            text: Text to write.
        """
        self.set_cursor(col, row)
        self.write(text)


class PCF2119Full(PCF2119Minimal):
    """PCF2119x / PCF2113x character LCD controller/driver with icons — full interface.

    Extends PCF2119Minimal with the display layouts, display control (on/off, cursor, blink,
    entry mode, shifts), the LCD voltage generator (character and icon voltage, stages,
    temperature coefficient), 160 / 120 icons with blink, mirroring, 16 user characters
    (CGRAM), raw character writes, re-initialisation and the optional busy-flag read-back.

    Characters 0..3 (PCF2113: 0..2) of the CGRAM are the icon patterns, 4..7 (4..6) the blink
    phase of the icons; ``create_char`` on these codes overwrites icons.

    Class attributes:
        LAYOUT_2_LINES: 2 lines (default).
        LAYOUT_1_LINE: 1 line of twice the columns.
        LAYOUT_1_LINE_MUX9: 1 line, MUX 1:9 (only line 1 is shown).

    Args:
        connection: Configured I2C connection pointing at the device (400 kHz maximum).
        variant: 2119 or 2113.
        charset: Character set, see PCF2119Minimal.
        vlcd: Internal LCD voltage in volts (2.2 .. 6.5), or None to leave the generator off.
    """

    LAYOUT_2_LINES = 0
    LAYOUT_1_LINE = 1
    LAYOUT_1_LINE_MUX9 = 2

    # ---- configuration -------------------------------------------------------------------

    def configure(self, layout):
        """Select the display layout (Function set); updates `rows` and `columns`.

        Args:
            layout: LAYOUT_2_LINES, LAYOUT_1_LINE or LAYOUT_1_LINE_MUX9.
        """
        if layout not in (0, 1, 2):
            raise ValueError('layout must be one of the LAYOUT_* constants')
        self._layout = layout
        self._apply_layout()
        self._instr(self._function_byte(0))

    def reset_by_instruction(self):
        """Run the initialisation sequence again with the current layout and voltage settings.

        Clears the text, the CGRAM and the icons.
        """
        self._icons = bytearray(32)
        self._iblink = bytearray(32)
        self._init_sequence()

    # ---- display control -----------------------------------------------------------------

    def _set_display_bit(self, mask, on):
        self._display = (self._display | mask) if on else (self._display & ~mask)
        self._display = (self._display & 0x07) | self._CMD_DISPLAY
        self._instr(self._display)

    def display(self, on):
        """Turn the display on or off (the DDRAM content is kept; the voltage generator stops).

        Args:
            on: True = display on.
        """
        self._set_display_bit(0x04, on)

    def cursor(self, on, blink=False):
        """Show or hide the cursor (underline) and its blinking.

        Args:
            on: Cursor on.
            blink: Blink on.
        """
        self._set_display_bit(0x02, on)
        self._set_display_bit(0x01, blink)

    def set_entry_mode(self, increment, shift=False):
        """Set the entry mode: cursor direction and display shift on write.

        Args:
            increment: True = address + 1 after a write, False = address - 1.
            shift: True = shift the display on every write.
        """
        self._entry = self._CMD_ENTRY | (2 if increment else 0) | (1 if shift else 0)
        self._instr(self._entry)

    def shift_display(self, right):
        """Shift the whole display one position (the cursor follows).

        Args:
            right: True = right, False = left.
        """
        self._instr(self._CMD_SHIFT | 0x08 | (0x04 if right else 0))

    def shift_cursor(self, right):
        """Shift the cursor one position.

        Args:
            right: True = right, False = left.
        """
        self._addr = (self._addr + (1 if right else -1)) & 0x7F
        self._instr(self._CMD_SHIFT | (0x04 if right else 0))

    # ---- LCD voltage and extended table --------------------------------------------------

    def set_vlcd(self, volts=None):
        """Set the LCD voltage VA of the character mode.

        Args:
            volts: 2.2 .. 6.5 V (never above 6.5 V), or None to switch the generator off
                (external VLCD supply).
        """
        self._va = 0 if volts is None else self._vlcd_code(volts)
        self._ext(0x80 | self._va)

    def set_icon_vlcd(self, volts=None):
        """Set the LCD voltage VB used in the icon mode.

        Args:
            volts: 2.2 .. 6.5 V, or None for generator off.
        """
        self._vb = 0 if volts is None else self._vlcd_code(volts)
        self._ext(0xC0 | self._vb)

    def set_voltage_multiplier(self, stages):
        """Set the number of stages of the high-voltage generator.

        Args:
            stages: 2, 3 or 4 (reset value 4).
        """
        if stages not in (2, 3, 4):
            raise ValueError('stages must be 2, 3 or 4')
        self._stages = stages
        self._ext(0x40 | (stages - 2))

    def set_temperature_coefficient(self, level):
        """Set the temperature coefficient of the LCD voltage.

        Args:
            level: 0..3 = -0.16, -0.18, -0.21, -0.24 %/K.
        """
        if level < 0 or level > 3:
            raise ValueError('level must be 0..3')
        self._tc = level
        self._ext(0x10 | self._TC_CODE[level])

    def set_orientation(self, mirror_columns, mirror_rows):
        """Mirror the display columns and/or rows (both = rotate by 180 degrees).

        Args:
            mirror_columns: True = mirror the columns (P).
            mirror_rows: True = mirror the rows (Q).
        """
        self._disp_cfg = (2 if mirror_columns else 0) | (1 if mirror_rows else 0)
        self._ext(0x04 | self._disp_cfg)

    def set_screen(self, mirrored):
        """Select the split-screen column connection (L bit).

        Args:
            mirrored: True = mirrored connection, False = standard.
        """
        self._screen = 1 if mirrored else 0
        self._ext(0x02 | self._screen)

    # ---- CGRAM and icons -----------------------------------------------------------------

    def _cgram_write(self, address, data):
        """Write `data` into the CGRAM from `address` (0..127) and restore the DDRAM address."""
        fix = (self._entry & 3) != 2
        if fix:
            self._instr(0x06)
        self._instr(self._CMD_DDRAM | (address & 0x40))
        self._instr(self._CMD_CGRAM | (address & 0x3F))
        self._data(data)
        self._instr(self._CMD_DDRAM | self._addr)
        if fix:
            self._instr(self._entry)

    def _write_odd_phase(self, start, count):
        self._cgram_write(32 + start, bytes(
            self._icons[i] & ~self._iblink[i] & 0x1F for i in range(start, start + count)))

    def create_char(self, index, rows):
        """Define a user character (CGRAM) and restore the DDRAM address.

        Args:
            index: Character code 0..15 (0..3 / 4..7 double as icon patterns).
            rows: 8 row patterns, 5 bits each (bit 4 = leftmost pixel); the 8th row is ORed
                with the cursor.
        """
        if index < 0 or index > 15:
            raise ValueError('index must be 0..15')
        if len(rows) != 8:
            raise ValueError('rows must have 8 entries')
        self._cgram_write(index * 8, bytes(r & 0x1F for r in rows))

    def set_icon_mode(self, icons_only, blink=False, direct=False):
        """Set the icon control bits IM, IB and DM.

        Switching the blink on writes the blink-phase icon bytes. ``direct=True`` sets
        VLCD = VDD2 and must NOT be used with an external VLCD supply.

        Args:
            icons_only: True = icon-only mode (MUX 1:2).
            blink: True = icon blink enabled.
            direct: True = direct mode.
        """
        was_blinking = bool(self._icon_ctl & 2)
        self._icon_ctl = (4 if icons_only else 0) | (2 if blink else 0) | (1 if direct else 0)
        self._ext(0x08 | self._icon_ctl)
        if blink and not was_blinking:
            self._write_odd_phase(0, self._iaddr)

    def set_icon(self, index, on, blink=False):
        """Switch one icon on or off.

        Args:
            index: Icon 0..159 (PCF2113: 0..119).
            on: True = icon on.
            blink: True = the icon blinks while the icon blink is enabled (set_icon_mode).
        """
        if index < 0 or index >= self._nicons:
            raise ValueError('icon index out of range')
        a = index // 5
        bit = 1 << (4 - index % 5)
        if on:
            self._icons[a] |= bit
        else:
            self._icons[a] &= ~bit
        if on and blink:
            self._iblink[a] |= bit
        else:
            self._iblink[a] &= ~bit
        self._cgram_write(a, bytes((self._icons[a],)))
        if self._icon_ctl & 2:
            self._write_odd_phase(a, 1)

    def clear_icons(self):
        """Switch all icons off."""
        self._icons = bytearray(32)
        self._iblink = bytearray(32)
        self._cgram_write(0, bytes(self._iaddr))
        if self._icon_ctl & 2:
            self._write_odd_phase(0, self._iaddr)

    # ---- raw access ----------------------------------------------------------------------

    def write_chars(self, codes):
        """Write raw character codes at the cursor in one data transaction.

        Args:
            codes: bytes of character codes (0..255).
        """
        codes = bytes(codes)
        if codes:
            self._data(codes)
            self._advance(len(codes))

    def read_busy(self):
        """Read the busy flag and the address counter (needs a connection that can read).

        Returns:
            (busy, address): busy flag and the 7-bit address counter.

        Raises:
            Whatever the connection raises if it cannot read.
        """
        value = self._connection.write_read(bytes((0x00,)), 1)[0]
        return bool(value & 0x80), value & 0x7F
