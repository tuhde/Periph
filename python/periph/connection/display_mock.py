from .display_base import SCRATCH_SIZE, PixelFormat, WireMode, fill_chunks, pixel_chunks


class DisplayConnectionMock:
    """In-memory fake display connection for unit tests — no hardware, no bus.

    Has the public interface of the real connections (send_command, send_data,
    read_data, reset, wait_busy, busy_level, enable/disable, close) and records
    every call in order in `events`, so a chip-driver test can assert the exact
    command stream and the reset/BUSY handling. `holds` lists the hold_cs
    argument of every recorded send_command(), in the same order as `commands`.

    `events` holds tuples: ('reset',), ('command', cmd, bytes), ('data', bytes),
    ('read', length), ('wait_busy', busy_active_high, timeout_ms), ('delay', ms),
    ('delay_us', us), ('begin_write', cmd), ('end_write',), ('backlight', on).
    send_pixels() and send_fill() are recorded as ('data', wire bytes), one event
    per call. `backlight` holds the last level set.

    Args:
        wire_mode: A WireMode value (default SIMPLEX). read_data() raises in SIMPLEX,
            as the real connection does.
    """

    def __init__(self, wire_mode=WireMode.SIMPLEX):
        self.wire_mode = wire_mode
        self.events = []
        self.holds = []
        self.ready = True          # wait_busy() result; set False to simulate a timeout
        self.busy_high = False     # raw level returned by busy_level()
        self.backlight = False
        self._read_queue = bytearray()
        self._enabled = True
        self._writing = False

    def queue_read(self, data):
        """Queue bytes that later read_data() calls return, in order.

        Args:
            data: Bytes the simulated controller answers with.
        """
        self._read_queue += bytes(data)

    @property
    def commands(self):
        """list: (cmd, parameter bytes) for every send_command() so far."""
        return [(e[1], e[2]) for e in self.events if e[0] == 'command']

    @property
    def reset_count(self):
        """int: Number of reset() calls so far."""
        return sum(1 for e in self.events if e[0] == 'reset')

    def enable(self):
        """Resume operation."""
        self._enabled = True

    def disable(self):
        """Gate bus operations -- they become no-ops until enable()."""
        self._enabled = False

    def is_enabled(self):
        """Return the current software-gate state."""
        return self._enabled

    def reset(self):
        """Record a hardware reset."""
        if self._enabled:
            self.events.append(('reset',))

    def delay_ms(self, ms):
        """Record a delay (no real wait)."""
        self.events.append(('delay', ms))

    def delay_us(self, us):
        """Record a microsecond delay (no real wait)."""
        self.events.append(('delay_us', us))

    def busy_level(self):
        """Return the configured raw BUSY level."""
        return self.busy_high

    def wait_busy(self, busy_active_high, timeout_ms=None):
        """Record the wait and return `ready`."""
        self.events.append(('wait_busy', busy_active_high, timeout_ms))
        return self.ready

    def send_command(self, cmd, data=b'', hold_cs=False):
        """Record a command with its parameter bytes (and the hold_cs flag in `holds`)."""
        if self._enabled:
            self.events.append(('command', cmd, bytes(data)))
            self.holds.append(bool(hold_cs))

    def send_data(self, data):
        """Record a data write."""
        if self._enabled:
            self.events.append(('data', bytes(data)))

    def begin_write(self, cmd):
        """Record the start of a write window.

        Raises:
            RuntimeError: If a write window is already open.
        """
        if self._writing:
            raise RuntimeError('begin_write() does not nest')
        if self._enabled:
            self._writing = True
            self.events.append(('begin_write', cmd))

    def end_write(self):
        """Record the end of a write window; no-op without begin_write()."""
        if self._writing:
            self._writing = False
            self.events.append(('end_write',))

    def send_pixels(self, pixels, fmt=PixelFormat.RGB565, little_endian=False):
        """Record the wire bytes of the pixels as a data event."""
        if self._enabled:
            self._record(pixel_chunks(pixels, fmt, little_endian, bytearray(SCRATCH_SIZE)))

    def send_fill(self, color, count, fmt=PixelFormat.RGB565):
        """Record the wire bytes of the fill as a data event."""
        if self._enabled:
            self._record(fill_chunks(color, count, fmt, bytearray(SCRATCH_SIZE)))

    def _record(self, chunks):
        out = bytearray()
        for chunk in chunks:
            out += chunk
        if out:
            self.events.append(('data', bytes(out)))

    def set_backlight(self, on):
        """Record the backlight level."""
        if self._enabled:
            self.backlight = bool(on)
            self.events.append(('backlight', bool(on)))

    def read_data(self, length):
        """Return `length` queued bytes (zero-padded when the queue runs dry).

        Raises:
            RuntimeError: In SIMPLEX wire mode.
        """
        if self.wire_mode == WireMode.SIMPLEX:
            raise RuntimeError('read_data() is not available in SIMPLEX wire mode')
        if not self._enabled:
            return bytes(length)
        self.events.append(('read', length))
        out = bytes(self._read_queue[:length])
        del self._read_queue[:length]
        return out + bytes(length - len(out))

    def close(self):
        pass
