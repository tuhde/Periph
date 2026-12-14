"""Shared base for colour TFT controllers of the MIPI DCS command family.

See specs/display/mipi_dcs_tft.md. There is no driver for this module on its own:
chip modules (st7789.py, ...) subclass MipiTftMinimal and mix in MipiTftFullOps.

The base has no framebuffer: every drawing call writes straight to the controller's
display RAM through an address window.
"""


class MipiTftMinimal:
    """Minimal interface of a MIPI DCS colour TFT controller (abstract).

    Drawing goes straight to display RAM; there is no show(). Colours are RGB565
    integers (see color565()).

    The connection is a display connection (DisplayConnection, see
    specs/transport_display.md) with ``busy=None``.

    A chip subclass sets the class constants RAM_WIDTH, RAM_HEIGHT, PIXEL_FORMAT,
    COLMOD and the four waits, and may override _default_offsets() and
    _init_extra().

    Class attributes:
        BLACK, WHITE, RED, GREEN, BLUE, YELLOW, CYAN, MAGENTA: RGB565 colours.

    Args:
        connection: A DisplayConnection (no BUSY pin).
        width: Visible columns of the panel in rotation 0.
        height: Visible rows of the panel in rotation 0.
        x_offset: RAM column of the top-left visible pixel; None centres the panel.
        y_offset: RAM row of the top-left visible pixel; None centres the panel.
        rotation: 0..3, clockwise quarter turns.
        invert: Send INVON (True) or INVOFF (False) during initialisation.
        bgr: Set the BGR bit of MADCTL.
        mirror_x: Flip the MX bit of MADCTL in every rotation, for modules that mount
            the panel mirrored. Only for panels centred on the RAM width.

    Raises:
        ValueError: The panel does not fit into the controller RAM, rotation is not 0..3,
            or mirror_x is set for a panel that is not centred on the RAM width.
    """

    BLACK = 0x0000
    WHITE = 0xFFFF
    RED = 0xF800
    GREEN = 0x07E0
    BLUE = 0x001F
    YELLOW = 0xFFE0
    CYAN = 0x07FF
    MAGENTA = 0xF81F

    RAM_WIDTH = 240
    RAM_HEIGHT = 320
    PIXEL_FORMAT = 0            # PixelFormat.RGB565
    COLMOD = 0x55
    RESET_WAIT_MS = 120
    SWRESET_WAIT_MS = 120
    SLPOUT_WAIT_MS = 120
    SLPIN_WAIT_MS = 5

    _SWRESET = 0x01
    _SLPIN = 0x10
    _SLPOUT = 0x11
    _PTLON = 0x12
    _NORON = 0x13
    _INVOFF = 0x20
    _INVON = 0x21
    _GAMSET = 0x26
    _DISPOFF = 0x28
    _DISPON = 0x29
    _CASET = 0x2A
    _RASET = 0x2B
    _RAMWR = 0x2C
    _PTLAR = 0x30
    _VSCRDEF = 0x33
    _TEOFF = 0x34
    _TEON = 0x35
    _MADCTL = 0x36
    _VSCSAD = 0x37
    _IDMOFF = 0x38
    _IDMON = 0x39
    _COLMOD = 0x3A
    _RDID1 = 0xDA

    _ROTATION_BITS = (0x00, 0x60, 0xC0, 0xA0)

    @staticmethod
    def color565(r, g, b):
        """Pack 8-bit R, G, B into an RGB565 value.

        Args:
            r: Red 0..255.
            g: Green 0..255.
            b: Blue 0..255.

        Returns:
            int: RGB565.
        """
        return ((r & 0xF8) << 8) | ((g & 0xFC) << 3) | (b >> 3)

    def __init__(self, connection, width, height, x_offset=None, y_offset=None, rotation=0,
                 invert=False, bgr=False, mirror_x=False):
        default_x, default_y = self._default_offsets(width, height)
        if x_offset is None:
            x_offset = default_x
        if y_offset is None:
            y_offset = default_y
        if (width < 1 or height < 1 or x_offset < 0 or y_offset < 0
                or width + x_offset > self.RAM_WIDTH or height + y_offset > self.RAM_HEIGHT):
            raise ValueError('panel does not fit into the %d x %d controller RAM'
                             % (self.RAM_WIDTH, self.RAM_HEIGHT))
        if mirror_x and 2 * x_offset + width != self.RAM_WIDTH:
            raise ValueError('mirror_x needs a panel centred on the RAM width')
        self._connection = connection
        self._panel_width = width
        self._panel_height = height
        self._x0 = x_offset
        self._y0 = y_offset
        self._bgr = bool(bgr)
        self._mirror_x = bool(mirror_x)
        self._apply_rotation(rotation)
        self._init_sequence(bool(invert))

    # -- chip hooks -------------------------------------------------------------------

    def _default_offsets(self, width, height):
        """Offsets used when none are given: the panel is centred in the RAM."""
        return (self.RAM_WIDTH - width) // 2, (self.RAM_HEIGHT - height) // 2

    def _init_extra(self):
        """Vendor commands sent during initialisation; none in the base."""

    # -- internals --------------------------------------------------------------------

    def _init_sequence(self, invert):
        c = self._connection
        c.set_backlight(False)
        c.reset()
        c.delay_ms(self.RESET_WAIT_MS)
        c.send_command(self._SWRESET)
        c.delay_ms(self.SWRESET_WAIT_MS)
        c.send_command(self._SLPOUT)
        c.delay_ms(self.SLPOUT_WAIT_MS)
        c.send_command(self._COLMOD, bytes((self.COLMOD,)))
        self._send_madctl()
        c.send_command(self._INVON if invert else self._INVOFF)
        self._init_extra()
        c.send_command(self._NORON)
        self.fill(self.BLACK)
        c.send_command(self._DISPON)
        c.set_backlight(True)

    def _apply_rotation(self, rotation):
        if rotation not in (0, 1, 2, 3):
            raise ValueError('rotation must be 0..3')
        w, h, x0, y0 = self._panel_width, self._panel_height, self._x0, self._y0
        rest_x = self.RAM_WIDTH - w - x0
        rest_y = self.RAM_HEIGHT - h - y0
        self._rotation = rotation
        if rotation == 0:
            self._width, self._height, self._col, self._row = w, h, x0, y0
        elif rotation == 1:
            self._width, self._height, self._col, self._row = h, w, y0, rest_x
        elif rotation == 2:
            self._width, self._height, self._col, self._row = w, h, rest_x, rest_y
        else:
            self._width, self._height, self._col, self._row = h, w, rest_y, x0

    def _send_madctl(self):
        value = self._ROTATION_BITS[self._rotation] ^ (0x40 if self._mirror_x else 0)
        value |= 0x08 if self._bgr else 0
        self._connection.send_command(self._MADCTL, bytes((value,)))

    def _command16(self, cmd, *values):
        """Send a command with 16-bit big-endian parameters."""
        params = bytearray()
        for v in values:
            params.append((v >> 8) & 0xFF)
            params.append(v & 0xFF)
        self._connection.send_command(cmd, params)

    def _set_window(self, x, y, w, h):
        self._command16(self._CASET, x + self._col, x + self._col + w - 1)
        self._command16(self._RASET, y + self._row, y + self._row + h - 1)

    def _clip(self, x, y, w, h):
        """Intersect a rectangle with the screen; returns (x, y, w, h), w/h <= 0 when empty."""
        x1 = min(x + w, self._width)
        y1 = min(y + h, self._height)
        x = max(x, 0)
        y = max(y, 0)
        return x, y, x1 - x, y1 - y

    # -- public interface -------------------------------------------------------------

    @property
    def width(self):
        """int: Logical width at the current rotation."""
        return self._width

    @property
    def height(self):
        """int: Logical height at the current rotation."""
        return self._height

    def fill(self, color):
        """Fill the whole screen with one colour.

        Args:
            color: RGB565 colour.
        """
        self.fill_rect(0, 0, self._width, self._height, color)

    def fill_rect(self, x, y, w, h, color):
        """Fill a rectangle, clipped to the screen; nothing is sent if it is off screen.

        Args:
            x: Left column.
            y: Top row.
            w: Width in pixels.
            h: Height in pixels.
            color: RGB565 colour.
        """
        x, y, w, h = self._clip(x, y, w, h)
        if w <= 0 or h <= 0:
            return
        self._set_window(x, y, w, h)
        c = self._connection
        c.begin_write(self._RAMWR)
        try:
            c.send_fill(color, w * h, self.PIXEL_FORMAT)
        finally:
            c.end_write()

    def draw_pixel(self, x, y, color):
        """Set one pixel; ignored outside the screen.

        Args:
            x: Column.
            y: Row.
            color: RGB565 colour.
        """
        self.fill_rect(x, y, 1, 1, color)

    def blit(self, x, y, w, h, data, little_endian=False):
        """Copy an RGB565 bitmap to the screen, clipped to the screen.

        Args:
            x: Left column.
            y: Top row.
            w: Bitmap width in pixels.
            h: Bitmap height in pixels.
            data: w * h pixels row by row: big-endian bytes, or a buffer of 16-bit
                values such as array('H').
            little_endian: True if a byte buffer holds little-endian pixels, e.g. the
                buffer behind a framebuf.RGB565.

        Raises:
            ValueError: data holds fewer than w * h pixels.
        """
        if w <= 0 or h <= 0:
            return
        view = memoryview(data)
        # Buffer elements per pixel: 2 for byte buffers, 1 for 16-bit buffers.
        unit = 2 if len(view) == 0 or len(bytes(view[:1])) == 1 else 1
        if len(view) < w * h * unit:
            raise ValueError('bitmap data is shorter than w * h pixels')
        cx, cy, cw, ch = self._clip(x, y, w, h)
        if cw <= 0 or ch <= 0:
            return
        self._set_window(cx, cy, cw, ch)
        c = self._connection
        c.begin_write(self._RAMWR)
        try:
            if cw == w:
                start = (cy - y) * w * unit
                c.send_pixels(view[start:start + cw * ch * unit], self.PIXEL_FORMAT,
                              little_endian=little_endian)
            else:
                for row in range(cy - y, cy - y + ch):
                    start = (row * w + cx - x) * unit
                    c.send_pixels(view[start:start + cw * unit], self.PIXEL_FORMAT,
                                  little_endian=little_endian)
        finally:
            c.end_write()

    def display_on(self):
        """Switch the display on (DISPON)."""
        self._connection.send_command(self._DISPON)

    def display_off(self):
        """Blank the display (DISPOFF); the RAM content is kept."""
        self._connection.send_command(self._DISPOFF)

    def set_backlight(self, on):
        """Switch the module backlight (no effect without a BL pin on the connection).

        Args:
            on: True for on.
        """
        self._connection.set_backlight(on)


