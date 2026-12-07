"""Shared part of the HUB75 / HUB75E connections: configuration, timing and colour conversion.

See specs/transport_hub75.md. Runs on MicroPython, CircuitPython and CPython.
"""

from array import array

from .base import Connection

MAX_CLOCK_HZ = 25000000
_MAX_COLUMNS = 8192
_BAYER = (0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)

_NEW = 0
_RUNNING = 1
_CLOSED = 2


class HUB75Pins:
    """Pins of a HUB75 / HUB75E connector.

    Values are whatever the platform uses: GPIO numbers on MicroPython,
    `board` pins on CircuitPython. Unused address lines stay None.

    Args:
        r1, g1, b1: Colour bits of the upper data half.
        r2, g2, b2: Colour bits of the lower data half.
        a, b, c, d, e: Row address bits 0-4.
        clk: Shift clock.
        lat: Latch (STB).
        oe: Output enable, active low.
    """

    def __init__(self, r1, g1, b1, r2, g2, b2, a, clk, lat, oe, b=None, c=None, d=None, e=None):
        self.r1, self.g1, self.b1 = r1, g1, b1
        self.r2, self.g2, self.b2 = r2, g2, b2
        self.a, self.b, self.c, self.d, self.e = a, b, c, d, e
        self.clk, self.lat, self.oe = clk, lat, oe

    def data(self):
        """Return (r1, g1, b1, r2, g2, b2)."""
        return (self.r1, self.g1, self.b1, self.r2, self.g2, self.b2)

    def address(self, bits):
        """Return the first `bits` address pins."""
        return (self.a, self.b, self.c, self.d, self.e)[:bits]


class HUB75Timing:
    """Binary code modulation timing in shift clock periods.

    Attributes:
        base: On-time of the least significant plane.
        k: Stream engines: highest plane sent only once.
        blanking: Blanking in clock periods.
        frame_period: Duration of one refresh.
    """

    def __init__(self, base, k, blanking, frame_period):
        self.base = base
        self.k = k
        self.blanking = blanking
        self.frame_period = frame_period


def _stream_period(columns, scan, bit_depth, base, window):
    k = 0
    while k + 1 < bit_depth and base << (k + 1) <= window:
        k += 1
    transmissions = k + 1
    for p in range(k + 1, bit_depth):
        transmissions += 1 << (p - k)
    return scan * columns * transmissions, k


def _separate_period(columns, scan, bit_depth, base, blanking):
    total = 0
    for p in range(bit_depth):
        total += max(columns, (base << p) + blanking)
    return total * scan


def hub75_timing(stream, columns, scan, bit_depth, clock_hz, min_refresh_hz, blanking_ns):
    """Compute the timing with the largest base that still meets the refresh rate.

    Args:
        stream: True if OE is part of the pixel stream, False for a separate OE generator.
        columns: Columns shifted per row address.
        scan: Row addresses.
        bit_depth: Bit planes.
        clock_hz: Effective shift clock in Hz.
        min_refresh_hz: Required refresh rate in Hz.
        blanking_ns: Minimum OE high time between slots in ns.

    Returns:
        HUB75Timing, or None if the refresh rate cannot be met.
    """
    blanking = (blanking_ns * clock_hz + 999999999) // 1000000000
    limit = clock_hz // min_refresh_hz
    if stream:
        blanking = max(blanking, 2)
        window = columns - blanking
        low, high = 1, window
    else:
        window = 0
        low, high = 1, limit
    best = 0
    while low <= high:
        base = (low + high) // 2
        if stream:
            period = _stream_period(columns, scan, bit_depth, base, window)[0]
        else:
            period = _separate_period(columns, scan, bit_depth, base, blanking)
        if period <= limit:
            best = base
            low = base + 1
        else:
            high = base - 1
    if not best:
        return None
    if stream:
        period, k = _stream_period(columns, scan, bit_depth, best, window)
    else:
        period, k = _separate_period(columns, scan, bit_depth, best, blanking), 0
    return HUB75Timing(best, k, blanking, period)


def hub75_on_time(window, brightness):
    """Return the on-time of a window of `window` clock periods at a brightness of 0-255."""
    return (window * brightness * 2 + 255) // 510


def hub75_table_value(bit_depth, gain, gamma, value):
    """Return the correction table entry for an input value, in 1/32 level steps."""
    return int(32 * ((1 << bit_depth) - 1) * gain * (value / 255) ** gamma + 0.5)


