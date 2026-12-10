"""Shared drawing code of the e-paper display drivers.

``EpdPixelMixin`` and ``EpdDrawMixin`` implement ``clear``, ``set_pixel``, ``get_pixel``,
``draw_line``, ``draw_rect`` and ``blit`` for the 1 bit per pixel drivers (row-major, MSB first,
1 = white, an optional red plane that is allocated on the first red pixel). A driver class mixes
them in and provides ``WHITE``, ``BLACK``, ``RED`` and the attributes ``_width``, ``_height``,
``_row_bytes``, ``_size``, ``_bw`` and ``_red``. Drivers whose framebuffer differs (several planes,
inverted planes, more colours) define their own ``clear``, ``set_pixel`` or ``get_pixel``; the line,
rectangle and bitmap code is the same for every driver because it only calls ``set_pixel``.
"""


class EpdPixelMixin:
    """``clear`` and ``set_pixel`` for a black/white plane plus an optional red plane."""

    def clear(self, color=1):
        """Fill the framebuffers with one colour. The panel is unchanged until show().

        Args:
            color: WHITE (default), BLACK or RED.
        """
        n = self._size
        self._bw = bytearray(b'\xff' if color == self.WHITE else b'\x00') * n
        if color == self.RED:
            self._red = bytearray(b'\xff') * n
        elif self._red is not None:
            self._red = bytearray(n)

    def set_pixel(self, x, y, color=0):
        """Set one pixel in the framebuffer. Out-of-range coordinates are ignored.

        The red plane is allocated on the first RED pixel.

        Args:
            x: Column, 0 <= x < width.
            y: Row, 0 <= y < height.
            color: BLACK (default), WHITE or RED.
        """
        if x < 0 or y < 0 or x >= self._width or y >= self._height:
            return
        index = y * self._row_bytes + (x >> 3)
        mask = 0x80 >> (x & 7)
        if color == self.WHITE:
            self._bw[index] |= mask
        else:
            self._bw[index] &= ~mask & 0xFF
        if color == self.RED:
            if self._red is None:
                self._red = bytearray(self._size)
            self._red[index] |= mask
        elif self._red is not None:
            self._red[index] &= ~mask & 0xFF


class EpdDrawMixin:
    """``get_pixel``, ``draw_line``, ``draw_rect`` and ``blit`` on top of ``set_pixel``."""

    def get_pixel(self, x, y):
        """Return the colour of one framebuffer pixel.

        Args:
            x: Column.
            y: Row.

        Returns:
            int: BLACK, WHITE or RED (BLACK when out of range).
        """
        if x < 0 or y < 0 or x >= self._width or y >= self._height:
            return self.BLACK
        index = y * self._row_bytes + (x >> 3)
        mask = 0x80 >> (x & 7)
        if self._red is not None and self._red[index] & mask:
            return self.RED
        return self.WHITE if self._bw[index] & mask else self.BLACK

    def draw_line(self, x0, y0, x1, y1, color=0):
        """Bresenham line into the framebuffer.

        Args:
            x0: Start column.
            y0: Start row.
            x1: End column.
            y1: End row.
            color: BLACK (default), WHITE or RED.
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

    def draw_rect(self, x, y, w, h, color=0, fill=False):
        """Rectangle outline or filled rectangle into the framebuffer.

        Args:
            x: Left column.
            y: Top row.
            w: Width in pixels.
            h: Height in pixels.
            color: BLACK (default), WHITE or RED.
            fill: True fills the rectangle.
        """
        if w <= 0 or h <= 0:
            return
        if fill:
            for j in range(h):
                for i in range(w):
                    self.set_pixel(x + i, y + j, color)
            return
        self.draw_line(x, y, x + w - 1, y, color)
        self.draw_line(x, y + h - 1, x + w - 1, y + h - 1, color)
        self.draw_line(x, y, x, y + h - 1, color)
        self.draw_line(x + w - 1, y, x + w - 1, y + h - 1, color)

    def blit(self, x, y, data, w, h, color=0):
        """Copy a 1-bit-per-pixel bitmap into the framebuffer.

        Row-major, MSB-first, rows padded to whole bytes. Set bits are drawn in
        color, clear bits leave the framebuffer unchanged.

        Args:
            x: Left column.
            y: Top row.
            data: Bitmap bytes.
            w: Bitmap width in pixels.
            h: Bitmap height in pixels.
            color: BLACK (default), WHITE or RED.
        """
        if w <= 0 or h <= 0:
            return
        row_bytes = (w + 7) // 8
        for j in range(h):
            for i in range(w):
                if data[j * row_bytes + (i >> 3)] & (0x80 >> (i & 7)):
                    self.set_pixel(x + i, y + j, color)