class MipiTftFullOps:
    """Generic Full operations of a MIPI DCS TFT, mixed into a chip's Full class.

    Use as ``class XFull(MipiTftFullOps, XMinimal)``.
    """

    _scroll_top = 0
    _scroll_rows = None
    _in_pixels = False

    def set_rotation(self, rotation):
        """Change the orientation. The screen is not redrawn.

        Args:
            rotation: 0..3, clockwise quarter turns.

        Raises:
            ValueError: rotation is not 0..3.
        """
        self._apply_rotation(rotation)
        self._send_madctl()

    def set_color_order(self, bgr):
        """Select the colour filter order.

        Args:
            bgr: True if the panel is wired blue-green-red.
        """
        self._bgr = bool(bgr)
        self._send_madctl()

    def set_inversion(self, on):
        """Set display inversion, the raw controller state.

        Args:
            on: True sends INVON, False INVOFF.
        """
        self._connection.send_command(self._INVON if on else self._INVOFF)

    def draw_hline(self, x, y, length, color):
        """Draw a horizontal line of `length` pixels starting at (x, y).

        Args:
            x: Left column.
            y: Row.
            length: Pixels.
            color: RGB565 colour.
        """
        self.fill_rect(x, y, length, 1, color)

    def draw_vline(self, x, y, length, color):
        """Draw a vertical line of `length` pixels starting at (x, y).

        Args:
            x: Column.
            y: Top row.
            length: Pixels.
            color: RGB565 colour.
        """
        self.fill_rect(x, y, 1, length, color)

    def draw_line(self, x0, y0, x1, y1, color):
        """Draw a line (Bresenham); horizontal and vertical runs are sent as one window.

        Args:
            x0: Start column.
            y0: Start row.
            x1: End column.
            y1: End row.
            color: RGB565 colour.
        """
        dx = abs(x1 - x0)
        dy = -abs(y1 - y0)
        sx = 1 if x0 < x1 else -1
        sy = 1 if y0 < y1 else -1
        err = dx + dy
        x, y = x0, y0
        run_x, run_y = x0, y0
        x_major = dx >= -dy
        while True:
            done = x == x1 and y == y1
            nx, ny = x, y
            if not done:
                e2 = 2 * err
                if e2 >= dy:
                    err += dy
                    nx += sx
                if e2 <= dx:
                    err += dx
                    ny += sy
            if done or (ny != y if x_major else nx != x):
                self.fill_rect(min(run_x, x), min(run_y, y),
                               abs(x - run_x) + 1, abs(y - run_y) + 1, color)
                run_x, run_y = nx, ny
            if done:
                return
            x, y = nx, ny

    def draw_rect(self, x, y, w, h, color, fill=False):
        """Draw a rectangle.

        Args:
            x: Left column.
            y: Top row.
            w: Width in pixels.
            h: Height in pixels.
            color: RGB565 colour.
            fill: True for a filled rectangle, False for a one-pixel outline.
        """
        if fill:
            self.fill_rect(x, y, w, h, color)
            return
        if w <= 0 or h <= 0:
            return
        self.fill_rect(x, y, w, 1, color)
        if h > 1:
            self.fill_rect(x, y + h - 1, w, 1, color)
        if h > 2:
            self.fill_rect(x, y + 1, 1, h - 2, color)
            if w > 1:
                self.fill_rect(x + w - 1, y + 1, 1, h - 2, color)

    def begin_pixels(self, x, y, w, h):
        """Set the window and open a memory write; feed it with write_pixels().

        No other driver call is allowed until end_pixels().

        Args:
            x: Left column.
            y: Top row.
            w: Width in pixels.
            h: Height in pixels.

        Raises:
            ValueError: The window does not lie inside the screen.
        """
        if x < 0 or y < 0 or w < 1 or h < 1 or x + w > self._width or y + h > self._height:
            raise ValueError('window must lie inside the screen')
        self._set_window(x, y, w, h)
        self._connection.begin_write(self._RAMWR)

    def write_pixels(self, data, little_endian=False):
        """Append pixels to the open memory write.

        Args:
            data: Big-endian RGB565 bytes, or a buffer of 16-bit values such as array('H').
            little_endian: True if a byte buffer holds little-endian pixels.

        Raises:
            ValueError: A byte buffer of odd length.
        """
        self._connection.send_pixels(data, self.PIXEL_FORMAT, little_endian=little_endian)

    def end_pixels(self):
        """Close the memory write opened by begin_pixels()."""
        self._connection.end_write()

    def _require_rotation0(self):
        if self._rotation != 0:
            raise ValueError('only available in rotation 0')

    def set_scroll_area(self, top=0, bottom=0):
        """Define fixed rows at the top and bottom; the rows between them scroll.

        Args:
            top: Fixed rows at the top of the panel.
            bottom: Fixed rows at the bottom of the panel.

        Raises:
            ValueError: Not in rotation 0, or no scrolling row remains.
        """
        self._require_rotation0()
        rows = self._height - top - bottom
        if top < 0 or bottom < 0 or rows < 1:
            raise ValueError('top and bottom must leave at least one scrolling row')
        tfa = self._y0 + top
        self._scroll_top = top
        self._scroll_rows = rows
        self._command16(self._VSCRDEF, tfa, rows, self.RAM_HEIGHT - tfa - rows)

    def scroll(self, offset):
        """Scroll the area set with set_scroll_area() by `offset` rows (wraps).

        Args:
            offset: Rows; taken modulo the height of the scroll area.

        Raises:
            ValueError: Not in rotation 0.
        """
        self._require_rotation0()
        rows = self._scroll_rows or self._height
        self._command16(self._VSCSAD, self._y0 + self._scroll_top + offset % rows)

    def scroll_off(self):
        """Leave scroll mode."""
        self._connection.send_command(self._NORON)
        self._command16(self._VSCSAD, 0)

    def set_partial_area(self, first_row, last_row):
        """Show only the panel rows first_row..last_row (partial mode).

        Args:
            first_row: First visible panel row.
            last_row: Last visible panel row.

        Raises:
            ValueError: Not in rotation 0, or the rows are outside the panel or reversed.
        """
        self._require_rotation0()
        if first_row < 0 or last_row >= self._height or first_row > last_row:
            raise ValueError('rows must satisfy 0 <= first_row <= last_row < height')
        self._command16(self._PTLAR, self._y0 + first_row, self._y0 + last_row)
        self._connection.send_command(self._PTLON)

    def partial_off(self):
        """Return to normal display mode."""
        self._connection.send_command(self._NORON)

    def set_idle(self, on):
        """Set idle mode (8 colours).

        Args:
            on: True sends IDMON, False IDMOFF.
        """
        self._connection.send_command(self._IDMON if on else self._IDMOFF)

    def set_tearing(self, on, hblank=False):
        """Switch the tearing-effect output.

        Args:
            on: True to enable the TE signal.
            hblank: Also pulse on every H-blank, not only on V-blank.
        """
        if on:
            self._connection.send_command(self._TEON, b'\x01' if hblank else b'\x00')
        else:
            self._connection.send_command(self._TEOFF)

    def set_gamma_curve(self, curve):
        """Select one of the built-in gamma curves.

        Args:
            curve: 1..4.

        Raises:
            ValueError: curve is not 1..4.
        """
        if curve not in (1, 2, 3, 4):
            raise ValueError('curve must be 1..4')
        self._connection.send_command(self._GAMSET, bytes((1 << (curve - 1),)))

    def sleep(self):
        """Backlight off, display off, then enter sleep mode."""
        c = self._connection
        c.set_backlight(False)
        c.send_command(self._DISPOFF)
        c.send_command(self._SLPIN)
        c.delay_ms(self.SLPIN_WAIT_MS)

    def wake(self):
        """Leave sleep mode, display on, backlight on."""
        c = self._connection
        c.send_command(self._SLPOUT)
        c.delay_ms(self.SLPOUT_WAIT_MS)
        c.send_command(self._DISPON)
        c.set_backlight(True)

    def read_id(self):
        """Read the three identification bytes (RDID1..RDID3).

        Needs a half-duplex wire mode on the connection.

        Returns:
            tuple: (ID1, ID2, ID3).

        Raises:
            RuntimeError: The connection is wired SIMPLEX.
        """
        result = []
        for i in range(3):
            self._connection.send_command(self._RDID1 + i)
            result.append(self._connection.read_data(1)[0])
        return tuple(result)

    def send_command(self, command, params=b''):
        """Send a raw command (escape hatch).

        Args:
            command: Command byte.
            params: Parameter bytes.
        """
        self._connection.send_command(command, bytes(params))
