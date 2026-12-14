"""ST7565 / ST7567 monochrome dot-matrix LCD controller-drivers.

``ST7565Minimal`` / ``ST7565Full`` drive an ST7565R over 4-wire SPI, ``ST7567Minimal`` /
``ST7567Full`` an ST7567A / ST7567S over I²C and ``ST7567SpiMinimal`` / ``ST7567SpiFull`` any
ST7567 over 4-wire SPI. The chips share the command set; they differ in the constructor
defaults, the booster levels and the two ST7567A-only methods.

``_ST756xCore`` and ``_ST756xFullCore`` hold everything the ST7565 command set family shares and
are also the base of the ``uc1701`` module (UC1701x / NT7534).
"""

import time

from .mono_oled import I2cOledBus, SpiOledBus, MonoFramebuffer


class _ST756xCore:
    """Framebuffer, settings cache, column mapping and initialization of the ST7565 command set family.

    Subclasses call ``_setup`` and may override the hooks ``_check_drive``, ``_drive_commands`` and
    ``_refresh_extra``.
    """

    WIDTH = 132
    HEIGHT = 64
    I2C_CHUNK = 32

    _ICON_PAGE = 8
    _RESET_WAIT_MS = 1
    _REFRESH_WAIT_MS = 0

    _CMD_DISPLAY = 0xAE       # | on
    _CMD_START_LINE = 0x40    # | line
    _CMD_PAGE = 0xB0          # | page
    _CMD_COL_HI = 0x10        # | column[7:4]
    _CMD_COL_LO = 0x00        # | column[3:0]
    _CMD_SEG = 0xA0           # | reversed
    _CMD_BIAS = 0xA2          # | (1 for 1/7)
    _CMD_ALL_ON = 0xA4        # | on
    _CMD_INVERT = 0xA6        # | on
    _CMD_COM = 0xC0           # | (reversed << 3)
    _CMD_RESET = 0xE2
    _CMD_POWER = 0x28         # | booster << 2 | regulator << 1 | follower
    _CMD_RATIO = 0x20         # | RR
    _CMD_VOLUME = 0x81        # + EV
    _CMD_BOOSTER = 0xF8       # + level

    def _setup(self, bus, width, height, column_offset, bias, ratio_code, contrast, seg_reverse, com_reverse):
        if not 1 <= width <= self.WIDTH:
            raise ValueError('width must be 1..132')
        if not 8 <= height <= self.HEIGHT or height % 8:
            raise ValueError('height must be a multiple of 8, 8..64')
        if column_offset < 0 or column_offset + width > self.WIDTH:
            raise ValueError('column_offset + width must be at most 132')
        self._bus = bus
        self.width = width
        self.height = height
        self._offset = column_offset
        self._bias = self._check_bias(bias)
        self._rr = ratio_code
        self._contrast = self._check_contrast(contrast)
        self._check_drive(self._rr, self._contrast)
        self._seg_reverse = bool(seg_reverse)
        self._com_reverse = bool(com_reverse)
        self._mx = self._seg_reverse
        self._my = self._com_reverse
        self._pages = height // 8
        self._canvas = MonoFramebuffer(width, height)
        self._start_line = 0
        self._invert = False
        self._all_on = False
        self._display_on = False
        self._sleeping = False
        self._power = 0x07
        self._init_sequence()

    # ---- internals -----------------------------------------------------------------------

    @staticmethod
    def _sleep_ms(ms):
        time.sleep(ms / 1000.0)

    @staticmethod
    def _check_bias(bias):
        if bias not in (7, 9):
            raise ValueError('bias must be 7 or 9')
        return bias

    @staticmethod
    def _check_contrast(value):
        if not 0 <= value <= 63:
            raise ValueError('contrast must be 0..63')
        return value

    def _check_drive(self, ratio_code, contrast):
        """Hook: reject a ratio / contrast combination the chip must not be driven with."""

    def _drive_commands(self):
        """Hook: the LCD drive settings as one command stream."""
        return (self._CMD_RATIO | self._rr, self._CMD_VOLUME, self._contrast)

    def _refresh_extra(self):
        """Hook: settings outside the common stream that a software reset may lose."""

    def _command(self, *values):
        """Send bytes as one command stream."""
        self._bus.write_commands(bytes(values))

    def _bias_command(self):
        return self._CMD_BIAS | (1 if self._bias == 7 else 0)

    def _ram_column(self):
        return self.WIDTH - self.width - self._offset if self._mx else self._offset

    def _write_page(self, page, column, data):
        self._command(self._CMD_PAGE | page, self._CMD_COL_HI | (column >> 4), self._CMD_COL_LO | (column & 0x0F))
        self._bus.write_data(data)

    def _setting_commands(self):
        """The cached settings as one command stream, without display on/off and power control."""
        return (self._bias_command(),
                self._CMD_SEG | self._mx,
                self._CMD_COM | (self._my << 3),
                self._CMD_START_LINE | self._start_line,
                self._CMD_INVERT | self._invert,
                self._CMD_ALL_ON | (self._all_on or self._sleeping)) + self._drive_commands()

    def _init_sequence(self):
        """Reset, setup stream, power circuits, 100 ms, RAM clear, display on."""
        if isinstance(self._bus, I2cOledBus):
            self._command(self._CMD_RESET)
        else:
            self._bus.hardware_reset()
            self._sleep_ms(self._RESET_WAIT_MS)
        self._command(self._CMD_DISPLAY, *self._setting_commands())
        self._command(self._CMD_POWER | 0x04, self._CMD_POWER | 0x06, self._CMD_POWER | 0x07)
        self._sleep_ms(100)
        blank = bytes(self.WIDTH)
        for page in range(self._ICON_PAGE + 1):
            self._write_page(page, 0, blank)
        self._display_on = True
        self._command(self._CMD_DISPLAY | 1)

    def _show_page(self, page):
        self._write_page(page, self._ram_column(), self._canvas.page(page))

    # ---- public API ----------------------------------------------------------------------

    def clear(self):
        """Zero the framebuffer. Call ``show`` to update the panel."""
        self._canvas.clear()

    def set_pixel(self, x, y, on=True):
        """Set or clear one pixel in the framebuffer. Out-of-range coordinates are ignored.

        Args:
            x: Column, 0 .. width - 1.
            y: Row, 0 .. height - 1.
            on: True to set the pixel, False to clear it.
        """
        self._canvas.set_pixel(x, y, on)

    def show(self):
        """Write the whole framebuffer to the display RAM (page + column command, then width data bytes per page)."""
        for page in range(self._pages):
            self._show_page(page)


