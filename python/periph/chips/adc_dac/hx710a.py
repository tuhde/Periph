from .hx711 import HX711Minimal, _HX711FullBase


class HX710AMinimal(HX711Minimal):
    """HX710A 24-bit ADC — minimal interface.

    Reads signed 24-bit ADC values from the single differential input
    (INN/INP) at the chip's fixed Gain 128, 10 SPS default. No configuration
    beyond the connection is required. The first conversion after power-up
    is discarded during construction. The HX710A clocks like the HX711
    (25 pulses = differential input), so this class reuses HX711Minimal.

    Args:
        connection: Configured HX711 connection (HX711Connection for the target platform).
    """


class _HX710FullBase(_HX711FullBase):
    """Shared full interface of the HX710A and HX710B: the HX711 base plus
    output-rate selection (10 SPS = 25 pulses, 40 SPS = 27 pulses)."""

    _RATE_TO_PULSES = {10: 25, 40: 27}

    def set_rate(self, rate):
        """Select the differential-input output rate.

        The new rate takes effect after the next conversion. This method
        issues one dummy read to apply the new rate before returning.

        Args:
            rate: 10 or 40 (samples per second).

        Raises:
            ValueError: If rate is not 10 or 40.
        """
        self._select(self._RATE_TO_PULSES, rate, "rate must be 10 or 40")


class HX710AFull(_HX710FullBase, HX710AMinimal):
    """HX710A full interface — extends HX710AMinimal with rate selection, tare,
    calibration, temperature, and power management.

    The HX710A has no software-selectable gain and no second input channel —
    unlike the HX711, only the output rate (10 or 40 SPS) is selectable for
    the differential-input reading.

    Args:
        connection: Configured HX711 connection (HX711Connection for the target platform).
    """

    def read_temperature_raw(self):
        """Block until data is ready and return the raw on-chip temperature code.

        Clocks 26 pulses (temperature channel, 40 Hz). This is **not** a
        calibrated degrees-Celsius value — the datasheet gives only a typical
        resolution of ~20.4 LSB/°C and states offset and gain vary
        significantly chip-to-chip. Use for relative drift tracking, or
        calibrate against a reference thermometer for absolute readings.

        Returns:
            int: Signed 24-bit raw ADC code from the temperature sensor.
        """
        return self._connection.read_raw(26)
