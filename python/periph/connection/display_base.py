import time

try:
    from time import ticks_ms, ticks_diff
except ImportError:  # CPython / CircuitPython have no ticks_*; time.monotonic() is available
    def ticks_ms():
        return int(time.monotonic() * 1000)

    def ticks_diff(a, b):
        return a - b


class WireMode:
    """How the display controller's data pin is wired to the host.

    SIMPLEX:         MOSI -> DIN, write only; read_data() is not available.
    HALF_DUPLEX_HW:  the controller's DIN/DOUT pin shared with MOSI, read through the
                     host SPI peripheral's hardware 3-wire (half-duplex) mode. Only on
                     platforms that have one (Linux spidev SPI_3WIRE).
    HALF_DUPLEX_PIN: MOSI -- resistor -- MISO joined at DIN/DOUT, read through a
                     full-duplex (hardware or software) SPI master sampling MISO.
    """

    SIMPLEX = 0
    HALF_DUPLEX_HW = 1
    HALF_DUPLEX_PIN = 2


class PixelFormat:
    """Wire format of the pixels sent by send_pixels() / send_fill().

    It must match what the chip driver programmed (COLMOD).

    RGB565: 2 bytes per pixel, big-endian.
    RGB666: 3 bytes per pixel, R, G, B with the 6 bits in the upper bits of each byte.
    """

    RGB565 = 0
    RGB666 = 1


# Largest scratch buffer used for pixel conversion and fill (a multiple of 2 and 3).
SCRATCH_SIZE = 480


def _bytes_per_pixel(fmt):
    if fmt == PixelFormat.RGB565:
        return 2
    if fmt == PixelFormat.RGB666:
        return 3
    raise ValueError('unknown pixel format %r' % (fmt,))


def _put_pixel(buf, i, v, fmt):
    """Store the wire bytes of RGB565 value v at buf[i:]."""
    if fmt == PixelFormat.RGB565:
        buf[i] = (v >> 8) & 0xFF
        buf[i + 1] = v & 0xFF
    else:
        buf[i] = ((v >> 8) & 0xF8) | ((v >> 13) & 0x04)
        buf[i + 1] = (v >> 3) & 0xFC
        buf[i + 2] = ((v << 3) & 0xF8) | ((v >> 2) & 0x04)


def _byte_view(data):
    """Return data as something that can be sent as single bytes, without copying where possible."""
    if isinstance(data, (bytes, bytearray)):
        return data
    if isinstance(data, memoryview) and (len(data) == 0 or len(bytes(data[:1])) == 1):
        return data
    return bytes(data)


def pixel_chunks(data, fmt, little_endian, scratch):
    """Yield the wire bytes of a pixel buffer in pieces of at most len(scratch) bytes.

    Args:
        data: Bytes (RGB565 pairs, big-endian unless little_endian) or a buffer of 16-bit
            values such as array('H'), which is converted value by value.
        fmt: A PixelFormat value.
        little_endian: True if a byte buffer holds little-endian 16-bit pixels.
        scratch: Buffer used for conversion; it may be yielded and reused.

    Raises:
        ValueError: Unknown format, or a byte buffer of odd length.
    """
    bpp = _bytes_per_pixel(fmt)
    if not isinstance(data, (bytes, bytearray)):
        data = memoryview(data)
    # Element size of the buffer: memoryview.itemsize is not available on all ports.
    size = 1 if isinstance(data, (bytes, bytearray)) or len(data) == 0 else len(bytes(data[:1]))
    if size not in (1, 2):
        raise ValueError('pixel buffer must hold bytes or 16-bit values')
    if size == 1:
        if len(data) % 2:
            raise ValueError('pixel data must have an even length')
        if fmt == PixelFormat.RGB565 and not little_endian:
            if len(data):
                yield data
            return
    count = len(data) // 2 if size == 1 else len(data)
    hi, lo = (1, 0) if little_endian else (0, 1)
    per_chunk = len(scratch) // bpp
    view = memoryview(scratch)
    start = 0
    while start < count:
        n = min(per_chunk, count - start)
        o = 0
        for i in range(start, start + n):
            v = data[i] & 0xFFFF if size == 2 else (data[2 * i + hi] << 8) | data[2 * i + lo]
            _put_pixel(scratch, o, v, fmt)
            o += bpp
        yield scratch if o == len(scratch) else view[:o]
        start += n


