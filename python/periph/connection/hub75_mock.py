from .hub75_base import HUB75ConnectionBase, HUB75Pins, hub75_timing


class HUB75ConnectionMock(HUB75ConnectionBase):
    """In-memory HUB75 connection for unit tests; no hardware.

    Runs the same validation, conversion and timing as the real connections,
    keeps the converted planes and records every submitted frame in `frames`
    (a cleared frame is all zero).

    Args:
        pins: HUB75Pins; defaults to a complete, distinct set.
        stream: Emulate a stream engine (ESP32) instead of a separate OE generator.
        clock_hz: Shift clock in Hz.
        en_pin: Optional OutputPin for the enable line.
        en_active_high: True if the EN pin is active-high.
    """

    def __init__(self, pins=None, stream=False, clock_hz=10000000, en_pin=None,
                 en_active_high=True):
        super().__init__(pins or self.default_pins(), clock_hz, en_pin, en_active_high)
        self.stream = stream
        self.frames = []
        self.planes = None
        self.running = False
        self.blanked = False
        self.init_clocks = []   # per rising CLK edge: data lines in bits 0-5, LAT in bit 6
        self.fail_start = False
        self._levels = 0
        self._sampled = False

    @staticmethod
    def default_pins():
        """Return a complete pin set with distinct numbers."""
        return HUB75Pins(r1=0, g1=1, b1=2, r2=3, g2=4, b2=5, a=6, b=7, c=8, d=9, e=10,
                         clk=11, lat=12, oe=13)

    def level(self, x, y, colour):
        """Return the level of the current planes at electrical (x, y), colour 0-2."""
        row = y % self.scan
        line = (y // self.scan) * 3 + colour
        value = 0
        for p in range(self.bit_depth):
            index = (row * self.bit_depth + p) * self.columns + x
            value |= (self.planes[index] >> line & 1) << p
        return value

    def _engine_timing(self, min_refresh_hz, blanking_ns):
        return hub75_timing(self.stream, self.columns, self.scan, self.bit_depth,
                            self.effective_clock_hz, min_refresh_hz, blanking_ns)

    def _engine_start(self):
        if self.fail_start:
            raise MemoryError('simulated allocation failure')
        self.planes = bytearray(self.scan * self.bit_depth * self.columns)
        self.running = True

    def _engine_stop(self):
        self.running = False
        self.planes = None

    def _engine_wait_swap(self):
        pass

    def _engine_submit(self, rgb):
        self._pack(self.planes, rgb)
        self.frames.append(bytes(self.frame_bytes) if rgb is None else bytes(rgb))

    def _engine_brightness(self):
        pass

    def _engine_blank(self, blank):
        self.blanked = blank

    def _gpio_write(self, pin, high):
        pins = self.pins
        for bit, line in enumerate(pins.data() + (pins.lat,)):
            if pin == line:
                self._levels = (self._levels & ~(1 << bit)) | (bool(high) << bit)
        if pin == pins.clk:
            sampled = bool(high) != bool(self.invert_clk)
            if sampled and not self._sampled:
                self.init_clocks.append(self._levels)
            self._sampled = sampled