class _ST756xFullCore:
    """Full-interface methods shared by the family; mixed into the ``*Full`` classes."""

    # ---- framebuffer ---------------------------------------------------------------------

    def get_pixel(self, x, y):
        """Return a framebuffer pixel; out-of-range coordinates read as False.

        Args:
            x: Column.
            y: Row.

        Returns:
            bool: True if the pixel is set.
        """
        return self._canvas.get_pixel(x, y)

    def fill(self, on=True):
        """Set (or clear) the whole framebuffer.

        Args:
            on: True to set every pixel.
        """
        self._canvas.fill(on)

    def draw_line(self, x0, y0, x1, y1, on=True):
        """Draw a Bresenham line into the framebuffer.

        Args:
            x0: Start column.
            y0: Start row.
            x1: End column.
            y1: End row.
            on: True to set pixels, False to clear them.
        """
        self._canvas.draw_line(x0, y0, x1, y1, on)

    def draw_rect(self, x, y, w, h, on=True, fill=False):
        """Draw a rectangle outline or a filled rectangle into the framebuffer.

        Args:
            x: Left column.
            y: Top row.
            w: Width in pixels.
            h: Height in pixels.
            on: True to set pixels, False to clear them.
            fill: True for a filled rectangle.
        """
        self._canvas.draw_rect(x, y, w, h, on, fill)

    def blit(self, x, y, columns, height_pages=1):
        """Copy a column-major bitmap (8 pixels per byte, bit 0 = top) into the framebuffer.

        Args:
            x: Left column of the bitmap.
            y: Top row, a multiple of 8.
            columns: Bitmap bytes, page row by page row.
            height_pages: Number of 8-pixel-high rows of the bitmap.

        Raises:
            ValueError: If y is not a multiple of 8.
        """
        self._canvas.blit(x, y, columns, height_pages)

    def show_page(self, page):
        """Write one framebuffer page to the display RAM (cheaper partial update).

        Args:
            page: Page 0 .. height / 8 - 1; other values are ignored.
        """
        if 0 <= page < self._pages:
            self._show_page(page)

    def write_icons(self, columns):
        """Write the icon line (RAM page 8), at the same column mapping as ``show``.

        Args:
            columns: ``width`` bytes; bit 0 of each switches the icon at that column.

        Raises:
            ValueError: If ``columns`` does not hold ``width`` bytes.
        """
        if len(columns) != self.width:
            raise ValueError('columns must hold width bytes')
        self._write_page(self._ICON_PAGE, self._ram_column(), bytes(b & 0x01 for b in columns))

    # ---- LCD drive -----------------------------------------------------------------------

    def set_contrast(self, value):
        """Set the electronic volume (fine contrast).

        Args:
            value: 0..63. Note that the OLED drivers use 0..255.

        Raises:
            ValueError: If value is out of range.
        """
        self._check_contrast(value)
        self._check_drive(self._rr, value)
        self._contrast = value
        self._command(self._CMD_VOLUME, value)

    def set_bias(self, bias):
        """Set the LCD bias.

        Args:
            bias: 7 (1/7) or 9 (1/9).

        Raises:
            ValueError: If bias is neither 7 nor 9.
        """
        self._bias = self._check_bias(bias)
        self._command(self._bias_command())

    def set_power(self, booster, regulator, follower):
        """Switch the internal power circuits, for external LCD supplies.

        Args:
            booster: True to run the voltage booster.
            regulator: True to run the voltage regulator.
            follower: True to run the voltage follower.
        """
        self._power = (4 if booster else 0) | (2 if regulator else 0) | (1 if follower else 0)
        self._command(self._CMD_POWER | self._power)

    # ---- display control -----------------------------------------------------------------

    def set_display(self, on):
        """Switch the display on or off (RAM and settings are kept).

        Args:
            on: True for display on, False for off.
        """
        self._display_on = bool(on)
        self._command(self._CMD_DISPLAY | self._display_on)

    def sleep(self):
        """Enter power save (display off, then all pixels on). Allow 250 ms before removing power."""
        self._display_on = False
        self._sleeping = True
        self._command(self._CMD_DISPLAY, self._CMD_ALL_ON | 1)

    def wake(self):
        """Leave power save, switch the display on and wait 100 ms for the LCD voltage."""
        self._display_on = True
        self._sleeping = False
        self._command(self._CMD_ALL_ON | self._all_on, self._CMD_DISPLAY | 1)
        self._sleep_ms(100)

    def set_invert(self, on):
        """Invert the displayed image without changing RAM.

        Args:
            on: True to invert.
        """
        self._invert = bool(on)
        self._command(self._CMD_INVERT | self._invert)

    def set_all_on(self, on):
        """Force all pixels on (RAM unchanged).

        Args:
            on: True to switch every pixel on.
        """
        self._all_on = bool(on)
        self._command(self._CMD_ALL_ON | self._all_on)

    def set_flip(self, horizontal, vertical):
        """Mirror the picture relative to the constructor orientation, then rewrite it.

        Changing the SEG direction only affects data written afterwards, so this calls ``show``.
        The icon line is not rewritten.

        Args:
            horizontal: True to mirror the columns.
            vertical: True to mirror the rows.
        """
        self._mx = self._seg_reverse != bool(horizontal)
        self._my = self._com_reverse != bool(vertical)
        self._command(self._CMD_SEG | self._mx, self._CMD_COM | (self._my << 3))
        self.show()

    def set_start_line(self, line):
        """Set the RAM line shown at COM0 (hardware vertical scroll).

        Args:
            line: Start line, 0..63.
        """
        self._start_line = line & 0x3F
        self._command(self._CMD_START_LINE | self._start_line)

    def refresh(self):
        """Datasheet-recommended periodic refresh: software reset, every cached setting, the picture."""
        self._command(self._CMD_RESET)
        if self._REFRESH_WAIT_MS:
            self._sleep_ms(self._REFRESH_WAIT_MS)
        self._command(*self._setting_commands())
        self._refresh_extra()
        self._command(self._CMD_POWER | self._power)
        self.show()
        self._command(self._CMD_DISPLAY | self._display_on)

    def send_command(self, *values):
        """Send raw bytes as one command stream.

        Args:
            *values: Command and argument bytes.
        """
        self._command(*values)


