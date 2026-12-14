from .charlcd_base import CharLcd4BitConnection


class ParallelCharLcdConnection(CharLcd4BitConnection):
    """Character LCD on a 4-bit parallel bus of GPIOs. Tie R/W to GND; leave D0..D3 open.

    Args:
        rs: OutputPin for register select.
        e: OutputPin for enable.
        d4, d5, d6, d7: OutputPins for the upper data lines.
        backlight: Optional OutputPin driving the backlight transistor (high = on).
    """

    def __init__(self, rs, e, d4, d5, d6, d7, backlight=None):
        self._rs = rs
        self._e = e
        self._data = (d4, d5, d6, d7)
        self._backlight_pin = backlight
        self._backlight = True
        self.has_backlight = backlight is not None

    def write(self, value, rs):
        """Send one instruction or data byte, high nibble first.

        Args:
            value: The byte, 0x00 .. 0xFF.
            rs: False = instruction, True = data.
        """
        self._rs.set(bool(rs))
        self._nibble((value >> 4) & 0x0F)
        self._nibble(value & 0x0F)

    def set_backlight(self, on):
        """Switch the backlight pin; ignored without one.

        Args:
            on: True = backlight on.
        """
        self._backlight = bool(on)
        if self._backlight_pin is not None:
            self._backlight_pin.set(self._backlight)

    def _nibble(self, nibble):
        for i in range(4):
            self._data[i].set(bool(nibble & (1 << i)))
        self.delay_us(1)
        self._e.set(True)
        self.delay_us(1)
        self._e.set(False)
        self.delay_us(1)

    def _idle(self):
        self._e.set(False)
        self._rs.set(False)
        self.set_backlight(self._backlight)

    def _strobe(self, nibble):
        self._rs.set(False)
        self._nibble(nibble)
