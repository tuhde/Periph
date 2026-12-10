from periph.chips.display.mono_oled import I2cOledBus, SpiOledBus
from periph.chips.display.ssd1306 import SSD1306Full, SSD1306Minimal


class SSD1309Minimal(SSD1306Minimal):
    """SSD1309 128 x 64 OLED controller-driver — minimal interface (I²C).

    A thin subclass of ``SSD1306Minimal``: the chip is command-compatible with the SSD1306, so
    framebuffer, drawing and transport are inherited. The SSD1309 has **no charge pump**: the panel
    supply VCC (7..16 V) comes from the board, the ``0x8D`` command is never sent and ``external_vcc``
    must stay True. The initialization writes the SSD1309 reset values (oscillator ``0x70``, VCOMH
    ``0x34``).

    Args:
        connection: I2CConnection at 0x3C or 0x3D (or, for the SPI classes, a DisplayConnection).
        width: Visible columns, 1..128 (default 128).
        height: Rows, a multiple of 8, 16..64 (default 64).
        external_vcc: Must be True (the chip has no charge pump).

    Raises:
        ValueError: If width or height is out of range, or external_vcc is False.
    """

    _PUMP_ON = None
    _PUMP_OFF = None
    _CLOCK_INIT = 0x70
    _VCOMH_INIT = 0x34

    def __init__(self, connection, width=128, height=64, external_vcc=True):
        self._setup(I2cOledBus(connection, self.I2C_CHUNK), width, height, external_vcc)

    def _setup(self, bus, width, height, external_vcc):
        if not external_vcc:
            raise ValueError('the SSD1309 has no charge pump: external_vcc must be True')
        super()._setup(bus, width, height, external_vcc)


