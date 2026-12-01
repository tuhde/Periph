"""VEML6075 — UVA and UVB light sensor (Vishay Semiconductors).

Measures ultraviolet light in two bands — UVA (peak 365 nm) and UVB (peak
330 nm) — as 16-bit counts, plus two compensation channels (UVcomp1 for the
visible, UVcomp2 for the infrared response) used to subtract the visible/IR
contribution from the UV index. Integration time 50–800 ms, a high-dynamic
setting, active-force (one-shot) mode and shutdown. There is no interrupt
output. The I²C address is fixed at 0x10. The same driver file is used on
MicroPython, CircuitPython and Linux hosts.

Every command code selects a 16-bit register transferred low byte first.
Only the low byte of UV_CONF (0x00) holds settings; bit 7 and the high byte
are reserved and always written as 0.

UV index (Vishay application note 84339)::

    uva_comp = uva - a * uvcomp1 - b * uvcomp2
    uvb_comp = uvb - c * uvcomp1 - d * uvcomp2
    uv_index = (uva_comp * uva_response + uvb_comp * uvb_response) / 2

The default coefficients (a = 2.22, b = 1.33, c = 2.95, d = 1.74,
uva_response = 0.001461, uvb_response = 0.002591) are those published for
the open-air sensor at 100 ms integration time and the normal dynamic
setting; the driver scales the responses by ``100 / integration time`` so
the index does not depend on the integration time. The high-dynamic setting
is not compensated. Any cover glass changes the coefficients; override them
with ``set_compensation_coefficients``.

Args:
    connection: RegisterConnection (I²C) pointing at the device (0x10).
"""

import time

I2C_ADDRESS = 0x10

DEVICE_ID = 0x0026
_ID_MASK = 0x0FFF

_REG_UV_CONF = 0x00
_REG_UVA_DATA = 0x07
_REG_UVB_DATA = 0x09
_REG_UVCOMP1_DATA = 0x0A
_REG_UVCOMP2_DATA = 0x0B
_REG_ID = 0x0C

# UV_CONF (0x00, low byte); bit 7 and the high byte are reserved.
_UV_IT_MASK = 0x70
_HD = 0x08
_UV_TRIG = 0x04
_UV_AF = 0x02
_SD = 0x01
_CONF_MASK = 0x7F

# Minimal default: 100 ms integration, normal dynamic, continuous, powered on.
_DEFAULT_UV_CONF = 0x10

_UV_IT_MS = (50, 100, 200, 400, 800)

# Default UV-index coefficients (application note 84339, open air, 100 ms).
DEFAULT_A = 2.22
DEFAULT_B = 1.33
DEFAULT_C = 2.95
DEFAULT_D = 1.74
DEFAULT_UVA_RESPONSE = 0.001461
DEFAULT_UVB_RESPONSE = 0.002591
_RESPONSE_IT_MS = 100

# Datasheet responsivity at 50 ms in counts per µW/cm².
_UVA_RESPONSIVITY = 0.93
_UVB_RESPONSIVITY = 2.1
_RESPONSIVITY_IT_MS = 50
# 1 µW/cm² = 0.01 W/m².
_UW_CM2_TO_W_M2 = 0.01

# Multiplier for every wait; tests set it to 0.0 to skip the sleeps.
_WAIT_FACTOR = 1.0


def _sleep_ms(ms):
    if _WAIT_FACTOR > 0 and ms > 0:
        time.sleep(ms * _WAIT_FACTOR / 1000.0)


def _measurement_wait_ms(it_ms):
    # One integration time plus a 10 % margin for the internal oscillator.
    return it_ms + it_ms // 10


