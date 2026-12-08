"""Generic driver for HUB75 / HUB75E RGB LED matrix panels, single or chained.

See specs/led/hub75_panel.md. The driver holds the panel geometry, the
arrangement of chained panels, a frame buffer and simple drawing operations;
refresh, colour conversion and dithering are the job of the HUB75 connection.
Runs on MicroPython, CircuitPython and CPython.
"""

_CHAIN_STARTS = ('top_right', 'top_left', 'bottom_right', 'bottom_left')
_CHAIN_ORDERS = ('progressive', 'serpentine')
_ROTATIONS = (0, 90, 180, 270)


def _clamp(value):
    return 0 if value < 0 else 255 if value > 255 else value


def _gcd(a, b):
    while b:
        a, b = b, a % b
    return a


class HUB75PanelMinimal:
    """One HUB75 panel that can be filled with a colour.

    Starts the connection with one panel, scan = height / 2 and the transport
    defaults for everything else. The panel shows black afterwards.

    Args:
        connection: A HUB75 connection that has not been started.
        width: Pixels per panel, horizontal.
        height: Pixels per panel, vertical: 16, 32 or 64.

    Raises:
        ValueError: Invalid geometry or pins.
        MemoryError: The buffers cannot be allocated.
        OSError: The connection was already started or closed.
    """

    def __init__(self, connection, width=64, height=32):
        self._setup(connection, width, height, 1, 1, 'top_right', 'progressive', 0, None, None, {})

    def _setup(self, connection, width, height, panels_x, panels_y, chain_start, chain_order,
               rotation, scan, pixel_map, settings):
        if panels_x < 1 or panels_y < 1:
            raise ValueError('panels_x and panels_y must be >= 1')
        if chain_start not in _CHAIN_STARTS:
            raise ValueError('unknown chain_start')
        if chain_order not in _CHAIN_ORDERS:
            raise ValueError('unknown chain_order')
        if rotation not in _ROTATIONS:
            raise ValueError('rotation must be 0, 90, 180 or 270')
        rows = height if scan is None else 2 * scan
        if width < 1 or rows < 1 or height < 1 or height % rows:
            raise ValueError('invalid width, height or scan')
        fold = height // rows
        chain = panels_x * panels_y

        self._conn = connection
        self._panel_width = width
        self._panel_height = height
        self._panels_x = panels_x
        self._panels_y = panels_y
        self._from_top = chain_start.startswith('top')
        self._from_right = chain_start.endswith('right')
        self._serpentine = chain_order == 'serpentine'
        self._rotation = rotation
        self._columns = width * fold * chain
        self._panel_columns = width * fold
        self._pixel_map = None
        if fold != 1:
            self._check_pixel_map(pixel_map, rows)
            self._pixel_map = pixel_map
        # Stored directly in the connection's frame layout.
        self._buffer = bytearray(width * height * chain * 3)
        if scan is not None:
            settings['scan'] = scan
        connection.start(width=width, height=height, chain=chain, **settings)

    def _check_pixel_map(self, pixel_map, rows):
        if pixel_map is None:
            raise ValueError('this scan needs a pixel_map')
        columns = self._panel_columns
        seen = bytearray(self._panel_width * self._panel_height)
        for v in range(self._panel_height):
            for u in range(self._panel_width):
                ex, ey = pixel_map(u, v)
                if not (0 <= ex < columns and 0 <= ey < rows) or seen[ey * columns + ex]:
                    raise ValueError('pixel_map must be one-to-one')
                seen[ey * columns + ex] = 1

    def fill(self, r, g, b):
        """Fill the whole canvas with one colour and show it.

        Args:
            r: Red 0-255.
            g: Green 0-255.
            b: Blue 0-255.
        """
        buffer = self._buffer
        pixel = bytes((_clamp(r), _clamp(g), _clamp(b)))
        for offset in range(0, len(buffer), 3):
            buffer[offset:offset + 3] = pixel
        self._conn.write_frame(buffer)

    def off(self):
        """Show black; same as fill(0, 0, 0)."""
        self.fill(0, 0, 0)


