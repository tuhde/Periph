"""ILI9341 colour TFT controller driver (240 x 320, 4-wire SPI).

See specs/display/ili9341.md. Built on the shared MIPI DCS base
(mipi_dcs_tft.py).
"""

from .mipi_dcs_tft import MipiTftFullOps, MipiTftMinimal

# Power, timing, pump and gamma values sent at initialisation, in this order.
_INIT = (
    (0xCF, b'\x00\xc1\x30'),                # power control B
    (0xED, b'\x64\x03\x12\x81'),            # power-on sequence
    (0xE8, b'\x85\x00\x78'),                # driver timing A
    (0xCB, b'\x39\x2c\x00\x34\x02'),        # power control A
    (0xF7, b'\x20'),                        # pump ratio
    (0xEA, b'\x00\x00'),                    # driver timing B
    (0xC0, b'\x23'),                        # PWCTR1
    (0xC1, b'\x10'),                        # PWCTR2
    (0xC5, b'\x3e\x28'),                    # VMCTR1
    (0xC7, b'\x86'),                        # VMCTR2
    (0xB1, b'\x00\x18'),                    # FRMCTR1
    (0xB6, b'\x08\x82\x27'),                # DFUNCTR
    (0xF2, b'\x00'),                        # 3GAMMA off
    (0x26, b'\x01'),                        # GAMSET
    (0xE0, b'\x0f\x31\x2b\x0c\x0e\x08\x4e\xf1\x37\x07\x10\x03\x0e\x09\x00'),  # PGAMCTRL
    (0xE1, b'\x00\x0e\x14\x03\x11\x07\x31\xc1\x48\x08\x0f\x0c\x31\x36\x0f'),  # NGAMCTRL
)


class ILI9341Minimal(MipiTftMinimal):
    """ILI9341 TFT controller — minimal interface.

    Inherits width, height, fill(), fill_rect(), draw_pixel(), blit(),
    display_on(), display_off(), set_backlight() and color565() from
    MipiTftMinimal. Drawing goes straight to display RAM (no framebuffer).

    The connection is a display connection (DisplayConnection, see
    specs/transport_display.md) with ``busy=None``. The panel is fixed at
    240 x 320 pixels.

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

    RAM_WIDTH = 240
    RAM_HEIGHT = 320
    SLPIN_WAIT_MS = 120          # SLPOUT may not follow SLPIN sooner

    def __init__(self, connection, rotation=0, mirror_x=True, invert=False, bgr=True):
        super().__init__(connection, 240, 320, 0, 0, rotation, invert, bgr, mirror_x)

    def _init_extra(self):
        for cmd, params in _INIT:
            self._connection.send_command(cmd, params)


class ILI9341Full(MipiTftFullOps, ILI9341Minimal):
    """ILI9341 TFT controller — full interface.

    Adds the generic MipiTftFullOps operations and the ILI9341 brightness, frame
    rate, inversion control, voltage and gamma settings. Takes the same arguments
    as ILI9341Minimal.
    """

    _WRDISBV = 0x51
    _WRCTRLD = 0x53
    _WRCABC = 0x55
    _FRMCTR1 = 0xB1
    _INVTR = 0xB4
    _PWCTR1 = 0xC0
    _PWCTR2 = 0xC1
    _VMCTR1 = 0xC5
    _VMCTR2 = 0xC7
    _PGAMCTRL = 0xE0
    _NGAMCTRL = 0xE1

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

    def set_content_adaptive(self, mode):
        """Set content-adaptive brightness control.

        Args:
            mode: 0 off, 1 user interface, 2 still picture, 3 moving image.

        Raises:
            ValueError: mode out of range.
        """
        self._check('mode', mode, 0, 3)
        self._send(self._WRCABC, mode)

    def set_frame_rate(self, rtna, diva=0):
        """Set the frame rate in normal mode.

        The rate is 615 kHz / (rtna * 2**diva * 324); 24 with diva 0 gives 79 Hz.

        Args:
            rtna: Clocks per line, 16..31.
            diva: Clock divider exponent, 0..3.

        Raises:
            ValueError: rtna or diva out of range.
        """
        self._check('rtna', rtna, 16, 31)
        self._check('diva', diva, 0, 3)
        self._send(self._FRMCTR1, diva, rtna)

    def set_inversion_control(self, normal, idle, partial):
        """Select line, column or frame inversion of the panel drive per mode (INVTR).

        This is the drive scheme, not the picture inversion of set_inversion().

        Args:
            normal: NLA, normal mode.
            idle: NLB, idle mode.
            partial: NLC, partial mode.
        """
        self._send(self._INVTR, (0x04 if normal else 0) | (0x02 if idle else 0)
                   | (0x01 if partial else 0))

    def set_power_control(self, vrh, bt):
        """Set the grayscale voltage and the step-up factors (PWCTR1, PWCTR2).

        Args:
            vrh: 3..63, GVDD = 3.00 V + 0.05 V * (vrh - 3).
            bt: 0..3.

        Raises:
            ValueError: A value is out of range.
        """
        self._check('vrh', vrh, 3, 63)
        self._check('bt', bt, 0, 3)
        self._send(self._PWCTR1, vrh)
        self._send(self._PWCTR2, 0x10 | bt)

    def set_vcom(self, vmh, vml):
        """Set the VCOM levels (VMCTR1).

        Args:
            vmh: 0..127, VCOMH = 2.700 V + 0.025 V * vmh.
            vml: 0..100, VCOML = -2.500 V + 0.025 V * vml.

        Raises:
            ValueError: A value is out of range.
        """
        self._check('vmh', vmh, 0, 127)
        self._check('vml', vml, 0, 100)
        self._send(self._VMCTR1, vmh, vml)

    def set_vcom_offset(self, offset):
        """Shift VCOMH and VCOML by a number of 25 mV steps (VMCTR2).

        Args:
            offset: -63..63.

        Raises:
            ValueError: offset out of range.
        """
        self._check('offset', offset, -63, 63)
        self._send(self._VMCTR2, 0x80 | (offset + 64))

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