class VEML6075Minimal:
    """VEML6075 UVA/UVB sensor — minimal interface.

    Verifies the device ID, configures 100 ms integration time, normal
    dynamic setting and continuous mode, powers the sensor on and waits for
    the first measurement.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.

    Raises:
        OSError: if the ID register (masked with 0x0FFF) does not read 0x0026.
    """

    def __init__(self, connection):
        self._connection = connection
        self._it_ms = 100
        self._a = DEFAULT_A
        self._b = DEFAULT_B
        self._c = DEFAULT_C
        self._d = DEFAULT_D
        self._uva_response = DEFAULT_UVA_RESPONSE
        self._uvb_response = DEFAULT_UVB_RESPONSE
        if self._read_word(_REG_ID) & _ID_MASK != DEVICE_ID:
            raise OSError('VEML6075 not found (ID mismatch)')
        self._write_word(_REG_UV_CONF, _DEFAULT_UV_CONF)
        _sleep_ms(_measurement_wait_ms(self._it_ms))

    def _read_word(self, cmd):
        buf = self._connection.read_reg(cmd, 2)
        return buf[0] | (buf[1] << 8)

    def _write_word(self, cmd, value):
        self._connection.write_reg(cmd, bytes([value & 0xFF, (value >> 8) & 0xFF]))

    def _read_channels(self):
        return (self._read_word(_REG_UVA_DATA),
                self._read_word(_REG_UVB_DATA),
                self._read_word(_REG_UVCOMP1_DATA),
                self._read_word(_REG_UVCOMP2_DATA))

    def _uv_index(self, uva, uvb, uvcomp1, uvcomp2):
        scale = _RESPONSE_IT_MS / self._it_ms
        uva_comp = uva - self._a * uvcomp1 - self._b * uvcomp2
        uvb_comp = uvb - self._c * uvcomp1 - self._d * uvcomp2
        return (uva_comp * self._uva_response * scale
                + uvb_comp * self._uvb_response * scale) / 2

    def read(self):
        """Read UVA, UVB and the compensated UV index.

        Returns:
            dict: ``{'uva': int, 'uvb': int, 'uv_index': float}`` — the raw
            UVA and UVB counts (0–65535) and the dimensionless UV index with
            the visible/IR contribution subtracted.
        """
        uva, uvb, uvcomp1, uvcomp2 = self._read_channels()
        return {'uva': uva, 'uvb': uvb,
                'uv_index': self._uv_index(uva, uvb, uvcomp1, uvcomp2)}


