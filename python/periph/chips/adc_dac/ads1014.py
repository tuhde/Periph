"""ADS1014 — 12-bit I²C ADC with PGA and programmable comparator (Texas Instruments).

Single-input (AIN0 − AIN1) ΔΣ ADC with internal reference and oscillator, a
programmable-gain amplifier (±6.144 V … ±0.256 V full scale), data rates of
128–3300 SPS, single-shot or continuous conversion, and a programmable digital
comparator with an ALERT/RDY output. The chip has no input multiplexer and no
ID register. Four selectable addresses (0x48–0x4B) via the ADDR strap. The same
driver file is used on MicroPython, CircuitPython, and Linux hosts.

Registers are 16-bit, big-endian, addressed through a persistent Address
Pointer. Config writes are always whole-word (never read-modify-write).

Args:
    connection: RegisterConnection (I²C or SMBus) pointing at the device
        (0x48–0x4B, per the board's ADDR strapping).

Implementation shared with the ADS111x family via ``_ads111x_base``
(``_ADS101xBase``: 12-bit result and thresholds, 128–3300 SPS).
"""

from ._ads111x_base import (
    _ADS101xBase, _RateMixin, _ADS101xRates, _GainMixin, _ComparatorMixin, I2C_ADDRESS,
    SOURCE_CONVERSION_READY, SOURCE_COMPARATOR, _reset_registers)

# Programmable-gain amplifier settings (PGA[2:0]).
PGA_6_144 = 0
PGA_4_096 = 1
PGA_2_048 = 2
PGA_1_024 = 3
PGA_0_512 = 4
PGA_0_256 = 5

# Data-rate codes (DR[2:0]).
DR_128 = 0
DR_250 = 1
DR_490 = 2
DR_920 = 3
DR_1600 = 4
DR_2400 = 5
DR_3300 = 6

# Comparator mode, polarity and queue settings.
COMP_TRADITIONAL = 0
COMP_WINDOW = 1
ACTIVE_LOW = 0
ACTIVE_HIGH = 1
QUEUE_1 = 0
QUEUE_2 = 1
QUEUE_4 = 2


class ADS1014Minimal(_ADS101xBase):
    """ADS1014 12-bit ADC — minimal interface.

    Reads AIN0 − AIN1 with a single-shot conversion. Defaults: ±2.048 V range
    (1 mV/LSB), 1600 SPS, comparator disabled. The full Config word is written
    for every conversion, so the chip is never left converting. No I²C traffic
    at construction.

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
            float: Voltage AIN0 − AIN1 in volts (raw × 1 mV at the default ±2.048 V range).
        """
        return self.read_raw() * 0.001


class ADS1014Full(_GainMixin, _RateMixin, _ADS101xRates, _ComparatorMixin, ADS1014Minimal):
    """ADS1014 full interface — extends Minimal with PGA gain, data rate,
    continuous conversion, the programmable comparator and the Level-2
    ALERT/RDY interrupt API.

    Args:
        connection: RegisterConnection (I²C or SMBus) pointing at the device.
    """

    def __init__(self, connection):
        super().__init__(connection)
        self._init_comparator()

    def read_voltage(self):
        """Run a single-shot conversion and return volts at the current gain."""
        return self.read_raw() * self.lsb()

    def start_continuous(self):
        """Start continuous conversion at the current data rate (MODE ← 0)."""
        self._start_continuous(0)

    def reset(self):
        """Write the reset values back to CONFIG, LO_THRESH and HI_THRESH and
        clear cached settings. Not an I²C general-call reset."""
        _reset_registers(self, True)
