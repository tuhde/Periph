import time

from .mono_oled import I2cOledBus, SpiOledBus, MonoFramebuffer


class SH1107Minimal:
    """SH1107 128 x 128 OLED controller-driver — minimal interface (I²C).

    Drives a monochrome SH1107 OLED panel (typically a 1.5" 128 x 128 module) over I²C at
    ``0x3C`` (SA0 = VSS) or ``0x3D`` (SA0 = VDD1). The chip has 128 RAM columns and 16 pages,
    so there is no column offset.

    All drawing goes into a framebuffer of ``width * height / 8`` bytes (page-major, bit 0 =
    top pixel of the page); ``show`` sends it page by page to the display RAM. In the default page
    addressing mode every page needs its own page + column command; vertical addressing is
    available through ``set_addressing_mode`` of the full class.

    The initialization follows the datasheet power-on flow with the internal DC-DC: display off,
    setup stream (clock, multiplex, offset, start line, mapping, contrast, pre-charge, VCOM,
    page addressing), DC-DC on, RAM cleared, display on + 100 ms.

    Class attributes:
        WIDTH, HEIGHT: Maximum size, 128 x 128.
        I2C_CHUNK: Largest write in bytes including the control byte (32-byte limit of some I²C layers).

    Args:
        connection: I2CConnection at 0x3C or 0x3D (or, for the SPI classes, a DisplayConnection).
        width: Visible columns, 1..128 (default 128).
        height: Rows, a multiple of 8 and at most 128 (default 128).
        internal_dcdc: True for the internal charge pump (default), False for an external VPP.

    Raises:
        ValueError: If width or height is out of range.
    """

    WIDTH = 128
    HEIGHT = 128
    I2C_CHUNK = 32

    _CMD_COL_LO = 0x00        # | A[3:0]
    _CMD_COL_HI = 0x10        # | A[7:4]
    _CMD_ADDRESSING = 0x20    # | mode (0 page, 1 vertical)
    _CMD_START_LINE = 0xDC
    _CMD_CONTRAST = 0x81
    _CMD_SEG_REMAP = 0xA0     # | ADC
    _CMD_ALL_ON = 0xA4        # | 1
    _CMD_INVERT = 0xA6        # | 1
    _CMD_MULTIPLEX = 0xA8
    _CMD_DCDC = 0xAD
    _CMD_DISPLAY = 0xAE       # | 1
    _CMD_PAGE = 0xB0          # | A[3:0]
    _CMD_SCAN = 0xC0          # | (scan << 3)
    _CMD_OFFSET = 0xD3
    _CMD_CLOCK = 0xD5
    _CMD_PRECHARGE = 0xD9
    _CMD_VCOM = 0xDB

    def __init__(self, connection, width=128, height=128, internal_dcdc=True):
        self._setup(I2cOledBus(connection, self.I2C_CHUNK), width, height, internal_dcdc)

    def _setup(self, bus, width, height, internal_dcdc):
        if not 1 <= width <= self.WIDTH:
            raise ValueError('width must be 1..128')
        if not 8 <= height <= self.HEIGHT or height % 8:
            raise ValueError('height must be a multiple of 8, 8..128')
        self._bus = bus
        self.width = width
        self.height = height
        self._vertical = False
        self._dcdc = internal_dcdc
        self._pages = height // 8
        self._canvas = MonoFramebuffer(width, height)
        self._adc = 0
        self._scan = 0
        self._init_sequence()

    # ---- internals -----------------------------------------------------------------------

    @staticmethod
    def _sleep_ms(ms):
        time.sleep(ms / 1000.0)

    def _command(self, *values):
        """Send bytes as one command stream."""
        self._bus.write_commands(bytes(values))

    def _address_bytes(self, page, column):
        return bytes((self._CMD_PAGE | (page & 0x0F), self._CMD_COL_LO | (column & 0x0F),
                      self._CMD_COL_HI | ((column >> 4) & 0x0F)))

    def _write_page(self, page, data):
        self._bus.write_commands(self._address_bytes(page, 0))
        self._bus.write_data(data)

    def _init_sequence(self):
        """Datasheet power-on flow: setup stream, DC-DC, RAM clear, display on."""
        self._bus.hardware_reset()
        self._sleep_ms(1)
        self._command(self._CMD_DISPLAY,
                      self._CMD_CLOCK, 0x50,
                      self._CMD_MULTIPLEX, self.height - 1,
                      self._CMD_OFFSET, 0x00,
                      self._CMD_START_LINE, 0x00,
                      self._CMD_SEG_REMAP | self._adc,
                      self._CMD_SCAN | (self._scan << 3),
                      self._CMD_CONTRAST, 0x80,
                      self._CMD_PRECHARGE, 0x22,
                      self._CMD_VCOM, 0x35,
                      self._CMD_ADDRESSING,
                      self._CMD_ALL_ON,
                      self._CMD_INVERT)
        self._command(self._CMD_DCDC, 0x81 if self._dcdc else 0x80)
        blank = bytes(self.WIDTH)
        for page in range(self.HEIGHT // 8):
            self._bus.write_commands(self._address_bytes(page, 0))
            self._bus.write_data(blank)
        self._command(self._CMD_DISPLAY | 1)
        self._sleep_ms(100)

    def _show_page(self, page):
        self._write_page(page, self._canvas.page(page))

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
        """Write the whole framebuffer to the display RAM.

        Page addressing: a page + column command, then ``width`` data bytes per page. Vertical
        addressing: a column command per column, then that column's ``height / 8`` bytes.
        """
        if self._vertical:
            self._show_vertical()
        else:
            for page in range(self._pages):
                self._show_page(page)

    def _show_vertical(self):
        for column in range(self.width):
            self._bus.write_commands(self._address_bytes(0, column))
            self._bus.write_data(bytes(self._canvas.page(p)[column] for p in range(self._pages)))


class SH1107Full(SH1107Minimal):
    """SH1107 OLED controller-driver — full interface (I²C).

    Extends SH1107Minimal with drawing primitives, contrast, sleep, invert, all-on test, flip,
    hardware scroll (display start line), display offset, multiplex ratio, clock / oscillator,
    pre-charge, VCOM level, DC-DC control, addressing mode, status and RAM reads
    (I²C only) and raw commands.

    Args:
        connection: I2CConnection at 0x3C or 0x3D.
        width: Visible columns, 1..128 (default 128).
        height: Rows, a multiple of 8 and at most 128 (default 128).
        internal_dcdc: True for the internal charge pump (default), False for an external VPP.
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

        ``columns`` holds ``height_pages`` groups of columns, page by page: byte
        ``p * n + c`` is column ``c`` of page row ``p`` (n = len(columns) / height_pages).
        The bitmap is clipped to the framebuffer; ``y`` must be a multiple of 8.

        Args:
            x: Left column of the bitmap.
            y: Top row, a multiple of 8.
            columns: Bitmap bytes.
            height_pages: Number of 8-pixel-high rows of the bitmap.

        Raises:
            ValueError: If y is not a multiple of 8.
        """
        self._canvas.blit(x, y, columns, height_pages)

    def show_page(self, page):
        """Write one framebuffer page to the display RAM (cheaper partial update).

        Args:
            page: Page 0 .. height / 8 - 1 (page addressing only; ignored in vertical mode).
        """
        if 0 <= page < self._pages and not self._vertical:
            self._show_page(page)

    # ---- display control -----------------------------------------------------------------

    def set_contrast(self, value):
        """Set the segment output current (contrast).

        Args:
            value: Contrast, 0..255 (reset 0x80).
        """
        self._command(self._CMD_CONTRAST, value & 0xFF)

    def set_display(self, on):
        """Switch the display on or off (RAM and settings are kept).

        Args:
            on: True for display on, False for off.
        """
        self._command(self._CMD_DISPLAY | (1 if on else 0))

    def sleep(self):
        """Display off; the DC-DC stops, RAM and settings are kept and stay writable."""
        self.set_display(False)

    def wake(self):
        """Display on, then wait 100 ms for VPP when the internal DC-DC is used."""
        self.set_display(True)
        self._sleep_ms(100 if self._dcdc else 50)

    def set_invert(self, on):
        """Invert the displayed image without changing RAM.

        Args:
            on: True to invert.
        """
        self._command(self._CMD_INVERT | (1 if on else 0))

    def set_all_on(self, on):
        """Force all pixels on (test mode, RAM unchanged).

        Args:
            on: True to light every pixel.
        """
        self._command(self._CMD_ALL_ON | (1 if on else 0))

    def set_flip(self, horizontal, vertical):
        """Mirror columns (segment re-map) and/or rows (COM scan direction).

        The framebuffer is unchanged; both take effect on the panel immediately.

        Args:
            horizontal: True to reverse the segment mapping (ADC = 1).
            vertical: True to reverse the COM scan direction (0xC8).
        """
        self._adc = 1 if horizontal else 0
        self._scan = 1 if vertical else 0
        self._command(self._CMD_SEG_REMAP | self._adc, self._CMD_SCAN | (self._scan << 3))

    def set_start_line(self, line):
        """Set the RAM line shown at COM0 (hardware vertical scroll).

        Args:
            line: Start line, 0..127.
        """
        self._command(self._CMD_START_LINE, line & 0x7F)

    def set_display_offset(self, offset):
        """Shift the COM mapping.

        Args:
            offset: Offset, 0..127.
        """
        self._command(self._CMD_OFFSET, offset & 0x7F)

    def set_multiplex(self, ratio):
        """Set the multiplex ratio.

        Args:
            ratio: 1..128.
        """
        self._command(self._CMD_MULTIPLEX, (ratio - 1) & 0x7F)

    def set_clock(self, divide, osc):
        """Set the clock divide ratio and oscillator frequency.

        Args:
            divide: Divide ratio, 1..16.
            osc: Oscillator setting, 0..15 (5 = nominal, 5 % steps).
        """
        self._command(self._CMD_CLOCK, ((osc & 0x0F) << 4) | ((divide - 1) & 0x0F))

    def set_precharge(self, precharge, discharge):
        """Set the pre-charge and discharge periods.

        Args:
            precharge: DCLKs, 0..15 (0 = none).
            discharge: DCLKs, 1..15.
        """
        self._command(self._CMD_PRECHARGE, ((discharge & 0x0F) << 4) | (precharge & 0x0F))

    def set_vcom_deselect(self, value):
        """Set the VCOM deselect level.

        Args:
            value: 0..255 (reset 0x35; beta = 0.430 + 0.006415 x value up to 0x3F, 1.0 above).
        """
        self._command(self._CMD_VCOM, value & 0xFF)

    def set_dcdc(self, on, freq=0):
        """Switch the internal DC-DC on or off and set its switching frequency (display must be off).

        Args:
            on: True for the internal DC-DC, False for an external VPP.
            freq: Switching frequency 0..7 (0.6 .. 1.3 x SF, reset 0).

        Raises:
            ValueError: If freq is out of range.
        """
        if not 0 <= freq <= 7:
            raise ValueError('freq must be 0..7')
        self._dcdc = bool(on)
        self._command(self._CMD_DCDC, 0x80 | (freq << 1) | (1 if on else 0))

    def set_addressing_mode(self, mode):
        """Select page or vertical addressing; ``show`` then uses the matching write procedure.

        Args:
            mode: ``"page"`` (reset) or ``"vertical"``.

        Raises:
            ValueError: If mode is not one of the two names.
        """
        if mode not in ('page', 'vertical'):
            raise ValueError("mode must be 'page' or 'vertical'")
        self._vertical = mode == 'vertical'
        self._command(self._CMD_ADDRESSING | (1 if self._vertical else 0))

    # ---- reads and raw access ------------------------------------------------------------

    def read_status(self):
        """Read the status byte (I²C only).

        Returns:
            int: Bit 7 BUSY, bit 6 = 1 when the display is off, bits 5..0 the chip ID 0x07.

        Raises:
            NotImplementedError: On the SPI interface (write-only).
        """
        if not self._bus.can_read:
            raise NotImplementedError('the SPI interface is write-only')
        return self._bus.read_status()

    def read_page(self, page, column, n):
        """Read ``n`` bytes of display RAM (I²C only); the dummy byte after an address change is discarded.

        Args:
            page: RAM page 0..15.
            column: Start RAM column.
            n: Number of bytes.

        Returns:
            bytes: The RAM bytes.

        Raises:
            NotImplementedError: On the SPI interface (write-only).
        """
        if not self._bus.can_read:
            raise NotImplementedError('the SPI interface is write-only')
        self._bus.write_commands(self._address_bytes(page, column))
        return self._bus.read_ram(n)

    def send_command(self, *values):
        """Send raw bytes as one command stream.

        Args:
            *values: Command and argument bytes.
        """
        self._command(*values)


class SH1107SpiMinimal(SH1107Minimal):
    """SH1107 over 4-wire SPI — minimal interface.

    Same framebuffer, drawing and initialization as ``SH1107Minimal``, but driven through a
    ``DisplayConnection`` (CS, D/C = A0, RES optional, no BUSY). The chip must be strapped for
    4-wire SPI (IM0 = IM1 = IM2 = 0). SPI mode 0, up to 2 MHz (4 MHz at VDD1 >= 2.4 V). Every
    command byte, including arguments, is sent with D/C low; RAM data with D/C high. SPI cannot
    read: ``read_status`` / ``read_page`` of the full class raise NotImplementedError.

    Args:
        connection: DisplayConnection (4-wire, D/C required, RES optional, no BUSY).
        width: Visible columns, 1..128 (default 128).
        height: Rows, a multiple of 8 and at most 128 (default 128).
        internal_dcdc: True for the internal charge pump (default).

    Raises:
        ValueError: If width or height is out of range.
    """

    def __init__(self, connection, width=128, height=128, internal_dcdc=True):
        self._setup(SpiOledBus(connection), width, height, internal_dcdc)


class SH1107SpiFull(SH1107Full):
    """SH1107 over 4-wire SPI — full interface (see ``SH1107Full``; the reads raise NotImplementedError).

    Args:
        connection: DisplayConnection (4-wire, D/C required, RES optional, no BUSY).
        width: Visible columns, 1..128 (default 128).
        height: Rows, a multiple of 8 and at most 128 (default 128).
        internal_dcdc: True for the internal charge pump (default).
    """

    def __init__(self, connection, width=128, height=128, internal_dcdc=True):
        self._setup(SpiOledBus(connection), width, height, internal_dcdc)
