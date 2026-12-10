from .ms5607 import MS5607Full, MS5607Minimal, _crc4  # noqa: F401  (_crc4 re-exported for tests)


class MS5611Minimal(MS5607Minimal):
    """MS5611 barometric pressure sensor — minimal interface.

    init() resets the chip, reads the eight PROM words and verifies the
    CRC-4. Each read() converts the temperature (D2) and then the pressure
    (D1) at oversampling ratio 4096 (waiting 10 ms each) and applies the
    first- and second-order compensation. Pressure is in pascals
    (1 Pa = 0.01 mbar, the chip's native unit).

    The MS5611 shares the command set, PROM layout and CRC-4 of the MS5607;
    only the compensation constants differ (first-order shifts, second-order
    terms).

    The device is command driven (no register pointer), so a plain I²C
    connection is used. The constructor does not touch the bus.

    Args:
        connection: Configured I²C connection pointing at the device (address 0x77, or 0x76 with CSB high).
    """

    _NAME = 'MS5611'

    _OFF_SHIFT = 16
    _SENS_SHIFT = 15
    _OFF2 = (5, 2)
    _SENS2 = (5, 4)
    _OFF2_LOW = (7, 1)
    _SENS2_LOW = (11, 2)


class MS5611Full(MS5607Full, MS5611Minimal):
    """MS5611 full interface — single values, raw codes, oversampling, non-blocking conversion, PROM access, altitude.

    Extends MS5611Minimal with single values, raw codes, the oversampling
    ratio, explicit conversion start / ADC read, pure compensation, reset,
    PROM and coefficient access and the barometric altitude.

    Args:
        connection: Configured I²C connection pointing at the device (address 0x77, or 0x76 with CSB high).
    """
