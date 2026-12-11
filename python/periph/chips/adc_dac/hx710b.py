from .hx710a import _HX710FullBase
from .hx711 import HX711Minimal


class HX710BMinimal(HX711Minimal):
    """HX710B 24-bit ADC — minimal interface.

    Reads signed 24-bit ADC values from the single differential input
    (INN/INP) at the chip's fixed Gain 128, 10 SPS default. No configuration
    beyond the connection is required. The first conversion after power-up
    is discarded during construction. The HX710B clocks like the HX711
    (25 pulses = differential input), so this class reuses HX711Minimal.

    Args:
        connection: Configured HX711 connection (HX711Connection for the target platform).
    """


class HX710BFull(_HX710FullBase, HX710BMinimal):
    """HX710B full interface — extends HX710BMinimal with rate selection, tare,
    calibration, supply-difference monitoring, and power management.

    The HX710B has no software-selectable gain and no second input channel —
    unlike the HX711, only the output rate (10 or 40 SPS) is selectable for
    the differential-input reading. Pulse count 26 reads the DVDD−AVDD
    supply-voltage difference for battery-monitoring applications.

    Args:
        connection: Configured HX711 connection (HX711Connection for the target platform).
    """

    def read_supply_diff_raw(self):
        """Block until data is ready and return the raw DVDD−AVDD code.

        Clocks 26 pulses (DVDD−AVDD channel, 40 Hz). This is **not** a
        calibrated volts value — the datasheet gives no LSB-to-volts scale
        factor for this reading; it is described only qualitatively as
        usable for battery-voltage detection. Use for relative drift
        tracking against a known-good baseline, or calibrate against a
        reference voltmeter for absolute readings.

        Returns:
            int: Signed 24-bit raw ADC code from the supply-difference channel.
        """
        return self._connection.read_raw(26)
