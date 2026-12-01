"""VEML7700 — high-accuracy ambient light sensor (Vishay Semiconductors).

Measures illuminance with a 16-bit ALS channel (0 lx to about 140 000 lx,
down to 0.0042 lx per count) plus a 16-bit WHITE channel. Gain ×1/8 … ×2,
integration time 25–800 ms, power-saving modes, and a persistence-filtered
high/low threshold window whose flags are polled from ALS_INT (there is no
interrupt pin). The I²C address is fixed at 0x10. The same driver file is
used on MicroPython, CircuitPython and Linux hosts.

Every command code selects a 16-bit register transferred low byte first. The
chip powers up shut down; the driver clears ALS_SD.

Conversion (linear, datasheet 84286)::

    resolution = 0.0042 * (800 / it_ms) * (2 / gain)    # lx per count
    lux        = raw * resolution

The vendor application note's non-linear correction above about 1000 lx is
not applied.

Args:
    connection: RegisterConnection (I²C) pointing at the device (0x10).
"""

import time

I2C_ADDRESS = 0x10

DEVICE_ID = 0x81
_ID_LOW_MASK = 0x00FF

_REG_ALS_CONF_0 = 0x00
_REG_ALS_WH = 0x01
_REG_ALS_WL = 0x02
_REG_POWER_SAVING = 0x03
_REG_ALS = 0x04
_REG_WHITE = 0x05
_REG_ALS_INT = 0x06
_REG_ID = 0x07

# ALS_CONF_0 fields; bits 15:13, 10 and 3:2 are reserved and written as 0.
_GAIN_SHIFT = 11
_GAIN_MASK = 0x1800
_IT_SHIFT = 6
_IT_MASK = 0x03C0
_PERS_SHIFT = 4
_PERS_MASK = 0x0030
_INT_EN = 0x0002
_SD = 0x0001

FLAG_LOW = 0x8000
FLAG_HIGH = 0x4000

# Gain → ALS_GAIN code.
_GAINS = ((1.0, 0b00), (2.0, 0b01), (0.125, 0b10), (0.25, 0b11))
# Integration time (ms) → ALS_IT code.
_ITS = ((25, 0b1100), (50, 0b1000), (100, 0b0000), (200, 0b0001),
        (400, 0b0010), (800, 0b0011))
_PERSISTENCE = (1, 2, 4, 8)

# Auto-range ladder, least to most sensitive (gain, integration time ms).
_AUTO_LADDER = ((0.125, 25), (0.25, 25), (1.0, 25), (2.0, 25), (2.0, 50),
                (2.0, 100), (2.0, 200), (2.0, 400), (2.0, 800))
AUTO_LOW = 1000
AUTO_HIGH = 30000

# Multiplier for every wait; tests set it to 0.0 to skip the sleeps.
_WAIT_FACTOR = 1.0


def _sleep_ms(ms):
    if _WAIT_FACTOR > 0 and ms > 0:
        time.sleep(ms * _WAIT_FACTOR / 1000.0)


def _integration_wait_ms(it_ms):
    # One integration time plus a 10 % margin for the internal oscillator.
    return it_ms + it_ms // 10


def resolution_for(gain, it_ms):
    """Return the lx-per-count resolution for a gain and integration time.

    Args:
        gain: 0.125, 0.25, 1 or 2.
        it_ms: 25, 50, 100, 200, 400 or 800.

    Returns:
        float: lx per ALS count (0.0042 at ×2 / 800 ms).
    """
    return 0.0042 * (800 / it_ms) * (2 / gain)


