"""ADS1013 — 12-bit I²C ADC, fixed ±2.048 V range (Texas Instruments).

Smallest member of the ADS101x family: one input (AIN0 − AIN1), internal
reference and oscillator, a fixed ±2.048 V full-scale range (no PGA, no
multiplexer, no comparator, no ALERT/RDY pin), data rates of 128–3300 SPS and
single-shot or continuous conversion. The chip has no ID register. Four
selectable addresses (0x48–0x4B) via the ADDR strap. The same driver file is
used on MicroPython, CircuitPython, and Linux hosts.

Registers are 16-bit, big-endian, addressed through a persistent Address
Pointer. Config writes are always whole-word (never read-modify-write).

Args:
    connection: RegisterConnection (I²C or SMBus) pointing at the device
        (0x48–0x4B, per the board's ADDR strapping).

Implementation shared with the ADS111x family via ``_ads111x_base``
(``_ADS101xBase``: 12-bit result, 128–3300 SPS).
"""

from ._ads111x_base import (
    _ADS101xBase, _ADS111xBase, _RateMixin, _ADS101xRates, I2C_ADDRESS, _REG_CONFIG,
    _CONFIG_RESET)

# Data-rate codes (DR[2:0]).
DR_128 = 0
DR_250 = 1
DR_490 = 2
DR_920 = 3
DR_1600 = 4
DR_2400 = 5
DR_3300 = 6


class ADS1013Minimal(_ADS101xBase):
    """ADS1013 12-bit ADC — minimal interface.

    Reads AIN0 − AIN1 with a single-shot conversion at 1600 SPS. The full
    Config word 0x8583 is written for every conversion. No I²C traffic at
    construction.

    Args:
        connection: RegisterConnection (I²C or SMBus) pointing at the device.
    """

    def read_raw(self):
        """Run one single-shot conversion of AIN0 − AIN1.

        Writes the whole Config word with OS = 1, polls OS until the chip is
        idle again, then reads CONVERSION.

        Returns:
            int: 12-bit two's-complement code, −2048…2047.
        """
        return self._convert(0)

    def read_voltage(self):
        """Run one single-shot conversion and convert it to volts.

        Returns:
            float: Voltage AIN0 − AIN1 in volts (raw × 0.001, ±2.048 V range).
        """
        return self.read_raw() * 0.001


class ADS1013Full(_RateMixin, _ADS101xRates, ADS1013Minimal):
    """ADS1013 full interface — extends Minimal with data-rate selection and
    continuous conversion.

    Args:
        connection: RegisterConnection (I²C or SMBus) pointing at the device.
    """

    def full_scale(self):
        """Return the fixed full-scale range.

        Returns:
            float: Always 2.048 (volts).
        """
        return 2.048

    def lsb(self):
        """Return the size of one conversion code.

        Returns:
            float: Always 0.001 (volts).
        """
        return 0.001

    def start_continuous(self):
        """Start continuous conversion (MODE = 0) at the current data rate."""
        self._start_continuous(0)

    def reset(self):
        """Write CONFIG = 0x8583 back and clear the cached settings.

        This is not an I²C general-call reset.
        """
        self._write_reg(_REG_CONFIG, _CONFIG_RESET)
        _ADS111xBase.__init__(self, self._connection)
