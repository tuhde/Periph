"""GC9A01 round colour TFT controller driver (240 x 240, 4-wire SPI).

See specs/display/gc9a01.md. Built on the shared MIPI DCS base
(mipi_dcs_tft.py).
"""

from .mipi_dcs_tft import MipiTftFullOps, MipiTftMinimal

# Inter-register enable, power, timing and gamma values sent at initialisation,
# in this order. Most registers are undocumented (from Adafruit_GC9A01A).
_INIT = (
    (0xEF, b''), (0xEB, b'\x14'), (0xFE, b''), (0xEF, b''), (0xEB, b'\x14'),
    (0x84, b'\x40'), (0x85, b'\xff'), (0x86, b'\xff'), (0x87, b'\xff'),
    (0x88, b'\x0a'), (0x89, b'\x21'), (0x8A, b'\x00'), (0x8B, b'\x80'),
    (0x8C, b'\x01'), (0x8D, b'\x01'), (0x8E, b'\xff'), (0x8F, b'\xff'),
    (0xB6, b'\x00\x00'),
    (0x90, b'\x08\x08\x08\x08'), (0xBD, b'\x06'), (0xBC, b'\x00'),
    (0xFF, b'\x60\x01\x04'),
    (0xC3, b'\x13'), (0xC4, b'\x13'), (0xC9, b'\x22'),          # grayscale voltages
    (0xBE, b'\x11'), (0xE1, b'\x10\x0e'), (0xDF, b'\x21\x0c\x02'),
    (0xF0, b'\x45\x09\x08\x08\x26\x2a'),                       # gamma 1
    (0xF1, b'\x43\x70\x72\x36\x37\x6f'),                       # gamma 2
    (0xF2, b'\x45\x09\x08\x08\x26\x2a'),                       # gamma 3
    (0xF3, b'\x43\x70\x72\x36\x37\x6f'),                       # gamma 4
    (0xED, b'\x1b\x0b'), (0xAE, b'\x77'), (0xCD, b'\x63'),
    (0xE8, b'\x34'),                                           # 4-dot inversion
    (0x62, b'\x18\x0d\x71\xed\x70\x70\x18\x0f\x71\xef\x70\x70'),
    (0x63, b'\x18\x11\x71\xf1\x70\x70\x18\x13\x71\xf3\x70\x70'),
    (0x64, b'\x28\x29\xf1\x01\xf1\x00\x07'),
    (0x66, b'\x3c\x00\xcd\x67\x45\x45\x10\x00\x00\x00'),
    (0x67, b'\x00\x3c\x00\x00\x00\x01\x54\x10\x32\x98'),
    (0x74, b'\x10\x85\x80\x00\x00\x4e\x00'),
    (0x98, b'\x3e\x07'),
)


class GC9A01Minimal(MipiTftMinimal):
    """GC9A01 TFT controller — minimal interface.

    Inherits width, height, fill(), fill_rect(), draw_pixel(), blit(),
    display_on(), display_off(), set_backlight() and color565() from
    MipiTftMinimal. Drawing goes straight to display RAM (no framebuffer).

    The connection is a display connection (DisplayConnection, see
    specs/transport_display.md) with ``busy=None``. The frame memory is a
    240 x 240 square; on the round modules the corners are not visible and the
    driver does not clip to the circle.

    Args:
        connection: A DisplayConnection.
        rotation: 0..3, clockwise quarter turns.
        mirror_x: Flip the column direction (default True, needed by the common
            modules).
        invert: Display inversion (default True, IPS panel).
        bgr: Panel colour filter is blue-green-red.

    Raises:
        ValueError: rotation is not 0..3.
    """

    RAM_WIDTH = 240
    RAM_HEIGHT = 240
    SWRESET_WAIT_MS = 150
    SLPIN_WAIT_MS = 120          # SLPOUT may not follow SLPIN sooner

    def __init__(self, connection, rotation=0, mirror_x=True, invert=True, bgr=True):
        super().__init__(connection, 240, 240, 0, 0, rotation, invert, bgr, mirror_x)

    def _init_extra(self):
        for cmd, params in _INIT:
            self._connection.send_command(cmd, params)


