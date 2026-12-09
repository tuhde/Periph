_ZEROS = bytes(512)

_DEFAULT = object()

# PLL frame rate in Hz, [M - 1][N - 1] (power-on M = 5, N = 2 = 50 Hz)
_PLL_RATES = (
    (20, 10, 7, 5, 4, 3, 3),
    (39, 20, 13, 10, 8, 7, 6),
    (59, 29, 20, 15, 12, 10, 8),
    (78, 39, 26, 20, 16, 13, 11),
    (98, 50, 33, 24, 20, 16, 14),
    (117, 59, 39, 29, 23, 20, 17),
    (137, 68, 46, 34, 27, 23, 20),
)


def _split_waveform(waveform):
    """Normalise a waveform (120 bytes or eight 15-byte LUTs) to a tuple of eight bytes objects."""
    if isinstance(waveform, (bytes, bytearray)):
        if len(waveform) != 120:
            raise ValueError('waveform must be 120 bytes (eight 15-byte LUTs)')
        return tuple(bytes(waveform[i * 15:(i + 1) * 15]) for i in range(8))
    luts = tuple(bytes(lut) for lut in waveform)
    if len(luts) != 8 or any(len(lut) != 15 for lut in luts):
        raise ValueError('waveform must be eight 15-byte LUTs')
    return luts


