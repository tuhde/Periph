import time

from .mono_oled import I2cOledBus, SpiOledBus


class SSD1327Minimal:
    """SSD1327 128 x 128 16-gray OLED controller-driver — minimal interface (I²C).

    Drives a 4-bit gray-scale SSD1327 OLED panel (e.g. a 1.5" 128 x 128 module) over I²C at
    ``0x3C`` (SA0 = VSS) or ``0x3D`` (SA0 = VCI). The OLED supply VCC (8-18 V) is external.

    All drawing goes into a framebuffer of ``(width / 2) * height`` bytes in RAM order
    (row-major; one byte holds two horizontally adjacent pixels, the LOW nibble is the left
    pixel). A pixel value 0..15 is the gray-scale table index (0 = off, 15 = brightest).
    ``show`` sends the framebuffer to the display RAM.

    The initialization follows the datasheet power-on flow: reset, 300 ms wait, setup stream
    (display off, multiplex, start line, offset, remap, VDD regulator, contrast, phase length,
    clock, linear gray table, pre-charge, VCOMH, normal display), RAM clear, display on + 200 ms.

    Class attributes:
        WIDTH, HEIGHT: Maximum size, 128 x 128.
        GRAY_MIN, GRAY_MAX: Gray level range, 0 and 15.
        I2C_CHUNK: Largest write in bytes including the control byte.

    Args:
        connection: I2CConnection at 0x3C or 0x3D (or, for the SPI classes, a DisplayConnection).
        width: Visible columns, even, 2..128 (default 128).
        height: Rows, 16..128 (default 128).
        remap: Value for the ``0xA0`` re-map command (default 0x00, the datasheet reset value).

    Raises:
        ValueError: If width or height is out of range.
    """

    WIDTH = 128
    HEIGHT = 128
    GRAY_MIN = 0
    GRAY_MAX = 15
    I2C_CHUNK = 32

    _CMD_COLUMN = 0x15
    _CMD_ROW = 0x75
    _CMD_CONTRAST = 0x81
    _CMD_REMAP = 0xA0
    _CMD_START_LINE = 0xA1
    _CMD_OFFSET = 0xA2
    _CMD_MODE_NORMAL = 0xA4
    _CMD_MULTIPLEX = 0xA8
    _CMD_FUNCTION_A = 0xAB
    _CMD_DISPLAY_OFF = 0xAE
    _CMD_DISPLAY_ON = 0xAF
    _CMD_PHASE = 0xB1
    _CMD_CLOCK = 0xB3
    _CMD_GPIO = 0xB5
    _CMD_PRECHARGE2 = 0xB6
    _CMD_GRAY_TABLE = 0xB8
    _CMD_GRAY_LINEAR = 0xB9
    _CMD_PRECHARGE_V = 0xBC
    _CMD_VCOMH = 0xBE
    _CMD_FUNCTION_B = 0xD5
    _CMD_LOCK = 0xFD

    def __init__(self, connection, width=128, height=128, remap=0x00):
        self._setup(I2cOledBus(connection, self.I2C_CHUNK), width, height, remap)

    def _setup(self, bus, width, height, remap):
        if not 2 <= width <= self.WIDTH or width % 2:
            raise ValueError('width must be even, 2..128')
        if not 16 <= height <= self.HEIGHT:
            raise ValueError('height must be 16..128')
        self._bus = bus
        self.width = width
        self.height = height
        self._remap = remap & 0xFF
        self._row_bytes = width // 2
        self._fb = bytearray(self._row_bytes * height)
        self._deep = False
        self._second_precharge = False
        self._ext_vsl = False
        self._init_sequence()

    # ---- internals -----------------------------------------------------------------------

    @staticmethod
    def _sleep_ms(ms):
        time.sleep(ms / 1000.0)

    def _command(self, *values):
        """Send bytes as one command stream (parameters are commands too)."""
        self._bus.write_commands(bytes(values))

    def _init_sequence(self):
        """Datasheet power-on flow: reset, wait, setup stream, RAM clear, display on."""
        self._bus.hardware_reset()
        self._sleep_ms(300)
        self._command(self._CMD_LOCK, 0x12,
                      self._CMD_DISPLAY_OFF,
                      self._CMD_MULTIPLEX, self.height - 1,
                      self._CMD_START_LINE, 0x00,
                      self._CMD_OFFSET, 0x00,
                      self._CMD_REMAP, self._remap,
                      self._CMD_FUNCTION_A, 0x01,
                      self._CMD_CONTRAST, 0x7F,
                      self._CMD_PHASE, 0x74,
                      self._CMD_CLOCK, 0x00,
                      self._CMD_GRAY_LINEAR,
                      self._CMD_PRECHARGE_V, 0x05,
                      self._CMD_VCOMH, 0x05,
                      self._CMD_MODE_NORMAL)
        self._set_window(0, self._row_bytes - 1, 0, self.height - 1)
        self._bus.write_data(bytes(len(self._fb)))
        self._command(self._CMD_DISPLAY_ON)
        self._sleep_ms(200)

    def _set_window(self, col0, col1, row0, row1):
        self._command(self._CMD_COLUMN, col0, col1, self._CMD_ROW, row0, row1)

    # ---- public API ----------------------------------------------------------------------

    def clear(self, gray=0):
        """Fill the framebuffer with a gray level. Call ``show`` to update the panel.

        Args:
            gray: Gray level 0..15 (default 0).
        """
        g = gray & 0x0F
        v = g | (g << 4)
        for i in range(len(self._fb)):
            self._fb[i] = v

    def set_pixel(self, x, y, gray=15):
        """Set one pixel in the framebuffer. Out-of-range coordinates are ignored.

        Args:
            x: Column, 0 .. width - 1.
            y: Row, 0 .. height - 1.
            gray: Gray level 0..15 (default 15).
        """
        if x < 0 or y < 0 or x >= self.width or y >= self.height:
            return
        i = y * self._row_bytes + (x >> 1)
        g = gray & 0x0F
        if x & 1:
            self._fb[i] = (self._fb[i] & 0x0F) | (g << 4)
        else:
            self._fb[i] = (self._fb[i] & 0xF0) | g

    def show(self):
        """Write the whole framebuffer to the display RAM."""
        self._set_window(0, self._row_bytes - 1, 0, self.height - 1)
        self._bus.write_data(self._fb)


