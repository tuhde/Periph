from .uc8176 import UC8176Full, UC8176Minimal


class IL0398Minimal(UC8176Minimal):
    """IL0398 black/white e-paper controller — minimal interface.

    Drives a 400 x 300 (up to 400 source x 300 gate) black/white
    electrophoretic panel (candidate module: Waveshare 4.2inch e-Paper V1,
    unverified). The IL0398 is the same silicon as the UC8176; the datasheet is
    titled IL0389. The driver keeps the picture in a framebuffer and sends it
    on show(). Every update is the datasheet sequence DTM1 + DTM2 -> PON -> DRF
    -> POF, waiting on BUSY_N after each power/refresh step; show() blocks for
    the whole refresh (no stated duration; not yet measured on a 400 x 300
    panel), which stalls the interpreter on MicroPython and CircuitPython.

    The connection is a display connection (DisplayConnection for MicroPython,
    CircuitPython or Linux, see specs/transport_display.md) that owns CS#, D/C#,
    RES# and BUSY_N. BUSY_N is active low.

    Pixel polarity: black/white mode (PSR.BWR = 1, CDI.DDX = 01): bit 1 = white,
    bit 0 = black. The controller drives a pixel only when its NEW and OLD bits
    differ, so the driver sends OLD = NOT NEW: every pixel is driven to its
    final state and a refresh does not depend on the previous picture. PSR and
    CDI are written explicitly at initialisation instead of relying on the OTP
    defaults.

    Class attributes:
        BLACK, WHITE, RED: Colours (RED is drawn as BLACK in MODE_KW).
        MODE_KW, MODE_KWR: Pixel modes (PSR.BWR bit).

    Args:
        connection: A DisplayConnection (SIMPLEX wiring is enough).
        width: Pixels per row, a multiple of 8, 8..400.
        height: Rows, 1..300.
        busy_timeout_ms: Limit for every BUSY_N wait in milliseconds, or None
            for no limit. The default of 30 s is a driver choice, not a datasheet value.

    Raises:
        ValueError: If width or height is out of range.
        TimeoutError: If BUSY_N does not go high during initialisation.
    """

    _NAME = 'IL0398'


class IL0398Full(UC8176Full, IL0398Minimal):
    """IL0398 black/white/red e-paper controller — full interface.

    Extends IL0398Minimal with drawing helpers, partial-window updates, pixel
    mode / scan direction, power and VCOM settings, frame rate, user LUTs and
    the read commands (status, temperature, revision, VCOM, low power, OTP).

    Register layouts follow the IL0389 datasheet; see specs/display/il0398.md. The
    read_* methods need a half-duplex wire mode (the controller drives the
    shared DIN/DOUT line); with a SIMPLEX connection they raise RuntimeError.

    Args:
        connection: A DisplayConnection.
        width: Pixels per row, a multiple of 8, 8..400.
        height: Rows, 1..300.
        busy_timeout_ms: Limit for every BUSY_N wait in milliseconds, or None.
    """
