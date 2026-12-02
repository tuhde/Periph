"""AK8975 3-axis magnetometer module (Asahi Kasei Microdevices).

Hall-sensor electronic compass with a 13-bit output (0.3 µT/LSB typical,
±1229 µT) in a 16-bit two's-complement register, single-measurement mode
(7.3 ms typical, 9 ms maximum), a self-test mode with an internal magnetic
source and a fuse ROM with per-axis sensitivity-adjustment values.

Communicates over I²C at 0x0C–0x0F (CAD1/CAD0; the CSB pin must be tied to
VID). Register addresses are 8 bits; the six data bytes and ST2 are read in
one burst from 0x03. The driver reads the sensitivity-adjustment values
(ASAX/Y/Z) from the fuse ROM once at construction and applies them to every
measurement.

The driver is platform-agnostic — it only calls the connection interface.
The same file is used on MicroPython, CircuitPython, and Linux hosts.
"""

import math
import time

from periph.connection.register import to_signed

_REG_WIA = 0x00
_REG_INFO = 0x01
_REG_ST1 = 0x02
_REG_HXL = 0x03
_REG_ST2 = 0x09
_REG_CNTL = 0x0A
_REG_ASTC = 0x0C
_REG_I2CDIS = 0x0F
_REG_ASAX = 0x10

_WIA_VALUE = 0x48
_MODE_POWER_DOWN = 0x00
_MODE_SINGLE = 0x01
_MODE_SELF_TEST = 0x08
_MODE_FUSE_ROM = 0x0F
_ASTC_SELF = 0x40
_I2CDIS_KEY = 0x1B

_ST1_DRDY = 0x01
_ST2_HOFL = 0x08
_ST2_DERR = 0x04

# Microtesla per count (typical sensitivity).
_UT_PER_COUNT = 0.3

# Measurement timeout in ms (the chip needs 9 ms at most).
_TIMEOUT_MS = 20


def _delay_ms(ms):
    """Sleep for ``ms`` milliseconds (fractions allowed)."""
    if ms <= 0:
        return
    if hasattr(time, 'sleep_us'):
        time.sleep_us(int(ms * 1000))
    else:
        time.sleep(ms / 1000.0)


class AK8975Error(OSError):
    """AK8975 error: wrong WIA, a measurement timeout, HOFL or DERR."""


class AK8975Minimal:
    """AK8975 minimal interface — 3-axis magnetometer, the field in µT with one call.

    Default behaviour (baked into Minimal):
        - Single-measurement mode on every call; the chip returns to
          power-down by itself afterwards
        - Sensitivity adjustment from the fuse ROM (ASAX/Y/Z) applied

    Args:
        connection: ``RegisterConnection`` (I²C, ``reg_bytes`` = 1) pointing
            at the device (0x0C–0x0F).

    Raises:
        AK8975Error: If WIA is not 0x48.
    """

    def __init__(self, connection):
        self._connection = connection
        self._asa = (128, 128, 128)
        self._init_minimal()

    def _init_minimal(self):
        if self._read(_REG_WIA) != _WIA_VALUE:
            raise AK8975Error('AK8975 not found (WIA != 0x48)')
        self._write(_REG_CNTL, _MODE_POWER_DOWN)
        _delay_ms(0.1)
        self._write(_REG_CNTL, _MODE_FUSE_ROM)
        _delay_ms(0.1)
        asa = self._connection.read_reg(_REG_ASAX, 3)
        self._asa = (asa[0], asa[1], asa[2])
        self._write(_REG_CNTL, _MODE_POWER_DOWN)
        _delay_ms(0.1)

    def _read(self, reg):
        return self._connection.read_reg(reg, 1)[0]

    def _write(self, reg, value):
        self._connection.write_reg(reg, value)

    def _adjust(self, raw, axis):
        return raw * ((self._asa[axis] - 128) * 0.5 / 128.0 + 1.0)

    def _wait_drdy(self):
        waited = 0
        while not self._read(_REG_ST1) & _ST1_DRDY:
            if waited >= _TIMEOUT_MS:
                raise AK8975Error('AK8975 measurement timeout')
            _delay_ms(1)
            waited += 1

    def _measure_raw(self, mode=_MODE_SINGLE):
        """Run one measurement in ``mode`` and return the raw (x, y, z) counts."""
        self._write(_REG_CNTL, mode)
        self._wait_drdy()
        return self._read_data()

    def _read_data(self):
        d = self._connection.read_reg(_REG_HXL, 7)
        if d[6] & (_ST2_HOFL | _ST2_DERR):
            raise AK8975Error('AK8975 data invalid (ST2 = 0x%02X)' % d[6])
        return (to_signed(d[0] | (d[1] << 8), 16),
                to_signed(d[2] | (d[3] << 8), 16),
                to_signed(d[4] | (d[5] << 8), 16))

    def _field(self, raw):
        return tuple(self._adjust(raw[i], i) * _UT_PER_COUNT for i in range(3))

    def read_field(self):
        """Measure the magnetic field (single measurement).

        Returns:
            tuple: (x, y, z) in µT, sensitivity-adjusted.

        Raises:
            AK8975Error: On a timeout (20 ms), HOFL (overflow) or DERR (read error).
        """
        return self._field(self._measure_raw())


