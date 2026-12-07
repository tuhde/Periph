"""HUB75 / HUB75E connection for CircuitPython, wrapping the core `rgbmatrix` module.

The core module owns the refresh, so clock_hz, max_clock_hz, blanking_ns,
invert_clk and min_refresh_hz are accepted but have no effect. Its framebuffer
is RGB565: red and blue are quantised to min(bit_depth, 5) bits and green to
min(bit_depth, 6) bits, so the output is not bit-identical to other platforms.
Conversion runs in Python and takes noticeably longer than on other platforms.
"""

import digitalio
import rgbmatrix

from .hub75_base import HUB75ConnectionBase, HUB75Timing


class HUB75Connection(HUB75ConnectionBase):
    """HUB75 connection for CircuitPython boards with the `rgbmatrix` module.

    Pins are `board` pin objects; their layout must satisfy `rgbmatrix` on the
    board in use.

    Args:
        pins: HUB75Pins with `board` pins.
        clock_hz: Accepted for compatibility; the core module chooses the clock.
        en_pin: Optional OutputPin enabling the level shifter or panel supply.
        en_active_high: True if the EN pin is active-high.
    """

    def __init__(self, pins, clock_hz=10000000, en_pin=None, en_active_high=True):
        super().__init__(pins, clock_hz, en_pin, en_active_high)
        self._matrix = None
        self._outputs = []  # (pin, DigitalInOut) claimed before the matrix exists
        self._gpio_write(pins.oe, True)

    @property
    def refresh_hz(self):
        """float: Always 0; the core module does not report its refresh rate."""
        return 0.0

    def close(self):
        """Stop the matrix and release the pins."""
        super().close()
        self._release_outputs()

    # --- engine hooks -------------------------------------------------------

    def _level_maxima(self):
        self._depths = (min(self.bit_depth, 5), min(self.bit_depth, 6), min(self.bit_depth, 5))
        return tuple((1 << depth) - 1 for depth in self._depths)

    def _engine_timing(self, min_refresh_hz, blanking_ns):
        return HUB75Timing(0, 0, 0, 1)

    def _gpio_write(self, pin, high):
        for claimed, output in self._outputs:
            if claimed == pin:
                output.value = bool(high)
                return
        output = digitalio.DigitalInOut(pin)
        output.switch_to_output(value=bool(high))
        self._outputs.append((pin, output))

    def _release_outputs(self):
        for _, output in self._outputs:
            output.deinit()
        self._outputs = []

    def _engine_start(self):
        pins = self.pins
        self._frame = bytearray(self.frame_bytes)  # kept to reapply brightness
        self._release_outputs()
        self._matrix = rgbmatrix.RGBMatrix(
            width=self.columns, bit_depth=min(self.bit_depth, 6), rgb_pins=list(pins.data()),
            addr_pins=list(pins.address(self.address_bits)), clock_pin=pins.clk,
            latch_pin=pins.lat, output_enable_pin=pins.oe, tile=1, serpentine=False,
            doublebuffer=True)
        self._buffer = memoryview(self._matrix)
        self._show()

    def _engine_stop(self):
        self._buffer = None
        self._matrix.deinit()
        self._matrix = None

    def _engine_wait_swap(self):
        pass  # refresh() has returned, so the frame is on the panel

    def _engine_submit(self, rgb):
        if rgb is None:
            for i in range(len(self._frame)):
                self._frame[i] = 0
        else:
            self._frame[:] = rgb
        self._show()

    def _engine_brightness(self):
        self._show()

    def _engine_blank(self, blank):
        self._matrix.brightness = 0.0 if blank else 1.0

    # --- conversion ----------------------------------------------------------

    def _show(self):
        self._convert(self._buffer, self._frame)
        self._matrix.refresh()

    def _convert(self, framebuffer, rgb):
        """Write corrected, dimmed and dithered RGB565 pixels."""
        columns = self.columns
        tables, bias, column_table = self._tables, self._bias, self._column_table
        red, green, blue = self._depths
        shifts = (16 - red, 11 - green, 5 - blue)
        brightness = self.brightness
        index = 0
        for y in range(self.rows):
            for x in range(columns):
                table = column_table[x]
                offset = bias[(y & 3) * 4 + (x & 3)]
                word = 0
                for colour in range(3):
                    value = tables[table + colour * 256 + rgb[index * 3 + colour]]
                    word |= ((value * brightness // 255 + offset) >> 5) << shifts[colour]
                framebuffer[index] = word
                index += 1