class IL0376FMinimal:
    """IL0376F black/white/red e-paper controller — minimal interface.

    Drives a 200 x 300 (up to 200 source x 300 gate) electrophoretic panel
    (Waveshare 1.54inch e-Paper (B/C) V1 believed, unverified). The datasheet
    is the Good Display IL0376F specification (2016-04-07). The chip has no
    OTP waveform: the eight LUTs (VCOM1, White, Black, Gray1, Gray2, VCOM2,
    Red0, Red1) are a required constructor argument and are written after
    every reset. The driver keeps the picture in a framebuffer and sends it on
    show(). Every update is DTM1 + DTM2 -> PON -> DRF -> POF, waiting on
    BUSY_N after each power/refresh step; show() blocks for the whole refresh
    (no stated duration; not yet measured), which stalls the interpreter on
    MicroPython and CircuitPython.

    The connection is a display connection (DisplayConnection for MicroPython,
    CircuitPython or Linux, see specs/transport_display.md) that owns CS#, D/C#,
    RES# and BUSY_N. BUSY_N is active low. The chip allows CSB high between a
    command and its parameters, so no hold_cs extension is needed.

    Pixel format: the black/white plane (DTM1) has 2 bits per pixel, 4 pixels
    per byte, pixel 1 in D7:D6 (CDI.DDX = 1: 00 black, 01 Gray1, 10 Gray2,
    11 white); the red plane (DTM2) has 1 bit per pixel (1 = red, assumed). A
    red pixel is stored as white in the black/white plane plus a set red bit.
    The drive is per pixel value, not NEW/OLD, so every refresh is a full
    drive. Nothing here is verified on a panel; the waveform is the open
    problem (see specs/display/il0376f.md).

    Class attributes:
        BLACK, GRAY1, GRAY2, WHITE, RED: Colours (RED is drawn as BLACK in MODE_KW).
        MODE_KW, MODE_KWR: Pixel modes (PSR.KWR bit).

    Args:
        connection: A DisplayConnection (SIMPLEX wiring is enough).
        waveform: The eight 15-byte LUTs for commands 0x20..0x27 as 120 bytes
            or a sequence of eight 15-byte values. There is no default.
        width: Pixels per row, even, 2..200.
        height: Rows, 1..300.
        busy_timeout_ms: Limit for every BUSY_N wait in milliseconds, or None
            for no limit. The default of 30 s is a driver choice, not a datasheet value.

    Raises:
        ValueError: If width, height or waveform is invalid.
        TimeoutError: If BUSY_N does not go high during initialisation.
    """

    BLACK = 0
    GRAY1 = 1
    GRAY2 = 2
    WHITE = 3
    RED = 4

    MODE_KW = 0
    MODE_KWR = 1

    _CMD_PSR = 0x00
    _CMD_PWR = 0x01
    _CMD_POF = 0x02
    _CMD_PON = 0x04
    _CMD_BTST = 0x06
    _CMD_DTM1 = 0x10
    _CMD_DRF = 0x12
    _CMD_DTM2 = 0x13
    _CMD_LUT = 0x20
    _CMD_PLL = 0x30
    _CMD_TSC = 0x40
    _CMD_TSE = 0x41
    _CMD_CDI = 0x50
    _CMD_LPD = 0x51
    _CMD_TRES = 0x61
    _CMD_REV = 0x70
    _CMD_FLG = 0x71
    _CMD_VV = 0x81
    _CMD_VDCS = 0x82

    MAX_WIDTH = 200
    MAX_HEIGHT = 300

    def __init__(self, connection, waveform, width=200, height=300, busy_timeout_ms=30000):
        if width < 2 or width > self.MAX_WIDTH or width % 2:
            raise ValueError('width must be even in 2..%d' % self.MAX_WIDTH)
        if height < 1 or height > self.MAX_HEIGHT:
            raise ValueError('height must be in 1..%d' % self.MAX_HEIGHT)
        self._luts = _split_waveform(waveform)
        self._connection = connection
        self._width = width
        self._height = height
        self._timeout = busy_timeout_ms
        self._bw_row = (width + 3) // 4
        self._red_row = (width + 7) // 8
        self._bw_size = self._bw_row * height
        self._red_size = self._red_row * height
        self._bw = bytearray(b'\xff') * self._bw_size
        self._red = None
        self._mode = self.MODE_KW
        self._psr = 0xDF
        self._pwr = bytes((0x0F, 0x00, 0x08, 0x08))
        self._cdi = 0x17
        self._ddx = 1
        self._tse = 0x80
        self._powered = False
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
        """Fill the framebuffer with one colour. The panel is unchanged until show().

        Args:
            color: WHITE (default), GRAY1, GRAY2 or BLACK; RED in MODE_KWR (BLACK in MODE_KW).
        """
        red = color == self.RED and self._mode == self.MODE_KWR
        if color == self.RED:
            level = 3 if red else 0
        else:
            level = color & 3
        self._bw = bytearray(bytes((level * 0x55,))) * self._bw_size
        if red:
            self._red = bytearray(b'\xff') * self._red_size
        elif self._red is not None:
            self._red = bytearray(self._red_size)

    def set_pixel(self, x, y, color=BLACK):
        """Set one pixel in the framebuffer. Out-of-range coordinates are ignored.

        In MODE_KWR the red plane is allocated on the first RED pixel and the
        black/white plane holds white under it; in MODE_KW RED is drawn as BLACK.

        Args:
            x: Column, 0 <= x < width.
            y: Row, 0 <= y < height.
            color: BLACK (default), GRAY1, GRAY2, WHITE or RED.
        """
        if x < 0 or y < 0 or x >= self._width or y >= self._height:
            return
        red = color == self.RED and self._mode == self.MODE_KWR
        if color == self.RED:
            level = 3 if red else 0
        else:
            level = color & 3
        index = y * self._bw_row + (x >> 2)
        shift = 6 - 2 * (x & 3)
        self._bw[index] = (self._bw[index] & ~(3 << shift) & 0xFF) | (level << shift)
        index = y * self._red_row + (x >> 3)
        mask = 0x80 >> (x & 7)
        if red:
            if self._red is None:
                self._red = bytearray(self._red_size)
            self._red[index] |= mask
        elif self._red is not None:
            self._red[index] &= ~mask & 0xFF

    def show(self):
        """Write both planes to the controller and run a full display update.

        DTM1, DTM2, PON, wait BUSY_N, DRF, wait BUSY_N, POF, wait BUSY_N. Blocks
        for the whole refresh. A sleeping controller is woken (hardware reset +
        initialisation) first.

        Raises:
            TimeoutError: If a BUSY_N wait exceeds busy_timeout_ms.
        """
        if self._asleep:
            self._wake()
        self._write_planes()
        self._power_cycle_refresh()

    def sleep(self):
        """Power the controller off (POF if powered). The chip has no deep sleep.

        The panel keeps its image. wake() or the next show() re-initialises
        (the LUT registers are lost on a hardware reset).

        Raises:
            TimeoutError: If the power-off BUSY_N wait exceeds busy_timeout_ms.
        """
        if self._powered:
            self._power_off()
        self._asleep = True

    # -- internals ---------------------------------------------------------

    def _wait_ready(self, timeout_ms=_DEFAULT):
        if timeout_ms is _DEFAULT:
            timeout_ms = self._timeout
        if not self._connection.wait_busy(False, timeout_ms):
            raise TimeoutError('IL0376F: BUSY_N did not go high within %s ms' % timeout_ms)

    def _init_sequence(self):
        self._powered = False
        self._connection.reset()
        self._wait_ready()
        self._connection.send_command(self._CMD_PSR, bytes((self._psr,)))
        self._connection.send_command(self._CMD_PWR, self._pwr)
        self._connection.send_command(self._CMD_TRES, bytes((
            self._width & 0xFE, (self._height >> 8) & 1, self._height & 0xFF)))
        self._connection.send_command(self._CMD_CDI, bytes((self._cdi,)))
        self._connection.send_command(self._CMD_TSE, bytes((self._tse,)))
        self._write_luts()

    def _write_luts(self):
        for i in range(8):
            self._connection.send_command(self._CMD_LUT + i, self._luts[i])

    def _wake(self):
        self._asleep = False
        self._init_sequence()

    def _send_zeros(self, total):
        while total > 0:
            n = min(total, len(_ZEROS))
            self._connection.send_data(_ZEROS[:n])
            total -= n

    def _write_planes(self):
        self._connection.send_command(self._CMD_DTM1)
        if self._ddx:
            self._connection.send_data(bytes(self._bw))
        else:
            self._connection.send_data(bytes(b ^ 0xFF for b in self._bw))
        self._connection.send_command(self._CMD_DTM2)
        if self._red is None:
            self._send_zeros(self._red_size)
        else:
            self._connection.send_data(bytes(self._red))

    def _power_cycle_refresh(self):
        self._power_on()
        self._connection.send_command(self._CMD_DRF)
        self._wait_ready()
        self._power_off()

    def _power_on(self):
        self._connection.send_command(self._CMD_PON)
        self._powered = True
        self._wait_ready()

    def _power_off(self):
        self._connection.send_command(self._CMD_POF)
        self._powered = False
        self._wait_ready()


