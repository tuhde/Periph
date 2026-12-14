"""PCD8544 48 x 84 monochrome LCD controller-driver (Nokia 3310 / 5110 displays).

The chip is driven over 4-wire SPI through a ``DisplayConnection`` and cannot be read. The
usual landscape orientation is used: 84 pixels wide, 48 high.
"""

from .mono_oled import SpiOledBus, MonoFramebuffer


class PCD8544Minimal:
    """PCD8544 LCD controller-driver — minimal interface (4-wire SPI).

    All drawing goes into a 504-byte framebuffer (6 banks of 84 columns, bit 0 = top pixel of
    the bank); ``show`` sends it to the display RAM. The chip cannot be read, so initialization
    cannot detect a missing display.

    A blank screen usually means ``contrast`` (the LCD voltage VOP) is too low, a solid black one
    that it is too high; adjust ``contrast`` first, then ``bias``. VLCD = 3.06 V + VOP * 0.06 V.

    Class attributes:
        WIDTH, HEIGHT: Display size, 84 x 48.

    Args:
        connection: DisplayConnection (4-wire, D/C = D/C, RES = RES, no BUSY), SPI mode 0,
            at most 4 MHz.
        contrast: VOP, 0..90 (default 60, about 6.7 V; common module practice).
        bias: Bias system BS, 0..7 (default 3, 1/8 bias).
        temp_coefficient: VLCD temperature coefficient, 0..3 (default 0).

    Raises:
        ValueError: If an argument is out of range.
    """

    WIDTH = 84
    HEIGHT = 48
    _PAGES = 6

    _CMD_FUNCTION = 0x20      # | PD << 2 | V << 1 | H
    _CMD_EXTENDED = 0x21      # function set with H = 1
    _CMD_POWER_DOWN = 0x24    # function set with PD = 1
    _CMD_BLANK = 0x08
    _CMD_ALL_ON = 0x09
    _CMD_NORMAL = 0x0C
    _CMD_INVERSE = 0x0D
    _CMD_TEMP = 0x04          # | TC (H = 1)
    _CMD_BIAS = 0x10          # | BS (H = 1)
    _CMD_VOP = 0x80           # | VOP (H = 1)
    _CMD_Y = 0x40             # | bank (H = 0)
    _CMD_X = 0x80             # | column (H = 0)

    def __init__(self, connection, contrast=60, bias=3, temp_coefficient=0):
        self._bus = SpiOledBus(connection)
        self._contrast = self._check_contrast(contrast)
        self._bias = self._check_bias(bias)
        self._tc = self._check_tc(temp_coefficient)
        self._canvas = MonoFramebuffer(self.WIDTH, self.HEIGHT)
        self._display_on = True
        self._invert = False
        self._all_on = False
        self._bus.hardware_reset()
        self._send_settings()
        self._write_blank()
        self._command(self._CMD_NORMAL)

    # ---- internals -----------------------------------------------------------------------

    @staticmethod
    def _check_contrast(value):
        if not 0 <= value <= 90:
            raise ValueError('contrast must be 0..90')
        return value

    @staticmethod
    def _check_bias(bias):
        if not 0 <= bias <= 7:
            raise ValueError('bias must be 0..7')
        return bias

    @staticmethod
    def _check_tc(tc):
        if not 0 <= tc <= 3:
            raise ValueError('temp_coefficient must be 0..3')
        return tc

    def _command(self, *values):
        """Send bytes with D/C low."""
        self._bus.write_commands(bytes(values))

    def _extended(self, value):
        """Send one extended-set instruction and return to the basic set."""
        self._command(self._CMD_EXTENDED, value, self._CMD_FUNCTION)

    def _send_settings(self):
        self._command(self._CMD_EXTENDED, self._CMD_TEMP | self._tc, self._CMD_BIAS | self._bias,
                      self._CMD_VOP | self._contrast, self._CMD_FUNCTION)

    def _set_address(self, page):
        self._command(self._CMD_Y | page, self._CMD_X)

    def _write_blank(self):
        self._set_address(0)
        self._bus.write_data(bytes(self.WIDTH * self._PAGES))

    # ---- public API ----------------------------------------------------------------------

    def clear(self):
        """Zero the framebuffer. Call ``show`` to update the panel."""
        self._canvas.clear()

    def set_pixel(self, x, y, on=True):
        """Set or clear one pixel in the framebuffer. Out-of-range coordinates are ignored.

        Args:
            x: Column, 0..83.
            y: Row, 0..47.
            on: True to set the pixel, False to clear it.
        """
        self._canvas.set_pixel(x, y, on)

    def show(self):
        """Write the whole framebuffer to the display RAM (address 0, 0, then 504 data bytes)."""
        self._set_address(0)
        self._bus.write_data(self._canvas.data)


