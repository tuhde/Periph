"""AD7705 — 2-channel, 16-bit sigma-delta ADC (Analog Devices).

The AD7705 is the 2-channel version of the AD7706 (same register map, access protocol and
calibration), so this module reuses the AD7706 driver with two channels.
"""

from .ad7706 import AD7706Minimal, _AD770xFull


class AD7705Minimal(AD7706Minimal):
    """AD7705 2-channel, 16-bit sigma-delta ADC — minimal interface.

    Reads calibrated voltage from Channel 1 with sensible defaults. The driver
    uses the two-phase register-access protocol (Communication Register write
    followed by the data transfer within a single CS assertion) and polls
    `0/DRDY` over SPI rather than requiring a dedicated DRDY GPIO.

    Args:
        connection: Configured SPI connection (SPIConnection for the target platform).
        vref: Externally-supplied reference voltage in V (REF IN(+) − REF IN(−)).
        mclk_hz: Master clock frequency wired to MCLK IN. Must be one of
            1 000 000, 2 000 000, 2 457 600, or 4 915 200.
        reset_pin: Optional OutputPin for the chip's RESET line. When supplied,
            a hardware reset pulse is issued before configuration.
    """

    _CHANNEL_CODES = (AD7706Minimal._CH1, AD7706Minimal._CH2)
    _CHANNEL_ERROR = "channel must be 1 or 2"


class AD7705Full(_AD770xFull, AD7705Minimal):
    """AD7705 full interface — extends AD7705Minimal with full chip functionality.

    Adds per-channel configuration, all eight PGA gains, unipolar/bipolar
    selection, buffered/unbuffered analog inputs, all four output rates,
    self/system calibration, direct access to the 24-bit calibration
    coefficients, standby/wakeup power control, and optional hardware reset.

    Args:
        connection: Configured SPI connection (SPIConnection for the target platform).
        vref: Externally-supplied reference voltage in V.
        mclk_hz: Master clock frequency in Hz.
        reset_pin: Optional OutputPin for the chip's RESET line.
    """
