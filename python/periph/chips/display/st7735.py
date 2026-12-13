"""ST7735 colour TFT controller driver (up to 132 x 162, 4-wire SPI).

See specs/display/st7735.md. Built on the shared MIPI DCS base
(mipi_dcs_tft.py).
"""

from .mipi_dcs_tft import MipiTftFullOps, MipiTftMinimal

# preset: (width, height, ram_width, ram_height, x_offset, y_offset, bgr, invert)
_PANELS = {
    'green_128x160': (128, 160, 132, 162, 2, 1, True, False),
    'red_128x160': (128, 160, 128, 160, 0, 0, True, False),
    'black_128x160': (128, 160, 128, 160, 0, 0, False, False),
    'green_128x128': (128, 128, 132, 132, 2, 1, True, False),
    'mini_80x160': (80, 160, 128, 160, 24, 0, False, False),
    'mini_80x160_ips': (80, 160, 132, 162, 26, 1, True, True),
}

# Vendor initialisation: (command, parameters)
_INIT = (
    (0xB1, b'\x01\x2c\x2d'),
    (0xB2, b'\x01\x2c\x2d'),
    (0xB3, b'\x01\x2c\x2d\x01\x2c\x2d'),
    (0xB4, b'\x07'),
    (0xC0, b'\xa2\x02\x84'),
    (0xC1, b'\xc5'),
    (0xC2, b'\x0a\x00'),
    (0xC3, b'\x8a\x2a'),
    (0xC4, b'\x8a\xee'),
    (0xC5, b'\x0e'),
    (0xE0, b'\x02\x1c\x07\x12\x37\x32\x29\x2d\x29\x25\x2b\x39\x00\x01\x03\x10'),
    (0xE1, b'\x03\x1d\x07\x06\x2e\x2c\x29\x2d\x2e\x2e\x37\x3f\x00\x00\x02\x10'),
)


class ST7735Minimal(MipiTftMinimal):
    """ST7735 TFT controller — minimal interface.

    Inherits width, height, fill(), fill_rect(), draw_pixel(), blit(),
    display_on(), display_off(), set_backlight() and color565() from
    MipiTftMinimal. Drawing goes straight to display RAM (no framebuffer).

    The connection is a display connection (DisplayConnection, see
    specs/transport_display.md) with ``busy=None``.

    The panel preset describes the module (size, controller RAM, offsets, colour
    order, inversion); each value except the RAM size can be overridden.

    Class attributes:
        GREEN_128X160: 1.8" green tab (default).
        RED_128X160: 1.8" red tab.
        BLACK_128X160: 1.8" black tab.
        GREEN_128X128: 1.44" green tab.
        MINI_80X160: Older 0.96" module.
        MINI_80X160_IPS: 0.96" IPS module.

    Args:
        connection: A DisplayConnection.
        panel: Panel preset, one of the class constants (default GREEN_128X160).
        rotation: 0..3, clockwise quarter turns.
        width: Panel columns in rotation 0; None takes the preset's.
        height: Panel rows in rotation 0; None takes the preset's.
        x_offset: RAM column of the first visible pixel; None takes the preset's,
            or centres a panel of a custom size.
        y_offset: RAM row of the first visible pixel; None as for x_offset.
        invert: Display inversion; None takes the preset's.
        bgr: Panel colour filter is blue-green-red; None takes the preset's.

    Raises:
        ValueError: Unknown preset, the panel does not fit into the controller
            RAM, or rotation is not 0..3.
    """

    GREEN_128X160 = 'green_128x160'
    RED_128X160 = 'red_128x160'
    BLACK_128X160 = 'black_128x160'
    GREEN_128X128 = 'green_128x128'
    MINI_80X160 = 'mini_80x160'
    MINI_80X160_IPS = 'mini_80x160_ips'

    SLPIN_WAIT_MS = 120

    def __init__(self, connection, panel=GREEN_128X160, rotation=0, width=None, height=None,
                 x_offset=None, y_offset=None, invert=None, bgr=None):
        if panel not in _PANELS:
            raise ValueError('unknown panel preset %r' % (panel,))
        p_width, p_height, ram_width, ram_height, p_x, p_y, p_bgr, p_invert = _PANELS[panel]
        width = p_width if width is None else width
        height = p_height if height is None else height
        if width == p_width and height == p_height:
            x_offset = p_x if x_offset is None else x_offset
            y_offset = p_y if y_offset is None else y_offset
        self.RAM_WIDTH = ram_width
        self.RAM_HEIGHT = ram_height
        super().__init__(connection, width, height, x_offset, y_offset, rotation,
                         p_invert if invert is None else invert,
                         p_bgr if bgr is None else bgr)

    def _init_extra(self):
        for command, params in _INIT:
            self._connection.send_command(command, params)


