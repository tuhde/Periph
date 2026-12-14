"""UC1701x and NT7534 monochrome dot-matrix LCD controller-drivers (4-wire SPI).

``UC1701Minimal`` / ``UC1701Full`` drive an UltraChip UC1701x (e.g. the EA DOGS102),
``NT7534Minimal`` / ``NT7534Full`` a Novatek NT7534. Both use the ST7565 command set, so the
framebuffer, display RAM handling and most methods come from the ``st7565`` module. The chips
differ in the regulation ratios, the reset wait, the temperature compensation command (UC1701x
only) and N-line inversion (NT7534 only).
"""

from .mono_oled import SpiOledBus
from .st7565 import _ST756xCore, _ST756xFullCore


class UC1701Minimal(_ST756xCore):
    """UC1701x 132 x 65 LCD controller-driver — minimal interface (4-wire SPI).

    Drives a monochrome LCD (by default the 102 x 64 EA DOGS102) through a ``DisplayConnection``.
    All drawing goes into a framebuffer of ``width * height / 8`` bytes (page-major, bit 0 = top
    pixel of the page); ``show`` sends it page by page to the display RAM. The chip cannot be
    read, so initialization cannot detect a missing display.

    The LCD drive voltage is V = K[resistor_ratio] * (1 - (63 - contrast) / 162) * 1.68 V with
    K = 3.77 .. 8.14. It must stay under 11.5 V, so ratio 5 allows contrast up to 62, ratio 6 up
    to 48 and ratio 7 up to 37. A 128 x 64 module needs at least ``width=128`` and a matching
    ``column_offset`` (commonly 0, unverified).

    Args:
        connection: DisplayConnection (4-wire, D/C = CD, RES = RST, no BUSY), SPI mode 0.
        width: Visible columns, 1..132 (default 102).
        height: Rows, a multiple of 8 and at most 64 (default 64).
        column_offset: First SEG output wired to the panel (default 30).
        bias: LCD bias, 7 (1/7) or 9 (1/9, default).
        resistor_ratio: Regulator resistor ratio code 0..7 (default 7).
        contrast: Electronic volume 0..63 (default 16).
        seg_reverse: Reverse the SEG direction (default True).
        com_reverse: Reverse the COM direction (default False).

    Raises:
        ValueError: If an argument is out of range or ratio and contrast exceed the VLCD limit.
    """

    _RESET_WAIT_MS = 120
    _REFRESH_WAIT_MS = 10

    _CMD_APC0 = 0xFA          # + TC << 7 | 0x10 | WA
    _CONTRAST_LIMIT = {5: 62, 6: 48, 7: 37}

    def __init__(self, connection, width=102, height=64, column_offset=30, bias=9, resistor_ratio=7,
                 contrast=16, seg_reverse=True, com_reverse=False):
        self._apc0 = 0x90
        self._setup(SpiOledBus(connection), width, height, column_offset, bias,
                    self._check_ratio_code(resistor_ratio), contrast, seg_reverse, com_reverse)

    @staticmethod
    def _check_ratio_code(ratio):
        if ratio not in range(8):
            raise ValueError('resistor_ratio must be 0..7')
        return ratio

    def _check_drive(self, ratio_code, contrast):
        limit = self._CONTRAST_LIMIT.get(ratio_code, 63)
        if contrast > limit:
            raise ValueError('contrast must be at most {} at resistor ratio {} (VLCD limit)'.format(limit, ratio_code))

    def _drive_commands(self):
        return super()._drive_commands() + (self._CMD_APC0, self._apc0)


class _ResistorRatioMixin:
    """``set_resistor_ratio`` of the UC1701 and NT7534 Full classes."""

    def set_resistor_ratio(self, ratio):
        """Set the voltage regulator resistor ratio (coarse contrast).

        Args:
            ratio: Ratio code 0..7. The resulting ratio differs between the chips.

        Raises:
            ValueError: If ratio is out of range, or (UC1701) if the current contrast exceeds the
                VLCD limit of the new ratio.
        """
        if ratio not in range(8):
            raise ValueError('resistor_ratio must be 0..7')
        self._check_drive(ratio, self._contrast)
        self._rr = ratio
        self._command(self._CMD_RATIO | ratio)