class GC9A01Full(MipiTftFullOps, GC9A01Minimal):
    """GC9A01 TFT controller — full interface.

    Adds the generic MipiTftFullOps operations and the GC9A01 brightness, dot
    inversion, voltage and gamma settings. set_gamma_curve() is not supported.
    Takes the same arguments as GC9A01Minimal.
    """

    _WRDISBV = 0x51
    _WRCTRLD = 0x53
    _PWCTR2 = 0xC3
    _PWCTR3 = 0xC4
    _PWCTR4 = 0xC9
    _INVCTR = 0xE8
    _GAMMA1 = 0xF0
    _GAMMA2 = 0xF1
    _GAMMA3 = 0xF2
    _GAMMA4 = 0xF3

    _DOT_INVERSION = {0: 0, 1: 1, 2: 2, 4: 3, 8: 4}

    @staticmethod
    def _check(name, value, low, high):
        if not low <= value <= high:
            raise ValueError('%s must be %d..%d' % (name, low, high))

    def _send(self, cmd, *values):
        self._connection.send_command(cmd, bytes(values))

    def set_gamma_curve(self, curve):
        """Not supported: the GC9A01 has no predefined gamma curves.

        Args:
            curve: Ignored.

        Raises:
            ValueError: Always.
        """
        raise ValueError('the GC9A01 has no gamma curves; use set_gamma_table()')

    def set_brightness(self, value):
        """Set the display brightness (LEDPWM pin) and enable brightness control.

        Only visible if the module drives its backlight from LEDPWM.

        Args:
            value: 0..255.

        Raises:
            ValueError: value out of range.
        """
        self._check('value', value, 0, 255)
        self._send(self._WRDISBV, value)
        self._send(self._WRCTRLD, 0x24)

    def set_dot_inversion(self, dots):
        """Select the panel drive inversion scheme.

        This is the drive scheme, not the picture inversion of set_inversion().

        Args:
            dots: 0 column inversion, or 1, 2, 4 or 8 dot inversion.

        Raises:
            ValueError: dots is not 0, 1, 2, 4 or 8.
        """
        if dots not in self._DOT_INVERSION:
            raise ValueError('dots must be 0, 1, 2, 4 or 8')
        self._send(self._INVCTR, (self._DOT_INVERSION[dots] << 4) | 0x04)

    def set_power_control(self, vreg1a, vreg1b, vrh):
        """Set the grayscale reference voltages (0xC3, 0xC4, 0xC9).

        Args:
            vreg1a: 0..127, VREG1A code.
            vreg1b: 0..127, VREG1B code.
            vrh: 0..63.

        Raises:
            ValueError: A value is out of range.
        """
        self._check('vreg1a', vreg1a, 0, 127)
        self._check('vreg1b', vreg1b, 0, 127)
        self._check('vrh', vrh, 0, 63)
        self._send(self._PWCTR2, vreg1a)
        self._send(self._PWCTR3, vreg1b)
        self._send(self._PWCTR4, vrh)

    def set_gamma_table(self, positive, negative):
        """Load the positive and negative gamma curves.

        Args:
            positive: 12 bytes, sent as SET_GAMMA3 and SET_GAMMA4.
            negative: 12 bytes, sent as SET_GAMMA1 and SET_GAMMA2.

        Raises:
            ValueError: A table does not hold 12 bytes.
        """
        if len(positive) != 12 or len(negative) != 12:
            raise ValueError('gamma tables must hold 12 bytes')
        c = self._connection
        c.send_command(self._GAMMA3, bytes(positive[:6]))
        c.send_command(self._GAMMA4, bytes(positive[6:]))
        c.send_command(self._GAMMA1, bytes(negative[:6]))
        c.send_command(self._GAMMA2, bytes(negative[6:]))