class ST7735Full(MipiTftFullOps, ST7735Minimal):
    """ST7735 TFT controller — full interface.

    Adds the generic MipiTftFullOps operations and the ST7735 frame rate,
    inversion type, voltage and gamma settings. Takes the same arguments as
    ST7735Minimal.
    """

    _FRMCTR1 = 0xB1
    _INVCTR = 0xB4
    _PWCTR1 = 0xC0
    _PWCTR2 = 0xC1
    _VMCTR1 = 0xC5
    _GMCTRP1 = 0xE0
    _GMCTRN1 = 0xE1

    @staticmethod
    def _check(name, value, low, high):
        if not low <= value <= high:
            raise ValueError('%s must be %d..%d' % (name, low, high))

    def _send(self, cmd, *values):
        self._connection.send_command(cmd, bytes(values))

    def set_frame_rate(self, rtna, front=44, back=45):
        """Set the frame rate in normal mode.

        The rate is 850 kHz / ((2 * rtna + 40) * (lines + front + back + 2)).

        Args:
            rtna: 0..15, clocks per line.
            front: Front porch in lines, 1..63.
            back: Back porch in lines, 1..63.

        Raises:
            ValueError: A value is out of range.
        """
        self._check('rtna', rtna, 0, 15)
        self._check('front', front, 1, 63)
        self._check('back', back, 1, 63)
        self._send(self._FRMCTR1, rtna, front, back)

    def set_inversion_control(self, normal, idle, partial):
        """Choose column or dot inversion for the three display modes.

        Args:
            normal: True for column inversion in normal mode, False for dot inversion.
            idle: The same for idle mode.
            partial: The same for partial mode.
        """
        self._send(self._INVCTR, (0x04 if normal else 0) | (0x02 if idle else 0) | (0x01 if partial else 0))

    def set_power_control(self, avdd, vrhp, vrhn):
        """Set the analog supply and grayscale reference levels (PWCTR1).

        AVDD = 4.5 V + 0.1 V * avdd, GVDD = 4.7 V - 0.05 V * vrhp,
        GVCL = -4.7 V + 0.05 V * vrhn.

        Args:
            avdd: 0..7.
            vrhp: 0..31.
            vrhn: 0..31.

        Raises:
            ValueError: A value is out of range.
        """
        self._check('avdd', avdd, 0, 7)
        self._check('vrhp', vrhp, 0, 31)
        self._check('vrhn', vrhn, 0, 31)
        self._send(self._PWCTR1, (avdd << 5) | vrhp, vrhn, 0x84)

    def set_gate_voltage(self, vgh25, vgl, vgh):
        """Set the gate supply levels (PWCTR2).

        Args:
            vgh25: VGH25 code 0..3 (2.1 V to 2.4 V).
            vgl: VGL code 0..3 (-7.5, -10, -12.5, -13 V).
            vgh: VGH multiplier code 0..2.

        Raises:
            ValueError: A code is out of range.
        """
        self._check('vgh25', vgh25, 0, 3)
        self._check('vgl', vgl, 0, 3)
        self._check('vgh', vgh, 0, 2)
        self._send(self._PWCTR2, (vgh25 << 6) | (vgl << 2) | vgh)

    def set_vcom(self, code):
        """Set VCOM = -(0.425 V + 0.025 V * code).

        Args:
            code: 0..63.

        Raises:
            ValueError: code out of range.
        """
        self._check('code', code, 0, 63)
        self._send(self._VMCTR1, code)

    def set_gamma_table(self, positive, negative):
        """Load the positive and negative gamma correction curves.

        Args:
            positive: 16 bytes for GMCTRP1.
            negative: 16 bytes for GMCTRN1.

        Raises:
            ValueError: A table does not hold 16 bytes.
        """
        if len(positive) != 16 or len(negative) != 16:
            raise ValueError('gamma tables must hold 16 bytes')
        self._connection.send_command(self._GMCTRP1, bytes(positive))
        self._connection.send_command(self._GMCTRN1, bytes(negative))
