_DEFAULT = object()


def _round(value):
    # round half up for the non-negative voltage step counts
    return int(value + 0.5)


# VCOM register codes for -0.2 V (index 0) to -3.0 V (index 28) in 0.1 V steps
_VCOM_CODES = (0x08, 0x0B, 0x10, 0x14, 0x17, 0x1B, 0x20, 0x24, 0x28, 0x2C,
               0x2F, 0x34, 0x37, 0x3C, 0x40, 0x44, 0x48, 0x4B, 0x50, 0x54,
               0x58, 0x5B, 0x5F, 0x64, 0x68, 0x6C, 0x6F, 0x73, 0x78)


def _reverse_bits(value):
    value = ((value & 0xF0) >> 4) | ((value & 0x0F) << 4)
    value = ((value & 0xCC) >> 2) | ((value & 0x33) << 2)
    return ((value & 0xAA) >> 1) | ((value & 0x55) << 1)


class SSD1675AMinimal:
    """SSD1675A / IL3897 black/white/red e-paper controller — minimal interface.

    Drives an electrophoretic panel of up to 160 source x 296 gate outputs (the
    SSD1675B is not supported: it uses a different waveform format). The driver
    keeps the picture in framebuffers and sends it on show(), which writes both
    RAM planes, loads the OTP waveform for 25 degrees Celsius (the chip has no
    temperature sensor of its own) and runs a full display update. show()
    blocks for the whole refresh (several seconds), which stalls the
    interpreter on MicroPython and CircuitPython.

    The connection is a display connection (DisplayConnection for MicroPython,
    CircuitPython or Linux, see specs/transport_display.md) in SIMPLEX wiring
    that owns CS#, D/C#, RES# and BUSY; RES# and BUSY must be wired. BUSY is
    active high. Build it with reset_pulse_us >= 10000. Every command is sent
    with hold_cs=True, so CS# stays low over the command and its parameters
    where the connection drives CS# itself.

    Class attributes:
        BLACK, WHITE, RED: Colours.

    Args:
        connection: A DisplayConnection.
        width: Pixels per row, 1..160 (the row stride is ceil(width / 8)).
        height: Rows, 16..296.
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

    MAX_WIDTH = 160
    MAX_HEIGHT = 296

    _CMD_DRIVER_OUTPUT = 0x01
    _CMD_GATE_VOLTAGE = 0x03
    _CMD_SOURCE_VOLTAGE = 0x04
    _CMD_SOFT_START = 0x0C
    _CMD_GATE_START = 0x0F
    _CMD_DEEP_SLEEP = 0x10
    _CMD_DATA_ENTRY = 0x11
    _CMD_SW_RESET = 0x12
    _CMD_WRITE_TEMP = 0x1A
    _CMD_ACTIVATE = 0x20
    _CMD_UPDATE_CTRL1 = 0x21
    _CMD_UPDATE_CTRL2 = 0x22
    _CMD_RAM_BW = 0x24
    _CMD_RAM_RED = 0x26
    _CMD_VCOM = 0x2C
    _CMD_LUT = 0x32
    _CMD_DUMMY_LINE = 0x3A
    _CMD_GATE_WIDTH = 0x3B
    _CMD_BORDER = 0x3C
    _CMD_RAM_X = 0x44
    _CMD_RAM_Y = 0x45
    _CMD_COUNTER_X = 0x4E
    _CMD_COUNTER_Y = 0x4F
    _CMD_ANALOG_BLOCK = 0x74
    _CMD_DIGITAL_BLOCK = 0x7E

    def __init__(self, connection, width=160, height=296, busy_timeout_ms=30000):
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
        self._bw = bytearray(b'\xff') * self._size
        self._red = None
        self._user_lut = None
        self._external = False
        self._temperature = 25.0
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

        Blocks until BUSY is low again. The red plane is always written (zeros
        when no red pixel was drawn). A sleeping controller is woken (hardware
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
            raise TimeoutError('SSD1675A: BUSY did not go low within %s ms' % timeout_ms)

    def _init_sequence(self):
        self._connection.delay_ms(10)
        self._connection.reset()
        self._wait_ready()
        self._command(self._CMD_SW_RESET)
        self._wait_ready()
        self._command(self._CMD_ANALOG_BLOCK, b'\x54')
        self._command(self._CMD_DIGITAL_BLOCK, b'\x3b')
        self._write_driver_output()
        self._command(self._CMD_DUMMY_LINE, b'\x30')
        self._command(self._CMD_GATE_WIDTH, b'\x0a')
        self._command(self._CMD_BORDER, b'\x05')
        self._write_data_entry()
        self._set_window(0, self._row_bytes - 1, 0, self._height - 1)
        self._set_counters(0, 0)
        if self._user_lut is not None:
            self._send_lut(self._user_lut)
        self._wait_ready()

    def _wake(self):
        self._asleep = False
        self._init_sequence()  # re-sends a user waveform: the registers do not survive the reset

    def _deep_sleep(self, mode):
        # BUSY stays high until the next hardware reset, so there is no wait here
        self._command(self._CMD_DEEP_SLEEP, bytes((mode,)))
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

    def _temperature_bytes(self):
        value = int(self._temperature * 16 + 2048.5) - 2048
        value &= 0xFFF
        return bytes(((value >> 4) & 0xFF, (value & 0x0F) << 4))

    def _update(self):
        if self._user_lut is None:
            # the OTP waveform is selected by the temperature register (the chip has
            # no sensor of its own); 0xC7 alone does not load a waveform
            if self._external:
                self._command(self._CMD_UPDATE_CTRL2, b'\xb0')
            else:
                self._command(self._CMD_WRITE_TEMP, self._temperature_bytes())
                self._command(self._CMD_UPDATE_CTRL2, b'\x90')
            self._command(self._CMD_ACTIVATE)
            self._wait_ready()
        self._command(self._CMD_UPDATE_CTRL2, b'\xc7')
        self._command(self._CMD_ACTIVATE)
        self._wait_ready()

    def _send_lut(self, lut):
        self._command(self._CMD_LUT, bytes(lut[:70]))
        if len(lut) == 76:
            self._command(self._CMD_GATE_VOLTAGE, bytes(lut[70:71]))
            self._command(self._CMD_SOURCE_VOLTAGE, bytes(lut[71:74]))
            self._command(self._CMD_DUMMY_LINE, bytes(lut[74:75]))
            self._command(self._CMD_GATE_WIDTH, bytes(lut[75:76]))


class SSD1675AFull(SSD1675AMinimal):
    """SSD1675A / IL3897 black/white/red e-paper controller — full interface.

    Extends SSD1675AMinimal with drawing helpers, RAM-window updates,
    temperature (host value or external I2C sensor), mirroring and gate scan
    order, gate/source/VCOM voltages, frame timing, border, soft start, a user
    waveform and a raw command.

    Args:
        connection: A DisplayConnection.
        width: Pixels per row, 1..160.
        height: Rows, 16..296.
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

    def draw_line(self, x0, y0, x1, y1, color=SSD1675AMinimal.BLACK):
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

    def draw_rect(self, x, y, w, h, color=SSD1675AMinimal.BLACK, fill=False):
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

    def blit(self, x, y, data, w, h, color=SSD1675AMinimal.BLACK):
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
            enabled: True loads it with update sequence 0xB0 instead of
                writing the temperature register; False (default) uses
                set_temperature().
        """
        self._external = bool(enabled)

    def wake(self):
        """Hardware reset and initialisation (exit from deep sleep).

        The framebuffers, temperature, flip, gate scan and a user waveform are
        kept (the waveform is sent again); other settings return to the
        initialisation values.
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

    def set_gate_voltage(self, volts):
        """Gate driving voltage VGH.

        Args:
            volts: 10.0..21.0 V in 0.5 V steps (clamped).
        """
        volts = max(10.0, min(21.0, volts))
        self._command(self._CMD_GATE_VOLTAGE, bytes((3 + _round((volts - 10.0) / 0.5),)))

    def set_source_voltage(self, vsh1, vsh2, vsl):
        """Source driving voltages.

        Args:
            vsh1: 2.4..18.0 V (0.1 V steps up to 8.8 V, 0.2 V from 9.0 V).
            vsh2: 2.4..18.0 V, same steps.
            vsl: -9.0..-18.0 V in 0.5 V steps (clamped).
        """
        vsl = max(-18.0, min(-9.0, vsl))
        self._command(self._CMD_SOURCE_VOLTAGE, bytes((
            self._vsh_code(vsh1), self._vsh_code(vsh2),
            0x1A + 2 * _round((-9.0 - vsl) / 0.5))))

    def set_vcom(self, volts):
        """VCOM voltage.

        Args:
            volts: -0.2..-3.0 V; the nearest entry of the datasheet table is used.
        """
        volts = max(-3.0, min(-0.2, volts))
        self._command(self._CMD_VCOM, bytes((_VCOM_CODES[_round((-0.2 - volts) / 0.1)],)))

    def set_frame_timing(self, dummy_lines, gate_width):
        """Frame rate: dummy line period (0x3A) and gate line width (0x3B).

        Args:
            dummy_lines: 0..127 (default 48).
            gate_width: 0..15 (default 10; 50 Hz with 48 dummy lines at 296 lines).
        """
        self._command(self._CMD_DUMMY_LINE, bytes((dummy_lines & 0x7F,)))
        self._command(self._CMD_GATE_WIDTH, bytes((gate_width & 0x0F,)))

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

    def write_lut(self, lut):
        """Load a user waveform.

        Subsequent updates skip the OTP waveform load and run the display
        sequence only; use_otp_waveform() returns to the OTP waveform.

        Args:
            lut: 70 bytes (waveform setting bytes 0..69, command 0x32), or 76
                bytes, where the last six set VGH (0x03), VSH1, VSH2 and VSL
                (0x04), the dummy line period (0x3A) and the gate line width
                (0x3B).

        Raises:
            ValueError: If lut has another length.
        """
        if len(lut) not in (70, 76):
            raise ValueError('lut must be 70 or 76 bytes')
        lut = bytes(lut)
        self._send_lut(lut)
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

    # -- internals ---------------------------------------------------------

    @staticmethod
    def _vsh_code(volts):
        volts = max(2.4, min(18.0, volts))
        if volts < 8.9:
            return 0x8E + _round((min(volts, 8.8) - 2.4) / 0.1)
        return 0x23 + _round((max(volts, 9.0) - 9.0) / 0.2)
