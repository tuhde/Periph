"""ST7789 colour TFT controller driver (up to 240 x 320, 4-wire SPI).

See specs/display/st7789.md. Built on the shared MIPI DCS base
(mipi_dcs_tft.py).
"""

from .mipi_dcs_tft import MipiTftFullOps, MipiTftMinimal


class ST7789Minimal(MipiTftMinimal):
    """ST7789 TFT controller — minimal interface.

    Inherits width, height, fill(), fill_rect(), draw_pixel(), blit(),
    display_on(), display_off(), set_backlight() and color565() from
    MipiTftMinimal. Drawing goes straight to display RAM (no framebuffer).

    The connection is a display connection (DisplayConnection, see
    specs/transport_display.md) with ``busy=None``.

    Args:
        connection: A DisplayConnection.
        width: Panel columns in rotation 0 (default 240).
        height: Panel rows in rotation 0 (default 320).
        x_offset: RAM column of the first visible pixel; None centres the panel.
        y_offset: RAM row of the first visible pixel; None centres the panel
            (0 for the 240 x 240 panel).
        rotation: 0..3, clockwise quarter turns.
        invert: Display inversion (default True, needed by the common IPS modules).
        bgr: Panel colour filter is blue-green-red.

    Raises:
        ValueError: The panel does not fit into 240 x 320, or rotation is not 0..3.
    """

    RAM_WIDTH = 240
    RAM_HEIGHT = 320

    def __init__(self, connection, width=240, height=320, x_offset=None, y_offset=None,
                 rotation=0, invert=True, bgr=False):
        super().__init__(connection, width, height, x_offset, y_offset, rotation, invert, bgr)

    def _default_offsets(self, width, height):
        x, y = super()._default_offsets(width, height)
        if width == 240 and height == 240:
            y = 0
        return x, y


class ST7789Full(MipiTftFullOps, ST7789Minimal):
    """ST7789 TFT controller — full interface.

    Adds the generic MipiTftFullOps operations and the ST7789 brightness, frame
    rate, voltage and gamma settings. Takes the same arguments as ST7789Minimal.
    """

    _WRDISBV = 0x51
    _WRCTRLD = 0x53
    _WRCACE = 0x55
    _PORCTRL = 0xB2
    _GCTRL = 0xB7
    _VCOMS = 0xBB
    _VDVVRHEN = 0xC2
    _VRHS = 0xC3
    _VDVS = 0xC4
    _FRCTRL2 = 0xC6
    _PWCTRL1 = 0xD0
    _PVGAMCTRL = 0xE0
    _NVGAMCTRL = 0xE1

    @staticmethod
    def _check(name, value, low, high):
        if not low <= value <= high:
            raise ValueError('%s must be %d..%d' % (name, low, high))

    def _send(self, cmd, *values):
        self._connection.send_command(cmd, bytes(values))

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

    def set_content_adaptive(self, mode, enhancement=None):
        """Set content-adaptive brightness control and colour enhancement.

        Args:
            mode: 0 off, 1 user interface, 2 still picture, 3 moving image.
            enhancement: Colour enhancement level 0, 1 or 3; None leaves it disabled.

        Raises:
            ValueError: mode or enhancement out of range.
        """
        self._check('mode', mode, 0, 3)
        value = mode
        if enhancement is not None:
            if enhancement not in (0, 1, 3):
                raise ValueError('enhancement must be 0, 1 or 3')
            value |= 0x80 | (enhancement << 4)
        self._send(self._WRCACE, value)

    def set_frame_rate(self, rtn, column_inversion=False):
        """Set the frame rate in normal mode.

        The rate is 10 MHz / ((320 + front + back) * (250 + 16 * rtn)); at the
        default porches 0 gives 119 Hz, 15 gives 60 Hz, 31 gives 39 Hz.

        Args:
            rtn: 0..31.
            column_inversion: True for column inversion, False for dot inversion.

        Raises:
            ValueError: rtn out of range.
        """
        self._check('rtn', rtn, 0, 31)
        self._send(self._FRCTRL2, (0xE0 if column_inversion else 0x00) | rtn)

    def set_porch(self, back, front):
        """Set the back and front porch of normal mode in lines.

        Args:
            back: 1..127.
            front: 1..127.

        Raises:
            ValueError: A porch is out of range.
        """
        self._check('back', back, 1, 127)
        self._check('front', front, 1, 127)
        self._send(self._PORCTRL, back, front, 0x00, 0x33, 0x33)

    def set_gate_voltage(self, vgh, vgl):
        """Set the gate high and low voltage codes (GCTRL).

        Args:
            vgh: 0..7.
            vgl: 0..7.

        Raises:
            ValueError: A code is out of range.
        """
        self._check('vgh', vgh, 0, 7)
        self._check('vgl', vgl, 0, 7)
        self._send(self._GCTRL, (vgh << 4) | vgl)

    def set_vcom(self, code):
        """Set VCOM = 0.1 V + 0.025 V * code.

        Args:
            code: 0..63.

        Raises:
            ValueError: code out of range.
        """
        self._check('code', code, 0, 63)
        self._send(self._VCOMS, code)

    def set_vrh(self, code):
        """Set the grayscale voltage level VRH (from the register).

        Args:
            code: 0..39.

        Raises:
            ValueError: code out of range.
        """
        self._check('code', code, 0, 39)
        self._send(self._VDVVRHEN, 0x01, 0xFF)
        self._send(self._VRHS, code)

    def set_vdv(self, code):
        """Set VDV = 0.025 V * (code - 32) (from the register).

        Args:
            code: 0..63.

        Raises:
            ValueError: code out of range.
        """
        self._check('code', code, 0, 63)
        self._send(self._VDVVRHEN, 0x01, 0xFF)
        self._send(self._VDVS, code)

    def set_power_control(self, avdd, avcl, vds):
        """Set the analog supply levels (PWCTRL1).

        Args:
            avdd: 0..2.
            avcl: 0..2.
            vds: 0..3.

        Raises:
            ValueError: A value is out of range.
        """
        self._check('avdd', avdd, 0, 2)
        self._check('avcl', avcl, 0, 2)
        self._check('vds', vds, 0, 3)
        self._send(self._PWCTRL1, 0xA4, (avdd << 6) | (avcl << 4) | vds)

    def set_gamma_table(self, positive, negative):
        """Load the positive and negative gamma curves.

        Args:
            positive: 14 bytes for PVGAMCTRL.
            negative: 14 bytes for NVGAMCTRL.

        Raises:
            ValueError: A table does not hold 14 bytes.
        """
        if len(positive) != 14 or len(negative) != 14:
            raise ValueError('gamma tables must hold 14 bytes')
        self._connection.send_command(self._PVGAMCTRL, bytes(positive))
        self._connection.send_command(self._NVGAMCTRL, bytes(negative))
