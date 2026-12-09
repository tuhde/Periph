_DEFAULT = object()


def _round(value):
    # round half up for the non-negative voltage step counts
    return int(value + 0.5)


def _reverse_bits(value):
    value = ((value & 0xF0) >> 4) | ((value & 0x0F) << 4)
    value = ((value & 0xCC) >> 2) | ((value & 0x33) << 2)
    return ((value & 0xAA) >> 1) | ((value & 0x55) << 1)


class IL3820Minimal:
    """IL3820 black/white e-paper controller — minimal interface.

    Drives an electrophoretic panel of up to 240 source x 320 gate outputs.
    The driver keeps the picture in a framebuffer and sends it on show(), which
    writes the RAM, loads the OTP waveform for 25 degrees Celsius (the chip has
    no temperature sensor of its own) and runs a full display update. show()
    blocks for the whole refresh (several seconds), which stalls the
    interpreter on MicroPython and CircuitPython. If the module's OTP holds no
    usable waveform, use IL3820Full.write_lut() with the vendor waveform.

    The connection is a display connection (DisplayConnection for MicroPython,
    CircuitPython or Linux, see specs/transport_display.md) in SIMPLEX wiring
    that owns CS#, D/C#, RES# and BUSY; RES# and BUSY must be wired. BUSY is
    active high, the SPI clock must not exceed 4 MHz. Build the connection with
    reset_pulse_us >= 10000. Every command is sent with hold_cs=True, so CS#
    stays low over the command and its parameters where the connection drives
    CS# itself.

    Class attributes:
        BLACK, WHITE: Colours.

    Args:
        connection: A DisplayConnection.
        width: Pixels per row, 1..240 (the row stride is ceil(width / 8)).
        height: Rows, 16..320.
        busy_timeout_ms: Limit for every BUSY wait in milliseconds, or None for
            no limit.

    Raises:
        ValueError: If width or height is out of range.
        TimeoutError: If BUSY does not go low during initialisation.
        MemoryError: If the framebuffer cannot be allocated.
    """

    BLACK = 0
    WHITE = 1

    MAX_WIDTH = 240
    MAX_HEIGHT = 320

    _CMD_DRIVER_OUTPUT = 0x01
    _CMD_GATE_VOLTAGE = 0x03
    _CMD_SOURCE_VOLTAGE = 0x04
    _CMD_NON_OVERLAP = 0x0B
    _CMD_SOFT_START = 0x0C
    _CMD_GATE_START = 0x0F
    _CMD_DEEP_SLEEP = 0x10
    _CMD_DATA_ENTRY = 0x11
    _CMD_WRITE_TEMP = 0x1A
    _CMD_LOAD_TEMP = 0x1D
    _CMD_ACTIVATE = 0x20
    _CMD_UPDATE_CTRL1 = 0x21
    _CMD_UPDATE_CTRL2 = 0x22
    _CMD_RAM = 0x24
    _CMD_VCOM = 0x2C
    _CMD_LUT = 0x32
    _CMD_DUMMY_LINE = 0x3A
    _CMD_GATE_WIDTH = 0x3B
    _CMD_BORDER = 0x3C
    _CMD_RAM_X = 0x44
    _CMD_RAM_Y = 0x45
    _CMD_COUNTER_X = 0x4E
    _CMD_COUNTER_Y = 0x4F

    def __init__(self, connection, width=240, height=320, busy_timeout_ms=30000):
        if width < 1 or width > self.MAX_WIDTH:
            raise ValueError('width must be in 1..%d' % self.MAX_WIDTH)
        if height < 16 or height > self.MAX_HEIGHT:
            raise ValueError('height must be in 16..%d' % self.MAX_HEIGHT)
        self._connection = connection
        self._width = width
        self._height = height
        self._timeout = busy_timeout_ms
        self._row_bytes = (width + 7) // 8
        self._size = self._row_bytes * height
        self._fb = bytearray(b'\xff') * self._size
        self._user_lut = None
        self._external = False
        self._temperature = 25.0
        self._initial_display = True
        self._update_ctrl1 = None
        self._flip_h = False
        self._flip_v = False
        self._gate_scan = 0
        self._gate_start = 0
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
            color: WHITE (default) or BLACK.
        """
        self._fb = bytearray(b'\xff' if color == self.WHITE else b'\x00') * self._size

    def set_pixel(self, x, y, color=BLACK):
        """Set one pixel in the framebuffer. Out-of-range coordinates are ignored.

        Args:
            x: Column, 0 <= x < width.
            y: Row, 0 <= y < height.
            color: BLACK (default) or WHITE.
        """
        if x < 0 or y < 0 or x >= self._width or y >= self._height:
            return
        index = y * self._row_bytes + (x >> 3)
        mask = 0x80 >> (x & 7)
        if color == self.WHITE:
            self._fb[index] |= mask
        else:
            self._fb[index] &= ~mask & 0xFF

    def show(self):
        """Write the framebuffer to the controller RAM and run a full display update.

        Blocks until BUSY is low again. A sleeping controller is woken
        (hardware reset + initialisation) first.

        Raises:
            TimeoutError: If a BUSY wait exceeds busy_timeout_ms.
        """
        if self._asleep:
            self._wake()
        self._write_window(0, self._row_bytes - 1, 0, self._height - 1)
        self._update()

    def sleep(self):
        """Enter deep sleep (the RAM is not retained).

        Only a hardware reset restores communication; show() and Full.wake() do
        that. The panel keeps its image.
        """
        self._deep_sleep()

    # -- internals ---------------------------------------------------------

    def _command(self, command, data=b''):
        self._connection.send_command(command, data, hold_cs=True)

    def _wait_ready(self, timeout_ms=_DEFAULT):
        if timeout_ms is _DEFAULT:
            timeout_ms = self._timeout
        if not self._connection.wait_busy(True, timeout_ms):
            raise TimeoutError('IL3820: BUSY did not go low within %s ms' % timeout_ms)

    def _init_sequence(self):
        self._connection.delay_ms(10)
        self._connection.reset()
        self._wait_ready()
        self._write_driver_output()
        self._command(self._CMD_GATE_VOLTAGE, b'\xea')
        self._command(self._CMD_SOURCE_VOLTAGE, b'\x0a')
        self._command(self._CMD_DUMMY_LINE, b'\x02')
        self._command(self._CMD_GATE_WIDTH, b'\x08')
        self._command(self._CMD_BORDER, b'\x33')
        self._write_data_entry()
        self._set_window(0, self._row_bytes - 1, 0, self._height - 1)
        self._set_counters(0, 0)
        if self._update_ctrl1 is not None:
            self._command(self._CMD_UPDATE_CTRL1, bytes((self._update_ctrl1,)))
        if self._user_lut is not None:
            self._command(self._CMD_LUT, self._user_lut)

    def _wake(self):
        self._asleep = False
        self._init_sequence()  # re-sends a user waveform: the registers do not survive the reset

    def _deep_sleep(self):
        # BUSY stays high until the next hardware reset, so there is no wait here
        self._command(self._CMD_DEEP_SLEEP, b'\x01')
        self._asleep = True

    def _write_driver_output(self):
        last = self._height - 1
        self._command(self._CMD_DRIVER_OUTPUT, bytes((last & 0xFF, last >> 8, self._gate_scan)))
        if self._gate_start:
            self._command(self._CMD_GATE_START, bytes((self._gate_start & 0xFF, self._gate_start >> 8)))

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

    def _window_bytes(self, bx0, bx1, y0, y1):
        count = bx1 - bx0 + 1
        if count == self._row_bytes:
            data = bytes(self._fb[y0 * self._row_bytes:(y1 + 1) * self._row_bytes])
        else:
            data = b''.join(bytes(self._fb[row * self._row_bytes + bx0:row * self._row_bytes + bx1 + 1])
                            for row in range(y0, y1 + 1))
        if self._flip_h:
            # X decrement mirrors the byte order only; the 8 pixels of a byte are
            # mirrored here
            data = bytes(_reverse_bits(b) for b in data)
        return data

    def _write_window(self, bx0, bx1, y0, y1):
        self._set_counters(bx0, y0)
        self._command(self._CMD_RAM, self._window_bytes(bx0, bx1, y0, y1))

    def _temperature_bytes(self):
        value = int(self._temperature * 16 + 2048.5) - 2048
        value &= 0xFFF
        return bytes(((value >> 4) & 0xFF, (value & 0x0F) << 4))

    def _run(self, stages):
        self._command(self._CMD_UPDATE_CTRL2, bytes((stages,)))
        self._command(self._CMD_ACTIVATE)
        self._wait_ready()

    def _update(self):
        if self._user_lut is None:
            # 0xFF: clock, charge pump, load temperature, load LUT, initial display,
            # pattern display, charge pump off, clock off; 0xF7 skips the initial display
            if self._external:
                self._command(self._CMD_LOAD_TEMP)
                self._wait_ready()
            else:
                self._command(self._CMD_WRITE_TEMP, self._temperature_bytes())
            self._run(0xFF if self._initial_display else 0xF7)
        else:
            self._run(0xC0)
            self._run(0x0C if self._initial_display else 0x04)
            self._run(0x03)
        # history buffer sync (assumed, see the spec): write the frame a second time
        self._write_window(0, self._row_bytes - 1, 0, self._height - 1)


class IL3820Full(IL3820Minimal):
    """IL3820 black/white e-paper controller — full interface.

    Extends IL3820Minimal with drawing helpers, RAM-window updates,
    temperature (host value or external I2C sensor), the initial display stage,
    mirroring and gate scan order, gate/source/VCOM voltages, frame timing,
    non-overlap, border, soft start, a user waveform and a raw command.

    Args:
        connection: A DisplayConnection.
        width: Pixels per row, 1..240.
        height: Rows, 16..320.
        busy_timeout_ms: Limit for every BUSY wait in milliseconds, or None.
    """

    # -- framebuffer -------------------------------------------------------

    def get_pixel(self, x, y):
        """Return the colour of one framebuffer pixel.

        Args:
            x: Column.
            y: Row.

        Returns:
            int: BLACK or WHITE (BLACK when out of range).
        """
        if x < 0 or y < 0 or x >= self._width or y >= self._height:
            return self.BLACK
        index = y * self._row_bytes + (x >> 3)
        return self.WHITE if self._fb[index] & (0x80 >> (x & 7)) else self.BLACK

    def draw_line(self, x0, y0, x1, y1, color=IL3820Minimal.BLACK):
        """Bresenham line into the framebuffer.

        Args:
            x0: Start column.
            y0: Start row.
            x1: End column.
            y1: End row.
            color: BLACK (default) or WHITE.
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

    def draw_rect(self, x, y, w, h, color=IL3820Minimal.BLACK, fill=False):
        """Rectangle outline or filled rectangle into the framebuffer.

        Args:
            x: Left column.
            y: Top row.
            w: Width in pixels.
            h: Height in pixels.
            color: BLACK (default) or WHITE.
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

    def blit(self, x, y, data, w, h, color=IL3820Minimal.BLACK):
        """Copy a 1-bit-per-pixel bitmap into the framebuffer.

        Row-major, MSB-first, rows padded to whole bytes. Set bits are drawn in
        color, clear bits leave the framebuffer unchanged.

        Args:
            x: Left column.
            y: Top row.
            data: Bitmap bytes.
            w: Bitmap width in pixels.
            h: Bitmap height in pixels.
            color: BLACK (default) or WHITE.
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
        """Run the display update again from the current RAM.

        The RAM is not rewritten for the update itself (the history buffer is
        synchronised afterwards, as in show()). After sleep() the RAM content
        is undefined: use show().

        Raises:
            TimeoutError: If a BUSY wait exceeds busy_timeout_ms.
        """
        if self._asleep:
            self._wake()
        self._update()

    def set_temperature(self, celsius):
        """Set the temperature that selects the OTP waveform.

        The chip has no temperature sensor: the value is written to the
        temperature register (0x1A) before every OTP-waveform update. Ignored
        while an external sensor or a user waveform is selected.

        Args:
            celsius: -128.0..127.9375 degrees Celsius (clamped), default 25.0.
        """
        self._temperature = max(-128.0, min(127.9375, celsius))

    def use_external_sensor(self, enabled):
        """Load the temperature from an I2C sensor on TSCL/TSDA.

        Args:
            enabled: True sends 0x1D (load the temperature register from the
                sensor) instead of writing the temperature register; False
                (default) uses set_temperature().
        """
        self._external = bool(enabled)

    def set_initial_display(self, enabled):
        """Include or skip the initial display stage of the update.

        The stage drives every pixel to a fixed grey state first (a full-screen
        flash on most panels). Skipping it gives a faster, differential update
        and needs a correct history buffer (never after deep sleep or a power
        cycle).

        Args:
            enabled: True (default) includes it; False skips it.
        """
        self._initial_display = bool(enabled)

    def set_initial_update(self, option, bypass=False, bypass_value=0):
        """Display update control 1 (0x21): initial update option and OLD-RAM bypass.

        Args:
            option: Initial update option 0..3 (A[1:0]; 1 = GS0 -> GS1 is the
                power-on value).
            bypass: True replaces the history buffer with a constant (A[7]).
            bypass_value: The constant, 0 or 1 (A[4]).
        """
        self._update_ctrl1 = ((0x80 if bypass else 0) | (0x10 if bypass_value else 0)
                              | (option & 0x03))
        self._command(self._CMD_UPDATE_CTRL1, bytes((self._update_ctrl1,)))

    def wake(self):
        """Hardware reset and initialisation (exit from deep sleep).

        The framebuffer, temperature, flip, gate scan, initial update control
        and a user waveform are kept (the waveform is sent again); other
        settings return to the initialisation values. The RAM is undefined
        afterwards: the next show() rewrites it.
        """
        self._wake()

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

    def set_gate_scan(self, gd, sm, tb, start=0):
        """Gate scan order and direction (driver output control B[2:0]).

        Args:
            gd: First output gate line (G1 instead of G0).
            sm: Interlaced scan order.
            tb: Scan from the last gate line to the first.
            start: First scanned gate line (command 0x0F), default 0.
        """
        self._gate_scan = (0x04 if gd else 0) | (0x02 if sm else 0) | (0x01 if tb else 0)
        self._gate_start = max(0, min(self._height - 1, start))
        self._write_driver_output()
        if not self._gate_start:
            self._command(self._CMD_GATE_START, b'\x00\x00')

    def set_gate_voltage(self, vgh, vgl):
        """Gate driving voltages VGH and VGL (command 0x03).

        Args:
            vgh: 15.0..22.0 V in 0.5 V steps (clamped).
            vgl: -15.0..-20.0 V in 0.5 V steps (clamped).
        """
        vgh = max(15.0, min(22.0, vgh))
        vgl = max(-20.0, min(-15.0, vgl))
        code = (_round((vgh - 15.0) / 0.5) << 4) | _round((-vgl - 15.0) / 0.5)
        self._command(self._CMD_GATE_VOLTAGE, bytes((code,)))

    def set_source_voltage(self, volts):
        """Source driving voltage VSH = -VSL (command 0x04).

        Args:
            volts: 10.0..17.0 V in 0.5 V steps (clamped).
        """
        volts = max(10.0, min(17.0, volts))
        self._command(self._CMD_SOURCE_VOLTAGE, bytes((_round((volts - 10.0) / 0.5),)))

    def set_vcom(self, code):
        """VCOM register (command 0x2C), raw value.

        The datasheet gives no code table; the register is loaded from OTP at
        reset.

        Args:
            code: Register byte.
        """
        self._command(self._CMD_VCOM, bytes((code & 0xFF,)))

    def set_frame_timing(self, dummy_lines, gate_width):
        """Frame rate: dummy line period (0x3A) and gate line width (0x3B).

        Args:
            dummy_lines: 0..127 (default 2).
            gate_width: 0..15 (default 8 = 62 us, see the TGate table in the spec).
        """
        self._command(self._CMD_DUMMY_LINE, bytes((dummy_lines & 0x7F,)))
        self._command(self._CMD_GATE_WIDTH, bytes((gate_width & 0x0F,)))

    def set_non_overlap(self, clocks):
        """Gate/source non-overlap period (command 0x0B).

        Args:
            clocks: Oscillator clocks, even, 4..28 (clamped; default 10).
        """
        clocks = max(4, min(28, clocks))
        self._command(self._CMD_NON_OVERLAP, bytes((clocks // 2,)))

    def set_border(self, value):
        """Border waveform control (command 0x3C).

        Args:
            value: Raw register byte (0x33 after initialisation: GS1 -> GS1, white).
        """
        self._command(self._CMD_BORDER, bytes((value,)))

    def set_soft_start(self, a, b, c):
        """Booster soft start (command 0x0C).

        Args:
            a: Phase 1 setting (bit 7 = 1).
            b: Phase 2 setting (bit 7 = 1).
            c: Phase 3 setting (bit 7 = 1).
        """
        self._command(self._CMD_SOFT_START, bytes((a, b, c)))

    def write_lut(self, lut):
        """Load a user waveform.

        Subsequent updates skip the temperature and LUT load stages and run
        the clock / charge-pump / display sequence only; use_otp_waveform()
        returns to the OTP waveform.

        Args:
            lut: 30 bytes (waveform setting bytes 0..29, command 0x32): 20
                voltage-select bytes followed by 10 phase-length bytes.

        Raises:
            ValueError: If lut is not 30 bytes long.
        """
        if len(lut) != 30:
            raise ValueError('lut must be 30 bytes')
        lut = bytes(lut)
        self._command(self._CMD_LUT, lut)
        self._user_lut = lut

    def use_otp_waveform(self):
        """Return to the OTP waveform selected by the temperature."""
        self._user_lut = None

    def send_command(self, command, data=b''):
        """Send a raw command and parameters (escape hatch); no BUSY wait.

        Args:
            command: Command byte.
            data: Parameter bytes.
        """
        self._command(command, data)
