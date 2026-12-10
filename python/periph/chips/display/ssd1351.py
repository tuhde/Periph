class SSD1351Minimal:
    """SSD1351 128 x 128 RGB OLED controller — minimal interface.

    Drives a 128 x 128 (or 128 x 96) 65k-colour OLED module over 4-wire SPI. The
    picture is kept in a width x height RGB565 framebuffer (32 768 bytes at
    128 x 128, high byte first) and sent to the display RAM by show().

    The connection is a display connection (DisplayConnection, see
    specs/transport_display.md) with ``busy=None`` (the chip has no BUSY pin).
    Unlike the SSD1331, the SSD1351 takes command parameters with D/C# high, so
    the driver sends ``send_command(cmd, params)`` and writes RAM as
    ``send_command(0x5C, pixels)``. After reset the commands 0xA2, 0xB1, 0xB3,
    0xBB and 0xBE are locked; the initialisation unlocks them with 0xFD 0xB1.

    Class attributes:
        WIDTH, HEIGHT: Default panel size, 128 x 128.
        BLACK, WHITE, RED, GREEN, BLUE, YELLOW, CYAN, MAGENTA: RGB565 colours.

    Args:
        connection: A DisplayConnection (SIMPLEX wiring, no BUSY pin).
        width: Visible columns, 1..128 (default 128).
        height: Visible rows, 16..128 (default 128; 96 for the 1.27inch module).
        remap: Value of the re-map / colour depth command 0xA0 (default 0x44:
            65k colours, colour sequence swapped so RGB565 shows correctly).
    """

    WIDTH = 128
    HEIGHT = 128

    BLACK = 0x0000
    WHITE = 0xFFFF
    RED = 0xF800
    GREEN = 0x07E0
    BLUE = 0x001F
    YELLOW = 0xFFE0
    CYAN = 0x07FF
    MAGENTA = 0xF81F

    _CMD_COLUMN = 0x15
    _CMD_ROW = 0x75
    _CMD_WRITE_RAM = 0x5C
    _CMD_REMAP = 0xA0
    _CMD_START_LINE = 0xA1
    _CMD_OFFSET = 0xA2
    _CMD_MODE = 0xA4
    _CMD_MODE_NORMAL = 0xA6
    _CMD_FUNCTION = 0xAB
    _CMD_DISPLAY_OFF = 0xAE
    _CMD_DISPLAY_ON = 0xAF
    _CMD_PHASE = 0xB1
    _CMD_CLOCK = 0xB3
    _CMD_VSL = 0xB4
    _CMD_GPIO = 0xB5
    _CMD_PRECHARGE2 = 0xB6
    _CMD_GRAY_TABLE = 0xB8
    _CMD_GRAY_LINEAR = 0xB9
    _CMD_PRECHARGE_V = 0xBB
    _CMD_VCOMH = 0xBE
    _CMD_CONTRAST = 0xC1
    _CMD_MASTER = 0xC7
    _CMD_MUX = 0xCA
    _CMD_LOCK = 0xFD
    _CMD_SCROLL_SETUP = 0x96
    _CMD_SCROLL_STOP = 0x9E
    _CMD_SCROLL_START = 0x9F

    @staticmethod
    def rgb(r, g, b):
        """Pack 8-bit R, G, B into an RGB565 value.

        Args:
            r: Red 0..255.
            g: Green 0..255.
            b: Blue 0..255.

        Returns:
            int: RGB565.
        """
        return ((r & 0xF8) << 8) | ((g & 0xFC) << 3) | (b >> 3)

    def __init__(self, connection, width=128, height=128, remap=0x44):
        if not 1 <= width <= 128:
            raise ValueError('width must be 1..128')
        if not 16 <= height <= 128:
            raise ValueError('height must be 16..128')
        self._connection = connection
        self._width = width
        self._height = height
        self._remap = remap & 0xFF
        self._fb = bytearray(width * height * 2)
        self._deep = False
        self._init_sequence()

    @property
    def width(self):
        """int: Visible columns of the framebuffer."""
        return self._width

    @property
    def height(self):
        """int: Visible rows of the framebuffer."""
        return self._height

    def clear(self, color=BLACK):
        """Fill the framebuffer with one colour. The display is unchanged until show().

        Args:
            color: RGB565 colour (default black).
        """
        hi = (color >> 8) & 0xFF
        lo = color & 0xFF
        n = self._width * self._height
        if hi == lo:
            self._fb = bytearray((hi,)) * (2 * n)
        else:
            self._fb = bytearray((hi, lo)) * n

    def set_pixel(self, x, y, color=WHITE):
        """Set one framebuffer pixel. Out-of-range coordinates are ignored.

        Args:
            x: Column 0..width - 1.
            y: Row 0..height - 1.
            color: RGB565 colour (default white).
        """
        if x < 0 or y < 0 or x >= self._width or y >= self._height:
            return
        i = (y * self._width + x) * 2
        self._fb[i] = (color >> 8) & 0xFF
        self._fb[i + 1] = color & 0xFF

    def show(self):
        """Send the whole framebuffer to the display RAM.

        Sets the column and row windows and writes the framebuffer with one
        Write RAM (0x5C) command.
        """
        self._window(0, 0, self._width - 1, self._height - 1)
        self._connection.send_command(self._CMD_WRITE_RAM, self._fb)

    def display_on(self):
        """Switch the display on (0xAF); the RAM content is shown."""
        self._cmd(self._CMD_DISPLAY_ON)

    def display_off(self):
        """Switch the display off (0xAE); the RAM content is kept."""
        self._cmd(self._CMD_DISPLAY_OFF)

    # -- internals ---------------------------------------------------------

    def _cmd(self, command, params=b''):
        self._connection.send_command(command, bytes(params))

    def _window(self, x0, y0, x1, y1):
        self._cmd(self._CMD_COLUMN, (x0, x1))
        self._cmd(self._CMD_ROW, (y0, y1))

    def _init_sequence(self):
        self._connection.reset()
        self._connection.delay_ms(100)
        self._cmd(self._CMD_LOCK, (0x12,))
        self._cmd(self._CMD_LOCK, (0xB1,))
        self._cmd(self._CMD_DISPLAY_OFF)
        self._cmd(self._CMD_MUX, (self._height - 1,))
        self._cmd(self._CMD_START_LINE, (0x00,))
        self._cmd(self._CMD_OFFSET, (0x00,))
        self._cmd(self._CMD_REMAP, (self._remap,))
        self._cmd(self._CMD_GRAY_LINEAR)
        self._cmd(self._CMD_CONTRAST, (0x8A, 0x51, 0x8A))
        self._cmd(self._CMD_MASTER, (0x0F,))
        self._cmd(self._CMD_MODE_NORMAL)
        self._window(0, 0, 127, 127)
        zeros = bytes(2048)
        self._connection.send_command(self._CMD_WRITE_RAM, zeros)
        for _ in range(15):
            self._connection.send_data(zeros)
        self._cmd(self._CMD_DISPLAY_ON)
        self._connection.delay_ms(200)


