"""MAG3110 3-axis magnetometer module (Freescale / NXP Xtrinsic).

Digital 3-axis magnetometer: ±1000 µT full scale, 16-bit signed output at
0.10 µT/LSB, 80 Hz … 0.08 Hz output data rate with 16–128× oversampling,
user offset registers, an 8-bit die temperature and a data-ready output
(INT1, active high).

Communicates over I²C at 0x0E (the FXMS3110CD variant at 0x0F). Register
addresses are 8 bits; the six data bytes (X, Y, Z, each big-endian) are read
in one burst that must start at OUT_X_MSB (0x01).

The driver is platform-agnostic — it only calls the connection interface.
The same file is used on MicroPython, CircuitPython, and Linux hosts.
"""

import math
import time

from periph.connection.register import to_signed

_REG_DR_STATUS = 0x00
_REG_OUT_X_MSB = 0x01
_REG_WHO_AM_I = 0x07
_REG_OFF_X_MSB = 0x09
_REG_DIE_TEMP = 0x0F
_REG_CTRL_REG1 = 0x10
_REG_CTRL_REG2 = 0x11

_WHO_AM_I_VALUE = 0xC4

_CTRL1_AC = 0x01
_CTRL1_TM = 0x02
_CTRL1_FR = 0x04
_CTRL1_DEFAULT = 0x01          # 80 Hz, OSR 16, active

_CTRL2_AUTO_MRST_EN = 0x80
_CTRL2_RAW = 0x20
_CTRL2_MAG_RST = 0x10

_DR_ZYXDR = 0x08

# Microtesla per count (datasheet: 0.10 µT/LSB).
_UT_PER_COUNT = 0.1

# Minimum data-ready timeout in ms.
_TIMEOUT_MS = 100

# Offset register limit in counts.
_OFFSET_LIMIT = 10000


def _delay_ms(ms):
    """Sleep for ``ms`` milliseconds (fractions allowed)."""
    if ms <= 0:
        return
    if hasattr(time, 'sleep_us'):
        time.sleep_us(int(ms * 1000))
    else:
        time.sleep(ms / 1000.0)


class MAG3110Error(OSError):
    """MAG3110 error: wrong WHO_AM_I or a data-ready timeout."""


class MAG3110Minimal:
    """MAG3110 minimal interface — 3-axis magnetometer, the field in µT with one call.

    Default behaviour (baked into Minimal):
        - ACTIVE at 80 Hz with 16× oversampling (CTRL_REG1 = 0x01)
        - Automatic magnetic sensor resets on (CTRL_REG2 = 0x80)
        - User offsets applied (RAW = 0, offsets 0), full 16-bit reads

    Args:
        connection: ``RegisterConnection`` (I²C, ``reg_bytes`` = 1) pointing
            at the device (0x0E).

    Raises:
        MAG3110Error: If WHO_AM_I is not 0xC4.
    """

    def __init__(self, connection):
        self._connection = connection
        self._fast = False
        self._raw_mode = False
        self._timeout_ms = _TIMEOUT_MS
        if self._read(_REG_WHO_AM_I) != _WHO_AM_I_VALUE:
            raise MAG3110Error('MAG3110 not found (WHO_AM_I != 0xC4)')
        self._write(_REG_CTRL_REG2, _CTRL2_AUTO_MRST_EN)
        self._write(_REG_CTRL_REG1, self._read(_REG_CTRL_REG1) & ~_CTRL1_AC & 0xFF)
        self._write(_REG_CTRL_REG1, _CTRL1_DEFAULT)

    def _read(self, reg):
        return self._connection.read_reg(reg, 1)[0]

    def _write(self, reg, value):
        self._connection.write_reg(reg, value)

    def _wait_ready(self):
        waited = 0
        while not self._read(_REG_DR_STATUS) & _DR_ZYXDR:
            if waited >= self._timeout_ms:
                raise MAG3110Error('MAG3110 data-ready timeout')
            _delay_ms(1)
            waited += 1

    def _read_data(self):
        """Burst-read the data registers from OUT_X_MSB (clears ZYXDR)."""
        if self._fast:
            d = self._connection.read_reg(_REG_OUT_X_MSB, 3)
            return (to_signed(d[0], 8) * 256, to_signed(d[1], 8) * 256, to_signed(d[2], 8) * 256)
        d = self._connection.read_reg(_REG_OUT_X_MSB, 6)
        return (to_signed((d[0] << 8) | d[1], 16),
                to_signed((d[2] << 8) | d[3], 16),
                to_signed((d[4] << 8) | d[5], 16))

    @staticmethod
    def _to_ut(raw):
        return (raw[0] * _UT_PER_COUNT, raw[1] * _UT_PER_COUNT, raw[2] * _UT_PER_COUNT)

    def read_raw(self):
        """Wait for new data and return the signed counts.

        Returns:
            tuple: (x, y, z) counts (0.10 µT each).

        Raises:
            MAG3110Error: If ZYXDR is not set within the timeout (100 ms at 80 Hz).
        """
        self._wait_ready()
        return self._read_data()

    def read_field(self):
        """Wait for new data and return the magnetic field.

        Returns:
            tuple: (x, y, z) in µT.

        Raises:
            MAG3110Error: If ZYXDR is not set within the timeout (100 ms at 80 Hz).
        """
        return self._to_ut(self.read_raw())