class PCD8544Full(PCD8544Minimal):
    """PCD8544 LCD controller-driver — full interface (4-wire SPI).

    Extends PCD8544Minimal with drawing primitives, contrast and drive settings, display modes,
    power-down, refresh and raw commands. Every setting sent is cached, because nothing can be
    read back. Arguments of the constructor are those of ``PCD8544Minimal``.
    """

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
            columns: Bitmap bytes, bank row by bank row.
            height_pages: Number of 8-pixel-high rows of the bitmap.

        Raises:
            ValueError: If y is not a multiple of 8.
        """
        self._canvas.blit(x, y, columns, height_pages)

    def show_page(self, page):
        """Write one bank of the framebuffer to the display RAM (cheaper partial update).

        Args:
            page: Bank 0..5; other values are ignored.
        """
        if 0 <= page < self._PAGES:
            self._set_address(page)
            self._bus.write_data(self._canvas.page(page))

    # ---- LCD drive -----------------------------------------------------------------------

    def set_contrast(self, value):
        """Set the LCD voltage VOP.

        Args:
            value: 0..90. 90 gives 8.46 V; 0 switches the voltage generator off.

        Raises:
            ValueError: If value is out of range.
        """
        self._contrast = self._check_contrast(value)
        self._extended(self._CMD_VOP | value)

    def set_bias(self, bias):
        """Set the bias system.

        Args:
            bias: BS 0..7, giving 1/(11 - BS) bias.

        Raises:
            ValueError: If bias is out of range.
        """
        self._bias = self._check_bias(bias)
        self._extended(self._CMD_BIAS | bias)

    def set_temp_coefficient(self, tc):
        """Set the VLCD temperature coefficient.

        Args:
            tc: 0..3 (about 1, 9, 17 and 24 mV/K).

        Raises:
            ValueError: If tc is out of range.
        """
        self._tc = self._check_tc(tc)
        self._extended(self._CMD_TEMP | tc)

    # ---- display control -----------------------------------------------------------------

    def _mode(self):
        """Display control byte of the cached state: blank wins over all-on, which wins over inverse."""
        if not self._display_on:
            return self._CMD_BLANK
        if self._all_on:
            return self._CMD_ALL_ON
        return self._CMD_INVERSE if self._invert else self._CMD_NORMAL

    def set_display(self, on):
        """Blank the display, or restore the normal, inverse or all-on mode (RAM is kept).

        Args:
            on: True for display on, False for blank.
        """
        self._display_on = bool(on)
        self._command(self._mode())

    def set_invert(self, on):
        """Invert the displayed image without changing RAM.

        While the display is off or all-on only the cached state changes.

        Args:
            on: True to invert.
        """
        self._invert = bool(on)
        if self._display_on and not self._all_on:
            self._command(self._mode())

    def set_all_on(self, on):
        """Force all segments on (RAM unchanged). While the display is off only the cached state changes.

        Args:
            on: True to switch every segment on.
        """
        self._all_on = bool(on)
        if self._display_on:
            self._command(self._mode())

    # ---- power, maintenance and raw commands ---------------------------------------------

    def sleep(self):
        """Blank the display, zero the RAM (the framebuffer is kept) and enter power-down."""
        self._command(self._CMD_BLANK)
        self._write_blank()
        self._command(self._CMD_POWER_DOWN)

    def wake(self):
        """Leave power-down, rewrite the RAM from the framebuffer and restore the display mode."""
        self._command(self._CMD_FUNCTION)
        self.show()
        self._command(self._mode())

    def refresh(self):
        """Reset the chip and resend every cached setting, the picture and the display mode.

        Recovers from supply glitches or a corrupted instruction-set bit.
        """
        self._bus.hardware_reset()
        self._send_settings()
        self.show()
        self._command(self._mode())

    def send_command(self, *values):
        """Send raw command bytes. The caller must leave the basic instruction set (H = 0) selected.

        Args:
            *values: Command bytes.
        """
        self._command(*values)