class IL0376FFull(IL0376FMinimal):
    """IL0376F black/white/red e-paper controller — full interface.

    Extends IL0376FMinimal with drawing helpers, pixel mode / scan direction,
    power, VCOM, frame rate, soft start, CDI, temperature-sensor source,
    waveform replacement and the read commands (status, temperature, revision,
    VCOM, low power).

    Register layouts follow the IL0376F datasheet; see specs/display/il0376f.md.
    The read_* methods need a half-duplex wire mode (the controller drives the
    shared DIN/DOUT line); with a SIMPLEX connection they raise RuntimeError.
    The chip has no partial window, deep sleep, auto sequence or OTP.

    Args:
        connection: A DisplayConnection.
        waveform: The eight 15-byte LUTs (120 bytes or eight values).
        width: Pixels per row, even, 2..200.
        height: Rows, 1..300.
        busy_timeout_ms: Limit for every BUSY_N wait in milliseconds, or None.
    """

    # -- framebuffer -------------------------------------------------------

    def get_pixel(self, x, y):
        """Return the colour of one framebuffer pixel.

        Args:
            x: Column.
            y: Row.

        Returns:
            int: BLACK, GRAY1, GRAY2, WHITE or RED (BLACK when out of range).
        """
        if x < 0 or y < 0 or x >= self._width or y >= self._height:
            return self.BLACK
        if self._red is not None and self._red[y * self._red_row + (x >> 3)] & (0x80 >> (x & 7)):
            return self.RED
        return (self._bw[y * self._bw_row + (x >> 2)] >> (6 - 2 * (x & 3))) & 3

    def draw_line(self, x0, y0, x1, y1, color=IL0376FMinimal.BLACK):
        """Bresenham line into the framebuffer.

        Args:
            x0: Start column.
            y0: Start row.
            x1: End column.
            y1: End row.
            color: BLACK (default), GRAY1, GRAY2, WHITE or RED.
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

    def draw_rect(self, x, y, w, h, color=IL0376FMinimal.BLACK, fill=False):
        """Rectangle outline or filled rectangle into the framebuffer.

        Args:
            x: Left column.
            y: Top row.
            w: Width in pixels.
            h: Height in pixels.
            color: BLACK (default), GRAY1, GRAY2, WHITE or RED.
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

    def blit(self, x, y, data, w, h, color=IL0376FMinimal.BLACK):
        """Copy a 1-bit-per-pixel bitmap into the framebuffer.

        Row-major, MSB-first, rows padded to whole bytes. Set bits are drawn in
        color, clear bits leave the framebuffer unchanged.

        Args:
            x: Left column.
            y: Top row.
            data: Bitmap bytes.
            w: Bitmap width in pixels.
            h: Bitmap height in pixels.
            color: BLACK (default), GRAY1, GRAY2, WHITE or RED.
        """
        if w <= 0 or h <= 0:
            return
        row_bytes = (w + 7) // 8
        for j in range(h):
            for i in range(w):
                if data[j * row_bytes + (i >> 3)] & (0x80 >> (i & 7)):
                    self.set_pixel(x + i, y + j, color)

    # -- updates -----------------------------------------------------------

    def wake(self):
        """Hardware reset and initialisation (LUTs rewritten). Framebuffers are kept."""
        self._wake()

    def wait_busy(self, timeout_ms=_DEFAULT):
        """Wait for BUSY_N to go high.

        Args:
            timeout_ms: Limit in milliseconds, None for no limit; the
                constructor's busy_timeout_ms when omitted.

        Returns:
            bool: True when ready, False on timeout.
        """
        if timeout_ms is _DEFAULT:
            timeout_ms = self._timeout
        return self._connection.wait_busy(False, timeout_ms)

    # -- settings ----------------------------------------------------------

    def set_mode(self, mode):
        """Select the pixel mode (PSR.KWR).

        MODE_KW (default, PSR.KWR = 1) runs LUT1 only; MODE_KWR (PSR.KWR = 0)
        runs LUT1 and LUT2 and makes RED available. In MODE_KW RED is drawn as
        BLACK. The framebuffer is kept.

        Args:
            mode: MODE_KW (default) or MODE_KWR.
        """
        if mode == self.MODE_KWR:
            self._mode = self.MODE_KWR
            self._psr &= ~0x10 & 0xFF
        else:
            self._mode = self.MODE_KW
            self._psr |= 0x10
        self._write_psr()

    def set_waveform(self, waveform):
        """Replace the eight LUTs (0x20..0x27) and write them now.

        Args:
            waveform: 120 bytes or eight 15-byte values.

        Raises:
            ValueError: If the waveform has the wrong size.
        """
        self._luts = _split_waveform(waveform)
        self._write_luts()

    def set_flip(self, horizontal, vertical):
        """Mirror the picture: horizontal clears SHL, vertical clears UD.

        The framebuffer is unchanged.

        Args:
            horizontal: Mirror left/right.
            vertical: Mirror top/bottom.
        """
        if horizontal:
            self._psr &= ~0x04 & 0xFF
        else:
            self._psr |= 0x04
        if vertical:
            self._psr &= ~0x08 & 0xFF
        else:
            self._psr |= 0x08
        self._write_psr()

    def set_power(self, rvshls, vgh=20, vdps=4.0, vdns=-4.0):
        """Power setting (PWR, internal DC-DC); kept across wake().

        Advanced: the values must match the panel vendor's; a wrong set can
        drive the panel outside its rating.

        Args:
            rvshls: Source supply selection 0..3 (0 = +2.4..8 V / -2.4..-8 V,
                1 = +2.4..8 V / -15 V, 2 = +15 V / -2.4..-8 V, 3 = +15 V / -15 V).
            vgh: Gate high level 17..20 V (VGL = -(VGH - 0.7)).
            vdps: Red-LUT positive source, 2.4..8.0 V (0.2 V steps).
            vdns: Red-LUT negative source, -2.4..-8.0 V.
        """
        lv = max(0, min(3, int(20 - vgh + 0.5)))
        self._pwr = bytes((
            ((rvshls & 3) << 2) | 0x03,
            lv,
            self._code(vdps, 2.4, 0.2, 0x1C),
            self._code(-vdns, 2.4, 0.2, 0x1C)))
        self._connection.send_command(self._CMD_PWR, self._pwr)

    def set_vcom_dc(self, volts):
        """VCOM_DC (VDCS): 0 .. -6.3 V in 0.1 V steps.

        Args:
            volts: VCOM voltage, e.g. the value printed on the panel label.
        """
        self._connection.send_command(
            self._CMD_VDCS, bytes((self._code(-volts, 0.0, 0.1, 0x3F),)))

    def set_frame_rate(self, hz):
        """Frame rate (PLL): the nearest rate of the datasheet's M/N table.

        Args:
            hz: Requested rate, 3..137 Hz.
        """
        best = (5, 2)
        diff = 1000
        for m in range(1, 8):
            for n in range(1, 8):
                d = abs(_PLL_RATES[m - 1][n - 1] - hz)
                if d < diff:
                    diff = d
                    best = (m, n)
        self._connection.send_command(self._CMD_PLL, bytes(((best[0] << 3) | best[1],)))

    def set_soft_start(self, a, b, c):
        """Booster soft start (BTST).

        Args:
            a: Phase A byte.
            b: Phase B byte.
            c: Phase C byte.
        """
        self._connection.send_command(self._CMD_BTST, bytes((a, b, c)))

    def set_interval(self, cdi, border_floating=False, ddx=1):
        """VCOM and data interval (CDI); kept across wake().

        Args:
            cdi: Interval, 0..15 (7 = 10 hsync, the power-on value).
            border_floating: True floats the border (SD_BDHZ).
            ddx: Data polarity 1 (default: 00 = black, 11 = white) or 0
                (reversed); with 0 the driver inverts its black/white stream.
        """
        self._ddx = 1 if ddx else 0
        self._cdi = (0x20 if border_floating else 0) | (self._ddx << 4) | (cdi & 0x0F)
        self._connection.send_command(self._CMD_CDI, bytes((self._cdi,)))

    def set_temperature_sensor(self, external):
        """Temperature sensor source (TSE); kept across wake().

        The chip has no OTP waveform, so the sensor is not needed for updates.
        The initialisation sends 0x80 as the datasheet's sequences do.

        Args:
            external: True selects the external LM75 (internal off).
        """
        self._tse = 0x80 if external else 0x00
        self._connection.send_command(self._CMD_TSE, bytes((self._tse,)))

    def send_command(self, command, data=b''):
        """Send a raw command and parameters (escape hatch).

        Args:
            command: Command byte.
            data: Parameter bytes.
        """
        self._connection.send_command(command, data)

    # -- reads (half-duplex wiring only) -----------------------------------

    def read_status(self):
        """Read FLG: 5 I2C_ERR, 4 I2C_BUSYN, 3 data_flag, 2 PON, 1 POF, 0 BUSY_N.

        Returns:
            int: The status byte.

        Raises:
            RuntimeError: When the connection is SIMPLEX.
        """
        return self._read(self._CMD_FLG, 1)[0]

    def read_temperature(self):
        """Read the temperature sensor (TSC).

        The DC-DC must be on, so the driver powers on around the read when it
        is off. With the external sensor selected (the initialisation default)
        the value is the LM75 reading D[10:0] / 8 in whole degrees Celsius;
        with the internal sensor it is the raw TS[3:0] code (the datasheet
        layout is unclear).

        Returns:
            int: Degrees Celsius (external) or the raw TS[3:0] code (internal).

        Raises:
            RuntimeError: When the connection is SIMPLEX.
        """
        powered = self._powered
        if not powered:
            self._power_on()
        raw = self._read(self._CMD_TSC, 2)
        if not powered:
            self._power_off()
        if self._tse & 0x80:
            value = ((raw[0] << 8) | raw[1]) >> 5
            return (value - 2048 if value > 1023 else value) // 8
        return raw[0] & 0x0F

    def read_revision(self):
        """Read REV (one byte).

        Returns:
            int: The revision byte.

        Raises:
            RuntimeError: When the connection is SIMPLEX.
        """
        return self._read(self._CMD_REV, 1)[0]

    def read_vcom(self):
        """Read the measured VCOM (VV).

        Returns:
            float: Volts, -0.1 V x VV[5:0].

        Raises:
            RuntimeError: When the connection is SIMPLEX.
        """
        return -0.1 * (self._read(self._CMD_VV, 1)[0] & 0x3F)

    def read_low_power(self):
        """Read low-power detection (LPD).

        Returns:
            bool: True when the supply is low (VDD < 2.5 V).

        Raises:
            RuntimeError: When the connection is SIMPLEX.
        """
        return (self._read(self._CMD_LPD, 1)[0] & 1) == 0

    # -- internals ---------------------------------------------------------

    def _write_psr(self):
        self._connection.send_command(self._CMD_PSR, bytes((self._psr,)))

    def _read(self, cmd, length):
        self._connection.send_command(cmd)
        return self._connection.read_data(length)

    @staticmethod
    def _code(value, base, step, max_code):
        code = int((value - base) / step + 0.5)
        return max(0, min(max_code, code))
