import time


def _sleep_us(us):
    if hasattr(time, 'sleep_us'):
        time.sleep_us(us)
    else:
        time.sleep(us / 1000000)


class CharLcdConnection:
    """Link to an HD44780-style character LCD controller (write-only).

    A CharLcdConnection delivers one instruction byte or one data byte (selected by RS) to the
    controller and owns everything link-specific: nibble splitting, E strobes, I2C control
    bytes, the interface-width reset sequence and the backlight line. It does not wait for
    the controller to execute; that is the chip driver's job.
    """

    #: Width of the controller interface, 4 or 8 (the Function Set DL bit).
    interface_bits = 8

    #: True if the link can switch a backlight.
    has_backlight = False

    def write(self, value, rs):
        """Send one instruction or data byte; does not wait for execution.

        Args:
            value: The byte, 0x00 .. 0xFF.
            rs: False = instruction, True = data.
        """
        raise NotImplementedError

    def reset_interface(self):
        """Power-up wait and interface-width synchronisation, called once before Function Set."""
        self.delay_ms(50)

    def set_backlight(self, on):
        """Switch the backlight; ignored where there is no backlight line.

        Args:
            on: True = backlight on.
        """

    def delay_us(self, us):
        """Block for at least `us` microseconds.

        Args:
            us: Microseconds.
        """
        _sleep_us(us)

    def delay_ms(self, ms):
        """Block for at least `ms` milliseconds.

        Args:
            ms: Milliseconds.
        """
        time.sleep(ms / 1000)

    def close(self):
        """Release what the connection itself created. Injected connections and pins stay open."""


class CharLcd4BitConnection(CharLcdConnection):
    """Common part of the two 4-bit links: the "Initializing by Instruction" sequence.

    Subclasses implement _idle() (E low, R/W low, backlight as last set) and
    _strobe(nibble) (one E pulse with RS low and `nibble` on D4..D7).
    """

    interface_bits = 4

    def reset_interface(self):
        """Wait 50 ms, then strobe 0x3, 0x3, 0x3, 0x2 to switch the controller to 4-bit mode."""
        self._idle()
        self.delay_ms(50)
        self._strobe(0x3)
        self.delay_ms(5)
        self._strobe(0x3)
        self.delay_us(150)
        self._strobe(0x3)
        self.delay_us(150)
        self._strobe(0x2)
        self.delay_us(150)

    def _idle(self):
        raise NotImplementedError

    def _strobe(self, nibble):
        raise NotImplementedError
