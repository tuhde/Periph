class HX711Minimal:
    """HX711 24-bit ADC — minimal interface.

    Reads signed 24-bit ADC values using Channel A, Gain 128. No configuration
    beyond the connection is required. The first conversion after power-up is
    discarded during construction.

    Args:
        connection: Configured HX711 connection (HX711Connection for the target platform).
    """

    def __init__(self, connection):
        """Initialize HX711Minimal and discard the first post-power-up conversion.

        Args:
            connection: Configured HX711 connection.
        """
        self._connection = connection
        self._connection.read_raw(25)

    def is_ready(self):
        """Return True if a conversion result is available (DOUT is LOW).

        Non-blocking.

        Returns:
            bool: True when DOUT is LOW (data ready).
        """
        return self._connection.is_ready()

    def read_raw(self):
        """Block until data is ready and return a signed 24-bit ADC value.

        Reads Channel A at Gain 128.

        Returns:
            int: Signed 24-bit ADC value (-8 388 608 to +8 388 607).
        """
        return self._connection.read_raw(25)


class _HX711FullBase(HX711Minimal):
    """Shared full interface of the HX711, HX710A and HX710B.

    Holds the pulse count of the selected channel / gain / rate, multi-sample
    averaging, tare, scale calibration and power management. The chips differ
    only in what the pulse count selects (set_gain on the HX711, set_rate plus
    a 26-pulse auxiliary reading on the HX710A/B), which the subclasses add.
    """

    def __init__(self, connection):
        """Initialize with the default 25-pulse setting (gain 128 / 10 SPS), offset 0, and scale 1.0.

        Args:
            connection: Configured HX711 connection.
        """
        self._pulses = 25
        self._offset = 0
        self._scale = 1.0
        super().__init__(connection)

    def read_raw(self):
        """Block until data is ready and return a signed 24-bit ADC value.

        Uses the currently selected pulse count (channel / gain / rate).

        Returns:
            int: Signed 24-bit ADC value (-8 388 608 to +8 388 607).
        """
        return self._connection.read_raw(self._pulses)

    def _select(self, table, key, message):
        """Look key up in table, store its pulse count and apply it with one dummy read."""
        if key not in table:
            raise ValueError(message)
        self._pulses = table[key]
        self._connection.read_raw(self._pulses)

    def read_average(self, times=10):
        """Return the average of multiple raw ADC readings.

        Args:
            times: Number of readings to average (default 10).

        Returns:
            int: Average signed 24-bit ADC value.
        """
        total = 0
        for _ in range(times):
            total += self.read_raw()
        return total // times

    def tare(self, times=10):
        """Capture the current average reading as the zero offset.

        Args:
            times: Number of readings to average for the tare (default 10).
        """
        self._offset = self.read_average(times)

    def get_offset(self):
        """Return the current tare offset.

        Returns:
            int: Stored tare offset captured by the last tare() call.
        """
        return self._offset

    def set_scale(self, factor):
        """Set the calibration scale factor.

        Calibrate by placing a known weight W on the scale after taring, then:
        factor = (read_average() - get_offset()) / W

        Args:
            factor: Scale factor (ADC counts per unit weight).
        """
        self._scale = float(factor)

    def get_scale(self):
        """Return the current calibration scale factor.

        Returns:
            float: Stored scale factor set by the last set_scale() call.
        """
        return self._scale

    def read_weight(self, times=1):
        """Return the calibrated weight in the units defined by the scale factor.

        Computes (read_average(times) - offset) / scale.

        Args:
            times: Number of readings to average (default 1).

        Returns:
            float: Calibrated weight value.
        """
        return (self.read_average(times) - self._offset) / self._scale

    def power_down(self):
        """Enter power-down mode.

        Holds PD_SCK HIGH for >60 µs via the connection.
        """
        self._connection.power_down()

    def power_up(self):
        """Exit power-down mode, reset the chip, and discard the settling conversion.

        Resets the chip to its default input (HX711: Channel A, Gain 128;
        HX710A/B: differential input, 10 SPS) and discards the first post-reset
        conversion. Resets the internal pulse count to 25 regardless of the
        previously selected gain or rate.
        """
        self._connection.power_up()
        self._pulses = 25
        self._connection.read_raw(25)


class HX711Full(_HX711FullBase):
    """HX711 full interface — extends HX711Minimal with gain, tare, and calibration.

    Adds gain selection (Channel A Gain 128/64, Channel B Gain 32), multi-sample
    averaging, tare offset capture, scale factor calibration, and power management.

    Args:
        connection: Configured HX711 connection (HX711Connection for the target platform).
    """

    _GAIN_TO_PULSES = {128: 25, 32: 26, 64: 27}

    def set_gain(self, gain):
        """Select the input channel and gain.

        The new setting takes effect after the next conversion. This method
        issues one dummy read to apply the new gain before returning.

        Args:
            gain: 128 (Channel A), 64 (Channel A), or 32 (Channel B).

        Raises:
            ValueError: If gain is not 128, 64, or 32.
        """
        self._select(self._GAIN_TO_PULSES, gain, "gain must be 128, 64, or 32")
