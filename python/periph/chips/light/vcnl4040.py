"""VCNL4040 — proximity sensor with ambient light sensor (Vishay Semiconductors).

Combines a proximity sensor (PS, 12- or 16-bit output, internal 940 nm IRED
driven at 50–200 mA, cancellation, sunlight cancellation, smart persistence,
multi-pulse, active-force mode), a 16-bit ambient-light sensor (ALS,
0.0125–0.1 lx/step) and a white channel. ALS and PS share the open-drain INT
pin with independent thresholds; a logic-output mode turns INT into a
close/away output. The I²C address is fixed at 0x60. The same driver file is
used on MicroPython, CircuitPython and Linux hosts.

Every command code selects a 16-bit register transferred low byte first; the
low and high byte of 0x03 and 0x04 hold unrelated settings, so every field
change reads the whole word, modifies the field and writes the word back.

The VCNL4040 shares its register protocol with the VCNL4200 and reuses that
driver (vcnl4200.py) with its own register addresses, value tables and
defaults; only sunlight cancellation and the white-channel switch are
VCNL4040-specific.

Args:
    connection: RegisterConnection (I²C) pointing at the device (0x60).
"""

import time

from periph.chips.light.vcnl4200 import VCNL4200Minimal, _VCNL4x00Full

I2C_ADDRESS = 0x60

DEVICE_ID = 0x0186

SOURCE_PS_AWAY = 0x01
SOURCE_PS_CLOSE = 0x02
SOURCE_ALS_HIGH = 0x10
SOURCE_ALS_LOW = 0x20
FLAG_PROTECTION = 0x40

_REG_PS_CONF3_MS = 0x04
_PS_SC_EN = 0x0001
_WHITE_EN = 0x8000  # active low: 0 = white channel enabled

_ALS_SENSITIVITY = {80: 0.1, 160: 0.05, 320: 0.025, 640: 0.0125}

# Multiplier for every wait; tests set it to 0.0 to skip the sleeps.
_WAIT_FACTOR = 1.0


def _sleep_ms(ms):
    if _WAIT_FACTOR > 0 and ms > 0:
        time.sleep(ms * _WAIT_FACTOR / 1000.0)


def als_sensitivity(milliseconds):
    """Return the ALS resolution of an integration time.

    Args:
        milliseconds: 80, 160, 320 or 640.

    Returns:
        float: lx per count (0.1, 0.05, 0.025 or 0.0125).

    Raises:
        ValueError: if ``milliseconds`` is not a valid integration time.
    """
    if milliseconds not in _ALS_SENSITIVITY:
        raise ValueError('milliseconds must be 80, 160, 320 or 640')
    return _ALS_SENSITIVITY[milliseconds]


def als_max_range(milliseconds):
    """Return the maximum ALS detection range of an integration time.

    Args:
        milliseconds: 80, 160, 320 or 640.

    Returns:
        float: 65535 counts × the sensitivity in lx (6553.5 … 819.2).

    Raises:
        ValueError: if ``milliseconds`` is not a valid integration time.
    """
    return 65535 * als_sensitivity(milliseconds)




class VCNL4040Minimal(VCNL4200Minimal):
    """VCNL4040 proximity and ambient light sensor — minimal interface.

    Verifies the device ID, powers on the ALS (80 ms integration,
    0.1 lx/count) and the PS (16-bit output, duty 1/160, 1T, 50 mA IRED,
    white channel off) and waits for the first ALS result.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.

    Raises:
        OSError: if the ID register does not read 0x0186.
    """

    _NAME = 'VCNL4040'
    _DEVICE_ID = DEVICE_ID
    _DEVICE_ID_MASK = 0xFFFF
    _REG_INT_FLAG = 0x0B
    _REG_ID = 0x0C
    _ALS_IT_MS = (80, 160, 320, 640)
    _ALS_SENSITIVITY = _ALS_SENSITIVITY
    _PS_DUTY = (40, 80, 160, 320)
    _PS_IT = (1.0, 1.5, 2.0, 2.5, 3.0, 3.5, 4.0, 8.0)
    _PS_MS = 0x4000
    # Minimal defaults: ALS 80 ms on; PS duty 1/160, 1T, on, 16 bit; white off, 50 mA.
    _DEFAULT_ALS_CONF = 0x0000
    _DEFAULT_PS_CONF12 = 0x0880
    _DEFAULT_PS_CONF3_MS = 0x8000
    # First ALS result after power-on (80 ms integration + margin).
    _INIT_WAIT_MS = 100
    # One active-force PS cycle; the datasheet gives no bound, 20 ms covers 8T x 8 pulses.
    _TRIGGER_WAIT_MS = 20
    _sleep_ms = staticmethod(_sleep_ms)


class VCNL4040Full(_VCNL4x00Full, VCNL4040Minimal):
    """VCNL4040 full interface — extends Minimal with the raw ALS and white
    channels, ALS integration time / persistence / thresholds, PS resolution,
    duty, integration time, persistence, multi-pulse, IRED current,
    thresholds, cancellation, sunlight cancellation, smart persistence,
    active-force mode, logic-output mode, power control and interrupts.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    def set_ps_sunlight_cancel(self, on):
        """Enable or disable sunlight cancellation (PS_SC_EN).

        Args:
            on: True enables it.
        """
        self._set_bit(_REG_PS_CONF3_MS, _PS_SC_EN, on)

    def set_white_channel(self, on):
        """Enable or disable the white channel (WHITE_EN, active low).

        Args:
            on: True enables it (writes WHITE_EN = 0).
        """
        self._set_bit(_REG_PS_CONF3_MS, _WHITE_EN, not on)