def fill_chunks(color, count, fmt, scratch):
    """Yield the wire bytes of `count` pixels of one RGB565 colour in pieces of scratch.

    Args:
        color: RGB565 value.
        count: Number of pixels.
        fmt: A PixelFormat value.
        scratch: Buffer that is filled once and yielded repeatedly.
    """
    bpp = _bytes_per_pixel(fmt)
    if count <= 0:
        return
    n = min(len(scratch) // bpp, count)
    for i in range(n):
        _put_pixel(scratch, i * bpp, color, fmt)
    view = memoryview(scratch)
    chunk = scratch if n * bpp == len(scratch) else view[:n * bpp]
    while count >= n:
        yield chunk
        count -= n
    if count:
        yield view[:count * bpp]


class DisplayConnectionBase:
    """Platform-independent part of the display connection.

    Bundles an SPI link to a display controller (OLED: SH1106; e-paper:
    SSD1683, UC8276C; ...) with its side-band lines: D/C# (command/data),
    RES# (hardware reset) and BUSY. RES# and BUSY are optional: an OLED has no
    BUSY line, and RES# may be tied high. Chip drivers call send_command() /
    send_data() / read_data() / reset() / wait_busy() and never touch D/C,
    RES, BUSY or CS themselves.

    The BUSY polarity differs between controllers, so it is chip-level
    knowledge: wait_busy() takes it as an argument and busy_level() returns the
    raw level.

    Chip select: by default every send_command() / send_data() / read_data()
    byte group is its own SPI transfer, framed with CS by the platform
    subclass. A command and its parameters are therefore separate CS windows;
    read_data() uses one CS window per byte, as the controllers' read timing
    diagrams show. send_command(..., hold_cs=True) keeps one CS window over the
    command byte and its parameters where CS# is driven by the connection
    (a GPIO or software SPI); where the SPI driver frames CS# itself it
    degrades to the default framing.

    Pixel streaming (colour TFTs): begin_write(cmd) claims the bus and sends the
    memory-write command, then send_data() / send_pixels() / send_fill() append
    to the block until end_write(). All three also work outside a write window,
    each call framing itself. No operation allocates per pixel or per frame.

    Platform subclasses implement _spi_write() and _spi_read(), frame them with
    _cs_assert() / _cs_release() when they drive CS# themselves, and return that
    pin from _hold_pin(). They may extend _claim() / _unclaim() to lock a bus.

    Args:
        dc: OutputPin for D/C# (low = command, high = data).
        res: OutputPin for RES# (active low hardware reset), or None if not wired;
            reset() is then a no-op.
        busy: InputPin for BUSY, read with is_high(), or None if the controller
            has no BUSY line; wait_busy() then returns True immediately.
        wire_mode: A WireMode value (default SIMPLEX).
        reset_pulse_us: RES# low time in microseconds (default 200, which
            satisfies the UC8276C 50 us and SSD1683 200 us minimums).
        reset_settle_ms: Wait after RES# is released in milliseconds
            (default 10; the UC8276C needs more than 1 ms).
        en_pin: Optional OutputPin for hardware enable/power control.
        en_active_high: True if the EN pin is active-high (default); False for active-low.
        bl: Optional OutputPin for the backlight (active high). It is driven low here, so
            uninitialised display RAM is not visible; see set_backlight().
    """

    def __init__(self, dc, res, busy, wire_mode=WireMode.SIMPLEX, reset_pulse_us=200,
                 reset_settle_ms=10, en_pin=None, en_active_high=True, bl=None):
        if wire_mode not in (WireMode.SIMPLEX, WireMode.HALF_DUPLEX_HW, WireMode.HALF_DUPLEX_PIN):
            raise ValueError('unknown wire_mode %r' % (wire_mode,))
        self._dc = dc
        self._res = res
        self._busy = busy
        self.wire_mode = wire_mode
        self._reset_pulse_us = reset_pulse_us
        self._reset_settle_ms = reset_settle_ms
        self.en_pin = en_pin
        self.en_active_high = en_active_high
        self._enabled = True
        self._cs_held = False
        self._writing = False
        self._scratch = None
        self._bl = bl
        if self._bl is not None:
            self._bl.set(False)
        self._dc.set(False)
        if self._res is not None:
            self._res.set(True)

    # -- platform hooks ---------------------------------------------------------------

    def _spi_write(self, data):
        """Send bytes as one CS-framed SPI transfer."""
        raise NotImplementedError

    def _spi_read(self, length):
        """Clock in `length` bytes as one CS-framed SPI transfer and return them."""
        raise NotImplementedError

    def _hold_pin(self):
        """The CS# OutputPin this connection drives itself, or None if the SPI driver owns CS#."""
        return None

    def _cs_assert(self):
        if not self._cs_held:
            self._cs.set(False)

    def _cs_release(self):
        if not self._cs_held:
            self._cs.set(True)

    def _claim(self):
        """Keep CS# (where driven here) asserted over the following writes until _unclaim()."""
        cs = self._hold_pin()
        if cs is not None and not self._cs_held:
            cs.set(False)
            self._cs_held = True

    def _unclaim(self):
        """Release what _claim() claimed."""
        if self._cs_held:
            self._cs_held = False
            self._hold_pin().set(True)

    # -- power / gating ---------------------------------------------------------------

    def enable(self):
        """Resume operation; asserts the hardware EN pin if wired."""
        self._enabled = True
        if self.en_pin:
            self.en_pin.set(self.en_active_high)

    def disable(self):
        """Gate all bus operations; de-asserts the hardware EN pin if wired."""
        self._enabled = False
        if self.en_pin:
            self.en_pin.set(not self.en_active_high)

    def is_enabled(self):
        """Return the current software-gate state.

        Returns:
            bool: True if enabled.
        """
        return self._enabled

    # -- control lines ----------------------------------------------------------------

    def reset(self):
        """Hardware reset: RES# low for reset_pulse_us, then high and wait reset_settle_ms.

        Does not wait for BUSY; chip drivers call wait_busy() afterwards with
        their polarity. No-op if this connection is disabled.
        """
        if not self._enabled or self._res is None:
            return
        self._res.set(False)
        time.sleep(self._reset_pulse_us / 1000000.0)
        self._res.set(True)
        time.sleep(self._reset_settle_ms / 1000.0)

    def delay_ms(self, ms):
        """Block for `ms` milliseconds (for chips without a BUSY pin, e.g. a power-up wait).

        Args:
            ms: Time in milliseconds.
        """
        time.sleep(ms / 1000.0)

    def delay_us(self, us):
        """Block for at least `us` microseconds (for chips that need a gap between bytes).

        Uses time.sleep_us() where it exists (MicroPython); elsewhere the wait is
        whatever time.sleep() manages, which can be longer than requested.

        Args:
            us: Time in microseconds.
        """
        try:
            time.sleep_us(us)
        except AttributeError:
            time.sleep(us / 1000000.0)

    def busy_level(self):
        """Read the raw level of the BUSY line.

        Returns:
            bool: True when BUSY is at logic high.

        Raises:
            RuntimeError: If no BUSY pin was given.
        """
        if self._busy is None:
            raise RuntimeError('no BUSY pin configured')
        return bool(self._busy.is_high())

    def wait_busy(self, busy_active_high, timeout_ms=None):
        """Poll BUSY until it is no longer active.

        Args:
            busy_active_high: True if the controller drives BUSY high while busy
                (SSD1683), False if it drives it low (UC8276C BUSY_N).
            timeout_ms: Give up after this many milliseconds; None waits forever.

        Returns:
            bool: True when the controller became ready (or has no BUSY pin),
            False on timeout.
        """
        if self._busy is None:
            return True
        start = ticks_ms()
        while bool(self._busy.is_high()) == bool(busy_active_high):
            if timeout_ms is not None and ticks_diff(ticks_ms(), start) >= timeout_ms:
                return False
            time.sleep(0.001)
        return True

    # -- bus operations ---------------------------------------------------------------

    def send_command(self, cmd, data=b'', hold_cs=False):
        """Send a command byte (D/C# low), then optional parameter bytes (D/C# high).

        By default the command byte and the parameters are separate SPI
        transfers (separate CS windows). With hold_cs=True, CS# stays asserted
        from the command byte to the last parameter byte, provided the
        connection drives CS# itself; with driver-owned CS# (Linux spidev
        hardware CS) the framing stays per transfer. No-op if this connection
        is disabled.

        Args:
            cmd: Command byte.
            data: Parameter bytes (default none).
            hold_cs: Keep one CS# window over command and parameters (default False).
        """
        if not self._enabled:
            return
        cs = self._hold_pin() if hold_cs and not self._cs_held else None
        if cs is not None:
            cs.set(False)
            self._cs_held = True
        try:
            self._dc.set(False)
            self._spi_write(bytes([cmd]))
            if data:
                self._dc.set(True)
                self._spi_write(bytes(data))
        finally:
            if cs is not None:
                self._cs_held = False
                cs.set(True)

    def send_data(self, data):
        """Send data bytes (D/C# high) as one SPI transfer, without copying them.

        Inside a begin_write() window the bytes are appended to the block.
        No-op if disabled.

        Args:
            data: Bytes to send, e.g. a pixel plane (bytes, bytearray, memoryview or a
                sequence of ints).
        """
        if not self._enabled:
            return
        self._dc.set(True)
        self._spi_write(_byte_view(data))

    def begin_write(self, cmd):
        """Open a write window: claim the bus, assert CS#, send `cmd`, leave D/C# high.

        Until end_write() only send_data(), send_pixels() and send_fill() may be
        called; they append to one block. CS# stays low where this connection
        drives it. No-op if disabled.

        Args:
            cmd: Memory-write command byte (e.g. RAMWR 0x2C); chosen by the chip driver.

        Raises:
            RuntimeError: If a write window is already open.
        """
        if self._writing:
            raise RuntimeError('begin_write() does not nest')
        if not self._enabled:
            return
        self._claim()
        self._writing = True
        try:
            self._dc.set(False)
            self._spi_write(bytes([cmd]))
            self._dc.set(True)
        except BaseException:
            self.end_write()
            raise

    def end_write(self):
        """Close the write window: release CS# and the bus.

        No-op without a matching begin_write(). Releases even while disabled.
        """
        if not self._writing:
            return
        self._writing = False
        self._unclaim()

    def send_pixels(self, pixels, fmt=PixelFormat.RGB565, little_endian=False):
        """Send RGB565 pixels in the wire format `fmt`, converting as needed.

        Big-endian bytes sent as RGB565 pass through without a copy. Everything
        else is converted through a 480-byte scratch buffer. No-op if disabled.

        Args:
            pixels: RGB565 bytes (big-endian, or little-endian with little_endian=True,
                e.g. the buffer behind a framebuf.RGB565) or a buffer of 16-bit
                values such as array('H').
            fmt: PixelFormat.RGB565 (default) or PixelFormat.RGB666.
            little_endian: Byte order of a byte buffer (default False, big-endian).

        Raises:
            ValueError: Unknown format, or a byte buffer of odd length.
        """
        if not self._enabled:
            return
        self._stream(pixel_chunks(pixels, fmt, little_endian, self._scratch_buffer()))

    def send_fill(self, color, count, fmt=PixelFormat.RGB565):
        """Send one colour `count` times without a `count`-sized buffer. No-op if disabled.

        Args:
            color: RGB565 value.
            count: Number of pixels.
            fmt: PixelFormat.RGB565 (default) or PixelFormat.RGB666.

        Raises:
            ValueError: Unknown format.
        """
        if not self._enabled:
            return
        self._stream(fill_chunks(color, count, fmt, self._scratch_buffer()))

    def _scratch_buffer(self):
        if self._scratch is None:
            self._scratch = bytearray(SCRATCH_SIZE)
        return self._scratch

    def _stream(self, chunks):
        """Send the pieces of one pixel block, framed as one call outside a write window."""
        own = not self._cs_held and not self._writing
        started = False
        try:
            for chunk in chunks:
                if not started:
                    started = True
                    if own:
                        self._claim()
                    self._dc.set(True)
                self._spi_write(chunk)
        finally:
            if started and own:
                self._unclaim()

    def set_backlight(self, on):
        """Drive the backlight pin (active high). No-op without a `bl` pin or if disabled.

        Args:
            on: True to switch the backlight on.
        """
        if not self._enabled or self._bl is None:
            return
        self._bl.set(bool(on))

    def read_data(self, length):
        """Read `length` bytes the controller drives after a read command (D/C# high).

        One CS window per byte. Disabled connections return zero bytes.

        Args:
            length: Number of bytes to read.

        Returns:
            bytes: The bytes read.

        Raises:
            RuntimeError: In SIMPLEX wire mode, which has no read path.
        """
        if self.wire_mode == WireMode.SIMPLEX:
            raise RuntimeError('read_data() is not available in SIMPLEX wire mode')
        if not self._enabled:
            return bytes(length)
        self._dc.set(True)
        out = bytearray()
        for _ in range(length):
            out += self._spi_read(1)
        return bytes(out)

    def close(self):
        """Release platform resources (SPI device, GPIO lines). No-op in the base."""
        pass