class SSD1309Full(SSD1306Full):
    """SSD1309 OLED controller-driver — full interface (I²C).

    Extends ``SSD1306Full`` (inherited unchanged: drawing, contrast, display control, flip, start
    line, offset, multiplex, clock, pre-charge, COM configuration, addressing mode, scroll area,
    scroll start / stop, raw commands) and overrides what differs on the SSD1309: VCOMH mask, no
    charge pump and the two column-windowed scroll setups with their own interval table. New:
    content scroll, GPIO and command lock.

    Args:
        connection: I2CConnection at 0x3C or 0x3D.
        width: Visible columns, 1..128 (default 128).
        height: Rows, a multiple of 8, 16..64 (default 64).
        external_vcc: Must be True (the chip has no charge pump).
    """

    _PUMP_ON = None
    _PUMP_OFF = None
    _CLOCK_INIT = 0x70
    _VCOMH_INIT = 0x34

    def __init__(self, connection, width=128, height=64, external_vcc=True):
        self._setup(I2cOledBus(connection, self.I2C_CHUNK), width, height, external_vcc)

    def _setup(self, bus, width, height, external_vcc):
        if not external_vcc:
            raise ValueError('the SSD1309 has no charge pump: external_vcc must be True')
        super()._setup(bus, width, height, external_vcc)

    def set_vcomh(self, value):
        """Set the VCOMH deselect level (only bits 5:2 are used).

        Args:
            value: 0x00 (about 0.64 x VCC) .. 0x3C (about 0.84 x VCC); reset 0x34 (about 0.78 x VCC).
        """
        self._command(self._CMD_VCOMH, value & 0x3C)

    def set_charge_pump(self, enabled):
        """The SSD1309 has no charge pump: no-op for False, raises for True; ``0x8D`` is never sent.

        Args:
            enabled: Must be False.

        Raises:
            NotImplementedError: If enabled is True.
        """
        if enabled:
            raise NotImplementedError('the SSD1309 has no charge pump')

    def set_scroll_horizontal(self, right, start_page, end_page, interval, start_col=0, end_col=127):
        """Set up a continuous horizontal scroll, one column per step (start it with ``scroll_start``).

        Do not call while scrolling is active; call ``scroll_stop`` first.

        Args:
            right: True to scroll right, False for left.
            start_page: First scrolled page, 0..7.
            end_page: Last scrolled page, start_page..7.
            interval: Step interval table index 0..7 = 5, 64, 128, 256, 2, 3, 4, 1 frames.
            start_col: First scrolled column, 0..127.
            end_col: Last scrolled column, start_col..127.
        """
        self._command(0x26 if right else 0x27, 0x00, start_page & 7, interval & 7, end_page & 7, 0x00,
                      start_col & 0x7F, end_col & 0x7F)

    def set_scroll_vertical(self, right, start_page, end_page, interval, rows, columns=1, start_col=0, end_col=127):
        """Set up a continuous vertical + horizontal scroll (start it with ``scroll_start``).

        Args:
            right: True to scroll right, False for left.
            start_page: First scrolled page, 0..7.
            end_page: Last scrolled page, start_page..7.
            interval: Step interval table index 0..7 (see ``set_scroll_horizontal``).
            rows: Vertical rows per step, 0..63 (0 = pure horizontal).
            columns: 1 to also scroll one column per step, 0 for none.
            start_col: First scrolled column, 0..127.
            end_col: Last scrolled column, start_col..127.
        """
        self._command(0x29 if right else 0x2A, 1 if columns else 0, start_page & 7, interval & 7, end_page & 7,
                      rows & 0x3F, start_col & 0x7F, end_col & 0x7F)

    def scroll_content(self, right, start_page, end_page, start_col, end_col):
        """Scroll the RAM content of a window by exactly one column.

        The host then writes the new column at the window edge. Waits 20 ms (two frame periods) so
        consecutive calls are safe.

        Args:
            right: True to scroll right, False for left.
            start_page: First page of the window, 0..7.
            end_page: Last page of the window, start_page..7.
            start_col: First column of the window, 0..127.
            end_col: Last column of the window, > start_col.
        """
        self._command(0x2C if right else 0x2D, 0x00, start_page & 7, 0x01, end_page & 7, 0x00,
                      start_col & 0x7F, end_col & 0x7F)
        self._sleep_ms(20)

    def set_gpio(self, mode):
        """Configure the GPIO pin.

        Args:
            mode: 0 HiZ / input disabled, 1 HiZ / input enabled, 2 output low (reset), 3 output high.
        """
        self._command(0xDC, mode & 3)

    def set_command_lock(self, lock):
        """Lock or unlock the command interface.

        While locked the chip ignores every command and RAM access except the unlock (0xFD 0x12).

        Args:
            lock: True to lock (0x16), False to unlock (0x12).
        """
        self._command(0xFD, 0x16 if lock else 0x12)


class SSD1309SpiMinimal(SSD1309Minimal):
    """SSD1309 over 4-wire SPI — minimal interface.

    Same as ``SSD1309Minimal``, driven through a ``DisplayConnection`` (CS, D/C, RES optional, no
    BUSY). The chip must be strapped for 4-wire SPI. SPI mode 0, up to 10 MHz (4 MHz recommended).
    Every command byte, including arguments, is sent with D/C low.

    Args:
        connection: DisplayConnection (4-wire, D/C required, RES optional, no BUSY).
        width: Visible columns, 1..128 (default 128).
        height: Rows, a multiple of 8, 16..64 (default 64).
        external_vcc: Must be True (the chip has no charge pump).
    """

    def __init__(self, connection, width=128, height=64, external_vcc=True):
        self._setup(SpiOledBus(connection), width, height, external_vcc)


class SSD1309SpiFull(SSD1309Full):
    """SSD1309 over 4-wire SPI — full interface (see ``SSD1309Full``).

    Args:
        connection: DisplayConnection (4-wire, D/C required, RES optional, no BUSY).
        width: Visible columns, 1..128 (default 128).
        height: Rows, a multiple of 8, 16..64 (default 64).
        external_vcc: Must be True (the chip has no charge pump).
    """

    def __init__(self, connection, width=128, height=64, external_vcc=True):
        self._setup(SpiOledBus(connection), width, height, external_vcc)