class VEML7700Minimal:
    """VEML7700 ambient light sensor — minimal interface.

    Checks the device ID, powers the sensor on with gain ×1, 100 ms
    integration time, persistence 1, threshold flags off and power saving
    off, then waits two integration times for the first valid result.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.

    Raises:
        OSError: if the low byte of the ID register is not 0x81.
    """

    def __init__(self, connection):
        self._connection = connection
        self._gain = 1.0
        self._it_ms = 100
        self._conf = 0x0000
        if self._read_word(_REG_ID) & _ID_LOW_MASK != DEVICE_ID:
            raise OSError('VEML7700 not found (ID mismatch)')
        self._write_word(_REG_ALS_CONF_0, self._conf)
        self._write_word(_REG_POWER_SAVING, 0x0000)
        _sleep_ms(2 * _integration_wait_ms(self._it_ms))

    def _read_word(self, cmd):
        buf = self._connection.read_reg(cmd, 2)
        return buf[0] | (buf[1] << 8)

    def _write_word(self, cmd, value):
        self._connection.write_reg(cmd, bytes([value & 0xFF, (value >> 8) & 0xFF]))

    def _resolution(self):
        return resolution_for(self._gain, self._it_ms)

    def read_lux(self):
        """Read the illuminance.

        Returns:
            float: illuminance in lux (ALS count × resolution, linear;
            0.0672 lx per count at the defaults, full scale about 4400 lx).
        """
        return self._read_word(_REG_ALS) * self._resolution()