class SSD1351Full(SSD1351Minimal):
    """SSD1351 128 x 128 RGB OLED controller — full interface.

    Extends SSD1351Minimal with software drawing into the framebuffer (the chip
    has no drawing engine), partial transfers, per-colour and master contrast,
    the display mode, re-map / flip / colour order, start line, offset, MUX
    ratio, clock, phase length, pre-charge, VCOMH, gray scale table, VSL
    source, VDD regulator, GPIO, command lock, hardware horizontal scrolling and
    sleep.

    Class attributes:
        MODE_OFF, MODE_ON, MODE_NORMAL, MODE_INVERSE: display modes.

    Args:
        connection: A DisplayConnection (SIMPLEX wiring, no BUSY pin).
        width: Visible columns, 1..128 (default 128).
        height: Visible rows, 16..128 (default 128).
        remap: Value of the re-map command 0xA0 (default 0x44).
    """

    MODE_OFF = 0
    MODE_ON = 1
    MODE_NORMAL = 2
    MODE_INVERSE = 3

    # -- framebuffer -------------------------------------------------------

    def get_pixel(self, x, y):
        """Return the RGB565 colour of one framebuffer pixel (0 when out of range).

        Args:
            x: Column.
            y: Row.

        Returns:
            int: RGB565.
        """
        if x < 0 or y < 0 or x >= self._width or y >= self._height:
            return 0
        i = (y * self._width + x) * 2
        return (self._fb[i] << 8) | self._fb[i + 1]

    def fill(self, color):
        """Set the whole framebuffer to one colour (same as clear(color)).

        Args:
            color: RGB565 colour.
        """
        self.clear(color)

    def draw_line(self, x0, y0, x1, y1, color=SSD1351Minimal.WHITE):
        """Bresenham line into the framebuffer.

        Args:
            x0: Start column.
            y0: Start row.
            x1: End column.
            y1: End row.
            color: RGB565 colour (default white).
        """
        dx = abs(x1 - x0)
        dy = -abs(y1 - y0)
        sx = 1 if x0 < x1 else -1
        sy = 1 if y0 < y1 else -1
        err = dx + dy
        while True:
            self.set_pixel(x0, y0, color)
            if x0 == x1 and y0 == y1:
                break
            e2 = 2 * err
            if e2 >= dy:
                err += dy
                x0 += sx
            if e2 <= dx:
                err += dx
                y0 += sy

    def draw_rect(self, x, y, w, h, color=SSD1351Minimal.WHITE, fill=False):
        """Rectangle outline or filled rectangle into the framebuffer.

        Args:
            x: Left column.
            y: Top row.
            w: Width in pixels.
            h: Height in pixels.
            color: RGB565 colour (default white).
            fill: True fills the rectangle.
        """
        if w <= 0 or h <= 0:
            return
        for j in range(h):
            for i in range(w):
                if fill or i == 0 or j == 0 or i == w - 1 or j == h - 1:
                    self.set_pixel(x + i, y + j, color)

    def blit(self, x, y, data, w, h):
        """Copy an RGB565 bitmap into the framebuffer.

        Args:
            x: Left column.
            y: Top row.
            data: Bytes, two per pixel (high byte first), row-major, w * h pixels.
            w: Bitmap width in pixels.
            h: Bitmap height in pixels.
        """
        for j in range(h):
            for i in range(w):
                k = (j * w + i) * 2
                self.set_pixel(x + i, y + j, (data[k] << 8) | data[k + 1])

    def show_region(self, x, y, w, h):
        """Send only a rectangle of the framebuffer (one window, one Write RAM).

        Args:
            x: Left column.
            y: Top row.
            w: Width in pixels.
            h: Height in pixels. The region is clipped to the panel.
        """
        if x < 0:
            w += x
            x = 0
        if y < 0:
            h += y
            y = 0
        w = min(w, self._width - x)
        h = min(h, self._height - y)
        if w <= 0 or h <= 0:
            return
        self._window(x, y, x + w - 1, y + h - 1)
        if w == self._width:
            start = y * self._width * 2
            data = bytes(memoryview(self._fb)[start:start + h * w * 2])
        else:
            view = memoryview(self._fb)
            data = bytearray()
            for j in range(h):
                start = ((y + j) * self._width + x) * 2
                data += view[start:start + w * 2]
        self._connection.send_command(self._CMD_WRITE_RAM, bytes(data))

    # -- settings ----------------------------------------------------------

    def set_contrast(self, a, b, c):
        """Contrast currents of colour channels A, B, C (0xC1), each 0..255."""
        self._cmd(self._CMD_CONTRAST, (a & 0xFF, b & 0xFF, c & 0xFF))

    def set_master_contrast(self, n):
        """Master contrast (0xC7), n/16 for n = 1..16 (clamped)."""
        self._cmd(self._CMD_MASTER, (min(16, max(1, n)) - 1,))

    def set_display_mode(self, mode):
        """Display mode: MODE_OFF (0xA4), MODE_ON (0xA5), MODE_NORMAL (0xA6) or MODE_INVERSE (0xA7)."""
        self._cmd(self._CMD_MODE + (mode & 3))

    def set_remap(self, value):
        """Raw re-map and colour depth byte (0xA0). The framebuffer layout assumes 65k and horizontal increment."""
        self._remap = value & 0xFF
        self._cmd(self._CMD_REMAP, (self._remap,))

    def set_flip(self, horizontal, vertical):
        """Mirror horizontally (column remap, bit 1) and/or vertically (COM scan reverse, bit 4)."""
        r = self._remap & ~0x12
        if horizontal:
            r |= 0x02
        if vertical:
            r |= 0x10
        self.set_remap(r)

    def set_color_order(self, bgr):
        """Colour sequence (remap bit 2): True = C -> B -> A (RGB565 words on RGB panels), False = A -> B -> C."""
        r = self._remap & ~0x04
        if bgr:
            r |= 0x04
        self.set_remap(r)

    def set_start_line(self, line):
        """RAM row shown at COM0 (0xA1), 0..127: hardware vertical scroll."""
        self._cmd(self._CMD_START_LINE, (line & 0x7F,))

    def set_display_offset(self, offset):
        """Vertical shift by COM (0xA2), 0..127."""
        self._cmd(self._CMD_OFFSET, (offset & 0x7F,))

    def set_multiplex(self, ratio):
        """Multiplex ratio (0xCA), 16..128 (clamped)."""
        self._cmd(self._CMD_MUX, (min(128, max(16, ratio)) - 1,))

    def set_clock(self, divide_code, osc):
        """Clock divider code 0..10 (divide by 2 ** code) and oscillator 0..15 (0xB3)."""
        self._cmd(self._CMD_CLOCK, (((osc & 0x0F) << 4) | (divide_code & 0x0F),))

    def set_phase_length(self, phase1, phase2):
        """Phase 1 (code 2..15) and phase 2 (code 3..15) lengths (0xB1)."""
        self._cmd(self._CMD_PHASE, (((phase2 & 0x0F) << 4) | (phase1 & 0x0F),))

    def set_second_precharge(self, period):
        """Second pre-charge period (0xB6), 1..15 DCLK."""
        self._cmd(self._CMD_PRECHARGE2, (period & 0x0F,))

    def set_precharge_voltage(self, value):
        """Pre-charge voltage (0xBB), 0..31 (0x00 = 0.20 x VCC .. 0x1F = 0.60 x VCC)."""
        self._cmd(self._CMD_PRECHARGE_V, (value & 0x1F,))

    def set_vcomh(self, value):
        """VCOMH voltage (0xBE), 0..7."""
        self._cmd(self._CMD_VCOMH, (value & 0x07,))

    def set_gray_table(self, settings=None):
        """Gray scale table.

        Args:
            settings: 63 values 0..180 (GS1..GS63; GS1 >= 0 and every entry more
                than 1 above the previous one) for 0xB8, or None for the
                built-in linear table (0xB9).

        Raises:
            ValueError: If the table has the wrong length or violates the rules.
        """
        if settings is None:
            self._cmd(self._CMD_GRAY_LINEAR)
            return
        if len(settings) != 63:
            raise ValueError('the gray table needs 63 values')
        prev = None
        for s in settings:
            if s < 0 or s > 180 or (prev is not None and s <= prev + 1):
                raise ValueError('gray table values must be 0..180 and increase by more than 1')
            prev = s
        self._cmd(self._CMD_GRAY_TABLE, bytes(settings))

    def set_vsl(self, internal):
        """Segment low voltage source (0xB4): True = internal, False = external (reset)."""
        self._cmd(self._CMD_VSL, (0xA2 if internal else 0xA0, 0xB5, 0x55))

    def set_vdd_regulator(self, internal):
        """Internal VDD regulator (0xAB): True = enabled (reset), False = external VDD."""
        self._cmd(self._CMD_FUNCTION, (1 if internal else 0,))

    def set_gpio(self, gpio0, gpio1):
        """GPIO0 and GPIO1 modes (0xB5), each 0..3 (0 = HiZ off, 1 = HiZ in, 2 = low, 3 = high)."""
        self._cmd(self._CMD_GPIO, ((gpio0 & 3) | ((gpio1 & 3) << 2),))

    def set_command_lock(self, lock):
        """Command lock (0xFD): True = lock (everything but 0xFD ignored), False = unlock."""
        self._cmd(self._CMD_LOCK, (0x16 if lock else 0x12,))

    # -- scrolling and power -----------------------------------------------

    def scroll_horizontal(self, right, columns, start_row, rows, interval):
        """Set up horizontal scrolling (0x96); start it with scroll_start().

        Args:
            right: True scrolls toward SEG127, False toward SEG0.
            columns: Columns per step, 1..127.
            start_row: First scrolled row.
            rows: Number of scrolled rows (start_row + rows <= 128).
            interval: 1 = normal, 2 = slow, 3 = slowest (0 is a test mode).
        """
        a = (columns & 0x7F) | (0 if right else 0x80)
        self._cmd(self._CMD_SCROLL_SETUP, (a, start_row & 0x7F, rows & 0xFF, 0x00, interval & 3))

    def scroll_start(self):
        """Start the scroll configured with scroll_horizontal() (0x9F)."""
        self._cmd(self._CMD_SCROLL_START)

    def scroll_stop(self):
        """Stop scrolling (0x9E) and rewrite the RAM from the framebuffer, as the datasheet requires."""
        self._cmd(self._CMD_SCROLL_STOP)
        self.show()

    def sleep(self, deep=False):
        """Enter sleep (0xAE); with deep=True also disable the internal VDD regulator (0xAB).

        Args:
            deep: True to switch the internal regulator off as well.
        """
        self._cmd(self._CMD_DISPLAY_OFF)
        if deep:
            self._cmd(self._CMD_FUNCTION, (0,))
            self._deep = True

    def wake(self):
        """Leave sleep: re-enable the regulator if deep-slept (1 ms), display on (0xAF), wait 200 ms."""
        if self._deep:
            self._cmd(self._CMD_FUNCTION, (1,))
            self._connection.delay_ms(1)
            self._deep = False
        self._cmd(self._CMD_DISPLAY_ON)
        self._connection.delay_ms(200)

    def send_command(self, command, params=b''):
        """Send any command with parameters (parameters with D/C# high).

        Args:
            command: Command byte.
            params: Parameter bytes.
        """
        self._cmd(command, params)
