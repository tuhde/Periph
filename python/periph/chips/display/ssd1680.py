from .ssd1681 import SSD1681Full, SSD1681Minimal


class SSD1680Minimal(SSD1681Minimal):
    """SSD1680 black/white/red e-paper controller — minimal interface.

    Drives an electrophoretic panel of up to 176 source x 296 gate outputs.
    The driver keeps the picture in framebuffers and sends it on show(), which
    writes both RAM planes and runs a full update (0x22 + 0x20) with the OTP
    waveform. show() blocks for the whole refresh (several seconds, about 15 s
    for three-colour panels), which stalls the interpreter on MicroPython and
    CircuitPython.

    The connection is a display connection (DisplayConnection for MicroPython,
    CircuitPython or Linux, see specs/transport_display.md) in SIMPLEX wiring
    that owns CS#, D/C#, RES# and BUSY; RES# and BUSY must be wired. BUSY is
    active high. Build it with reset_pulse_us >= 10000. Every command is sent
    with hold_cs=True, so CS# stays low over the command and its parameters
    where the connection drives CS# itself.

    Class attributes:
        BLACK, WHITE, RED: Colours.
        MODE_COLOR, MODE_BW: Update modes (three-colour or black/white).

    Args:
        connection: A DisplayConnection.
        width: Pixels per row, a multiple of 8, 8..176.
        height: Rows, 1..296 (264 for the 2.7inch e-Paper (B) V2).
        busy_timeout_ms: Limit for every BUSY wait in milliseconds, or None for
            no limit.

    Raises:
        ValueError: If width or height is out of range.
        TimeoutError: If BUSY does not go low during initialisation.
        MemoryError: If the framebuffer cannot be allocated.
    """

    _NAME = 'SSD1680'

    MAX_WIDTH = 176
    MAX_HEIGHT = 296

    _CMD_UPDATE_CTRL1 = 0x21

    def __init__(self, connection, width=176, height=296, busy_timeout_ms=30000):
        super().__init__(connection, width, height, busy_timeout_ms)


class SSD1680Full(SSD1681Full, SSD1680Minimal):
    """SSD1680 black/white/red e-paper controller — full interface.

    Extends SSD1680Minimal with drawing helpers, RAM-window updates, update
    mode, mirroring and gate scan order, gate/source/VCOM voltages, border,
    soft start, temperature sensor, a user waveform and a raw command.

    Args:
        connection: A DisplayConnection.
        width: Pixels per row, a multiple of 8, 8..176.
        height: Rows, 1..296.
        busy_timeout_ms: Limit for every BUSY wait in milliseconds, or None.
    """

    def set_source_output_mode(self, narrow):
        """Select the source output range (display update control 1).

        Args:
            narrow: False for S0..S175, True for S8..S167.
        """
        self._command(self._CMD_UPDATE_CTRL1, bytes((0x00, 0x80 if narrow else 0x00)))