def hub75_bias(dither):
    """Return the 16 rounding offsets of a 4x4 cell for 'none' or 'ordered' dithering."""
    if dither == 'ordered':
        return tuple(2 * t + 1 for t in _BAYER)
    return (16,) * 16


def _triple(value, name):
    if isinstance(value, (int, float)):
        values = (value, value, value)
    else:
        values = tuple(value)
    if len(values) != 3:
        raise ValueError('%s needs one value or an (R, G, B) triple' % name)
    return values


def _check_gamma(value):
    values = _triple(value, 'gamma')
    if not all(0 < v < 1e6 for v in values):
        raise ValueError('gamma must be > 0')
    return values


def _check_gain(value):
    values = _triple(value, 'gain')
    if not all(0 <= v <= 1 for v in values):
        raise ValueError('gain must be 0-1')
    return values


class HUB75ConnectionBase(Connection):
    """Base class of the HUB75 connections: write-only, with a background refresh engine.

    The user constructs a platform class with the wiring; the panel driver then
    calls start() with the panel configuration. Platform classes implement the
    `_engine_*` hooks.

    Args:
        pins: HUB75Pins.
        clock_hz: Shift clock the wiring supports, up to 25 MHz.
        en_pin: Optional OutputPin enabling the level shifter or panel supply.
        en_active_high: True if the EN pin is active-high.
    """

    def __init__(self, pins, clock_hz=10000000, en_pin=None, en_active_high=True):
        super().__init__(None, en_pin, en_active_high)
        self.pins = pins
        self.clock_hz = clock_hz
        self._state = _NEW
        self.columns = 0
        self.scan = 0
        self.bit_depth = 0
        self.brightness = 255
        self.timing = None
        self.effective_clock_hz = 0

    # --- public interface -------------------------------------------------

    def start(self, width=64, height=32, chain=1, scan=None, driver_init=None, invert_clk=False,
              blanking_ns=400, max_clock_hz=MAX_CLOCK_HZ, bit_depth=8, gamma=2.2, gain=1.0,
              panel_correction=None, dither='none', brightness=255, min_refresh_hz=100):
        """Validate the panel configuration and start the refresh engine (black).

        Allowed once.

        Args:
            width: Pixels per panel, horizontal.
            height: Pixels per panel, vertical: 16, 32 or 64.
            chain: Panels in the electrical daisy chain.
            scan: Row addresses; None means height / 2.
            driver_init: List of (register_word, latch_clocks) for driver ICs.
            invert_clk: Panel samples on the falling CLK edge.
            blanking_ns: Minimum OE high time between slots in ns.
            max_clock_hz: Fastest shift clock the panel accepts in Hz.
            bit_depth: Bit planes per channel, 1-10.
            gamma: Float or (R, G, B), > 0.
            gain: Float or (R, G, B), 0-1.
            panel_correction: Per chain position None or a dict with 'gamma' and/or 'gain'.
            dither: 'none' or 'ordered'.
            brightness: Initial global brightness 0-255.
            min_refresh_hz: Required refresh rate in Hz.

        Raises:
            ValueError: Invalid geometry, setting or pins, or the refresh rate cannot be met.
            MemoryError: The buffers cannot be allocated.
            OSError: Already started or closed, or a peripheral is not available.
        """
        if self._state != _NEW:
            raise OSError('start() is allowed only once')
        self._state = _CLOSED  # a failed start leaves the connection unusable
        if width < 1 or chain < 1:
            raise ValueError('width and chain must be >= 1')
        if height not in (16, 32, 64):
            raise ValueError('height must be 16, 32 or 64')
        scan = scan or height // 2
        if scan not in (2, 4, 8, 16, 32) or (height // 2) % scan:
            raise ValueError('unsupported scan')
        fold = height // (2 * scan)
        columns = width * chain * fold
        if columns > _MAX_COLUMNS:
            raise ValueError('too many columns')
        if not 0 < self.clock_hz <= MAX_CLOCK_HZ or max_clock_hz < 1:
            raise ValueError('clock_hz must be 1 Hz to 25 MHz')
        if not 1 <= bit_depth <= 10:
            raise ValueError('bit_depth must be 1-10')
        gamma = _check_gamma(gamma)
        gain = _check_gain(gain)
        if dither not in ('none', 'ordered'):
            raise ValueError("dither must be 'none' or 'ordered'")
        if not 0 <= brightness <= 255:
            raise ValueError('brightness must be 0-255')
        if min_refresh_hz < 1:
            raise ValueError('min_refresh_hz must be >= 1')
        corrections = self._corrections(chain, gamma, gain, panel_correction)
        driver_init = list(driver_init or ())
        if driver_init:
            if columns % 16:
                raise ValueError('driver_init needs a multiple of 16 columns')
            if not all(1 <= latch <= columns for _, latch in driver_init):
                raise ValueError('latch_clocks out of range')

        self.columns = columns
        self.scan = scan
        self.bit_depth = bit_depth
        self.brightness = brightness
        self.invert_clk = invert_clk
        self._chain = chain
        self._panel_columns = width * fold
        self._dither = dither
        self._check_pins()
        self._configure_colour(corrections)
        self.effective_clock_hz = self._engine_clock(min(self.clock_hz, max_clock_hz))
        self.timing = self._engine_timing(min_refresh_hz, blanking_ns)
        if self.timing is None:
            raise ValueError('min_refresh_hz cannot be met')
        if driver_init:
            self._send_driver_init(driver_init)
        self._engine_start()
        self._state = _RUNNING
        if not self._enabled:
            self._engine_blank(True)

    def write_frame(self, data):
        """Show a new frame without tearing.

        Args:
            data: RGB bytes, row-major in electrical coordinates,
                columns * rows * 3 bytes. Not retained after the call.

        Raises:
            ValueError: Wrong length; the displayed frame stays unchanged.
            OSError: Not started or closed.
        """
        self._require_running()
        if not self._enabled:
            return
        if len(data) != self.frame_bytes:
            raise ValueError('frame must be %d bytes' % self.frame_bytes)
        self._engine_wait_swap()
        self._engine_submit(data)

    def clear(self):
        """Show an all-black frame."""
        self._require_running()
        if not self._enabled:
            return
        self._engine_wait_swap()
        self._engine_submit(None)

    def set_brightness(self, level):
        """Change the global brightness without resending the frame.

        Args:
            level: 0-255.
        """
        self._require_running()
        if not 0 <= level <= 255:
            raise ValueError('brightness must be 0-255')
        self.brightness = level
        self._engine_brightness()

    def wait_frame(self):
        """Block until the most recently submitted frame is on the panel."""
        self._require_running()
        self._engine_wait_swap()

    def write(self, data):
        """Same as write_frame()."""
        self.write_frame(data)

    def read(self, n):
        """Not supported.

        Raises:
            OSError: Always; HUB75 is write-only.
        """
        raise OSError('HUB75 is write-only')

    def write_read(self, data, n):
        """Not supported.

        Raises:
            OSError: Always; HUB75 is write-only.
        """
        raise OSError('HUB75 is write-only')

    def enable(self):
        """Resume lighting the panel with the last accepted frame."""
        super().enable()
        if self._state == _RUNNING:
            self._engine_blank(False)

    def disable(self):
        """Blank the panel; later writes are ignored until enable()."""
        if self._state == _RUNNING:
            self._engine_blank(True)
        super().disable()

    def close(self):
        """Stop the engine and release pins, peripherals and memory."""
        if self._state == _RUNNING:
            self._engine_stop()
        self._state = _CLOSED

    @property
    def rows(self):
        """int: Rows of the electrical frame (2 * scan)."""
        return 2 * self.scan

    @property
    def frame_bytes(self):
        """int: Expected length of write_frame() data."""
        return self.columns * self.rows * 3

    @property
    def refresh_hz(self):
        """float: Computed refresh rate in Hz, 0 before start()."""
        if self.timing is None:
            return 0.0
        return self.effective_clock_hz / self.timing.frame_period

    # --- helpers ------------------------------------------------------------

    def _require_running(self):
        if self._state != _RUNNING:
            raise OSError('connection is not started or already closed')

    @staticmethod
    def _corrections(chain, gamma, gain, panel_correction):
        """Return (gamma, gain) per chain position."""
        if panel_correction is None:
            return [(gamma, gain)] * chain
        if len(panel_correction) != chain:
            raise ValueError('panel_correction needs one entry per panel')
        result = []
        for entry in panel_correction:
            entry = entry or {}
            if any(key not in ('gamma', 'gain') for key in entry):
                raise ValueError("panel_correction entries accept 'gamma' and 'gain'")
            result.append((_check_gamma(entry['gamma']) if 'gamma' in entry else gamma,
                           _check_gain(entry['gain']) if 'gain' in entry else gain))
        return result

    def _check_pins(self):
        """Check that all needed pins are given and distinct."""
        bits = 0
        while 1 << bits < self.scan:
            bits += 1
        self.address_bits = bits
        used = list(self.pins.data()) + list(self.pins.address(bits))
        used += [self.pins.clk, self.pins.lat, self.pins.oe]
        for index, pin in enumerate(used):
            if pin is None or pin in used[:index]:
                raise ValueError('a pin is missing or used twice')

    def _level_maxima(self):
        """Highest level of red, green and blue."""
        full = (1 << self.bit_depth) - 1
        return (full, full, full)

    def _configure_colour(self, corrections):
        """Build the correction tables and the per-column data used by _pack()."""
        distinct = []
        panel_set = []
        for correction in corrections:
            if correction not in distinct:
                distinct.append(correction)
            panel_set.append(distinct.index(correction))
        maxima = self._level_maxima()
        tables = array('H', bytearray(len(distinct) * 768 * 2))
        index = 0
        for gamma, gain in distinct:
            for colour in range(3):
                full = 32 * maxima[colour] * gain[colour]
                for value in range(256):
                    tables[index] = int(full * (value / 255) ** gamma[colour] + 0.5)
                    index += 1
        self._tables = tables
        # The first column shifted travels to the far end of the chain.
        self._column_table = array('i', (
            panel_set[self._chain - 1 - x // self._panel_columns] * 768
            for x in range(self.columns)))
        self._bias = array('i', hub75_bias(self._dither))

    def _pack(self, planes, rgb):
        """Convert RGB data (None: black) into bit planes, one byte per column.

        Byte ((row * D) + plane) * L + column holds R1 G1 B1 R2 G2 B2 in bits 0-5.
        """
        columns, scan, depth = self.columns, self.scan, self.bit_depth
        if rgb is None:
            for i in range(len(planes)):
                planes[i] = 0
            return
        tables, bias, column_table = self._tables, self._bias, self._column_table
        levels = [0] * 6
        for row in range(scan):
            row_start = row * depth * columns
            for x in range(columns):
                table = column_table[x]
                for half in range(2):
                    y = row + half * scan
                    pixel = (y * columns + x) * 3
                    offset = bias[(y & 3) * 4 + (x & 3)]
                    for colour in range(3):
                        entry = table + colour * 256 + rgb[pixel + colour]
                        levels[half * 3 + colour] = (tables[entry] + offset) >> 5
                index = row_start + x
                for p in range(depth):
                    bits = 0
                    for line in range(6):
                        bits |= (levels[line] >> p & 1) << line
                    planes[index] = bits
                    index += columns

    def _send_driver_init(self, driver_init):
        """Bit-bang the driver-IC configuration words with OE high."""
        pins = self.pins
        data = pins.data()
        idle = bool(self.invert_clk)
        self._gpio_write(pins.oe, True)
        self._gpio_write(pins.clk, idle)
        self._gpio_write(pins.lat, False)
        for word, latch_clocks in driver_init:
            for i in range(self.columns):
                bit = bool(word >> (15 - i % 16) & 1)
                for pin in data:
                    self._gpio_write(pin, bit)
                self._gpio_write(pins.lat, i >= self.columns - latch_clocks)
                self._gpio_write(pins.clk, not idle)
                self._gpio_write(pins.clk, idle)
            self._gpio_write(pins.lat, False)
        for pin in data:
            self._gpio_write(pin, False)

    # --- engine hooks -------------------------------------------------------

    def _engine_clock(self, requested):
        return requested

    def _engine_timing(self, min_refresh_hz, blanking_ns):
        return hub75_timing(False, self.columns, self.scan, self.bit_depth,
                            self.effective_clock_hz, min_refresh_hz, blanking_ns)

    def _engine_start(self):
        raise NotImplementedError

    def _engine_stop(self):
        raise NotImplementedError

    def _engine_wait_swap(self):
        raise NotImplementedError

    def _engine_submit(self, rgb):
        raise NotImplementedError

    def _engine_brightness(self):
        raise NotImplementedError

    def _engine_blank(self, blank):
        raise NotImplementedError

    def _gpio_write(self, pin, high):
        raise NotImplementedError
