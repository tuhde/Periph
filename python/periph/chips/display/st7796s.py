"""ST7796S colour TFT controller driver (320 x 480, 4-wire SPI).

See specs/display/st7796s.md. Built on the shared MIPI DCS base
(mipi_dcs_tft.py).
"""

from .mipi_dcs_tft import MipiTftFullOps, MipiTftMinimal

# Command set control: unlocks and locks the commands from 0xB0 upwards.
_CSCON = 0xF0
_UNLOCK = (b'\xc3', b'\x96')
_LOCK = (b'\x3c', b'\x69')

# Panel, power and gamma values sent at initialisation, in this order.
_INIT = (
    (0xB4, b'\x01'),                        # DIC
    (0xB6, b'\x80\x02\x3b'),                # DFC
    (0xE8, b'\x40\x8a\x00\x00\x29\x19\xa5\x33'),  # DOCA
    (0xC1, b'\x06'),                        # PWR2
    (0xC2, b'\xa7'),                        # PWR3
    (0xC5, b'\x18'),                        # VCMPCTL
    (0xE0, b'\xf0\x09\x0b\x06\x04\x15\x2f\x54\x42\x3c\x17\x14\x18\x1b'),  # PGC
    (0xE1, b'\xe0\x09\x0b\x06\x04\x03\x2b\x43\x42\x3b\x16\x14\x17\x1b'),  # NGC
)


def _send_locked(connection, commands):
    """Send (command, params) pairs with the command set lock open."""
    for key in _UNLOCK:
        connection.send_command(_CSCON, key)
    for cmd, params in commands:
        connection.send_command(cmd, params)
    for key in _LOCK:
        connection.send_command(_CSCON, key)


class ST7796SMinimal(MipiTftMinimal):
    """ST7796S TFT controller — minimal interface.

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
    SLPIN_WAIT_MS = 120          # SLPOUT may not follow SLPIN sooner

    def __init__(self, connection, rotation=0, mirror_x=True, invert=False, bgr=True):
        super().__init__(connection, 320, 480, 0, 0, rotation, invert, bgr, mirror_x)

    def _init_extra(self):
        _send_locked(self._connection, _INIT)


class ST7796SFull(MipiTftFullOps, ST7796SMinimal):
    """ST7796S TFT controller — full interface.

    Adds the generic MipiTftFullOps operations and the ST7796S brightness, frame
    rate, inversion, voltage and gamma settings. set_gamma_curve() is not
    supported. Takes the same arguments as ST7796SMinimal.
    """

    _WRDISBV = 0x51
    _WRCTRLD = 0x53
    _WRCABC = 0x55
    _FRMCTR1 = 0xB1
    _DIC = 0xB4
    _PWR1 = 0xC0
    _PWR2 = 0xC1
    _VCMPCTL = 0xC5
    _VCMOFFSET = 0xC6
    _PGC = 0xE0
    _NGC = 0xE1

    @staticmethod
    def _check(name, value, low, high):
        if not low <= value <= high:
            raise ValueError('%s must be %d..%d' % (name, low, high))

    def _send(self, cmd, *values):
        self._connection.send_command(cmd, bytes(values))

    def _send_protected(self, cmd, *values):
        _send_locked(self._connection, ((cmd, bytes(values)),))

    def set_gamma_curve(self, curve):
        """Not supported: the ST7796S has no predefined gamma curves.

        Args:
            curve: Ignored.

        Raises:
            ValueError: Always.
        """
        raise ValueError('the ST7796S has no gamma curves; use set_gamma_table()')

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

    def set_frame_rate(self, frs=10, rtna=16, diva=0):
        """Set the frame rate in normal mode.

        The rate is 10 MHz / ((168 + rtna + 32 * (15 - frs)) * 484) / 2**diva;
        the defaults give 60 Hz.

        Args:
            frs: Frame rate step, 0..15.
            rtna: Extra clocks per line, 0..31.
            diva: Clock divider exponent, 0..3.

        Raises:
            ValueError: A value is out of range.
        """
        self._check('frs', frs, 0, 15)
        self._check('rtna', rtna, 0, 31)
        self._check('diva', diva, 0, 3)
        self._send_protected(self._FRMCTR1, (frs << 4) | diva, rtna)

    def set_dot_inversion(self, dots):
        """Select the panel drive inversion scheme.

        This is the drive scheme, not the picture inversion of set_inversion().

        Args:
            dots: 0 column inversion, 1 or 2 dot inversion.

        Raises:
            ValueError: dots out of range.
        """
        self._check('dots', dots, 0, 2)
        self._send_protected(self._DIC, dots)

    def set_power_control(self, vrh):
        """Set the grayscale reference voltage.

        VAP = 3.55 V + 0.05 V * vrh + VCOM.

        Args:
            vrh: 0..39.

        Raises:
            ValueError: vrh out of range.
        """
        self._check('vrh', vrh, 0, 39)
        self._send_protected(self._PWR2, vrh)

    def set_gate_voltages(self, vghs, vgls):
        """Select the gate driver voltages.

        Args:
            vghs: 0..7, VGH step.
            vgls: 0..7, VGL step.

        Raises:
            ValueError: A value is out of range.
        """
        self._check('vghs', vghs, 0, 7)
        self._check('vgls', vgls, 0, 7)
        self._send_protected(self._PWR1, 0x80, (vghs << 4) | vgls)

    def set_vcom(self, vcmp):
        """Set the VCOM level.

        VCOM = 0.300 V + 0.025 V * vcmp.

        Args:
            vcmp: 0..63.

        Raises:
            ValueError: vcmp out of range.
        """
        self._check('vcmp', vcmp, 0, 63)
        self._send_protected(self._VCMPCTL, vcmp)

    def set_vcom_offset(self, offset):
        """Shift VCOM by a number of 25 mV steps, replacing the stored NV value.

        Args:
            offset: -32..31.

        Raises:
            ValueError: offset out of range.
        """
        self._check('offset', offset, -32, 31)
        self._send_protected(self._VCMOFFSET, 0x80 | (offset & 0x3F))

    def set_gamma_table(self, positive, negative):
        """Load the positive and negative gamma curves.

        Args:
            positive: 14 bytes for PGC.
            negative: 14 bytes for NGC.

        Raises:
            ValueError: A table does not hold 14 bytes.
        """
        if len(positive) != 14 or len(negative) != 14:
            raise ValueError('gamma tables must hold 14 bytes')
        _send_locked(self._connection, ((self._PGC, bytes(positive)), (self._NGC, bytes(negative))))