class UC1701Full(_ResistorRatioMixin, _ST756xFullCore, UC1701Minimal):
    """UC1701x LCD controller-driver — full interface (4-wire SPI).

    Extends UC1701Minimal with drawing primitives, the icon line, contrast and drive settings,
    temperature compensation, power control, sleep, invert, all-on test, flip, hardware scroll,
    periodic refresh and raw commands. Constructor arguments are those of ``UC1701Minimal``.

    ``sleep`` enters power save, as on the other family members. Before cutting power, call
    ``send_command(0xE2)`` and wait 3 ms so the LCD capacitors discharge.
    """

    def set_temp_compensation(self, percent_per_c):
        """Set the temperature compensation of the LCD voltage.

        Args:
            percent_per_c: -0.05 or -0.11 (percent per degree Celsius).

        Raises:
            ValueError: If the value is neither -0.05 nor -0.11.
        """
        if percent_per_c not in (-0.05, -0.11):
            raise ValueError('percent_per_c must be -0.05 or -0.11')
        self._apc0 = 0x90 if percent_per_c == -0.11 else 0x10
        self._command(self._CMD_APC0, self._apc0)


class NT7534Minimal(_ST756xCore):
    """NT7534 132 x 65 LCD controller-driver — minimal interface (4-wire SPI).

    Drives a monochrome LCD (by default 128 x 64) through a ``DisplayConnection``. All drawing
    goes into a framebuffer of ``width * height / 8`` bytes; ``show`` sends it page by page. The
    chip cannot be read, so initialization cannot detect a missing display.

    The LCD drive voltage is V = K[resistor_ratio] * (1 - (63 - contrast) / 162) * 2.1 V with
    K = 3.0 .. 6.0 (codes 0..6) and 6.4 (code 7). The booster multiplication is set by the module
    wiring. The default geometry and orientation are not verified on a module.

    Args:
        connection: DisplayConnection (4-wire, D/C = A0, RES = RES, no BUSY), SPI mode 0.
        width: Visible columns, 1..132 (default 128).
        height: Rows, a multiple of 8 and at most 64 (default 64).
        column_offset: First SEG output wired to the panel (default 0).
        bias: LCD bias, 7 (1/7) or 9 (1/9, default).
        resistor_ratio: Regulator resistor ratio code 0..7 (default 4).
        contrast: Electronic volume 0..63 (default 32).
        seg_reverse: Reverse the SEG direction (default False).
        com_reverse: Reverse the COM direction (default True).

    Raises:
        ValueError: If an argument is out of range.
    """

    _REFRESH_WAIT_MS = 10

    def __init__(self, connection, width=128, height=64, column_offset=0, bias=9, resistor_ratio=4,
                 contrast=32, seg_reverse=False, com_reverse=True):
        if resistor_ratio not in range(8):
            raise ValueError('resistor_ratio must be 0..7')
        self._n_line = 0
        self._setup(SpiOledBus(connection), width, height, column_offset, bias, resistor_ratio,
                    contrast, seg_reverse, com_reverse)

    def _refresh_extra(self):
        if self._n_line:
            self._command(0x85, self._n_line - 1)


class NT7534Full(_ResistorRatioMixin, _ST756xFullCore, NT7534Minimal):
    """NT7534 LCD controller-driver — full interface (4-wire SPI).

    Extends NT7534Minimal with the methods of ``ST7565Full`` (without booster and float
    regulation ratio), ``set_resistor_ratio`` and ``set_n_line``. Constructor arguments are those
    of ``NT7534Minimal``.
    """

    def set_n_line(self, lines):
        """Set N-line inversion.

        Args:
            lines: 1..32 lines, or 0 to go back to frame inversion.

        Raises:
            ValueError: If lines is out of range.
        """
        if not 0 <= lines <= 32:
            raise ValueError('lines must be 0..32')
        self._n_line = lines
        if lines:
            self._command(0x85, lines - 1)
        else:
            self._command(0x84)
