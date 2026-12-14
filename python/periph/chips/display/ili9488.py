"""ILI9488 colour TFT controller driver (320 x 480, 4-wire SPI).

See specs/display/ili9488.md. Built on the shared MIPI DCS base
(mipi_dcs_tft.py). Over SPI the chip only takes 18-bit pixels: the API stays
RGB565 and the display connection converts to three bytes per pixel.
"""

from .mipi_dcs_tft import MipiTftFullOps, MipiTftMinimal

# Panel, power and gamma values sent at initialisation, in this order.
_INIT = (
    (0xE0, b'\x00\x03\x09\x08\x16\x0a\x3f\x78\x4c\x09\x0a\x08\x16\x1a\x0f'),  # PGAMCTRL
    (0xE1, b'\x00\x16\x19\x03\x0f\x05\x32\x45\x46\x04\x0e\x0d\x35\x37\x0f'),  # NGAMCTRL
    (0xC0, b'\x17\x15'),                # PWCTRL1
    (0xC1, b'\x41'),                    # PWCTRL2
    (0xC5, b'\x00\x12\x80'),            # VMCTRL
    (0xB0, b'\x00'),                    # IFMODE
    (0xB1, b'\xa0'),                    # FRMCTR1
    (0xB4, b'\x02'),                    # INVTR
    (0xB6, b'\x02\x02\x3b'),            # DISCTRL
    (0xB7, b'\xc6'),                    # ETMOD
    (0xF7, b'\xa9\x51\x2c\x82'),        # Adjust control 3
)


class ILI9488Minimal(MipiTftMinimal):
    """ILI9488 TFT controller — minimal interface.

    Inherits width, height, fill(), fill_rect(), draw_pixel(), blit(),
    display_on(), display_off(), set_backlight() and color565() from
    MipiTftMinimal. Drawing goes straight to display RAM (no framebuffer).

    The connection is a display connection (DisplayConnection, see
    specs/transport_display.md) with ``busy=None``. The panel is fixed at
    320 x 480 pixels.

    Args:
        connection: A DisplayConnection.
        rotation: 0..3, clockwise quarter turns.
        mirror_x: Flip the column direction (default True, needed by the common
            modules).
        invert: Display inversion (default False; IPS modules need True).
        bgr: Panel colour filter is blue-green-red.

    Raises:
        ValueError: rotation is not 0..3.
    """

    RAM_WIDTH = 320
    RAM_HEIGHT = 480
    PIXEL_FORMAT = 1             # PixelFormat.RGB666
    COLMOD = 0x66
    SLPIN_WAIT_MS = 120          # SLPOUT may not follow SLPIN sooner

    def __init__(self, connection, rotation=0, mirror_x=True, invert=False, bgr=True):
        super().__init__(connection, 320, 480, 0, 0, rotation, invert, bgr, mirror_x)

    def _init_extra(self):
        for cmd, params in _INIT:
            self._connection.send_command(cmd, params)


class ILI9488Full(MipiTftFullOps, ILI9488Minimal):
    """ILI9488 TFT controller — full interface.

    Adds the generic MipiTftFullOps operations and the ILI9488 brightness, frame
    rate, inversion, voltage and gamma settings. set_gamma_curve() is not
    supported. Takes the same arguments as ILI9488Minimal.
    """

    _WRDISBV = 0x51
    _WRCTRLD = 0x53
    _WRCABC = 0x55
    _FRMCTR1 = 0xB1
    _INVTR = 0xB4
    _PWCTRL1 = 0xC0
    _PWCTRL2 = 0xC1
    _VMCTRL = 0xC5
    _PGAMCTRL = 0xE0
    _NGAMCTRL = 0xE1

    @staticmethod
    def _check(name, value, low, high):
        if not low <= value <= high:
            raise ValueError('%s must be %d..%d' % (name, low, high))

    def _send(self, cmd, *values):
        self._connection.send_command(cmd, bytes(values))

    def set_gamma_curve(self, curve):
        """Not supported: the ILI9488 has no predefined gamma curves.

        Args:
            curve: Ignored.

        Raises:
            ValueError: Always.
        """
        raise ValueError('the ILI9488 has no gamma curves; use set_gamma_table()')

    def set_brightness(self, value):
        """Set the display brightness (PWM output) and enable brightness control.

        Only visible if the module drives its backlight from the chip's PWM output.

        Args:
            value: 0..255.

        Raises:
            ValueError: value out of range.
        """
        self._check('value', value, 0, 255)
        self._send(self._WRDISBV, value)
        self._send(self._WRCTRLD, 0x24)

    def set_content_adaptive(self, mode):
        """Set content-adaptive brightness control.

        Args:
            mode: 0 off, 1 user interface, 2 still picture, 3 moving image.

        Raises:
            ValueError: mode out of range.
        """
        self._check('mode', mode, 0, 3)
        self._send(self._WRCABC, mode)

    def set_frame_rate(self, frs=10, diva=0, rtna=17):
        """Set the frame rate in normal mode.

        The defaults give the initialisation rate of 60.76 Hz.

        Args:
            frs: Frame rate step, 0..15.
            diva: Clock divider exponent, 0..3.
            rtna: Clocks per line, 16..31.

        Raises:
            ValueError: A value is out of range.
        """
        self._check('frs', frs, 0, 15)
        self._check('diva', diva, 0, 3)
        self._check('rtna', rtna, 16, 31)
        self._send(self._FRMCTR1, (frs << 4) | diva, rtna)

    def set_dot_inversion(self, dots):
        """Select the panel drive inversion scheme.

        This is the drive scheme, not the picture inversion of set_inversion().

        Args:
            dots: 0 column inversion, 1 or 2 dot inversion.

        Raises:
            ValueError: dots out of range.
        """
        self._check('dots', dots, 0, 2)
        self._send(self._INVTR, dots)

    def set_power_control(self, vrh1, vrh2, bt):
        """Set the gamma reference voltages and the step-up factors.

        Args:
            vrh1: 1..31, positive gamma reference voltage step.
            vrh2: 1..31, negative gamma reference voltage step.
            bt: 0, 1 or 3..7, step-up factor setting.

        Raises:
            ValueError: A value is out of range.
        """
        self._check('vrh1', vrh1, 1, 31)
        self._check('vrh2', vrh2, 1, 31)
        if bt not in (0, 1, 3, 4, 5, 6, 7):
            raise ValueError('bt must be 0, 1 or 3..7')
        self._send(self._PWCTRL1, vrh1, vrh2)
        self._send(self._PWCTRL2, 0x40 | bt)

    def set_vcom(self, vcm):
        """Set the VCOM level.

        VCOM = -2 V + 0.015625 V * vcm.

        Args:
            vcm: 0..128.

        Raises:
            ValueError: vcm out of range.
        """
        self._check('vcm', vcm, 0, 128)
        self._send(self._VMCTRL, 0x00, vcm, 0x80)

    def set_gamma_table(self, positive, negative):
        """Load the positive and negative gamma curves.

        Args:
            positive: 15 bytes for PGAMCTRL.
            negative: 15 bytes for NGAMCTRL.

        Raises:
            ValueError: A table does not hold 15 bytes.
        """
        if len(positive) != 15 or len(negative) != 15:
            raise ValueError('gamma tables must hold 15 bytes')
        self._connection.send_command(self._PGAMCTRL, bytes(positive))
        self._connection.send_command(self._NGAMCTRL, bytes(negative))