class MAG3110Full(MAG3110Minimal):
    """MAG3110 full interface — rate, modes, triggered measurement, offsets, temperature, heading, INT1.

    Args:
        connection: ``RegisterConnection`` (I²C, ``reg_bytes`` = 1); an
            optional ``int_pin`` attribute (InputPin on INT1) is used by
            ``on_interrupt()``.

    Raises:
        MAG3110Error: If WHO_AM_I is not 0xC4.
    """

    def __init__(self, connection):
        MAG3110Minimal.__init__(self, connection)
        self._callback = None
        self._int_pin_used = None
        self._poll_stop = True

    def _write_ctrl1(self, value):
        """Write CTRL_REG1 through STANDBY; AC is taken from ``value``."""
        current = self._read(_REG_CTRL_REG1)
        if current & _CTRL1_AC:
            self._write(_REG_CTRL_REG1, current & ~_CTRL1_AC & 0xFF)
        self._write(_REG_CTRL_REG1, value)

    def _write_ctrl2(self, extra=0):
        self._write(_REG_CTRL_REG2,
                    _CTRL2_AUTO_MRST_EN | (_CTRL2_RAW if self._raw_mode else 0) | extra)

    def set_rate(self, odr_hz, oversampling=16):
        """Select the output data rate and oversampling ratio.

        Picks the ``DR`` code whose ODR (``80 / 2^(DR + OS)`` Hz) is nearest to
        ``odr_hz``; the device passes through STANDBY and its mode is restored.

        Args:
            odr_hz: Requested output data rate in Hz (> 0).
            oversampling: 16, 32, 64 or 128.

        Raises:
            ValueError: On an invalid oversampling ratio or a rate ≤ 0.
        """
        if oversampling not in (16, 32, 64, 128):
            raise ValueError('oversampling must be 16, 32, 64 or 128')
        if not odr_hz > 0:
            raise ValueError('odr_hz must be > 0')
        os_code = (16, 32, 64, 128).index(oversampling)
        best = 0
        for dr in range(8):
            if abs(80.0 / (1 << (dr + os_code)) - odr_hz) < abs(80.0 / (1 << (best + os_code)) - odr_hz):
                best = dr
        current = self._read(_REG_CTRL_REG1)
        self._write_ctrl1((best << 5) | (os_code << 3) | (current & (_CTRL1_FR | _CTRL1_AC)))
        self._timeout_ms = max(_TIMEOUT_MS, 2 * 1000.0 * (1 << (best + os_code)) / 80.0)

    def get_rate(self):
        """Read the output data rate and oversampling ratio from CTRL_REG1.

        Returns:
            tuple: (odr_hz, oversampling).
        """
        c = self._read(_REG_CTRL_REG1)
        dr = c >> 5
        os_code = (c >> 3) & 0x03
        return (80.0 / (1 << (dr + os_code)), 16 << os_code)

    def standby(self):
        """Enter STANDBY (AC ← 0)."""
        self._write(_REG_CTRL_REG1, self._read(_REG_CTRL_REG1) & ~(_CTRL1_AC | _CTRL1_TM) & 0xFF)

    def active(self):
        """Enter ACTIVE: continuous measurements at the programmed ODR (AC ← 1)."""
        self._write(_REG_CTRL_REG1, (self._read(_REG_CTRL_REG1) & ~_CTRL1_TM & 0xFF) | _CTRL1_AC)

    def trigger(self):
        """Triggered single measurement from STANDBY (TM ← 1); the device stays in STANDBY.

        Returns:
            tuple: (x, y, z) in µT.

        Raises:
            MAG3110Error: If ZYXDR is not set within the timeout.
        """
        self.standby()
        self._read_data()                                    # clear a stale ZYXDR
        self._write(_REG_CTRL_REG1, (self._read(_REG_CTRL_REG1) & ~_CTRL1_AC & 0xFF) | _CTRL1_TM)
        return self.read_field()

    def set_fast_read(self, on):
        """Enable or disable Fast Read (FR): only the 8-bit MSB registers are read.

        With FR the resolution is 256 counts (25.6 µT). The device passes
        through STANDBY and its mode is restored.

        Args:
            on: True for 8-bit reads.
        """
        current = self._read(_REG_CTRL_REG1)
        value = (current | _CTRL1_FR) if on else (current & ~_CTRL1_FR & 0xFF)
        self._write_ctrl1(value & ~_CTRL1_TM & 0xFF)
        self._fast = bool(on)

    def set_raw_mode(self, raw):
        """Select raw data (no user offset) or offset-corrected data (RAW bit).

        Args:
            raw: True for raw data (factory calibration still applied).
        """
        self._raw_mode = bool(raw)
        self._write_ctrl2()

    def set_offsets(self, x, y, z):
        """Write the user offset registers (applied when RAW = 0).

        Args:
            x: X offset in counts (±10000).
            y: Y offset in counts (±10000).
            z: Z offset in counts (±10000).

        Raises:
            ValueError: If an offset is outside ±10000.
        """
        data = bytearray()
        for v in (x, y, z):
            v = int(v)
            if v < -_OFFSET_LIMIT or v > _OFFSET_LIMIT:
                raise ValueError('offset must be within ±10000 counts')
            word = (v << 1) & 0xFFFF
            data.append(word >> 8)
            data.append(word & 0xFF)
        self._connection.write_reg(_REG_OFF_X_MSB, bytes(data))

    def get_offsets(self):
        """Read the user offset registers.

        Returns:
            tuple: (x, y, z) offsets in counts.
        """
        d = self._connection.read_reg(_REG_OFF_X_MSB, 6)
        return tuple(to_signed((d[i] << 8) | d[i + 1], 16) >> 1 for i in (0, 2, 4))

    def calibrate_offsets(self, samples=100):
        """Hard-iron calibration; rotate the board through all orientations while it runs.

        Samples ``samples`` raw readings (RAW = 1), then stores
        ``(max + min) / 2`` per axis in the offset registers and restores the
        previous RAW setting.

        Args:
            samples: Number of readings (at 80 Hz, 100 samples take 1.25 s).

        Returns:
            tuple: The stored (x, y, z) offsets in counts.

        Raises:
            ValueError: If ``samples`` < 1.
            MAG3110Error: On a data-ready timeout.
        """
        if samples < 1:
            raise ValueError('samples must be >= 1')
        was_raw = self._raw_mode
        self.set_raw_mode(True)
        try:
            lo = [32767] * 3
            hi = [-32768] * 3
            for _ in range(samples):
                r = self.read_raw()
                for i in range(3):
                    if r[i] < lo[i]:
                        lo[i] = r[i]
                    if r[i] > hi[i]:
                        hi[i] = r[i]
        finally:
            self.set_raw_mode(was_raw)
        off = tuple(max(-_OFFSET_LIMIT, min(_OFFSET_LIMIT, int((lo[i] + hi[i]) / 2)))
                    for i in range(3))
        self.set_offsets(*off)
        return off

    def read_temperature(self):
        """Read the die temperature (1 °C/LSB, offset not trimmed).

        Returns:
            float: Temperature in °C.
        """
        return float(to_signed(self._read(_REG_DIE_TEMP), 8))

    def read_status(self):
        """Read DR_STATUS.

        Returns:
            int: DR_STATUS (ZYXOW … XDR flags).
        """
        return self._read(_REG_DR_STATUS)

    def sensor_reset(self):
        """One-shot magnetic sensor reset (Mag_RST); waits until it self-clears.

        Raises:
            MAG3110Error: If Mag_RST does not clear within 100 ms.
        """
        self._write_ctrl2(_CTRL2_MAG_RST)
        waited = 0
        while self._read(_REG_CTRL_REG2) & _CTRL2_MAG_RST:
            if waited >= _TIMEOUT_MS:
                raise MAG3110Error('MAG3110 sensor reset timeout')
            _delay_ms(1)
            waited += 1

    def who_am_i(self):
        """Read the device ID.

        Returns:
            int: WHO_AM_I (0xC4).
        """
        return self._read(_REG_WHO_AM_I)

    def heading(self):
        """Compute the compass heading from a fresh reading (board level, no tilt compensation).

        Returns:
            float: Heading in degrees, 0–360, from ``atan2(y, x)``.
        """
        x, y, _ = self.read_field()
        return (math.atan2(y, x) * 180.0 / math.pi + 360.0) % 360.0

    def poll_interrupt(self):
        """Report whether ZYXDR is set (reads DR_STATUS only, does not clear INT1).

        Returns:
            bool: True when new data is available.
        """
        return bool(self._read(_REG_DR_STATUS) & _DR_ZYXDR)

    def on_interrupt(self, callback, int_pin=None):
        """Subscribe to INT1 (rising edge) or poll at the ODR period.

        ``callback(x, y, z)`` receives the field in µT for every new sample
        until ``off_interrupt()``; the driver reads the data (clearing INT1).

        Args:
            callback: Callable(x, y, z).
            int_pin: Optional InputPin on INT1, else connection.int_pin.
        """
        self._callback = callback
        pin = int_pin if int_pin is not None else getattr(self._connection, 'int_pin', None)
        self._int_pin_used = pin
        if pin is not None:
            from periph.connection.input_pin import InputPin
            pin.on_edge(self._int_handler, InputPin.RISING)
            self._read_data()                                # clear a pending INT1
            return
        self._poll_stop = False
        try:
            import _thread
            _thread.start_new_thread(self._poll_loop, ())
        except ImportError:
            import threading
            threading.Thread(target=self._poll_loop, daemon=True).start()

    def off_interrupt(self):
        """Unsubscribe and stop the polling task."""
        if self._int_pin_used is not None:
            self._int_pin_used.off_edge(self._int_handler)
            self._int_pin_used = None
        self._poll_stop = True
        self._callback = None

    def _int_handler(self):
        cb = self._callback
        if cb is None:
            return
        x, y, z = self._to_ut(self._read_data())
        cb(x, y, z)

    def _poll_loop(self):
        odr, _ = self.get_rate()
        period_ms = 1000.0 / odr
        while not self._poll_stop:
            if self._callback is not None and self.poll_interrupt():
                self._int_handler()
            _delay_ms(period_ms)