class HUB75PanelFull(HUB75PanelMinimal):
    """Chained panels, per-pixel drawing and all panel settings.

    Drawing operations change only the frame buffer; show() makes them visible.
    Coordinates are canvas coordinates: (0, 0) is the top left corner.

    Args:
        connection: A HUB75 connection that has not been started.
        width: Pixels per panel, horizontal.
        height: Pixels per panel, vertical: 16, 32 or 64.
        panels_x: Panels per row of the grid, seen from the front.
        panels_y: Rows of panels.
        chain_start: Corner holding chain position 0: 'top_right', 'top_left',
            'bottom_right' or 'bottom_left'.
        chain_order: 'progressive' or 'serpentine'.
        rotation: Clockwise rotation of the picture: 0, 90, 180 or 270 degrees.
        scan: Row addresses; None means height / 2.
        pixel_map: Function (u, v) -> (ex, ey), needed if scan != height / 2.
        driver_init: List of (register_word, latch_clocks) for driver ICs.
        invert_clk: Panel samples on the falling CLK edge.
        blanking_ns: Minimum OE high time between slots in ns.
        max_clock_hz: Fastest shift clock the panel accepts in Hz.
        gamma: Float or (R, G, B).
        gain: Float or (R, G, B), 0-1.
        panel_correction: Per chain position None or a dict with 'gamma' and/or 'gain'.
        bit_depth: Bit planes per channel, 1-10.
        dither: 'none' or 'ordered'.
        brightness: Initial global brightness 0-255.
        min_refresh_hz: Required refresh rate in Hz.

    Settings left at None use the connection's defaults.

    Raises:
        ValueError: Invalid arrangement, setting, pins or pixel_map.
        MemoryError: The buffers cannot be allocated.
        OSError: The connection was already started or closed.
    """

    def __init__(self, connection, width=64, height=32, panels_x=1, panels_y=1,
                 chain_start='top_right', chain_order='progressive', rotation=0, scan=None,
                 pixel_map=None, driver_init=None, invert_clk=None, blanking_ns=None,
                 max_clock_hz=None, gamma=None, gain=None, panel_correction=None, bit_depth=None,
                 dither=None, brightness=None, min_refresh_hz=None):
        settings = {}
        for name, value in (('driver_init', driver_init), ('invert_clk', invert_clk),
                            ('blanking_ns', blanking_ns), ('max_clock_hz', max_clock_hz),
                            ('gamma', gamma), ('gain', gain),
                            ('panel_correction', panel_correction), ('bit_depth', bit_depth),
                            ('dither', dither), ('brightness', brightness),
                            ('min_refresh_hz', min_refresh_hz)):
            if value is not None:
                settings[name] = value
        self._setup(connection, width, height, panels_x, panels_y, chain_start, chain_order,
                    rotation, scan, pixel_map, settings)

    @property
    def width(self):
        """int: Canvas width in pixels, after rotation."""
        if self._rotation in (90, 270):
            return self._panels_y * self._panel_height
        return self._panels_x * self._panel_width

    @property
    def height(self):
        """int: Canvas height in pixels, after rotation."""
        if self._rotation in (90, 270):
            return self._panels_x * self._panel_width
        return self._panels_y * self._panel_height

    def _offset(self, x, y):
        """Buffer offset of canvas pixel (x, y), which must be on the canvas."""
        width, height = self._panel_width, self._panel_height
        grid_width = self._panels_x * width
        grid_height = self._panels_y * height
        rotation = self._rotation
        if rotation == 90:
            x, y = grid_width - 1 - y, x
        elif rotation == 180:
            x, y = grid_width - 1 - x, grid_height - 1 - y
        elif rotation == 270:
            x, y = y, grid_height - 1 - x
        col, u = divmod(x, width)
        row, v = divmod(y, height)
        if not self._from_top:
            row = self._panels_y - 1 - row
        from_right = self._from_right
        if self._serpentine and row & 1:
            from_right = not from_right
        n = row * self._panels_x + (self._panels_x - 1 - col if from_right else col)
        if not from_right:
            u, v = width - 1 - u, height - 1 - v
        if self._pixel_map is not None:
            u, v = self._pixel_map(u, v)
        frame_x = (self._panels_x * self._panels_y - 1 - n) * self._panel_columns + u
        return (v * self._columns + frame_x) * 3

    def set_pixel(self, x, y, r, g, b):
        """Set one pixel in the buffer; coordinates outside the canvas are ignored.

        Args:
            x: Column.
            y: Row.
            r: Red 0-255.
            g: Green 0-255.
            b: Blue 0-255.
        """
        if 0 <= x < self.width and 0 <= y < self.height:
            offset = self._offset(x, y)
            self._buffer[offset] = _clamp(r)
            self._buffer[offset + 1] = _clamp(g)
            self._buffer[offset + 2] = _clamp(b)

    def get_pixel(self, x, y):
        """Read one pixel from the buffer.

        Args:
            x: Column.
            y: Row.

        Returns:
            tuple: (r, g, b); (0, 0, 0) outside the canvas.
        """
        if 0 <= x < self.width and 0 <= y < self.height:
            offset = self._offset(x, y)
            return tuple(self._buffer[offset:offset + 3])
        return (0, 0, 0)

    def fill_rect(self, x, y, w, h, r, g, b):
        """Fill a rectangle in the buffer, clipped to the canvas.

        Args:
            x: Left column.
            y: Top row.
            w: Width in pixels.
            h: Height in pixels.
            r: Red 0-255.
            g: Green 0-255.
            b: Blue 0-255.
        """
        pixel = bytes((_clamp(r), _clamp(g), _clamp(b)))
        for row in range(max(y, 0), min(y + h, self.height)):
            for column in range(max(x, 0), min(x + w, self.width)):
                offset = self._offset(column, row)
                self._buffer[offset:offset + 3] = pixel

    def blit(self, x, y, w, h, data):
        """Copy a row-major RGB888 image into the buffer, clipped to the canvas.

        Args:
            x: Left column.
            y: Top row.
            w: Image width in pixels.
            h: Image height in pixels.
            data: w * h * 3 bytes.

        Raises:
            ValueError: data has the wrong length.
        """
        if w < 0 or h < 0 or len(data) != w * h * 3:
            raise ValueError('data must be w * h * 3 bytes')
        for row in range(max(y, 0), min(y + h, self.height)):
            for column in range(max(x, 0), min(x + w, self.width)):
                source = ((row - y) * w + column - x) * 3
                offset = self._offset(column, row)
                self._buffer[offset:offset + 3] = data[source:source + 3]

    def scroll(self, dx, dy):
        """Shift the picture in the buffer, wrapping around the edges.

        Args:
            dx: Pixels to the right; negative shifts left.
            dy: Pixels down; negative shifts up.
        """
        width, height = self.width, self.height
        dx %= width
        dy %= height
        if dx:
            for y in range(height):
                self._rotate_line(y * width, 1, width, dx, width)
        if dy:
            for x in range(width):
                self._rotate_line(x, width, height, dy, width)

    def _rotate_line(self, first, step, count, shift, width):
        """Rotate the pixels first, first + step, ... by shift places, in place."""
        buffer = self._buffer

        def offset(index):
            position = first + index * step
            return self._offset(position % width, position // width)

        for start in range(_gcd(count, shift)):
            carried = bytes(buffer[offset(start):offset(start) + 3])
            index = start
            while True:
                index = (index + shift) % count
                target = offset(index)
                displaced = bytes(buffer[target:target + 3])
                buffer[target:target + 3] = carried
                carried = displaced
                if index == start:
                    break

    def show(self):
        """Show the frame buffer on the panels."""
        self._conn.write_frame(self._buffer)

    def wait_frame(self):
        """Wait until the shown frame is on the panels."""
        self._conn.wait_frame()

    def set_brightness(self, level):
        """Change the global brightness; takes effect without show().

        Args:
            level: 0-255.
        """
        self._conn.set_brightness(level)

    def close(self):
        """Close the connection; the panels go dark."""
        self._conn.close()