class ST7565Minimal(_ST756xCore):
    """ST7565R 132 x 65 LCD controller-driver — minimal interface (4-wire SPI).

    Drives a monochrome LCD (typically a 128 x 64 module such as the EA DOGM128) through a
    ``DisplayConnection``. All drawing goes into a framebuffer of ``width * height / 8`` bytes
    (page-major, bit 0 = top pixel of the page); ``show`` sends it page by page to the display
    RAM. The chip cannot be read, so initialization cannot detect a missing display.

    The LCD drive voltage is set by ``regulation_ratio`` (coarse) and ``contrast`` (fine):
    V0 = regulation_ratio * (99 + contrast) / 162 * 2.1 V. A blank or solid black screen usually
    means these two values or ``bias`` do not suit the panel.

    Class attributes:
        WIDTH, HEIGHT: Maximum size, 132 x 64.
        I2C_CHUNK: Largest I²C write in bytes including the control byte.

    Args:
        connection: DisplayConnection (4-wire, D/C = A0, RES = RSTB, no BUSY), SPI mode 0.
        width: Visible columns, 1..132 (default 128).
        height: Rows, a multiple of 8 and at most 64 (default 64).
        column_offset: First SEG output wired to the panel (default 4).
        bias: LCD bias, 7 (1/7) or 9 (1/9, default).
        regulation_ratio: Voltage regulator resistor ratio 3.0..6.5 in steps of 0.5 (default 6.5).
        contrast: Electronic volume 0..63 (default 22).
        booster: Booster level 4, 5 or 6 (default 4); must match the capacitor wiring.
        seg_reverse: Reverse the SEG direction (default False).
        com_reverse: Reverse the COM direction (default True).

    Raises:
        ValueError: If an argument is out of range.
    """

    _BOOSTER = {4: 0x00, 5: 0x01, 6: 0x03}
    _CMD_BOOSTER = 0xF8       # + level

    def __init__(self, connection, width=128, height=64, column_offset=4, bias=9, regulation_ratio=6.5,
                 contrast=22, booster=4, seg_reverse=False, com_reverse=True):
        self._setup_st756x(SpiOledBus(connection), width, height, column_offset, bias, regulation_ratio,
                           contrast, booster, seg_reverse, com_reverse)

    def _setup_st756x(self, bus, width, height, column_offset, bias, regulation_ratio, contrast, booster,
                      seg_reverse, com_reverse):
        ratio_code = self._check_ratio(regulation_ratio)
        self._booster = self._check_booster(booster)
        self._n_line = 0
        self._high_power = False
        self._setup(bus, width, height, column_offset, bias, ratio_code, contrast, seg_reverse, com_reverse)

    @staticmethod
    def _check_ratio(ratio):
        if not 3.0 <= ratio <= 6.5 or (ratio * 2) % 1:
            raise ValueError('regulation_ratio must be 3.0..6.5 in steps of 0.5')
        return int((ratio - 3.0) * 2)

    def _check_booster(self, level):
        if level not in self._BOOSTER:
            raise ValueError('booster must be one of {}'.format(sorted(self._BOOSTER)))
        return level

    def _drive_commands(self):
        return (self._CMD_BOOSTER, self._BOOSTER[self._booster]) + super()._drive_commands()

    def _refresh_extra(self):
        if self._n_line:
            self._command(0x85, self._n_line - 1)
        if self._high_power:
            self._command(0xFF, 0x6B, 0xFE)