class SSD1327Full(SSD1327Minimal):
    """SSD1327 OLED controller-driver — full interface (I²C).

    Extends SSD1327Minimal with drawing primitives, bitmaps, partial updates, contrast, sleep,
    invert / all-on tests, flip and remap, start line, offset, multiplex ratio, clock,
    phase length, second pre-charge, pre-charge voltage, VCOMH, gray table, VDD regulator,
    external VSL, GPIO, command lock, hardware horizontal scroll and raw commands.

    Args:
        connection: I2CConnection at 0x3C or 0x3D.
        width: Visible columns, even, 2..128 (default 128).
        height: Rows, 16..128 (default 128).
        remap: Value for the ``0xA0`` re-map command (default 0x00).
    """

    # ---- framebuffer ---------------------------------------------------------------------

    def get_pixel(self, x, y):
        """Return a framebuffer pixel; out-of-range coordinates read as 0.

        Args:
            x: Column.
            y: Row.

        Returns:
            int: Gray level 0..15.
        """
        if x < 0 or y < 0 or x >= self.width or y >= self.height:
            return 0
        return (self._fb[y * self._row_bytes + (x >> 1)] >> (4 * (x & 1))) & 0x0F

    def fill(self, gray=15):
        """Set the whole framebuffer to a gray level.

        Args:
            gray: Gray level 0..15 (default 15).
        """
        self.clear(gray)

    def draw_line(self, x0, y0, x1, y1, gray=15):
        """Draw a Bresenham line into the framebuffer.

        Args:
            x0: Start column.
            y0: Start row.
            x1: End column.
            y1: End row.
            gray: Gray level 0..15 (default 15).
        """
        dx = abs(x1 - x0)
        dy = -abs(y1 - y0)
        sx = 1 if x0 < x1 else -1
        sy = 1 if y0 < y1 else -1
        err = dx + dy
        while True:
            self.set_pixel(x0, y0, gray)
            if x0 == x1 and y0 == y1:
                break
            e2 = 2 * err
            if e2 >= dy:
                err += dy
                x0 += sx
            if e2 <= dx:
                err += dx
                y0 += sy

    def draw_rect(self, x, y, w, h, gray=15, fill=False):
        """Draw a rectangle outline or a filled rectangle into the framebuffer.

        Args:
            x: Left column.
            y: Top row.
            w: Width in pixels.
            h: Height in pixels.
            gray: Gray level 0..15 (default 15).
            fill: True for a filled rectangle.
        """
        if w <= 0 or h <= 0:
            return
        if fill:
            for yy in range(y, y + h):
                for xx in range(x, x + w):
                    self.set_pixel(xx, yy, gray)
            return
        self.draw_line(x, y, x + w - 1, y, gray)
        self.draw_line(x, y + h - 1, x + w - 1, y + h - 1, gray)
        self.draw_line(x, y, x, y + h - 1, gray)
        self.draw_line(x + w - 1, y, x + w - 1, y + h - 1, gray)

    def blit(self, x, y, data, w, h, gray=15):
        """Copy a 1-bit-per-pixel bitmap: 1 bits are drawn at ``gray``, 0 bits are left unchanged.

        Args:
            x: Left column.
            y: Top row.
            data: Row-major, MSB-first bitmap, rows padded to whole bytes.
            w: Bitmap width in pixels.
            h: Bitmap height in pixels.
            gray: Gray level for set bits (default 15).
        """
        stride = (w + 7) // 8
        for j in range(h):
            for i in range(w):
                if data[j * stride + (i >> 3)] & (0x80 >> (i & 7)):
                    self.set_pixel(x + i, y + j, gray)

    def blit_gray(self, x, y, data, w, h):
        """Copy a 4-bit-per-pixel bitmap in RAM layout (two pixels per byte, low nibble first).

        Args:
            x: Left column.
            y: Top row.
            data: Row-major bitmap, rows padded to whole bytes.
            w: Bitmap width in pixels.
            h: Bitmap height in pixels.
        """
        stride = (w + 1) // 2
        for j in range(h):
            for i in range(w):
                self.set_pixel(x + i, y + j, (data[j * stride + (i >> 1)] >> (4 * (i & 1))) & 0x0F)

    def show_region(self, x, y, w, h):
        """Write only a window of the framebuffer (x and w are widened to even values).

        Args:
            x: Left column.
            y: Top row.
            w: Width in pixels.
            h: Height in pixels.
        """
        x0 = max(0, x) & ~1
        x1 = min(self.width, x + w)
        x1 = (x1 + 1) & ~1
        y0 = max(0, y)
        y1 = min(self.height, y + h)
        if x1 <= x0 or y1 <= y0:
            return
        self._set_window(x0 >> 1, (x1 >> 1) - 1, y0, y1 - 1)
        out = bytearray()
        for r in range(y0, y1):
            out += self._fb[r * self._row_bytes + (x0 >> 1):r * self._row_bytes + (x1 >> 1)]
        self._bus.write_data(bytes(out))

    # ---- chip settings -------------------------------------------------------------------

    def set_contrast(self, value):
        """Set the segment current (256 steps).

        Args:
            value: 0..255.
        """
        self._command(self._CMD_CONTRAST, value & 0xFF)

    def set_display(self, on):
        """Switch the display on or off (RAM kept).

        Args:
            on: True for on (0xAF), False for off (0xAE).
        """
        self._command(self._CMD_DISPLAY_ON if on else self._CMD_DISPLAY_OFF)

    def sleep(self, deep=True):
        """Display off and, when ``deep``, switch the internal VDD regulator off.

        In deep sleep the RAM is kept but not accessible; ``wake`` restores the regulator.

        Args:
            deep: True to also send ``0xAB 0x00``.
        """
        self._command(self._CMD_DISPLAY_OFF)
        if deep:
            self._command(self._CMD_FUNCTION_A, 0x00)
            self._deep = True

    def wake(self):
        """Leave sleep: re-enable the VDD regulator if needed, display on, wait 200 ms."""
        if self._deep:
            self._command(self._CMD_FUNCTION_A, 0x01)
            self._deep = False
            self._sleep_ms(1)
        self._command(self._CMD_DISPLAY_ON)
        self._sleep_ms(200)

    def set_invert(self, on):
        """Invert the gray levels (GS0 <-> GS15).

        Args:
            on: True for inverse (0xA7), False for normal (0xA4).
        """
        self._command(0xA7 if on else 0xA4)

    def set_all_on(self, mode=0):
        """Test modes with the RAM kept.

        Args:
            mode: 0 normal (0xA4), 1 all pixels GS15 (0xA5), 2 all pixels GS0 (0xA6).
        """
        self._command({0: 0xA4, 1: 0xA5, 2: 0xA6}[mode])

    def set_flip(self, horizontal, vertical):
        """Mirror the picture through the re-map register (the framebuffer is unchanged).

        Horizontal sets the column and nibble remap bits together (``A[1:0] = 11``).

        Args:
            horizontal: True to mirror left-right.
            vertical: True to mirror top-bottom (COM remap ``A[4]``).
        """
        r = self._remap & ~0x13
        if horizontal:
            r |= 0x03
        if vertical:
            r |= 0x10
        self.set_remap(r)

    def set_remap(self, value):
        """Write the raw re-map byte (0xA0).

        The framebuffer layout assumes horizontal address increment (``A[2] = 0``).

        Args:
            value: Re-map byte.
        """
        self._remap = value & 0xFF
        self._command(self._CMD_REMAP, self._remap)

    def set_start_line(self, line):
        """Set the display start line (hardware vertical scroll).

        Args:
            line: 0..127.
        """
        self._command(self._CMD_START_LINE, line & 0x7F)

    def set_display_offset(self, offset):
        """Set the vertical display offset.

        Args:
            offset: 0..127.
        """
        self._command(self._CMD_OFFSET, offset & 0x7F)

    def set_multiplex(self, ratio):
        """Set the multiplex ratio.

        Args:
            ratio: 16..128.
        """
        if not 16 <= ratio <= 128:
            raise ValueError('ratio must be 16..128')
        self._command(self._CMD_MULTIPLEX, ratio - 1)

    def set_clock(self, divide, osc):
        """Set the front clock divider and oscillator frequency.

        Args:
            divide: 1..16.
            osc: 0..15 (higher = faster).
        """
        if not 1 <= divide <= 16 or not 0 <= osc <= 15:
            raise ValueError('divide 1..16, osc 0..15')
        self._command(self._CMD_CLOCK, (osc << 4) | (divide - 1))

    def set_phase_length(self, phase1, phase2):
        """Set the phase 1 / phase 2 lengths in DCLKs.

        Args:
            phase1: 1..15.
            phase2: 1..15.
        """
        if not 1 <= phase1 <= 15 or not 1 <= phase2 <= 15:
            raise ValueError('phases must be 1..15')
        self._command(self._CMD_PHASE, (phase2 << 4) | phase1)

    def set_second_precharge(self, enable, period=4):
        """Enable the second pre-charge and set its period.

        Args:
            enable: True to enable.
            period: 1..15 DCLKs.
        """
        if not 1 <= period <= 15:
            raise ValueError('period must be 1..15')
        self._second_precharge = bool(enable)
        self._function_b()
        self._command(self._CMD_PRECHARGE2, period)

    def _function_b(self):
        self._command(self._CMD_FUNCTION_B,
                      0x60 | (0x02 if self._second_precharge else 0) | (0x01 if self._ext_vsl else 0))

    def set_precharge_voltage(self, value):
        """Set the pre-charge voltage level.

        Args:
            value: 0..8.
        """
        if not 0 <= value <= 8:
            raise ValueError('value must be 0..8')
        self._command(self._CMD_PRECHARGE_V, value)

    def set_vcomh(self, value):
        """Set the VCOMH deselect level.

        Args:
            value: 0..7.
        """
        if not 0 <= value <= 7:
            raise ValueError('value must be 0..7')
        self._command(self._CMD_VCOMH, value)

    def set_gray_table(self, widths=None):
        """Set the gray-scale table (GS1..GS15 pulse widths) or restore the linear table.

        Args:
            widths: 15 values 1..63, strictly increasing, or None for the linear default.

        Raises:
            ValueError: If the table is not 15 strictly increasing values in 1..63.
        """
        if widths is None:
            self._command(self._CMD_GRAY_LINEAR)
            return
        widths = bytes(widths)
        if len(widths) != 15:
            raise ValueError('gray table needs 15 values')
        prev = 0
        for w in widths:
            if w <= prev or w > 63:
                raise ValueError('gray table must be strictly increasing, 1..63')
            prev = w
        self._command(self._CMD_GRAY_TABLE, *widths)

    def set_vdd_regulator(self, internal):
        """Select the internal VDD regulator (needs VCI > 2.6 V) or an external VDD.

        Args:
            internal: True for the internal regulator.
        """
        self._command(self._CMD_FUNCTION_A, 1 if internal else 0)

    def set_external_vsl(self, external):
        """Select an external VSL.

        Args:
            external: True for external VSL.
        """
        self._ext_vsl = bool(external)
        self._function_b()

    def set_gpio(self, mode):
        """Set the GPIO pins.

        Args:
            mode: 0 input disabled, 1 input enabled, 2 output low, 3 output high.
        """
        if not 0 <= mode <= 3:
            raise ValueError('mode must be 0..3')
        self._command(self._CMD_GPIO, mode)

    def set_command_lock(self, lock):
        """Lock or unlock the command interface.

        Args:
            lock: True to lock (0x16), False to unlock (0x12).
        """
        self._command(self._CMD_LOCK, 0x16 if lock else 0x12)

    def set_scroll_horizontal(self, right, start_row, end_row, interval, start_col=0, end_col=63):
        """Configure the continuous horizontal scroll (one column per step); start it with ``scroll_start``.

        Args:
            right: True to scroll right, False for left.
            start_row: First row, 0..127.
            end_row: Last row, start_row..127.
            interval: Step interval code 0..7 (0 = 6 frames, 1 = 32, 2 = 64, 3 = 256,
                4 = 3, 5 = 4, 6 = 5, 7 = 2 frames).
            start_col: First column byte, 0..63.
            end_col: Last column byte, start_col..63.
        """
        if not 0 <= interval <= 7:
            raise ValueError('interval must be 0..7')
        self._command(0x26 if right else 0x27, 0x00, start_row, interval, end_row,
                      start_col, end_col, 0x00)

    def scroll_start(self):
        """Activate the scroll (0x2F)."""
        self._command(0x2F)

    def scroll_stop(self):
        """Deactivate the scroll (0x2E) and rewrite the RAM from the framebuffer."""
        self._command(0x2E)
        self.show()

    def send_command(self, *values):
        """Send raw bytes as one command stream.

        Args:
            *values: Command and argument bytes.
        """
        self._command(*values)


