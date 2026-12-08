_DEFAULT = object()


def _round(value):
    # round half up for the non-negative voltage step counts
    return int(value + 0.5)


def _reverse_bits(value):
    value = ((value & 0xF0) >> 4) | ((value & 0x0F) << 4)
    value = ((value & 0xCC) >> 2) | ((value & 0x33) << 2)
    return ((value & 0xAA) >> 1) | ((value & 0x55) << 1)


class SSD1680Minimal:
    """SSD1680 black/white/red e-paper controller — minimal interface.

    Drives an electrophoretic panel of up to 176 source x 296 gate outputs.
    The driver keeps the picture in framebuffers and sends it on show(), which
    writes both RAM planes and runs a full update (0x22 + 0x20) with the OTP
    waveform. show() blocks for the whole refresh (several seconds, about 15 s
    for three-colour panels), which stalls the interpreter on MicroPython and
    CircuitPython.

    The connection is a display connection (DisplayConnection for MicroPython,
    CircuitPython or Linux, see specs/transport_display.md) in SIMPLEX wiring
    that owns CS#, D/C#, RES# and BUSY; RES# and BUSY must be wired. BUSY is
    active high. Build it with reset_pulse_us >= 10000. Every command is sent
    with hold_cs=True, so CS# stays low over the command and its parameters
    where the connection drives CS# itself.

    Class attributes:
        BLACK, WHITE, RED: Colours.
        MODE_COLOR, MODE_BW: Update modes (three-colour or black/white).

    Args:
        connection: A DisplayConnection.
        width: Pixels per row, a multiple of 8, 8..176.
        height: Rows, 1..296 (264 for the 2.7inch e-Paper (B) V2).
        busy_timeout_ms: Limit for every BUSY wait in milliseconds, or None for
            no limit.

    Raises:
        ValueError: If width or height is out of range.
        TimeoutError: If BUSY does not go low during initialisation.
        MemoryError: If the framebuffer cannot be allocated.
    """

    BLACK = 0
    WHITE = 1
    RED = 2

    MODE_COLOR = 0
    MODE_BW = 1

    MAX_WIDTH = 176
    MAX_HEIGHT = 296

    _CMD_DRIVER_OUTPUT = 0x01
    _CMD_GATE_VOLTAGE = 0x03
    _CMD_SOURCE_VOLTAGE = 0x04
    _CMD_SOFT_START = 0x0C
    _CMD_DEEP_SLEEP = 0x10
    _CMD_DATA_ENTRY = 0x11
    _CMD_SW_RESET = 0x12
    _CMD_TEMP_SENSOR = 0x18
    _CMD_WRITE_TEMP = 0x1A
    _CMD_ACTIVATE = 0x20
    _CMD_UPDATE_CTRL1 = 0x21
    _CMD_UPDATE_CTRL2 = 0x22
    _CMD_RAM_BW = 0x24
    _CMD_RAM_RED = 0x26
    _CMD_VCOM = 0x2C
    _CMD_LUT = 0x32
    _CMD_BORDER = 0x3C
    _CMD_END_OPTION = 0x3F
    _CMD_RAM_X = 0x44
    _CMD_RAM_Y = 0x45
    _CMD_COUNTER_X = 0x4E
    _CMD_COUNTER_Y = 0x4F

    def __init__(self, connection, width=176, height=296, busy_timeout_ms=30000):
        if width < 8 or width > self.MAX_WIDTH or width % 8:
            raise ValueError('width must be a multiple of 8 in 8..%d' % self.MAX_WIDTH)
        if height < 1 or height > self.MAX_HEIGHT:
            raise ValueError('height must be in 1..%d' % self.MAX_HEIGHT)
        self._connection = connection
        self._width = width
        self._height = height
        self._timeout = busy_timeout_ms
        self._row_bytes = width // 8
        self._size = self._row_bytes * height
        self._bw = bytearray(b'\xff') * self._size
        self._red = None
        self._mode = self.MODE_COLOR
        self._user_lut = False
        self._flip_h = False
        self._flip_v = False
        self._gate_scan = 0
        self._asleep = False
        self._init_sequence()

    @property
    def width(self):
        """int: Panel width in pixels."""
        return self._width

    @property
    def height(self):
        """int: Panel height in pixels."""
        return self._height

    def clear(self, color=WHITE):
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

    def set_pixel(self, x, y, color=BLACK):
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

    def show(self):
        """Write both planes to the controller RAM and run a full display update.

        Blocks until BUSY is low again. A sleeping controller is woken (hardware
        reset + initialisation) first.

        Raises:
            TimeoutError: If a BUSY wait exceeds busy_timeout_ms.
        """
        if self._asleep:
            self._wake()
        self._write_window(0, self._row_bytes - 1, 0, self._height - 1)
        self._update()

    def sleep(self):
        """Enter deep sleep mode 1 (RAM retained).

        Only a hardware reset restores communication; show() and Full.wake() do
        that. The panel keeps its image.
        """
        self._deep_sleep(0x01)

    # -- internals ---------------------------------------------------------

    def _command(self, command, data=b''):
        self._connection.send_command(command, data, hold_cs=True)

    def _wait_ready(self, timeout_ms=_DEFAULT):
        if timeout_ms is _DEFAULT:
            timeout_ms = self._timeout
        if not self._connection.wait_busy(True, timeout_ms):
            raise TimeoutError('SSD1680: BUSY did not go low within %s ms' % timeout_ms)

    def _init_sequence(self):
        self._connection.delay_ms(10)
        self._connection.reset()
        self._wait_ready()
        self._command(self._CMD_SW_RESET)
        self._wait_ready()
        self._connection.delay_ms(10)
        self._write_driver_output()
        self._write_data_entry()
        self._set_window(0, self._row_bytes - 1, 0, self._height - 1)
        self._command(self._CMD_BORDER, b'\x05')
        self._command(self._CMD_TEMP_SENSOR, b'\x80')
        self._command(self._CMD_SOFT_START, b'\x8b\x9c\x96\x0f')
        self._set_counters(0, 0)
        self._wait_ready()

    def _wake(self):
        self._asleep = False
        self._user_lut = False  # the waveform registers do not survive the reset
        self._init_sequence()

    def _deep_sleep(self, mode):
        # BUSY stays high until the next hardware reset, so there is no wait here
        self._command(self._CMD_DEEP_SLEEP, bytes((mode,)))
        self._asleep = True

    def _write_driver_output(self):
        last = self._height - 1
        self._command(self._CMD_DRIVER_OUTPUT, bytes((last & 0xFF, last >> 8, self._gate_scan)))

    def _write_data_entry(self):
        # AM = 0 (X first); ID1/ID0 = Y/X increment, cleared when mirrored
        mode = 0x03
        if self._flip_h:
            mode &= ~0x01
        if self._flip_v:
            mode &= ~0x02
        self._command(self._CMD_DATA_ENTRY, bytes((mode,)))

    def _ram_x(self, column_byte):
        return self._row_bytes - 1 - column_byte if self._flip_h else column_byte

    def _ram_y(self, row):
        return self._height - 1 - row if self._flip_v else row

    def _set_window(self, bx0, bx1, y0, y1):
        ys = self._ram_y(y0)
        ye = self._ram_y(y1)
        self._command(self._CMD_RAM_X, bytes((self._ram_x(bx0), self._ram_x(bx1))))
        self._command(self._CMD_RAM_Y, bytes((ys & 0xFF, ys >> 8, ye & 0xFF, ye >> 8)))

    def _set_counters(self, column_byte, row):
        y = self._ram_y(row)
        self._command(self._CMD_COUNTER_X, bytes((self._ram_x(column_byte),)))
        self._command(self._CMD_COUNTER_Y, bytes((y & 0xFF, y >> 8)))

    def _window_bytes(self, plane, bx0, bx1, y0, y1):
        count = bx1 - bx0 + 1
        if plane is None:
            return bytes(count * (y1 - y0 + 1))
        if count == self._row_bytes:
            data = bytes(plane[y0 * self._row_bytes:(y1 + 1) * self._row_bytes])
        else:
            data = b''.join(bytes(plane[row * self._row_bytes + bx0:row * self._row_bytes + bx1 + 1])
                            for row in range(y0, y1 + 1))
        if self._flip_h:
            # X decrement mirrors the byte order only; the 8 pixels of a byte are
            # mirrored here
            data = bytes(_reverse_bits(b) for b in data)
        return data

    def _write_window(self, bx0, bx1, y0, y1):
        for command, plane in ((self._CMD_RAM_BW, self._bw), (self._CMD_RAM_RED, self._red)):
            self._set_counters(bx0, y0)
            self._command(command, self._window_bytes(plane, bx0, bx1, y0, y1))

    def _update_sequence(self):
        # 0xF7 / 0xFF load temperature and OTP waveform; 0xC7 / 0xCF display only
        # and therefore keep a user waveform
        if self._user_lut:
            return 0xCF if self._mode == self.MODE_BW else 0xC7
        return 0xFF if self._mode == self.MODE_BW else 0xF7

    def _update(self):
        self._command(self._CMD_UPDATE_CTRL2, bytes((self._update_sequence(),)))
        self._command(self._CMD_ACTIVATE)
        self._wait_ready()