class VEML6075Full(VEML6075Minimal):
    """VEML6075 full interface — extends Minimal with the single channels,
    the compensation channels, irradiance, integration time, the
    high-dynamic setting, shutdown, active-force mode and trigger, the
    UV-index coefficients and the device ID.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    def _update_conf(self, mask, value):
        conf = self._read_word(_REG_UV_CONF) & _CONF_MASK & ~_UV_TRIG
        self._write_word(_REG_UV_CONF, (conf & ~mask) | (value & mask))

    # --- data ------------------------------------------------------------

    def read_uva(self):
        """Read the raw UVA output.

        Returns:
            int: UVA_DATA counts (0–65535).
        """
        return self._read_word(_REG_UVA_DATA)

    def read_uvb(self):
        """Read the raw UVB output.

        Returns:
            int: UVB_DATA counts (0–65535).
        """
        return self._read_word(_REG_UVB_DATA)

    def read_comp(self):
        """Read the two compensation channels.

        Returns:
            tuple: ``(uvcomp1, uvcomp2)`` counts — visible and infrared
            response.
        """
        return (self._read_word(_REG_UVCOMP1_DATA),
                self._read_word(_REG_UVCOMP2_DATA))

    def read_all(self):
        """Read the four raw data channels.

        Returns:
            tuple: ``(uva, uvb, uvcomp1, uvcomp2)`` counts.
        """
        return self._read_channels()

    def read_uv_index(self):
        """Read the compensated UV index.

        Returns:
            float: dimensionless UV index (see the module docstring).
        """
        return self._uv_index(*self._read_channels())

    def read_uva_irradiance(self):
        """Read the UVA irradiance from the datasheet responsivity.

        Not compensated for the visible/IR contribution.

        Returns:
            float: irradiance in W/m² (0.93 counts per µW/cm² at 50 ms,
            scaled by the integration time).
        """
        return self._irradiance(self.read_uva(), _UVA_RESPONSIVITY)

    def read_uvb_irradiance(self):
        """Read the UVB irradiance from the datasheet responsivity.

        Not compensated for the visible/IR contribution.

        Returns:
            float: irradiance in W/m² (2.1 counts per µW/cm² at 50 ms,
            scaled by the integration time).
        """
        return self._irradiance(self.read_uvb(), _UVB_RESPONSIVITY)

    def _irradiance(self, counts, responsivity):
        per_uw_cm2 = responsivity * self._it_ms / _RESPONSIVITY_IT_MS
        return counts / per_uw_cm2 * _UW_CM2_TO_W_M2

    # --- configuration ---------------------------------------------------

    def set_integration_time(self, milliseconds):
        """Set the integration time (UV_IT).

        Wait at least one integration time before the next read; the chip
        returns the previous result until a new measurement completes.

        Args:
            milliseconds: 50, 100, 200, 400 or 800.

        Raises:
            ValueError: if ``milliseconds`` is not a valid integration time.
        """
        if milliseconds not in _UV_IT_MS:
            raise ValueError('milliseconds must be 50, 100, 200, 400 or 800')
        self._update_conf(_UV_IT_MASK, _UV_IT_MS.index(milliseconds) << 4)
        self._it_ms = milliseconds

    def get_integration_time(self):
        """Read the integration time (UV_IT).

        Returns:
            int: 50, 100, 200, 400 or 800 ms.

        Raises:
            OSError: if UV_IT holds a reserved code.
        """
        code = (self._read_word(_REG_UV_CONF) & _UV_IT_MASK) >> 4
        if code >= len(_UV_IT_MS):
            raise OSError('VEML6075 UV_IT holds a reserved code')
        self._it_ms = _UV_IT_MS[code]
        return self._it_ms

    def set_high_dynamic(self, on):
        """Select the high (``True``) or normal (``False``) dynamic setting (HD).

        Args:
            on: True for the high dynamic setting.
        """
        self._update_conf(_HD, _HD if on else 0)

    def power_on(self):
        """Power the sensor on (SD = 0).

        Wait one integration time before reading a new result.
        """
        self._update_conf(_SD, 0)

    def shutdown(self):
        """Shut the sensor down (SD = 1, 0.8 µA); the last results are kept."""
        self._update_conf(_SD, _SD)

    def set_active_force(self, on):
        """Select active-force mode (``True``) or continuous mode (UV_AF).

        In active-force mode the sensor measures only when triggered.

        Args:
            on: True for active-force mode.
        """
        self._update_conf(_UV_AF, _UV_AF if on else 0)

    def trigger(self):
        """Trigger one measurement in active-force mode and read it.

        Writes UV_TRIG = 1 (cleared by the chip), waits one integration time
        and reads the four channels.

        Returns:
            tuple: ``(uva, uvb, uvcomp1, uvcomp2)`` counts.
        """
        self._update_conf(_UV_TRIG, _UV_TRIG)
        _sleep_ms(_measurement_wait_ms(self._it_ms))
        return self._read_channels()

    def set_compensation_coefficients(self, a, b, c, d, uva_response, uvb_response):
        """Override the UV-index coefficients.

        The responses apply at 100 ms integration time; the driver scales
        them to the current integration time.

        Args:
            a: UVcomp1 weight in the UVA compensation (default 2.22).
            b: UVcomp2 weight in the UVA compensation (default 1.33).
            c: UVcomp1 weight in the UVB compensation (default 2.95).
            d: UVcomp2 weight in the UVB compensation (default 1.74).
            uva_response: UV index per compensated UVA count (default 0.001461).
            uvb_response: UV index per compensated UVB count (default 0.002591).
        """
        self._a = a
        self._b = b
        self._c = c
        self._d = d
        self._uva_response = uva_response
        self._uvb_response = uvb_response

    def device_id(self):
        """Read the ID register.

        Returns:
            int: the full ID word (low byte 0x26; the high byte carries the
            company code, slave-address bits and version code).
        """
        return self._read_word(_REG_ID)