class VEML7700Full(VEML7700Minimal):
    """VEML7700 full interface — extends Minimal with the raw and WHITE
    channels, gain, integration time, persistence, the threshold window and
    its flags, power saving, shutdown/wake, the device ID and auto-ranging.

    Configuration writes go through a shadow of ALS_CONF_0 so unrelated
    fields are preserved.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    def _update_conf(self, mask, value):
        self._conf = (self._conf & ~mask) | (value & mask)
        self._write_word(_REG_ALS_CONF_0, self._conf)

    def _apply(self, gain, it_ms):
        gain_code = [c for g, c in _GAINS if g == gain][0]
        it_code = [c for t, c in _ITS if t == it_ms][0]
        self._update_conf(_GAIN_MASK | _IT_MASK,
                          (gain_code << _GAIN_SHIFT) | (it_code << _IT_SHIFT))
        self._gain = gain
        self._it_ms = it_ms
        _sleep_ms(2 * _integration_wait_ms(it_ms))

    # --- data ------------------------------------------------------------

    def read_raw(self):
        """Read the raw ALS count.

        Returns:
            int: ALS count (0–65535).
        """
        return self._read_word(_REG_ALS)

    def read_white(self):
        """Read the WHITE channel.

        Returns:
            int: WHITE count (0–65535); no lux conversion is specified.
        """
        return self._read_word(_REG_WHITE)

    def resolution(self):
        """Return the resolution for the current gain and integration time.

        Returns:
            float: lx per ALS count.
        """
        return self._resolution()

    # --- gain and integration time ---------------------------------------

    def set_gain(self, gain):
        """Set the ALS gain (ALS_GAIN) and wait two integration times.

        Args:
            gain: 0.125 (×1/8), 0.25 (×1/4), 1 or 2.

        Raises:
            ValueError: if ``gain`` is not one of these values.
        """
        if gain not in [g for g, _ in _GAINS]:
            raise ValueError('gain must be 0.125, 0.25, 1 or 2')
        self._apply(float(gain), self._it_ms)

    def get_gain(self):
        """Return the current ALS gain.

        Returns:
            float: 0.125, 0.25, 1.0 or 2.0.
        """
        return self._gain

    def set_integration_time(self, ms):
        """Set the integration time (ALS_IT) and wait two integration times.

        Args:
            ms: 25, 50, 100, 200, 400 or 800.

        Raises:
            ValueError: if ``ms`` is not one of these values.
        """
        if ms not in [t for t, _ in _ITS]:
            raise ValueError('ms must be 25, 50, 100, 200, 400 or 800')
        self._apply(self._gain, ms)

    def get_integration_time(self):
        """Return the current integration time.

        Returns:
            int: 25, 50, 100, 200, 400 or 800 ms.
        """
        return self._it_ms

    # --- threshold window ------------------------------------------------

    def set_persistence(self, count):
        """Set how many consecutive crossings set a threshold flag (ALS_PERS).

        Args:
            count: 1, 2, 4 or 8.

        Raises:
            ValueError: if ``count`` is not one of these values.
        """
        if count not in _PERSISTENCE:
            raise ValueError('count must be 1, 2, 4 or 8')
        self._update_conf(_PERS_MASK, _PERSISTENCE.index(count) << _PERS_SHIFT)

    def set_thresholds(self, low, high):
        """Set the threshold window (ALS_WL / ALS_WH) in raw counts.

        Args:
            low: low threshold, 0–65535.
            high: high threshold, 0–65535.

        Raises:
            ValueError: if a threshold is outside 0–65535.
        """
        if not (0 <= low <= 0xFFFF and 0 <= high <= 0xFFFF):
            raise ValueError('thresholds must be 0-65535')
        self._write_word(_REG_ALS_WL, low)
        self._write_word(_REG_ALS_WH, high)

    def get_thresholds(self):
        """Read the threshold window.

        Returns:
            tuple: ``(low, high)`` raw counts.
        """
        return (self._read_word(_REG_ALS_WL), self._read_word(_REG_ALS_WH))

    def enable_threshold_flags(self, enable):
        """Enable or disable the threshold flags (ALS_INT_EN).

        Args:
            enable: True to set flags in ALS_INT on threshold crossings.
        """
        self._update_conf(_INT_EN, _INT_EN if enable else 0)

    def read_interrupt_flags(self):
        """Read the threshold flags (ALS_INT).

        Returns:
            int: ``FLAG_LOW`` (0x8000) and/or ``FLAG_HIGH`` (0x4000).
        """
        return self._read_word(_REG_ALS_INT) & (FLAG_LOW | FLAG_HIGH)

    # --- power -----------------------------------------------------------

    def set_power_saving(self, mode, enable=True):
        """Configure power saving (POWER_SAVING).

        Modes 1–4 lengthen the refresh time (e.g. 600–4100 ms at 100 ms
        integration time) and lower the supply current.

        Args:
            mode: 1, 2, 3 or 4.
            enable: True to enable power saving.

        Raises:
            ValueError: if ``mode`` is outside 1–4.
        """
        if mode not in (1, 2, 3, 4):
            raise ValueError('mode must be 1-4')
        self._write_word(_REG_POWER_SAVING, ((mode - 1) << 1) | (1 if enable else 0))

    def shutdown(self):
        """Shut the sensor down (ALS_SD = 1, 0.5 µA); the last data stays readable."""
        self._update_conf(_SD, _SD)

    def wake(self):
        """Power the sensor on (ALS_SD = 0) and wait one integration time."""
        self._update_conf(_SD, 0)
        _sleep_ms(_integration_wait_ms(self._it_ms))

    def read_id(self):
        """Read the ID register.

        Returns:
            int: 0xC481 for the 0x10 part (low byte 0x81 = device ID).
        """
        return self._read_word(_REG_ID)

    # --- auto range ------------------------------------------------------

    def auto_range(self):
        """Pick a gain/integration time that keeps the count in 1000–30000.

        Reads at the current setting; if the count is outside the window the
        driver steps along the ladder ×1/8 @ 25 ms, ×1/4 @ 25 ms, ×1 @ 25 ms,
        ×2 @ 25 … 800 ms (waiting two integration times per step) until the
        count fits or the end of the ladder is reached.

        Returns:
            float: illuminance in lux at the final setting.
        """
        raw = self.read_raw()
        for _ in range(len(_AUTO_LADDER)):
            sensitivity = self._gain * self._it_ms
            if raw < AUTO_LOW:
                steps = [s for s in _AUTO_LADDER if s[0] * s[1] > sensitivity]
                if not steps:
                    break
                step = steps[0]
            elif raw > AUTO_HIGH:
                steps = [s for s in _AUTO_LADDER if s[0] * s[1] < sensitivity]
                if not steps:
                    break
                step = steps[-1]
            else:
                break
            self._apply(step[0], step[1])
            raw = self.read_raw()
        return raw * self._resolution()
