"""IST8310 3-axis magnetometer module (iSentek).

AMR (anisotropic magnetoresistance) magnetometer with a 16-bit output
(3.3 LSB/µT, i.e. 0.3 µT/LSB), ±1600 µT on X/Y and ±2500 µT on Z, an on-chip
set/reset mechanism, temperature compensation, 1–200 Hz output data rate and
a DRDY output pin.

Communicates over I²C at 0x0C–0x0F (CAD0/CAD1; floating pins give 0x0E).
Register addresses are 8 bits; the six data bytes (X, Y, Z, each
little-endian) are read in one burst from 0x03.

The public datasheet (v1.8) has no register map: the registers used here
(WAI 0x00 = 0x10, STAT1, CNTL1/CNTL2, AVGCNTL, PDCNTL) come from open-source
drivers and are unverified on hardware.

The driver is platform-agnostic — it only calls the connection interface.
The same file is used on MicroPython, CircuitPython, and Linux hosts.
"""

import math
import time

from periph.connection.register import to_signed

_REG_WAI = 0x00
_REG_STAT1 = 0x02
_REG_DATAX_L = 0x03
_REG_CNTL1 = 0x0A
_REG_CNTL2 = 0x0B
_REG_AVGCNTL = 0x41
_REG_PDCNTL = 0x42

_WAI_VALUE = 0x10
_CNTL1_SINGLE = 0x01
_CNTL2_SRST = 0x01
_AVGCNTL_DEFAULT = 0x24
_PDCNTL_NORMAL = 0xC0

_STAT1_DRDY = 0x01
_STAT1_DOR = 0x02

# Counts per microtesla (datasheet: 3.3 LSB/µT).
_LSB_PER_UT = 3.3

# Measurement timeout in ms.
_TIMEOUT_MS = 50

# Power-on / reset completion time in ms.
_RESET_MS = 50

_AVG_CODES = {1: 0, 2: 1, 4: 2, 8: 3, 16: 4}


def _delay_ms(ms):
    """Sleep for ``ms`` milliseconds (fractions allowed)."""
    if ms <= 0:
        return
    if hasattr(time, 'sleep_us'):
        time.sleep_us(int(ms * 1000))
    else:
        time.sleep(ms / 1000.0)


class IST8310Error(OSError):
    """IST8310 error: wrong WAI or a measurement timeout."""


class IST8310Minimal:
    """IST8310 minimal interface — 3-axis magnetometer, the field in µT with one call.

    Default behaviour (baked into Minimal):
        - Single-measurement mode on every call (CNTL1 = 0x01)
        - 16-sample averaging on all axes (AVGCNTL = 0x24)
        - Normal pulse duration (PDCNTL = 0xC0)

    Args:
        connection: ``RegisterConnection`` (I²C, ``reg_bytes`` = 1) pointing
            at the device (0x0C–0x0F).

    Raises:
        IST8310Error: If WAI is not 0x10.
    """

    def __init__(self, connection):
        self._connection = connection
        self._init_minimal()

    def _init_minimal(self):
        if self._read(_REG_WAI) != _WAI_VALUE:
            raise IST8310Error('IST8310 not found (WAI != 0x10)')
        self._apply_defaults()

    def _apply_defaults(self):
        self._write(_REG_AVGCNTL, _AVGCNTL_DEFAULT)
        self._write(_REG_PDCNTL, _PDCNTL_NORMAL)

    def _read(self, reg):
        return self._connection.read_reg(reg, 1)[0]

    def _write(self, reg, value):
        self._connection.write_reg(reg, value)

    def _measure_raw(self):
        """Run one single measurement and return the raw (x, y, z) counts."""
        self._write(_REG_CNTL1, _CNTL1_SINGLE)
        waited = 0
        while not self._read(_REG_STAT1) & _STAT1_DRDY:
            if waited >= _TIMEOUT_MS:
                raise IST8310Error('IST8310 measurement timeout')
            _delay_ms(1)
            waited += 1
        d = self._connection.read_reg(_REG_DATAX_L, 6)
        return (to_signed(d[0] | (d[1] << 8), 16),
                to_signed(d[2] | (d[3] << 8), 16),
                to_signed(d[4] | (d[5] << 8), 16))

    @staticmethod
    def _to_ut(raw):
        return (raw[0] / _LSB_PER_UT, raw[1] / _LSB_PER_UT, raw[2] / _LSB_PER_UT)

    def read_field(self):
        """Measure the magnetic field (single measurement).

        Returns:
            tuple: (x, y, z) in µT.

        Raises:
            IST8310Error: If DRDY is not set within 50 ms.
        """
        return self._to_ut(self._measure_raw())