class AK8975Full(AK8975Minimal):
    """AK8975 full interface — raw data, status, self-test, offset, heading, DRDY interrupt.

    Args:
        connection: ``RegisterConnection`` (I²C, ``reg_bytes`` = 1); an
            optional ``int_pin`` attribute (InputPin on DRDY) is used by
            ``on_interrupt()``.
    """

    def __init__(self, connection):
        AK8975Minimal.__init__(self, connection)
        self._offset = (0.0, 0.0, 0.0)
        self._callback = None
        self._int_pin_used = None
        self._poll_stop = True

    def read_field(self):
        """Measure the magnetic field with the software offset subtracted.

        Returns:
            tuple: (x, y, z) in µT, sensitivity-adjusted and offset-corrected.

        Raises:
            AK8975Error: On a timeout (20 ms), HOFL (overflow) or DERR (read error).
        """
        f = self._field(self._measure_raw())
        return (f[0] - self._offset[0], f[1] - self._offset[1], f[2] - self._offset[2])

    def read_raw(self):
        """Measure and return the raw signed counts (no sensitivity adjustment).

        Returns:
            tuple: (x, y, z) raw counts (−4096…+4095).
        """
        return self._measure_raw()

    def read_status(self):
        """Decode ST1 and ST2.

        Reading ST2 clears DRDY.

        Returns:
            tuple: (drdy, hofl, derr) booleans.
        """
        st1 = self._read(_REG_ST1)
        st2 = self._read(_REG_ST2)
        return (bool(st1 & _ST1_DRDY), bool(st2 & _ST2_HOFL), bool(st2 & _ST2_DERR))

    def read_sensitivity(self):
        """Return the fuse-ROM sensitivity-adjustment values.

        Returns:
            tuple: (asax, asay, asaz) as read at construction.
        """
        return self._asa

    def heading(self, declination_deg=0.0):
        """Compute the compass heading from a fresh measurement (board flat).

        Args:
            declination_deg: Magnetic declination in degrees, added to the heading.

        Returns:
            float: Heading in degrees, 0–360.
        """
        x, y, _ = self.read_field()
        return (math.atan2(y, x) * 180.0 / math.pi + declination_deg + 360.0) % 360.0

    def self_test(self):
        """Run the self-test (internal magnetic source).

        Returns:
            tuple: (passed, (x, y, z)) with the sensitivity-adjusted counts;
            passed when −100 ≤ X ≤ 100, −100 ≤ Y ≤ 100 and −1000 ≤ Z ≤ −300.
        """
        self._write(_REG_CNTL, _MODE_POWER_DOWN)
        _delay_ms(0.1)
        self._write(_REG_ASTC, _ASTC_SELF)
        try:
            raw = self._measure_raw(_MODE_SELF_TEST)
        finally:
            self._write(_REG_ASTC, 0x00)
        x, y, z = (self._adjust(raw[i], i) for i in range(3))
        passed = -100 <= x <= 100 and -100 <= y <= 100 and -1000 <= z <= -300
        return (passed, (x, y, z))

    def power_down(self):
        """Set power-down mode (CNTL = 0x00)."""
        self._write(_REG_CNTL, _MODE_POWER_DOWN)

    def who_am_i(self):
        """Read the device ID.

        Returns:
            int: WIA (0x48).
        """
        return self._read(_REG_WIA)

    def info(self):
        """Read the AKM device information register.

        Returns:
            int: INFO.
        """
        return self._read(_REG_INFO)

    def set_offset(self, x, y, z):
        """Set the software hard-iron offset subtracted from ``read_field``.

        Args:
            x: X offset in µT.
            y: Y offset in µT.
            z: Z offset in µT.
        """
        self._offset = (float(x), float(y), float(z))

    def get_offset(self):
        """Return the software hard-iron offset.

        Returns:
            tuple: (x, y, z) in µT.
        """
        return self._offset

    def calibrate(self, seconds=10.0):
        """Min/max hard-iron calibration; rotate the board while it runs.

        The offset (midpoint of the min/max range per axis) is stored and
        applied by ``read_field``.

        Args:
            seconds: Duration of the calibration.

        Returns:
            tuple: The stored (x, y, z) offset in µT.
        """
        self._offset = (0.0, 0.0, 0.0)
        lo = [None, None, None]
        hi = [None, None, None]
        deadline = time.time() + seconds
        while True:
            try:
                f = self._field(self._measure_raw())
            except AK8975Error:
                f = None
            if f is not None:
                for i in range(3):
                    if lo[i] is None or f[i] < lo[i]:
                        lo[i] = f[i]
                    if hi[i] is None or f[i] > hi[i]:
                        hi[i] = f[i]
            if time.time() >= deadline:
                break
            _delay_ms(10)
        if lo[0] is not None:
            self._offset = tuple((lo[i] + hi[i]) / 2.0 for i in range(3))
        return self._offset

    def disable_i2c(self, confirm):
        """Disable the I²C interface (writes 0x1B to I2CDIS).

        Irreversible until VDD/VID are power-cycled.

        Args:
            confirm: Must be ``True``.

        Raises:
            ValueError: If ``confirm`` is not ``True``.
        """
        if confirm is not True:
            raise ValueError('disable_i2c requires confirm=True')
        self._write(_REG_I2CDIS, _I2CDIS_KEY)

    def poll_interrupt(self):
        """Report whether DRDY is set (reads ST1, does not clear it).

        Returns:
            bool: True when a measurement has finished.
        """
        return bool(self._read(_REG_ST1) & _ST1_DRDY)

    def on_interrupt(self, callback, int_pin=None):
        """Subscribe to DRDY (rising edge) or poll every 5 ms.

        Starts a single measurement now and another after every delivery, so
        ``callback(x, y, z)`` receives the offset-corrected field in µT
        continuously until ``off_interrupt()``. The driver reads the data
        (which clears DRDY).

        Args:
            callback: Callable(x, y, z).
            int_pin: Optional InputPin on DRDY, else connection.int_pin.
        """
        self._callback = callback
        pin = int_pin if int_pin is not None else getattr(self._connection, 'int_pin', None)
        self._int_pin_used = pin
        self._write(_REG_CNTL, _MODE_SINGLE)
        if pin is not None:
            from periph.connection.input_pin import InputPin
            pin.on_edge(self._int_handler, InputPin.RISING)
        else:
            try:
                import _thread
            except ImportError:
                import threading
                self._poll_stop = False
                threading.Thread(target=self._poll_loop, daemon=True).start()
                return
            self._poll_stop = False
            _thread.start_new_thread(self._poll_loop, ())

    def off_interrupt(self):
        """Unsubscribe, stop delivery and enter power-down."""
        if self._int_pin_used is not None:
            self._int_pin_used.off_edge(self._int_handler)
            self._int_pin_used = None
        self._poll_stop = True
        self._callback = None
        self._write(_REG_CNTL, _MODE_POWER_DOWN)

    def _int_handler(self):
        cb = self._callback
        if cb is None:
            return
        try:
            f = self._field(self._read_data())
            x, y, z = (f[0] - self._offset[0], f[1] - self._offset[1], f[2] - self._offset[2])
        except AK8975Error:
            x = None
        self._write(_REG_CNTL, _MODE_SINGLE)
        if x is not None:
            cb(x, y, z)

    def _poll_loop(self):
        while not self._poll_stop:
            if self._callback is not None and self.poll_interrupt():
                self._int_handler()
            _delay_ms(5)
