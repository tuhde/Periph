class ST7032Minimal:
    """ST7032 character LCD controller (I2C, 3.3 V) — minimal interface.

    Prints text on a 2 x 16 module such as the Newhaven NHD-C0216CiZ through an
    I2CCharLcdConnection (specs/transport_charlcd.md). The HD44780-compatible instruction
    set has an extension table (Function Set IS = 1) for bias / oscillator, booster,
    follower and contrast; the 3.3 V preset is sent at initialisation. The driver is
    write-only: every instruction and data byte is followed by a fixed wait (30 us, 2 ms
    after Clear / Return Home).

    Class attributes:
        COLUMNS, ROWS: Display size of the reference module, 16 x 2.

    Args:
        connection: A CharLcdConnection (I2CCharLcdConnection, address 0x3E, <= 400 kHz).
    """

    COLUMNS = 16
    ROWS = 2

    _CMD_CLEAR = 0x01
    _CMD_HOME = 0x02
    _CMD_ENTRY = 0x04
    _CMD_DISPLAY = 0x08
    _CMD_SHIFT = 0x10
    _CMD_FUNCTION = 0x20
    _CMD_CGRAM = 0x40
    _CMD_DDRAM = 0x80
    _CMD_BIAS = 0x10        # table 1: 0x10 | BS << 3 | F2..F0
    _CMD_ICONADDR = 0x40    # table 1
    _CMD_POWER = 0x50       # table 1: | Ion << 3 | Bon << 2 | C5 << 1 | C4
    _CMD_FOLLOWER = 0x60    # table 1: | Fon << 3 | Rab2..0
    _CMD_CONTRAST = 0x70    # table 1: | C3..C0

    def __init__(self, connection):
        self._setup(connection, 2, 16, 0, None)

    # ---- internals -----------------------------------------------------------------------

    def _setup(self, connection, lines, columns, supply, contrast):
        if lines not in (1, 2):
            raise ValueError('lines must be 1 or 2')
        if columns not in (8, 16):
            raise ValueError('columns must be 8 or 16')
        if supply not in (0, 1):
            raise ValueError('supply must be SUPPLY_3V3 or SUPPLY_5V')
        self._connection = connection
        self._lines = lines
        self._phys_n = 1 if lines == 2 else 0
        self.columns = columns
        self.rows = lines
        self._n = self._phys_n      # Function Set N
        self._dh = 0                # Function Set DH
        if supply == 0:             # 3.3 V: booster on, C = 40
            self._bon, self._contrast, self._rab = 1, 40, 4
        else:                       # 5 V: booster off, C = 9
            self._bon, self._contrast, self._rab = 0, 9, 4
        if contrast is not None:
            self._contrast = contrast & 0x3F
        self._ion = 0
        self._fon = 1
        self._bs = 0                # bias 1/5
        self._f = 4                 # internal oscillator F2..F0
        self._display = 0x0C        # Display ON/OFF byte
        self._entry = 0x06          # Entry Mode byte
        self._addr = 0              # cached DDRAM address
        self._init_sequence()

    def _instr(self, byte, wait_us=30):
        """Send one instruction byte and wait `wait_us` microseconds."""
        self._connection.write(byte, False)
        if wait_us >= 1000:
            self._connection.delay_ms((wait_us + 999) // 1000)
        else:
            self._connection.delay_us(wait_us)

    def _data(self, byte):
        """Send one data byte and wait 30 us."""
        self._connection.write(byte, True)
        self._connection.delay_us(30)

    def _function(self, table):
        """Function Set byte (DL = 1) for the cached N / DH and instruction table 0 or 1."""
        return self._CMD_FUNCTION | 0x10 | (self._n << 3) | (self._dh << 2) | (table & 1)

    def _power_byte(self):
        """Power/ICON/Contrast high byte from the cached Ion, Bon and contrast."""
        return self._CMD_POWER | (self._ion << 3) | (self._bon << 2) | ((self._contrast >> 4) & 3)

    def _bias_byte(self):
        return self._CMD_BIAS | (self._bs << 3) | self._f

    def _set_ddram(self, addr):
        self._addr = addr & 0x7F
        self._instr(self._CMD_DDRAM | self._addr)

    def _init_sequence(self):
        """Power-up wait and the initialisation sequence of the spec."""
        self._connection.reset_interface()
        self._instr(self._function(1))
        self._instr(self._bias_byte())
        self._instr(self._CMD_CONTRAST | (self._contrast & 0x0F))
        self._instr(self._power_byte())
        self._instr(self._CMD_FOLLOWER | (self._fon << 3) | self._rab)
        self._connection.delay_ms(200)          # booster / V0 settle
        self._instr(self._function(0))
        self._instr(self._display)
        self._instr(self._CMD_CLEAR, 2000)
        self._instr(self._entry)
        self._addr = 0

    # ---- public API ----------------------------------------------------------------------

    def clear(self):
        """Clear the display (Clear Display, 2 ms); the cursor goes to the top left."""
        self._instr(self._CMD_CLEAR, 2000)
        self._addr = 0

    def home(self):
        """Return the cursor (and a shifted display) to the home position (Return Home, 2 ms)."""
        self._instr(self._CMD_HOME, 2000)
        self._addr = 0

    def set_cursor(self, col, row):
        """Move the cursor to (`col`, `row`). Out-of-range positions are ignored.

        Args:
            col: Column, 0 .. columns - 1.
            row: Row, 0 .. rows - 1.
        """
        rows = 1 if self._dh else self._lines
        if col < 0 or row < 0 or col >= self.columns or row >= rows:
            return
        self._set_ddram(row * 0x40 + col)

    def write(self, text):
        """Write text at the cursor, one data byte per character with a 30 us gap.

        ASCII 0x20 .. 0x7D is written as is; any other character becomes '?'. The
        cursor does not wrap to the next line.

        Args:
            text: A str (or bytes) to write.
        """
        for c in text:
            if isinstance(c, str):
                c = ord(c)
            self.write_char(c if 0x20 <= c <= 0x7D else 0x3F)

    def write_char(self, code):
        """Write one raw character code (including the CGRAM codes 0..7) at the cursor.

        Args:
            code: Character code 0..255.
        """
        self._data(code & 0xFF)
        self._addr = (self._addr + 1) & 0x7F

    def print_at(self, col, row, text):
        """Move the cursor to (`col`, `row`) and write `text`.

        Args:
            col: Column.
            row: Row.
            text: Text to write.
        """
        self.set_cursor(col, row)
        self.write(text)


class ST7032Full(ST7032Minimal):
    """ST7032 character LCD controller — full interface.

    Extends ST7032Minimal with 1 or 2 lines of 8 or 16 columns at 3.3 V or 5 V, display
    control (on/off, cursor, blink, entry mode, shift), contrast, booster, follower, bias,
    oscillator frequency, custom characters (CGRAM), double height, ICON RAM and raw
    instructions.

    Class attributes:
        SUPPLY_3V3, SUPPLY_5V: Supply of the module (3.3 V uses the booster).

    Args:
        connection: A CharLcdConnection (I2CCharLcdConnection).
        lines: 1 or 2.
        columns: 8 or 16.
        supply: SUPPLY_3V3 (booster on) or SUPPLY_5V (booster off).
        contrast: Contrast C5..C0 0..63, or None for the preset of the supply.

    Raises:
        ValueError: Unsupported lines, columns or supply.
    """

    SUPPLY_3V3 = 0
    SUPPLY_5V = 1

    def __init__(self, connection, lines=2, columns=16, supply=SUPPLY_3V3, contrast=None):
        self._setup(connection, lines, columns, supply, contrast)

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
        """Show or hide the cursor and its blinking block.

        Args:
            on: Underline cursor.
            blink: Blinking character block.
        """
        self._set_display_bit(0x02, on)
        self._set_display_bit(0x01, blink)

    def set_entry_mode(self, increment, shift=False):
        """Set the entry mode: cursor direction and display shift on write.

        Args:
            increment: True = cursor moves right (address + 1), False = left.
            shift: True = shift the display on every write.
        """
        self._entry = self._CMD_ENTRY | (2 if increment else 0) | (1 if shift else 0)
        self._instr(self._entry)

    def shift_cursor(self, right):
        """Shift the cursor one position.

        Args:
            right: True = right, False = left.
        """
        self._instr(self._CMD_SHIFT | (0x04 if right else 0))

    def shift_display(self, right):
        """Shift the whole display one position (the cursor follows).

        Args:
            right: True = right, False = left.
        """
        self._instr(self._CMD_SHIFT | 0x08 | (0x04 if right else 0))

    def return_home(self):
        """Return the cursor and a shifted display to the home position (2 ms)."""
        self.home()

    def set_ddram_address(self, address):
        """Set a raw DDRAM address (for use with display shift).

        Args:
            address: DDRAM address 0..0x7F.
        """
        self._set_ddram(address)

    # ---- contrast and supply -------------------------------------------------------------

    def _ext_begin(self):
        self._instr(self._function(1))

    def _ext_end(self):
        self._instr(self._function(0))

    def set_contrast(self, value):
        """Set the contrast C5..C0.

        Args:
            value: Contrast 0..63.
        """
        self._contrast = value & 0x3F
        self._ext_begin()
        self._instr(self._power_byte())
        self._instr(self._CMD_CONTRAST | (self._contrast & 0x0F))
        self._ext_end()

    def set_booster(self, on):
        """Switch the voltage booster on or off (needed at 3.3 V).

        Args:
            on: True = booster on.
        """
        self._bon = 1 if on else 0
        self._ext_begin()
        self._instr(self._power_byte())
        self._ext_end()

    def set_follower(self, on, ratio):
        """Set the voltage follower and the V0 amplification.

        Args:
            on: True = follower on.
            ratio: Rab2..Rab0 0..7: 1 + Rb/Ra = 1, 1.25, 1.5, 1.8, 2, 2.5, 3, 3.75.
        """
        self._fon = 1 if on else 0
        self._rab = ratio & 7
        self._ext_begin()
        self._instr(self._CMD_FOLLOWER | (self._fon << 3) | self._rab)
        self._ext_end()

    def set_bias(self, quarter):
        """Set the LCD bias: 1/5 (default) or 1/4. The oscillator frequency is kept.

        Args:
            quarter: True = 1/4 bias, False = 1/5 bias.
        """
        self._bs = 1 if quarter else 0
        self._ext_begin()
        self._instr(self._bias_byte())
        self._ext_end()

    def set_osc_frequency(self, value):
        """Set the internal oscillator frequency F2..F0; the bias is kept.

        Args:
            value: 0..7 (about 120 Hz at 0 to 347 Hz at 7 frame frequency, 4 = 183 Hz).
        """
        self._f = value & 7
        self._ext_begin()
        self._instr(self._bias_byte())
        self._ext_end()

    # ---- custom characters and special modes ---------------------------------------------

    def create_char(self, index, rows):
        """Define a user character (CGRAM) and restore the DDRAM address.

        Args:
            index: Character code 0..7.
            rows: 8 row patterns, 5 bits each (bit 4 = leftmost pixel).
        """
        saved = self._addr
        self._instr(self._CMD_CGRAM | ((index & 7) << 3))
        for i in range(8):
            self._data(rows[i] & 0x1F)
        self._set_ddram(saved)

    def set_double_height(self, on):
        """Double-height font: one line of `columns` characters, only row 0 addressable.

        On switches to 1-line mode (N = 0, DH = 1); off restores N for the line count and
        DH = 0. The cursor goes to (0, 0); DDRAM is not cleared.

        Args:
            on: Double height on.
        """
        if on:
            self._n, self._dh = 0, 1
        else:
            self._n, self._dh = self._phys_n, 0
        self._instr(self._function(0))
        self._set_ddram(0)

    def icon(self, on):
        """Turn the ICON display on or off (the reference module has no icons).

        Args:
            on: True = ICON display on.
        """
        self._ion = 1 if on else 0
        self._ext_begin()
        self._instr(self._power_byte())
        self._ext_end()

    def write_icon(self, address, value):
        """Write one ICON RAM byte.

        Args:
            address: ICON RAM address 0..15.
            value: Byte to store.
        """
        saved = self._addr
        self._ext_begin()
        self._instr(self._CMD_ICONADDR | (address & 0x0F))
        self._data(value & 0xFF)
        self._ext_end()
        self._set_ddram(saved)

    def send_command(self, instruction):
        """Send any instruction byte; waits 2 ms for 0x01..0x03, else 30 us.

        Args:
            instruction: Instruction byte.
        """
        instruction &= 0xFF
        self._instr(instruction, 2000 if 1 <= instruction <= 3 else 30)

    def send_data(self, value):
        """Send any data byte and wait 30 us.

        Args:
            value: Data byte.
        """
        self.write_char(value)
