import time


def _delay_us(us):
    if hasattr(time, 'sleep_us'):
        time.sleep_us(us)
    else:
        time.sleep(us / 1000000)


class PCF2116Minimal:
    """PCF2116 character LCD controller/driver — minimal interface.

    Drives a 2 x 24 character LCD (PCF2116x, MUX 1:32, G = 0: the LCD voltage is set by the
    external V0 input) out of the box. The chip has an HD44780-style instruction set but no
    register map: every I2C transaction starts with a control byte (Co RS R/W 0 0 0 0 0). The
    driver uses the plain ``Connection`` ``write`` call with Co = 0: ``0x00`` followed by an
    instruction byte, or ``0x40`` followed by data bytes. It never reads the busy flag; every
    instruction is followed by a fixed wait (40 us, 2 ms after Clear / Return Home). The I2C
    address is 0x3A (SA0 = VSS) or 0x3B (SA0 = VDD); the chip supports 100 kHz at most.

    The constructor waits for the internal power-up reset (2 ms), then sends Function set,
    Display control (display on, cursor off), Clear display and Entry mode (increment, no
    shift).

    Class attributes:
        COLUMNS, ROWS: Display size, 24 x 2.

    Args:
        connection: Configured I2C connection pointing at the device (100 kHz maximum).
    """

    COLUMNS = 24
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

    def __init__(self, connection):
        self._connection = connection
        self._n = 1                     # Function set N
        self._m = 0                     # Function set M
        self._g = 0                     # Function set G
        self._columns = self.COLUMNS
        self._starts = (0x00, 0x40)     # DDRAM line start addresses
        self._display = 0x0C            # Display control byte
        self._entry = 0x06              # Entry mode byte
        self._init_sequence()

    # ---- internals -----------------------------------------------------------------------

    def _function_byte(self):
        return self._CMD_FUNCTION | (self._n << 3) | (self._m << 2) | (self._g << 1)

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

    def _init_sequence(self):
        """Power-up wait followed by function set, display control, clear and entry mode."""
        time.sleep(0.002)
        self._instr(self._function_byte())
        self._instr(self._display)
        self._instr(self._CMD_CLEAR, 2000)
        self._instr(self._entry)

    # ---- public API ----------------------------------------------------------------------

    def clear(self):
        """Clear the display (Clear display, 2 ms); the cursor goes to the top left."""
        self._instr(self._CMD_CLEAR, 2000)

    def home(self):
        """Return the cursor (and a shifted display) to the home position (waits 2 ms)."""
        self._instr(self._CMD_HOME, 2000)

    def set_cursor(self, col, row):
        """Move the cursor to (`col`, `row`). Out-of-range positions are ignored.

        Args:
            col: Column, 0 .. columns - 1.
            row: Row, 0 .. lines - 1.
        """
        if col < 0 or row < 0 or col >= self._columns or row >= len(self._starts):
            return
        self._instr(self._CMD_DDRAM | (self._starts[row] + col))

    def write(self, text):
        """Write text at the cursor in one data transaction.

        ASCII 0x20 .. 0x7E is written as is; any other character becomes '?'. The cursor does
        not wrap to the next line (the DDRAM lines are not consecutive).

        Args:
            text: A str (or bytes) to write.
        """
        codes = bytearray()
        for c in text:
            if isinstance(c, str):
                c = ord(c)
            codes.append(c if 0x20 <= c <= 0x7E else 0x3F)
        if codes:
            self._data(codes)

    def write_char(self, code):
        """Write one raw character code (including the CGRAM codes 0..15) at the cursor.

        Args:
            code: Character code 0..255.
        """
        self._data((code & 0xFF,))

    def print_at(self, col, row, text):
        """Move the cursor to (`col`, `row`) and write `text`.

        Args:
            col: Column.
            row: Row.
            text: Text to write.
        """
        self.set_cursor(col, row)
        self.write(text)