class ST7565Full(_ST756xFullCore, ST7565Minimal):
    """ST7565R LCD controller-driver — full interface (4-wire SPI).

    Extends ST7565Minimal with drawing primitives, the icon line, contrast and drive settings,
    power control, sleep, invert, all-on test, flip, hardware scroll, periodic refresh and raw
    commands. Every setting sent is cached, because nothing can be read back. Arguments of the
    constructor are those of ``ST7565Minimal``.
    """

    def set_regulation_ratio(self, ratio):
        """Set the voltage regulator resistor ratio (coarse contrast).

        Args:
            ratio: 3.0..6.5 in steps of 0.5.

        Raises:
            ValueError: If ratio is out of range.
        """
        self._rr = self._check_ratio(ratio)
        self._command(self._CMD_RATIO | self._rr)

    def set_booster(self, level):
        """Set the booster level.

        Args:
            level: ST7565: 4, 5 or 6 (must match the capacitor wiring). ST7567: 4 or 5.

        Raises:
            ValueError: If the chip has no such level.
        """
        self._booster = self._check_booster(level)
        self._command(self._CMD_BOOSTER, self._BOOSTER[level])


class ST7567Minimal(ST7565Minimal):
    """ST7567A / ST7567S LCD controller-driver — minimal interface (I²C).

    Same framebuffer, drawing and initialization as ``ST7565Minimal``. There is no reset line on
    I²C: initialization starts with a software reset, and RSTB must be tied to a board reset or
    RC circuit. The plain ST7567 has no I²C interface; use ``ST7567SpiMinimal``.

    Args:
        connection: I2CConnection at 0x3C..0x3F (modules usually use 0x3F).
        width: Visible columns, 1..132 (default 128).
        height: Rows, a multiple of 8 and at most 64 (default 64).
        column_offset: First SEG output wired to the panel (default 0).
        bias: LCD bias, 7 or 9 (default 9).
        regulation_ratio: 3.0..6.5 in steps of 0.5 (default 5.0).
        contrast: Electronic volume 0..63 (default 32).
        booster: Booster level 4 or 5 (default 4).
        seg_reverse: Reverse the SEG direction (default False).
        com_reverse: Reverse the COM direction (default True).

    Raises:
        ValueError: If an argument is out of range.
    """

    _BOOSTER = {4: 0x00, 5: 0x01}

    def __init__(self, connection, width=128, height=64, column_offset=0, bias=9, regulation_ratio=5.0,
                 contrast=32, booster=4, seg_reverse=False, com_reverse=True):
        self._setup_st756x(I2cOledBus(connection, self.I2C_CHUNK), width, height, column_offset, bias,
                    regulation_ratio, contrast, booster, seg_reverse, com_reverse)


