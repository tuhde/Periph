"""TSL2591 — very-high-sensitivity light-to-digital converter (ams OSRAM).

Two photodiodes feed two 16-bit integrating ADCs: channel 0 responds to
visible and infrared light, channel 1 to infrared. The driver combines both
counts with the ams DN40 empirical formula into an illuminance in lux
(dynamic range about 600 000 000 : 1). Gain is selectable in four steps
(low 1×, medium ≈ 25×, high ≈ 428×, maximum ≈ 9876×) and the integration
time in six steps (100–600 ms). A persistence-filtered and a no-persist
threshold window on channel 0 drive the open-drain INT pin. The I²C address
is fixed at 0x29. The same driver file is used on MicroPython, CircuitPython
and Linux hosts.

Every register access starts with the command byte ``0xA0 | register``; the
driver uses ``RegisterConnection`` with the command byte as the register and
reads both channels in one 4-byte block read (``0xB4``) so the pair belongs to
one integration. Special functions (set/clear interrupt) are single command
bytes sent with a plain write.

Args:
    connection: RegisterConnection (I²C) pointing at the device (0x29).
"""

import time

I2C_ADDRESS = 0x29

DEVICE_ID = 0x50

GAIN_LOW = 0x00
GAIN_MEDIUM = 0x10
GAIN_HIGH = 0x20
GAIN_MAX = 0x30

ATIME_100MS = 0
ATIME_200MS = 1
ATIME_300MS = 2
ATIME_400MS = 3
ATIME_500MS = 4
ATIME_600MS = 5

_CMD = 0xA0

_REG_ENABLE = 0x00
_REG_CONFIG = 0x01
_REG_ID = 0x12
_REG_STATUS = 0x13
_REG_C0DATAL = 0x14

_ENABLE_PON = 0x01
_ENABLE_AEN = 0x02

_STATUS_AVALID = 0x01

_GAIN_FACTOR = {GAIN_LOW: 1.0, GAIN_MEDIUM: 25.0, GAIN_HIGH: 428.0, GAIN_MAX: 9876.0}

# Glass attenuation × device factor of the ams DN40 formula.
_LUX_DF = 408.0

# AVALID poll step; the timeout is one integration time + 10 % + 10 ms.
_POLL_MS = 5

# Multiplier for every wait; tests set it to 0.0 to skip the sleeps.
_WAIT_FACTOR = 1.0


def _sleep_ms(ms):
    if _WAIT_FACTOR > 0 and ms > 0:
        time.sleep(ms * _WAIT_FACTOR / 1000.0)


def max_count(atime):
    """Return the full-scale ADC count of an integration time.

    Args:
        atime: ``ATIME_100MS`` … ``ATIME_600MS`` (0–5).

    Returns:
        int: 36863 for 100 ms, 65535 for 200 ms and longer.
    """
    return 36863 if atime == ATIME_100MS else 65535


def calculate_lux(ch0, ch1, gain, atime):
    """Convert raw channel counts into lux with the ams DN40 formula.

    ``cpl = (atime_ms × again) / 408``, ``lux = (ch0 − ch1) × (1 − ch1 / ch0) / cpl``
    with the nominal gain factors 1 / 25 / 428 / 9876.

    Args:
        ch0: Channel 0 count (visible + infrared).
        ch1: Channel 1 count (infrared).
        gain: ``GAIN_LOW``, ``GAIN_MEDIUM``, ``GAIN_HIGH`` or ``GAIN_MAX``.
        atime: ``ATIME_100MS`` … ``ATIME_600MS`` (0–5).

    Returns:
        float: Illuminance in lux; 0.0 for ``ch0 == 0``.

    Raises:
        ValueError: if ``gain`` or ``atime`` is not a valid setting.
    """
    if gain not in _GAIN_FACTOR:
        raise ValueError('gain must be GAIN_LOW, GAIN_MEDIUM, GAIN_HIGH or GAIN_MAX')
    if not 0 <= atime <= 5:
        raise ValueError('atime must be 0-5')
    if ch0 <= 0:
        return 0.0
    cpl = ((atime + 1) * 100.0 * _GAIN_FACTOR[gain]) / _LUX_DF
    return ((ch0 - ch1) * (1.0 - ch1 / ch0)) / cpl


class TSL2591Minimal:
    """TSL2591 ambient light sensor — minimal interface.

    Verifies the device ID, enables continuous ALS conversion at medium gain
    (≈ 25×) and 100 ms integration and reads the illuminance in lux.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    def __init__(self, connection):
        """Initialize TSL2591Minimal and run the initialization sequence.

        Reads ID (0x12) and checks 0x50, writes CONFIG ← 0x10 (medium gain,
        100 ms), ENABLE ← 0x03 (PON | AEN) and waits for STATUS.AVALID so the
        first ``read()`` returns a real measurement.

        Args:
            connection: RegisterConnection (I²C) pointing at the device.

        Raises:
            OSError: if the ID is not 0x50 or AVALID does not come up.
        """
        self._connection = connection
        if self._read_byte(_REG_ID) != DEVICE_ID:
            raise OSError('TSL2591: unexpected device ID')
        self._apply_defaults()

    def _apply_defaults(self):
        self._gain = GAIN_MEDIUM
        self._atime = ATIME_100MS
        self._enable = _ENABLE_PON | _ENABLE_AEN
        self._write_byte(_REG_CONFIG, self._gain | self._atime)
        self._write_byte(_REG_ENABLE, self._enable)
        self._wait_valid()

    def _read_byte(self, reg):
        return self._connection.read_reg(_CMD | reg, 1)[0]

    def _write_byte(self, reg, value):
        self._connection.write_reg(_CMD | reg, bytes([value & 0xFF]))

    def _wait_valid(self):
        timeout_ms = (self._atime + 1) * 110 + 10
        steps = timeout_ms // _POLL_MS + 1
        for _ in range(steps):
            if self._read_byte(_REG_STATUS) & _STATUS_AVALID:
                return
            _sleep_ms(_POLL_MS)
        raise OSError('TSL2591: timeout waiting for AVALID')

    def _read_channels(self):
        self._wait_valid()
        data = self._connection.read_reg(_CMD | _REG_C0DATAL, 4)
        return data[0] | (data[1] << 8), data[2] | (data[3] << 8)

    def _lux_from(self, ch0, ch1):
        limit = max_count(self._atime)
        if ch0 >= limit or ch1 >= limit:
            raise ValueError('TSL2591: channel saturated (ch0=%d, ch1=%d)' % (ch0, ch1))
        return calculate_lux(ch0, ch1, self._gain, self._atime)

    def read(self):
        """Read the illuminance.

        Waits for STATUS.AVALID (at most one integration time), reads both
        channels in one block read and applies the ams formula.

        Returns:
            float: Illuminance in lux; 0.0 when channel 0 reads 0.

        Raises:
            ValueError: if a channel is saturated (count at or above 36863 at
                100 ms, 65535 at 200 ms and longer).
            OSError: if AVALID does not come up.
        """
        ch0, ch1 = self._read_channels()
        return self._lux_from(ch0, ch1)
