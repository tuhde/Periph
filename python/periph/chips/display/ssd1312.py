from periph.chips.display.mono_oled import I2cOledBus, SpiOledBus
from periph.chips.display.ssd1306 import SSD1306Full, SSD1306Minimal

_PUMP_CODES = {7.5: 0x12, 8.0: 0x52, 9.0: 0x72, 10.0: 0x92}
_ADDR_CODES = {'page': 0x02, 'vertical': 0x01, 'seg_page': 0x09}


def _precharge_code(dclk):
    """Pre-charge nibble of the SSD1312: units of 2 DCLK, 1..15."""
    return min(15, max(1, (dclk + 1) // 2))


class SSD1312Minimal(SSD1306Minimal):
    """SSD1312 128 x 64 OLED controller-driver — minimal interface (I²C).

    A thin subclass of ``SSD1306Minimal``: framebuffer, drawing and transport are inherited. The
    initialization differs: a 20 ms wait (t0) before the reset pulse, the charge pump byte
    ``0x8D 0x12`` (the SSD1306's ``0x14`` is not valid here), ``0xD9 0x22`` in units of 2 DCLK and an
    optional internal IREF (``0xAD``). ``show`` always uses page addressing.

    Args:
        connection: I2CConnection at 0x3C or 0x3D (or, for the SPI classes, a DisplayConnection).
        width: Visible columns, 1..128 (default 128).
        height: Rows, a multiple of 8, 16..64 (default 64).
        external_vcc: True when the board supplies VCC (charge pump stays off).
        internal_iref: True to select the internal IREF (``0xAD 0x50``), False for the external IREF.

    Raises:
        ValueError: If width or height is out of range.
    """

    _PUMP_ON = 0x12
    _PRE_RESET_MS = 20

    def __init__(self, connection, width=128, height=64, external_vcc=False, internal_iref=False):
        self._iref = bool(internal_iref)
        self._setup(I2cOledBus(connection, self.I2C_CHUNK), width, height, external_vcc)

    def _extra_setup(self):
        return (0xAD, 0x50) if self._iref else ()


class SSD1312Full(SSD1306Full):
    """SSD1312 OLED controller-driver — full interface (I²C).

    Extends ``SSD1306Full`` (inherited unchanged: drawing, display control, flip, start line,
    offset, multiplex, clock, raw commands) and overrides what differs on the SSD1312: contrast
    range, pre-charge units, VCOMH mask, charge pump voltages, the SEG pin configuration
    (``set_com_config``) and the addressing modes. The scrolling commands are not documented for
    this chip: the scroll methods raise. New: internal IREF and command lock.

    Args:
        connection: I2CConnection at 0x3C or 0x3D.
        width: Visible columns, 1..128 (default 128).
        height: Rows, a multiple of 8, 16..64 (default 64).
        external_vcc: True when the board supplies VCC (charge pump off).
        internal_iref: True to select the internal IREF at initialization.
    """

    _PUMP_ON = 0x12
    _PRE_RESET_MS = 20

    def __init__(self, connection, width=128, height=64, external_vcc=False, internal_iref=False):
        self._iref = bool(internal_iref)
        self._setup(I2cOledBus(connection, self.I2C_CHUNK), width, height, external_vcc)

    _extra_setup = SSD1312Minimal._extra_setup

    def _check_ram_access(self):
        if self._mode == 'seg_page':
            raise RuntimeError('seg_page addressing is for raw data only; call set_addressing_mode("page") first')
        super()._check_ram_access()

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

        Send before ``set_display(True)`` / ``wake``. The higher voltages have less load capability.

        Args:
            enabled: True for the internal pump, False to disable it (external VCC).
            voltage: Pump output 7.5, 8.0, 9.0 or 10.0 V (default 7.5).

        Raises:
            ValueError: If voltage is not one of the four values.
        """
        if voltage not in _PUMP_CODES:
            raise ValueError('voltage must be 7.5, 8.0, 9.0 or 10.0')
        self._command(self._CMD_CHARGE_PUMP, _PUMP_CODES[voltage] if enabled else 0x10)

    def set_com_config(self, alternative=True, swap=False):
        """Select the SEG pin hardware configuration (``0xDA``; the name is kept for API compatibility).

        Args:
            alternative: True for odd / even (reset), False for sequential.
            swap: True to swap SEG left / right.
        """
        self._command(self._CMD_COM, (0x10 if alternative else 0) | (0x20 if swap else 0))

    def set_addressing_mode(self, mode):
        """Select the RAM addressing mode.

        ``"vertical"`` is COM-Page H-mode (``show`` then uses the vertical procedure). ``"seg_page"`` is
        SEG-Page H-mode for raw data only (``show`` raises until ``"page"`` is selected again).

        Args:
            mode: ``"page"`` (reset default), ``"vertical"`` or ``"seg_page"``.

        Raises:
            ValueError: If mode is ``"horizontal"`` (not defined on this chip) or unknown.
        """
        if mode not in _ADDR_CODES:
            raise ValueError('mode must be page, vertical or seg_page (horizontal is not defined on the SSD1312)')
        self._mode = mode
        self._command(self._CMD_ADDR_MODE, _ADDR_CODES[mode])

    def set_scroll_horizontal(self, right, start_page, end_page, interval):
        """Not supported: the scrolling commands are not documented for the SSD1312.

        Raises:
            NotImplementedError: Always.
        """
        raise NotImplementedError('scrolling is not documented for the SSD1312')

    def set_scroll_vertical(self, right, start_page, end_page, interval, rows):
        """Not supported (see ``set_scroll_horizontal``).

        Raises:
            NotImplementedError: Always.
        """
        raise NotImplementedError('scrolling is not documented for the SSD1312')

    def set_scroll_area(self, top_fixed, scroll_rows):
        """Not supported (see ``set_scroll_horizontal``).

        Raises:
            NotImplementedError: Always.
        """
        raise NotImplementedError('scrolling is not documented for the SSD1312')

    def scroll_start(self):
        """Not supported (see ``set_scroll_horizontal``).

        Raises:
            NotImplementedError: Always.
        """
        raise NotImplementedError('scrolling is not documented for the SSD1312')

    def scroll_stop(self):
        """Not supported (see ``set_scroll_horizontal``).

        Raises:
            NotImplementedError: Always.
        """
        raise NotImplementedError('scrolling is not documented for the SSD1312')

    def set_internal_iref(self, enabled):
        """Select the internal or the external IREF (send with the display off).

        Args:
            enabled: True for the internal IREF (0xAD 0x50), False for the external IREF (0xAD 0x40).
        """
        self._command(0xAD, 0x50 if enabled else 0x40)

    def set_command_lock(self, lock):
        """Lock or unlock the command interface.

        While locked the chip ignores every command and RAM access except the unlock (0xFD 0x12).

        Args:
            lock: True to lock (0x16), False to unlock (0x12).
        """
        self._command(0xFD, 0x16 if lock else 0x12)


class SSD1312SpiMinimal(SSD1312Minimal):
    """SSD1312 over 4-wire SPI — minimal interface.

    Same as ``SSD1312Minimal``, driven through a ``DisplayConnection`` (CS, D/C, RES optional, no
    BUSY). The chip must be strapped for 4-wire SPI (BS[2:0] = 000). SPI mode 0, up to 20 MHz
    (4 MHz recommended). Every command byte, including arguments, is sent with D/C low.

    Args:
        connection: DisplayConnection (4-wire, D/C required, RES optional, no BUSY).
        width: Visible columns, 1..128 (default 128).
        height: Rows, a multiple of 8, 16..64 (default 64).
        external_vcc: True when the board supplies VCC (charge pump off).
        internal_iref: True to select the internal IREF at initialization.
    """

    def __init__(self, connection, width=128, height=64, external_vcc=False, internal_iref=False):
        self._iref = bool(internal_iref)
        self._setup(SpiOledBus(connection), width, height, external_vcc)


class SSD1312SpiFull(SSD1312Full):
    """SSD1312 over 4-wire SPI — full interface (see ``SSD1312Full``).

    Args:
        connection: DisplayConnection (4-wire, D/C required, RES optional, no BUSY).
        width: Visible columns, 1..128 (default 128).
        height: Rows, a multiple of 8, 16..64 (default 64).
        external_vcc: True when the board supplies VCC (charge pump off).
        internal_iref: True to select the internal IREF at initialization.
    """

    def __init__(self, connection, width=128, height=64, external_vcc=False, internal_iref=False):
        self._iref = bool(internal_iref)
        self._setup(SpiOledBus(connection), width, height, external_vcc)