class SSD1680Full(SSD1680Minimal):
    """SSD1680 black/white/red e-paper controller — full interface.

    Extends SSD1680Minimal with drawing helpers, RAM-window updates, update
    mode, mirroring and gate scan order, gate/source/VCOM voltages, border,
    soft start, temperature sensor, a user waveform and a raw command.

    Args:
        connection: A DisplayConnection.
        width: Pixels per row, a multiple of 8, 8..176.
        height: Rows, 1..296.
        busy_timeout_ms: Limit for every BUSY wait in milliseconds, or None.
    """

    # -- framebuffer -------------------------------------------------------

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

    def draw_line(self, x0, y0, x1, y1, color=SSD1680Minimal.BLACK):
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

    def draw_rect(self, x, y, w, h, color=SSD1680Minimal.BLACK, fill=False):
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

    def blit(self, x, y, data, w, h, color=SSD1680Minimal.BLACK):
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

    # -- updates -----------------------------------------------------------

    def show_region(self, x, y, w, h):
        """Write only the RAM window covering a region, then run a full update.

        x and w are widened to whole 8-pixel columns and the region is clipped
        to the panel. Saves SPI time, not refresh time. The RAM outside the
        window keeps what was written last, so call show() once first.

        Args:
            x: Left column.
            y: Top row.
            w: Width in pixels.
            h: Height in pixels.

        Raises:
            ValueError: If the region is empty or outside the panel.
            TimeoutError: If a BUSY wait exceeds busy_timeout_ms.
        """
        if w <= 0 or h <= 0:
            raise ValueError('empty window')
        if x < 0:
            w += x
            x = 0
        if y < 0:
            h += y
            y = 0
        if x >= self._width or y >= self._height or w <= 0 or h <= 0:
            raise ValueError('window outside the panel')
        bx0 = x >> 3
        bx1 = min(x + w - 1, self._width - 1) >> 3
        y1 = min(y + h - 1, self._height - 1)
        if self._asleep:
            self._wake()
        self._set_window(bx0, bx1, y, y1)
        self._write_window(bx0, bx1, y, y1)
        self._set_window(0, self._row_bytes - 1, 0, self._height - 1)
        self._update()

    def refresh(self):
        """Run the display update again from the current RAM, without writing it.

        After sleep(retain_ram=False) the RAM content is undefined: use show().

        Raises:
            TimeoutError: If a BUSY wait exceeds busy_timeout_ms.
        """
        if self._asleep:
            self._wake()
        self._update()

    def set_update_mode(self, mode):
        """Select the waveform kind used by subsequent updates.

        Args:
            mode: MODE_COLOR (default, three-colour) or MODE_BW (black/white).
        """
        self._mode = self.MODE_BW if mode == self.MODE_BW else self.MODE_COLOR

    def wake(self):
        """Hardware reset and initialisation (exit from deep sleep).

        The framebuffers, update mode, flip and gate scan order are kept; other
        settings return to the initialisation values.
        """
        self._wake()

    def sleep(self, retain_ram=True):
        """Enter deep sleep.

        Args:
            retain_ram: True (default) selects deep sleep mode 1 (RAM retained),
                False mode 2 (RAM lost).
        """
        self._deep_sleep(0x01 if retain_ram else 0x03)

    def wait_busy(self, timeout_ms=_DEFAULT):
        """Wait for BUSY to go low.

        Args:
            timeout_ms: Limit in milliseconds, None for no limit; the
                constructor's busy_timeout_ms when omitted.

        Raises:
            TimeoutError: If BUSY stays high longer than the limit.
        """
        self._wait_ready(timeout_ms)

    # -- settings ----------------------------------------------------------

    def set_flip(self, horizontal, vertical):
        """Mirror the picture; takes effect with the next show().

        The data-entry direction and RAM window are changed; the framebuffer is
        unchanged.

        Args:
            horizontal: Mirror left/right.
            vertical: Mirror top/bottom.
        """
        self._flip_h = bool(horizontal)
        self._flip_v = bool(vertical)
        self._write_data_entry()
        self._set_window(0, self._row_bytes - 1, 0, self._height - 1)
        self._set_counters(0, 0)

    def set_gate_scan(self, gd, sm, tb):
        """Gate scan order and direction (driver output control B[2:0]).

        Args:
            gd: First output gate line (G1 instead of G0).
            sm: Interlaced scan order.
            tb: Scan from the last gate line to the first.
        """
        self._gate_scan = (0x04 if gd else 0) | (0x02 if sm else 0) | (0x01 if tb else 0)
        self._write_driver_output()

    def set_gate_voltage(self, volts):
        """Gate driving voltage VGH.

        Args:
            volts: 10.0..20.0 V in 0.5 V steps (clamped).
        """
        volts = max(10.0, min(20.0, volts))
        self._command(self._CMD_GATE_VOLTAGE, bytes((3 + _round((volts - 10.0) / 0.5),)))

    def set_source_voltage(self, vsh1, vsh2, vsl):
        """Source driving voltages.

        Args:
            vsh1: 2.4..17.0 V (0.1 V steps up to 8.8 V, 0.2 V from 9.0 V), >= vsh2.
            vsh2: 2.4..17.0 V, same steps.
            vsl: -5.0..-17.0 V in 0.5 V steps.

        Raises:
            ValueError: If vsh1 is lower than vsh2.
        """
        if vsh1 < vsh2:
            raise ValueError('vsh1 must not be lower than vsh2')
        vsl = max(-17.0, min(-5.0, vsl))
        self._command(self._CMD_SOURCE_VOLTAGE, bytes((
            self._vsh_code(vsh1), self._vsh_code(vsh2),
            0x0A + 2 * _round((-5.0 - vsl) / 0.5))))

    def set_vcom(self, volts):
        """VCOM voltage.

        Args:
            volts: -0.2..-3.0 V in 0.1 V steps (clamped).
        """
        volts = max(-3.0, min(-0.2, volts))
        self._command(self._CMD_VCOM, bytes((0x08 + 4 * _round((-0.2 - volts) / 0.1),)))

    def set_border(self, value):
        """Border waveform control (command 0x3C).

        Args:
            value: Raw register byte (0x05 after initialisation: follow LUT1, white).
        """
        self._command(self._CMD_BORDER, bytes((value,)))

    def set_soft_start(self, a, b, c, d):
        """Booster soft start (command 0x0C).

        Args:
            a: Phase 1 strength and minimum off time.
            b: Phase 2 strength and minimum off time.
            c: Phase 3 strength and minimum off time.
            d: Phase durations.
        """
        self._command(self._CMD_SOFT_START, bytes((a, b, c, d)))

    def set_temperature_sensor(self, internal):
        """Select the temperature sensor used for the waveform lookup.

        Args:
            internal: True for the on-chip sensor (default), False for an
                external I2C sensor on TSCL/TSDA.
        """
        self._command(self._CMD_TEMP_SENSOR, b'\x80' if internal else b'\x48')

    def write_temperature(self, celsius):
        """Write the temperature register (12 bit, 1/16 degrees Celsius).

        Args:
            celsius: -128.0..127.9375 degrees Celsius (clamped).
        """
        celsius = max(-128.0, min(127.9375, celsius))
        value = int((celsius * 16 + 2048.5)) - 2048
        value &= 0xFFF
        self._command(self._CMD_WRITE_TEMP, bytes(((value >> 4) & 0xFF, (value & 0x0F) << 4)))

    def set_source_output_mode(self, narrow):
        """Select the source output range (display update control 1).

        Args:
            narrow: False for S0..S175, True for S8..S167.
        """
        self._command(self._CMD_UPDATE_CTRL1, bytes((0x00, 0x80 if narrow else 0x00)))

    def write_lut(self, lut):
        """Load a user waveform.

        Subsequent updates use the display-only sequence (0xC7 / 0xCF), which
        keeps the waveform; wake() returns to the OTP waveform.

        Args:
            lut: 153 bytes (waveform setting bytes 0..152), or 159 bytes, where
                the last six set the end option, VGH, VSH1, VSH2, VSL and VCOM.

        Raises:
            ValueError: If lut has another length.
        """
        if len(lut) not in (153, 159):
            raise ValueError('lut must be 153 or 159 bytes')
        self._command(self._CMD_LUT, bytes(lut[:153]))
        if len(lut) == 159:
            self._command(self._CMD_END_OPTION, bytes(lut[153:154]))
            self._command(self._CMD_GATE_VOLTAGE, bytes(lut[154:155]))
            self._command(self._CMD_SOURCE_VOLTAGE, bytes(lut[155:158]))
            self._command(self._CMD_VCOM, bytes(lut[158:159]))
        self._user_lut = True

    def send_command(self, command, data=b''):
        """Send a raw command and parameters (escape hatch); no BUSY wait.

        Args:
            command: Command byte.
            data: Parameter bytes.
        """
        self._command(command, data)

    # -- internals ---------------------------------------------------------

    @staticmethod
    def _vsh_code(volts):
        volts = max(2.4, min(17.0, volts))
        if volts < 8.9:
            return 0x8E + _round((min(volts, 8.8) - 2.4) / 0.1)
        return 0x23 + _round((max(volts, 9.0) - 9.0) / 0.2)
