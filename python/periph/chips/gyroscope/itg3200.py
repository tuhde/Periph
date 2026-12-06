"""ITG3200 — three-axis MEMS gyroscope (InvenSense).

Three 16-bit ADCs, fixed full-scale range of ±2000 °/s (14.375 LSB per °/s),
programmable low-pass filter and sample rate (up to 8 kHz), die-temperature
sensor, selectable clock source and a data-ready / PLL-ready interrupt.
I²C address 0x68 (AD0 = 0) or 0x69 (AD0 = 1).
The same driver file is used on MicroPython, CircuitPython, and Linux hosts.

All rate registers are 16-bit big-endian two's complement; rates are returned
in °/s, the temperature in °C.

Args:
    connection: RegisterConnection (I²C) pointing at the device (0x68 / 0x69).
"""

import time

from periph.connection.register import to_signed

try:
    import threading as _threading
    _LINUX = True
except ImportError:
    _LINUX = False


I2C_ADDRESS = 0x68

_REG_WHO_AM_I  = 0x00
_REG_SMPLRT_DIV = 0x15
_REG_DLPF_FS   = 0x16
_REG_INT_CFG   = 0x17
_REG_INT_STATUS = 0x1A
_REG_TEMP_OUT_H = 0x1B
_REG_GYRO_XOUT_H = 0x1D
_REG_PWR_MGM   = 0x3E

_FS_SEL        = 0x18   # FS_SEL = 3 (±2000 °/s), must always be written
_PWR_PLL_X     = 0x01
_PWR_RESET     = 0x80
_PWR_SLEEP     = 0x40
_PWR_STBY_SHIFT = 3     # STBY_ZG = bit 3, STBY_YG = bit 4, STBY_XG = bit 5
_PWR_CLK_MASK  = 0x07

_INT_ENABLE_MASK = 0x05  # ITG_RDY_EN | RAW_RDY_EN
_INT_CFG_PIN_MASK = 0xF0

_SENSITIVITY = 14.375    # LSB per °/s
_DLPF_BANDWIDTHS = {256: 0, 188: 1, 98: 2, 42: 3, 20: 4, 10: 5, 5: 6}
_DEFAULT_DIV = 7         # 1 kHz output rate at the 8 kHz internal rate


def _int16(msb, lsb):
    return to_signed((msb << 8) | lsb, 16)


