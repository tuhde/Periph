from periph.chips.display.mono_oled import I2cOledBus, SpiOledBus
from periph.chips.display.ssd1306 import SSD1306Full, SSD1306Minimal

_PUMP_CODES = {7.5: 0x14, 8.5: 0x94, 9.0: 0x95}
_FADE_CODES = {'off': 0x00, 'fade': 0x20, 'blink': 0x30}


def _precharge_code(dclk):
    """Pre-charge nibble of the SSD1315: units of 2 DCLK, 1..15."""
    return min(15, max(1, (dclk + 1) // 2))


class SSD1315Minimal(SSD1306Minimal):
    """SSD1315 128 x 64 OLED controller-driver — minimal interface (I²C).

    A thin subclass of ``SSD1306Minimal``: the chip is command-compatible with the SSD1306, so
    framebuffer, drawing and transport are inherited. The initialization differs in three
    places: a 20 ms wait (t0) before the reset pulse, the pre-charge byte ``0xD9 0x22`` meaning
    4 + 4 DCLK (units of 2 DCLK), and an optional internal IREF (``0xAD``).

    Args:
        connection: I2CConnection at 0x3C or 0x3D (or, for the SPI classes, a DisplayConnection).
        width: Visible columns, 1..128 (default 128).
        height: Rows, a multiple of 8, 16..64 (default 64).
        external_vcc: True when the board supplies VCC (charge pump stays off).
        internal_iref: None keeps the external IREF resistor (reset state), 0 selects the internal
            IREF of 19 µA, 1 the internal IREF of 30 µA.

    Raises:
        ValueError: If width, height or internal_iref is out of range.
    """

    _PRE_RESET_MS = 20

    def __init__(self, connection, width=128, height=64, external_vcc=False, internal_iref=None):
        self._set_iref(internal_iref)
        self._setup(I2cOledBus(connection, self.I2C_CHUNK), width, height, external_vcc)

    def _set_iref(self, internal_iref):
        if internal_iref not in (None, 0, 1):
            raise ValueError('internal_iref must be None, 0 (19 uA) or 1 (30 uA)')
        self._iref = internal_iref

    def _extra_setup(self):
        if self._iref is None:
            return ()
        return (0xAD, 0x30 if self._iref else 0x10)


class SSD1315Full(SSD1306Full):
    """SSD1315 OLED controller-driver — full interface (I²C).

    Extends ``SSD1306Full`` (inherited unchanged: drawing, display control, flip, start line,
    offset, multiplex, clock, COM configuration, addressing mode, scroll area, scroll start /
    stop, raw commands) and overrides what differs on the SSD1315: contrast range, pre-charge
    units, VCOMH mask, charge pump voltages and the two scroll setups (column-windowed). New:
    internal IREF, content scroll, fade / blink and zoom.

    Args:
        connection: I2CConnection at 0x3C or 0x3D.
        width: Visible columns, 1..128 (default 128).
        height: Rows, a multiple of 8, 16..64 (default 64).
        external_vcc: True when the board supplies VCC (charge pump off).
        internal_iref: None (external IREF), 0 (internal 19 µA) or 1 (internal 30 µA).
    """

    _PRE_RESET_MS = 20

    def __init__(self, connection, width=128, height=64, external_vcc=False, internal_iref=None):
        self._set_iref(internal_iref)
        self._setup(I2cOledBus(connection, self.I2C_CHUNK), width, height, external_vcc)

    _set_iref = SSD1315Minimal._set_iref
    _extra_setup = SSD1315Minimal._extra_setup

    def _setup(self, bus, width, height, external_vcc):
        self._com_alternative = height > 32
        super()._setup(bus, width, height, external_vcc)

    def set_contrast(self, value):
        """Set the segment output current (contrast); 0x00 is invalid on this chip and is raised to 1.

        Args:
            value: Contrast, 1..255 (reset 0x7F).
        """
        self._command(self._CMD_CONTRAST, min(255, max(1, value)))

    def set_precharge(self, phase1, phase2):
        """Set the pre-charge phase periods in DCLK (the chip counts units of 2 DCLK; odd values round up).

        Args:
            phase1: DCLKs, 2..30.
            phase2: DCLKs, 2..30 (reset 4 + 4).
        """
        self._command(self._CMD_PRECHARGE, (_precharge_code(phase2) << 4) | _precharge_code(phase1))

    def set_vcomh(self, value):
        """Set the VCOMH deselect level (only bits 5:4 are used).

        Args:
            value: 0x00 (about 0.65 x VCC) .. 0x30; reset 0x20 (about 0.77 x VCC).
        """
        self._command(self._CMD_VCOMH, value & 0x30)

    def set_charge_pump(self, enabled, voltage=7.5):
        """Enable or disable the internal charge pump (takes effect with the display on).

        Send before ``set_display(True)`` / ``wake``. 8.5 V needs VBAT >= 3.6 V, 9.0 V needs VBAT >= 3.8 V.

        Args:
            enabled: True for the internal pump, False to disable it (external VCC).
            voltage: Pump output 7.5, 8.5 or 9.0 V (default 7.5).

        Raises:
            ValueError: If voltage is not one of the three values.
        """
        if voltage not in _PUMP_CODES:
            raise ValueError('voltage must be 7.5, 8.5 or 9.0')
        self._command(self._CMD_CHARGE_PUMP, _PUMP_CODES[voltage] if enabled else 0x10)

    def set_com_config(self, alternative, remap=False):
        """Select the COM pin hardware configuration (see ``SSD1306Full.set_com_config``).

        Zoom needs the alternative configuration; the choice is remembered for ``set_zoom``.

        Args:
            alternative: True for alternative (reset), False for sequential.
            remap: True to enable the COM left / right remap.
        """
        self._com_alternative = bool(alternative)
        super().set_com_config(alternative, remap)

    def set_scroll_horizontal(self, right, start_page, end_page, interval, start_col=0, end_col=127):
        """Set up a continuous horizontal scroll, one column per step (start it with ``scroll_start``).

        Do not call while scrolling is active; call ``scroll_stop`` first.

        Args:
            right: True to scroll right, False for left.
            start_page: First scrolled page, 0..7.
            end_page: Last scrolled page, start_page..7.
            interval: Step interval table index 0..7 = 6, 32, 64, 128, 3, 4, 5, 2 frames.
            start_col: First scrolled column, 0..127.
            end_col: Last scrolled column, start_col..127.
        """
        self._command(0x26 if right else 0x27, 0x00, start_page & 7, interval & 7, end_page & 7,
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

    def set_internal_iref(self, enabled, microamps=19):
        """Select the internal or the external IREF (send with the display off).

        Args:
            enabled: True for the internal IREF, False for the external IREF resistor.
            microamps: Internal IREF value 19 (ISEG max 150 µA) or 30 (240 µA).
        """
        self._command(0xAD, (0x10 if enabled else 0x00) | (0x20 if microamps == 30 else 0x00))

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
        self._command(0x2C if right else 0x2D, 0x00, start_page & 7, 0x01, end_page & 7,
                      start_col & 0x7F, end_col & 0x7F)
        self._sleep_ms(20)

    def set_fade(self, mode, interval=0):
        """Select fade out / blinking of the whole display.

        Args:
            mode: ``"off"`` (restores the RAM output), ``"fade"`` or ``"blink"``.
            interval: 0..15, one fade step takes 8 * (interval + 1) frames.

        Raises:
            ValueError: If mode is not one of the three names.
        """
        if mode not in _FADE_CODES:
            raise ValueError('mode must be off, fade or blink')
        self._command(0x23, _FADE_CODES[mode] | (interval & 0x0F))

    def set_zoom(self, on):
        """Zoom in: rows 0..31 are shown on two display rows each (fills the 64-row panel).

        Args:
            on: True to zoom in, False for the normal display.

        Raises:
            RuntimeError: If the sequential COM configuration is active (zoom needs the alternative one).
        """
        if on and not self._com_alternative:
            raise RuntimeError('zoom needs the alternative COM configuration; call set_com_config(True)')
        self._command(0xD6, 1 if on else 0)


class SSD1315SpiMinimal(SSD1315Minimal):
    """SSD1315 over 4-wire SPI — minimal interface.

    Same as ``SSD1315Minimal``, driven through a ``DisplayConnection`` (CS, D/C, RES optional, no
    BUSY). The chip must be strapped for 4-wire SPI (BS[2:0] = 000). SPI mode 0, up to 10 MHz (4 MHz
    recommended). Every command byte, including arguments, is sent with D/C low.

    Args:
        connection: DisplayConnection (4-wire, D/C required, RES optional, no BUSY).
        width: Visible columns, 1..128 (default 128).
        height: Rows, a multiple of 8, 16..64 (default 64).
        external_vcc: True when the board supplies VCC (charge pump off).
        internal_iref: None (external IREF), 0 (internal 19 µA) or 1 (internal 30 µA).
    """

    def __init__(self, connection, width=128, height=64, external_vcc=False, internal_iref=None):
        self._set_iref(internal_iref)
        self._setup(SpiOledBus(connection), width, height, external_vcc)


class SSD1315SpiFull(SSD1315Full):
    """SSD1315 over 4-wire SPI — full interface (see ``SSD1315Full``).

    Args:
        connection: DisplayConnection (4-wire, D/C required, RES optional, no BUSY).
        width: Visible columns, 1..128 (default 128).
        height: Rows, a multiple of 8, 16..64 (default 64).
        external_vcc: True when the board supplies VCC (charge pump off).
        internal_iref: None (external IREF), 0 (internal 19 µA) or 1 (internal 30 µA).
    """

    def __init__(self, connection, width=128, height=64, external_vcc=False, internal_iref=None):
        self._set_iref(internal_iref)
        self._setup(SpiOledBus(connection), width, height, external_vcc)