class IST8310Full(IST8310Minimal):
    """IST8310 full interface — raw data, status, averaging, resets, offset and heading.

    Args:
        connection: ``RegisterConnection`` (I²C, ``reg_bytes`` = 1).
        rst_pin: Optional OutputPin driving RSTN (active low), used by
            ``reset_pin()``.

    Raises:
        IST8310Error: If WAI is not 0x10.
    """

    def __init__(self, connection, rst_pin=None):
        self._rst_pin = rst_pin
        if rst_pin is not None:
            rst_pin.set(True)
        IST8310Minimal.__init__(self, connection)
        self._offset = (0.0, 0.0, 0.0)

    def read_field(self):
        """Measure the magnetic field with the software offset subtracted.

        Returns:
            tuple: (x, y, z) in µT, offset-corrected.

        Raises:
            IST8310Error: If DRDY is not set within 50 ms.
        """
        f = self._to_ut(self._measure_raw())
        return (f[0] - self._offset[0], f[1] - self._offset[1], f[2] - self._offset[2])

    def read_raw(self):
        """Measure and return the raw signed counts (3.3 LSB/µT).

        Returns:
            tuple: (x, y, z) raw counts.

        Raises:
            IST8310Error: If DRDY is not set within 50 ms.
        """
        return self._measure_raw()

    def heading(self, declination_deg=0.0):
        """Compute the compass heading from a fresh measurement (sensor plane level).

        Args:
            declination_deg: Magnetic declination in degrees, added to the heading.

        Returns:
            float: Heading in degrees, 0–360.
        """
        x, y, _ = self.read_field()
        return (math.atan2(y, x) * 180.0 / math.pi + declination_deg + 360.0) % 360.0

    def data_ready(self):
        """Report whether a measurement is ready (STAT1 bit 0).

        Returns:
            bool: True when DRDY is set.
        """
        return bool(self._read(_REG_STAT1) & _STAT1_DRDY)

    def data_overrun(self):
        """Report whether data was overwritten before being read (STAT1 bit 1).

        Returns:
            bool: True when DOR is set.
        """
        return bool(self._read(_REG_STAT1) & _STAT1_DOR)

    def set_averaging(self, xz_samples, y_samples):
        """Set the number of samples averaged per measurement (AVGCNTL).

        Args:
            xz_samples: Samples averaged on X and Z: 1, 2, 4, 8 or 16.
            y_samples: Samples averaged on Y: 1, 2, 4, 8 or 16.

        Raises:
            ValueError: If a count is not 1, 2, 4, 8 or 16.
        """
        if xz_samples not in _AVG_CODES or y_samples not in _AVG_CODES:
            raise ValueError('averaging must be 1, 2, 4, 8 or 16 samples')
        self._write(_REG_AVGCNTL, (_AVG_CODES[y_samples] << 3) | _AVG_CODES[xz_samples])

    def soft_reset(self):
        """Software reset (CNTL2 SRST), wait 50 ms, re-apply the Minimal defaults."""
        self._write(_REG_CNTL2, _CNTL2_SRST)
        _delay_ms(_RESET_MS)
        self._apply_defaults()

    def reset_pin(self):
        """Pulse RSTN low, wait 50 ms, re-apply the Minimal defaults.

        Raises:
            RuntimeError: If no ``rst_pin`` was given to the constructor.
        """
        if self._rst_pin is None:
            raise RuntimeError('reset_pin() requires an rst_pin at construction')
        self._rst_pin.set(False)
        _delay_ms(1)
        self._rst_pin.set(True)
        _delay_ms(_RESET_MS)
        self._apply_defaults()

    def who_am_i(self):
        """Read the device ID.

        Returns:
            int: WAI (0x10).
        """
        return self._read(_REG_WAI)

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
                f = self._to_ut(self._measure_raw())
            except IST8310Error:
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