class ITG3200Minimal:
    """ITG3200 three-axis gyroscope — minimal interface.

    Writes the working configuration at construction and reads angular rates
    in °/s.

    Default configuration (written at construction):
        - ±2000 °/s (the only valid range), DLPF 256 Hz (8 kHz internal rate)
        - ``SMPLRT_DIV`` = 7 (1 kHz output rate)
        - PLL clock from the X gyro, interrupts off

    Wait at least 20 ms after power-on before constructing the driver.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    def __init__(self, connection):
        self._connection = connection
        self._offset = (0.0, 0.0, 0.0)
        self._dlpf = 0
        self._div = _DEFAULT_DIV
        self._int_cfg = 0x00
        self._pwr = _PWR_PLL_X
        self._apply_defaults()

    def _apply_defaults(self):
        self._dlpf = 0
        self._div = _DEFAULT_DIV
        self._int_cfg = 0x00
        self._pwr = _PWR_PLL_X
        self._connection.write_reg(_REG_DLPF_FS, _FS_SEL | self._dlpf)
        self._connection.write_reg(_REG_SMPLRT_DIV, self._div)
        self._connection.write_reg(_REG_PWR_MGM, self._pwr)
        time.sleep(0.001)   # PLL settling

    def _read_counts(self, reg, n):
        data = self._connection.read_reg(reg, n)
        return [_int16(data[i], data[i + 1]) for i in range(0, n, 2)]

    def read_gyro(self):
        """Read the angular rates of all three axes in one 6-byte burst.

        Returns:
            tuple: ``(x, y, z)`` in °/s, minus the software zero-rate offset.
        """
        x, y, z = self._read_counts(_REG_GYRO_XOUT_H, 6)
        return (x / _SENSITIVITY - self._offset[0],
                y / _SENSITIVITY - self._offset[1],
                z / _SENSITIVITY - self._offset[2])


class ITG3200Full(ITG3200Minimal):
    """ITG3200 full interface — extends ITG3200Minimal with raw values, the
    temperature, sample rate, low-pass filter, clock source, axis standby,
    sleep/reset, a software zero-rate offset and the INT interrupt API.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    SOURCE_DATA_READY = 0x01
    SOURCE_PLL_READY  = 0x04

    def __init__(self, connection):
        super().__init__(connection)
        self._callback = None
        self._int_pin_used = None
        self._poll_stop = True
        self._poll_thread = None

    def _update(self, reg, clear, setbits):
        value = {_REG_INT_CFG: self._int_cfg, _REG_PWR_MGM: self._pwr}[reg]
        value = (value & ~clear & 0xFF) | setbits
        if reg == _REG_INT_CFG:
            self._int_cfg = value
        else:
            self._pwr = value
        self._connection.write_reg(reg, value)

    def _internal_rate(self):
        return 8000.0 if self._dlpf == 0 else 1000.0

    def read_raw(self):
        """Read the raw rate counts.

        Returns:
            tuple: ``(x, y, z)`` signed 16-bit counts (14.375 LSB per °/s).
        """
        return tuple(self._read_counts(_REG_GYRO_XOUT_H, 6))

    def read_temperature(self):
        """Read the die temperature.

        Returns:
            float: Temperature in °C (``35 + (raw + 13200) / 280``); meant for
            compensation, not a calibrated thermometer.
        """
        raw = self._read_counts(_REG_TEMP_OUT_H, 2)[0]
        return 35.0 + (raw + 13200) / 280.0

    def read_all(self):
        """Read temperature and the three rates in one 8-byte burst.

        Returns:
            tuple: ``(temperature_c, (x, y, z))`` with rates in °/s.
        """
        t, x, y, z = self._read_counts(_REG_TEMP_OUT_H, 8)
        return (35.0 + (t + 13200) / 280.0,
                (x / _SENSITIVITY - self._offset[0],
                 y / _SENSITIVITY - self._offset[1],
                 z / _SENSITIVITY - self._offset[2]))

    def set_sample_rate(self, hz):
        """Set the output sample rate via ``SMPLRT_DIV``.

        Args:
            hz: Rate in Hz; the internal rate is 8 kHz with the 256 Hz low-pass
                and 1 kHz otherwise, divided by ``SMPLRT_DIV + 1`` (1–255).

        Raises:
            ValueError: If the rate cannot be reached.
        """
        if hz <= 0:
            raise ValueError('hz must be positive')
        div = int(round(self._internal_rate() / hz)) - 1
        if div < 0 or div > 255:
            raise ValueError('sample rate not reachable')
        self._div = div
        self._connection.write_reg(_REG_SMPLRT_DIV, div)

    def get_sample_rate(self):
        """Return the configured output sample rate.

        Returns:
            float: Rate in Hz (``internal rate / (SMPLRT_DIV + 1)``).
        """
        return self._internal_rate() / (self._div + 1)

    def set_dlpf(self, bandwidth_hz):
        """Set the low-pass bandwidth (``DLPF_CFG``), keeping the output rate.

        The divider is recomputed (and clamped to 0–255) so the output rate
        stays as close as possible to the previous one.

        Args:
            bandwidth_hz: 256, 188, 98, 42, 20, 10 or 5.

        Raises:
            ValueError: If the bandwidth is not supported.
        """
        if bandwidth_hz not in _DLPF_BANDWIDTHS:
            raise ValueError('bandwidth_hz must be 256, 188, 98, 42, 20, 10 or 5')
        rate = self.get_sample_rate()
        self._dlpf = _DLPF_BANDWIDTHS[bandwidth_hz]
        self._div = max(0, min(255, int(round(self._internal_rate() / rate)) - 1))
        self._connection.write_reg(_REG_DLPF_FS, _FS_SEL | self._dlpf)
        self._connection.write_reg(_REG_SMPLRT_DIV, self._div)

    def set_clock_source(self, source):
        """Select the clock source (``CLK_SEL``) and wait for the PLL.

        Args:
            source: 0 internal oscillator, 1/2/3 PLL on the X/Y/Z gyro,
                4 external 32.768 kHz, 5 external 19.2 MHz reference.

        Raises:
            ValueError: If the source is not 0–5.
        """
        if not isinstance(source, int) or source < 0 or source > 5:
            raise ValueError('source must be 0..5')
        self._update(_REG_PWR_MGM, _PWR_CLK_MASK, source)
        time.sleep(0.001)

    def set_standby(self, x, y, z):
        """Put individual gyro axes into standby.

        Args:
            x: True to put the X gyro in standby.
            y: True to put the Y gyro in standby.
            z: True to put the Z gyro in standby.
        """
        bits = (0x20 if x else 0) | (0x10 if y else 0) | (0x08 if z else 0)
        self._update(_REG_PWR_MGM, 0x38, bits)

    def sleep(self):
        """Enter sleep mode (``SLEEP`` = 1); only the serial interface stays active."""
        self._update(_REG_PWR_MGM, 0, _PWR_SLEEP)

    def wake(self):
        """Leave sleep mode (``SLEEP`` = 0)."""
        self._update(_REG_PWR_MGM, _PWR_SLEEP, 0)

    def reset(self):
        """Reset the device (``H_RESET``), wait 50 ms and re-apply the defaults."""
        self._connection.write_reg(_REG_PWR_MGM, _PWR_RESET)
        time.sleep(0.050)
        self._apply_defaults()

    def calibrate(self, samples=100):
        """Average the rate at rest and store it as the zero-rate offset.

        Keep the sensor still while this runs. The previous offset is
        replaced; ``read_gyro`` and ``read_all`` subtract the new one.

        Args:
            samples: Number of readings to average (≥ 1).

        Returns:
            tuple: The new offset ``(x, y, z)`` in °/s.
        """
        if samples < 1:
            raise ValueError('samples must be >= 1')
        period = 1.0 / self.get_sample_rate()
        sx = sy = sz = 0
        for _ in range(samples):
            x, y, z = self._read_counts(_REG_GYRO_XOUT_H, 6)
            sx += x
            sy += y
            sz += z
            time.sleep(period)
        self._offset = (sx / samples / _SENSITIVITY,
                        sy / samples / _SENSITIVITY,
                        sz / samples / _SENSITIVITY)
        return self._offset

    def set_offset(self, x, y, z):
        """Set the software zero-rate offset subtracted from every rate.

        Args:
            x: X offset in °/s.
            y: Y offset in °/s.
            z: Z offset in °/s.
        """
        self._offset = (float(x), float(y), float(z))

    def get_offset(self):
        """Return the software zero-rate offset.

        Returns:
            tuple: ``(x, y, z)`` in °/s.
        """
        return self._offset

    def who_am_i(self):
        """Read ``WHO_AM_I``.

        Returns:
            int: Register value (0x68 at the default address; bits 6:1 hold the I²C address).
        """
        return self._connection.read_reg(_REG_WHO_AM_I, 1)[0]

    # --- interrupt ---------------------------------------------------------

    def configure_interrupt(self, active_low=False, open_drain=False, latch=True,
                            any_read_clear=True):
        """Configure the INT pin without changing the enabled sources.

        Args:
            active_low: True for an active-low INT level.
            open_drain: True for an open-drain output (needs a pull-up).
            latch: True to latch until cleared, False for a 50 µs pulse.
            any_read_clear: True to clear the latch on any register read,
                False to clear it only by reading ``INT_STATUS``.
        """
        bits = ((0x80 if active_low else 0) | (0x40 if open_drain else 0) |
                (0x20 if latch else 0) | (0x10 if any_read_clear else 0))
        self._update(_REG_INT_CFG, _INT_CFG_PIN_MASK, bits)

    def enable_interrupt(self, source):
        """Enable an interrupt source.

        Args:
            source: ``SOURCE_DATA_READY`` or ``SOURCE_PLL_READY``.

        Raises:
            ValueError: If the source is not a single ``SOURCE_*`` constant.
        """
        if source not in (self.SOURCE_DATA_READY, self.SOURCE_PLL_READY):
            raise ValueError('source must be SOURCE_DATA_READY or SOURCE_PLL_READY')
        self._update(_REG_INT_CFG, 0, source)

    def disable_interrupt(self, source):
        """Disable an interrupt source.

        Args:
            source: ``SOURCE_DATA_READY`` or ``SOURCE_PLL_READY``.

        Raises:
            ValueError: If the source is not a single ``SOURCE_*`` constant.
        """
        if source not in (self.SOURCE_DATA_READY, self.SOURCE_PLL_READY):
            raise ValueError('source must be SOURCE_DATA_READY or SOURCE_PLL_READY')
        self._update(_REG_INT_CFG, source, 0)

    def poll_interrupt(self):
        """Read ``INT_STATUS`` (this clears it).

        Returns:
            int: A mask of ``SOURCE_*`` constants.
        """
        return self._connection.read_reg(_REG_INT_STATUS, 1)[0] & _INT_ENABLE_MASK

    def on_interrupt(self, callback, int_pin=None):
        """Subscribe to data-ready events.

        Configures INT as push-pull, active high, latched with any-read clear,
        and enables the data-ready source. If ``int_pin`` is given it is
        wired directly; otherwise ``connection.int_pin`` is used, or a
        polling thread on Linux.

        Args:
            callback: Callable(status: int) receiving the ``SOURCE_*`` mask.
            int_pin: Optional InputPin for this call, overriding connection.int_pin.
        """
        self._callback = callback
        self.configure_interrupt(False, False, True, True)
        self.enable_interrupt(self.SOURCE_DATA_READY)
        pin = int_pin if int_pin is not None else getattr(self._connection, 'int_pin', None)
        self._int_pin_used = pin
        if pin is not None:
            from periph.connection.input_pin import InputPin
            pin.on_edge(self._int_handler, InputPin.RISING)
        elif _LINUX:
            self._poll_stop = False
            self._poll_thread = _threading.Thread(target=self._poll_loop, daemon=True)
            self._poll_thread.start()

    def off_interrupt(self):
        """Unsubscribe and disable the interrupt sources."""
        if self._int_pin_used is not None:
            self._int_pin_used.off_edge(self._int_handler)
            self._int_pin_used = None
        elif _LINUX:
            self._poll_stop = True
        self._callback = None
        self._update(_REG_INT_CFG, _INT_ENABLE_MASK, 0)

    def _int_handler(self):
        status = self.poll_interrupt()
        if self._callback:
            self._callback(status)

    def _poll_loop(self):
        while not self._poll_stop:
            status = self.poll_interrupt()
            if status and self._callback:
                self._callback(status)
            time.sleep(max(0.001, 1.0 / self.get_sample_rate()))