class ST7567Full(ST7565Full):
    """ST7567A / ST7567S LCD controller-driver — full interface (I²C).

    Every ``ST7565Full`` method plus ``set_n_line`` and ``set_high_power``, which only the
    ST7567A silicon has. Arguments of the constructor are those of ``ST7567Minimal``.
    """

    _BOOSTER = {4: 0x00, 5: 0x01}

    def __init__(self, connection, width=128, height=64, column_offset=0, bias=9, regulation_ratio=5.0,
                 contrast=32, booster=4, seg_reverse=False, com_reverse=True):
        self._setup_st756x(I2cOledBus(connection, self.I2C_CHUNK), width, height, column_offset, bias,
                    regulation_ratio, contrast, booster, seg_reverse, com_reverse)

    def set_n_line(self, lines):
        """Set N-line inversion (ST7567A only).

        Args:
            lines: 1..32 lines, or 0 to go back to frame inversion.

        Raises:
            ValueError: If lines is out of range.
        """
        if not 0 <= lines <= 32:
            raise ValueError('lines must be 0..32')
        self._n_line = lines
        if lines:
            self._command(0x85, lines - 1)
        else:
            self._command(0x84)

    def set_high_power(self, on):
        """Switch the high-power mode through the extension command set (ST7567A only).

        Args:
            on: True for high-power mode.
        """
        self._high_power = bool(on)
        self._command(0xFF, 0x6B if on else 0x64, 0xFE)


class ST7567SpiMinimal(ST7567Minimal):
    """ST7567 over 4-wire SPI — minimal interface.

    Args:
        connection: DisplayConnection (4-wire, D/C = A0, RES = RSTB, no BUSY), SPI mode 0.
        width, height, column_offset, bias, regulation_ratio, contrast, booster, seg_reverse,
        com_reverse: As for ``ST7567Minimal``.

    Raises:
        ValueError: If an argument is out of range.
    """

    def __init__(self, connection, width=128, height=64, column_offset=0, bias=9, regulation_ratio=5.0,
                 contrast=32, booster=4, seg_reverse=False, com_reverse=True):
        self._setup_st756x(SpiOledBus(connection), width, height, column_offset, bias, regulation_ratio,
                    contrast, booster, seg_reverse, com_reverse)


class ST7567SpiFull(ST7567Full):
    """ST7567 over 4-wire SPI — full interface (see ``ST7567Full``).

    Args:
        connection: DisplayConnection (4-wire, D/C = A0, RES = RSTB, no BUSY), SPI mode 0.
        width, height, column_offset, bias, regulation_ratio, contrast, booster, seg_reverse,
        com_reverse: As for ``ST7567Minimal``.
    """

    def __init__(self, connection, width=128, height=64, column_offset=0, bias=9, regulation_ratio=5.0,
                 contrast=32, booster=4, seg_reverse=False, com_reverse=True):
        self._setup_st756x(SpiOledBus(connection), width, height, column_offset, bias, regulation_ratio,
                    contrast, booster, seg_reverse, com_reverse)