class PCF2116Full(PCF2116Minimal):
    """PCF2116 character LCD controller/driver — full interface.

    Extends PCF2116Minimal with the four layouts of the PCF2116x / PCF2114x family, the
    voltage generator bit, display control (on/off, cursor, blink, entry mode, shifts), 16
    user characters (CGRAM), raw character writes, the initialisation-by-instruction sequence
    and the optional busy-flag read-back.

    Class attributes:
        LAYOUT_1X24: 1 line x 24 characters, MUX 1:16 (PCF2116x).
        LAYOUT_2X12: 2 lines x 12 characters, MUX 1:16 (PCF2114x).
        LAYOUT_2X24: 2 lines x 24 characters, MUX 1:32 (default).
        LAYOUT_4X12: 4 lines x 12 characters, MUX 1:32.

    Args:
        connection: Configured I2C connection pointing at the device (100 kHz maximum).
        layout: One of the LAYOUT_* constants.
        generator: Function set G bit (on-chip VLCD generation, VLCD = V0 - 0.8 VDD).
    """

    LAYOUT_1X24 = 0
    LAYOUT_2X12 = 1
    LAYOUT_2X24 = 2
    LAYOUT_4X12 = 3

    # layout -> (N, M, columns, DDRAM line start addresses)
    _LAYOUTS = (
        (0, 0, 24, (0x00,)),
        (0, 0, 12, (0x00, 0x40)),
        (1, 0, 24, (0x00, 0x40)),
        (1, 1, 12, (0x00, 0x20, 0x40, 0x60)),
    )

    def __init__(self, connection, layout=LAYOUT_2X24, generator=False):
        self._connection = connection
        self._cgram = bytearray(128)    # shadow of the 16 user characters
        self._display = 0x0C
        self._entry = 0x06
        self._set_layout(layout, generator)
        self._init_sequence()

    def _set_layout(self, layout, generator):
        if layout < 0 or layout >= len(self._LAYOUTS):
            raise ValueError('layout must be one of the LAYOUT_* constants')
        self._n, self._m, self._columns, self._starts = self._LAYOUTS[layout]
        self._g = 1 if generator else 0

    # ---- configuration -------------------------------------------------------------------

    def configure(self, layout, generator=False):
        """Select the display layout and the voltage generator (Function set).

        Args:
            layout: LAYOUT_1X24, LAYOUT_2X12, LAYOUT_2X24 or LAYOUT_4X12.
            generator: True = G bit set (VLCD = V0 - 0.8 VDD), False = VLCD = V0.
        """
        self._set_layout(layout, generator)
        self._instr(self._function_byte())

    @property
    def lines(self):
        """Number of display lines of the current layout."""
        return len(self._starts)

    @property
    def columns(self):
        """Number of characters per line of the current layout."""
        return self._columns

    def reset_by_instruction(self):
        """Initialise by instruction (datasheet Table 9) for a supply that misses the reset.

        Three function sets with the required waits, then the configured function set, display
        control, clear and entry mode.
        """
        time.sleep(0.002)
        self._instr(0x30, 2000)
        self._instr(0x30)
        self._instr(0x30)
        self._init_sequence()

    # ---- display control -----------------------------------------------------------------

    def _set_display_bit(self, mask, on):
        self._display = (self._display | mask) if on else (self._display & ~mask)
        self._display = (self._display & 0x07) | self._CMD_DISPLAY
        self._instr(self._display)

    def display(self, on):
        """Turn the display on or off (the DDRAM content is kept).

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
        self._instr(self._CMD_SHIFT | (0x04 if right else 0))

    # ---- custom characters and raw access ------------------------------------------------

    def create_char(self, index, rows):
        """Define a user character (CGRAM) and set the address counter back to DDRAM address 0.

        Characters 8..15 lie beyond the 6-bit Set CGRAM address, so they are reached by
        writing the shadowed pattern of the characters below them first (the CGRAM address
        auto-increments past 0x3F).

        Args:
            index: Character code 0..15.
            rows: 8 row patterns, 5 bits each (bit 4 = leftmost pixel); the 8th row is ORed
                with the cursor.
        """
        if index < 0 or index > 15:
            raise ValueError('index must be 0..15')
        if len(rows) != 8:
            raise ValueError('rows must have 8 entries')
        base = index * 8
        for i in range(8):
            self._cgram[base + i] = rows[i] & 0x1F
        if index < 8:
            self._instr(self._CMD_CGRAM | base)
            self._data(self._cgram[base:base + 8])
        else:
            self._instr(self._CMD_CGRAM)
            self._data(self._cgram[:base + 8])
        self._instr(self._CMD_DDRAM)

    def write_chars(self, codes):
        """Write raw character codes at the cursor in one data transaction.

        Args:
            codes: bytes of character codes (0..255).
        """
        codes = bytes(codes)
        if codes:
            self._data(codes)

    def read_busy(self):
        """Read the busy flag and the address counter (needs a connection that can read).

        Sends the control byte with R/W = 1, then reads one byte.

        Returns:
            (busy, address): busy flag and the 7-bit address counter.

        Raises:
            Whatever the connection raises if it cannot read.
        """
        self._connection.write(bytes((0x20,)))
        value = self._connection.read(1)[0]
        return bool(value & 0x80), value & 0x7F