class SSD1327SpiMinimal(SSD1327Minimal):
    """SSD1327 over 4-wire SPI — minimal interface.

    Same framebuffer and initialization as ``SSD1327Minimal``, driven through a
    ``DisplayConnection`` (CS, D/C, RES optional, no BUSY). The chip must be strapped for 4-wire
    SPI (BS[2:0] = 000). SPI mode 0, up to 4 MHz. Every command byte, including its parameters,
    is sent with D/C low; RAM data with D/C high.

    Args:
        connection: DisplayConnection (4-wire, D/C required, RES optional, no BUSY).
        width: Visible columns, even, 2..128 (default 128).
        height: Rows, 16..128 (default 128).
        remap: Value for the ``0xA0`` re-map command (default 0x00).
    """

    def __init__(self, connection, width=128, height=128, remap=0x00):
        self._setup(SpiOledBus(connection), width, height, remap)


class SSD1327SpiFull(SSD1327Full):
    """SSD1327 over 4-wire SPI — full interface (see ``SSD1327Full``).

    Args:
        connection: DisplayConnection (4-wire, D/C required, RES optional, no BUSY).
        width: Visible columns, even, 2..128 (default 128).
        height: Rows, 16..128 (default 128).
        remap: Value for the ``0xA0`` re-map command (default 0x00).
    """

    def __init__(self, connection, width=128, height=128, remap=0x00):
        self._setup(SpiOledBus(connection), width, height, remap)
