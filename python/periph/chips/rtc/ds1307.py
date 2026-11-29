"""DS1307 — 64 x 8 serial I²C real-time clock (Maxim Integrated / Analog Devices).

BCD calendar clock (seconds..year, 12- or 24-hour mode, leap years up to 2100)
for a 32.768 kHz crystal, with 56 bytes of battery-backed SRAM and an
open-drain SQW/OUT pin that outputs a square wave (1 Hz, 4.096 kHz,
8.192 kHz, 32.768 kHz) or a static level. No alarms, no interrupts, no
calibration. Fixed I²C address 0x68 (shared with the DS3231, PCF8523 and
others — there is no identity register), standard mode (100 kHz) only. The
same driver file is used on MicroPython, CircuitPython, and Linux hosts.

Weekday convention: ISO 8601, 1=Monday..7=Sunday (stored as is in DAY).

Args:
    connection: RegisterConnection (I²C) pointing at the device (fixed address 0x68).
"""

I2C_ADDRESS = 0x68

_REG_SECONDS = 0x00
_REG_HOURS = 0x02
_REG_DAY = 0x03
_REG_CONTROL = 0x07
_REG_RAM = 0x08

#: Size of the battery-backed SRAM in bytes (registers 0x08-0x3F).
RAM_SIZE = 56

_SECONDS_CH = 0x80
_HOURS_12 = 0x40
_HOURS_PM = 0x20

_CONTROL_OUT = 0x80
_CONTROL_SQWE = 0x10
_CONTROL_RS = 0x03

_SQW_RATES = {1: 0x00, 4096: 0x01, 8192: 0x02, 32768: 0x03}


def _bcd_to_int(bcd):
    return ((bcd >> 4) & 0x0F) * 10 + (bcd & 0x0F)


def _int_to_bcd(value):
    return ((value // 10) << 4) | (value % 10)


def _decode_hour(raw):
    """Convert a HOURS register value (12- or 24-hour mode) to 0-23."""
    if raw & _HOURS_12:
        return _bcd_to_int(raw & 0x1F) % 12 + (12 if raw & _HOURS_PM else 0)
    return _bcd_to_int(raw & 0x3F)


def _encode_hour(hour, hour12):
    """Convert 0-23 into a HOURS register value in the requested mode."""
    if not hour12:
        return _int_to_bcd(hour)
    h12 = hour % 12 or 12
    return _HOURS_12 | (_HOURS_PM if hour >= 12 else 0) | _int_to_bcd(h12)


def _check(name, value, low, high):
    if not low <= value <= high:
        raise ValueError("%s must be %d-%d" % (name, low, high))


def _check_time(hour, minute, second):
    _check("hour", hour, 0, 23)
    _check("minute", minute, 0, 59)
    _check("second", second, 0, 59)


def _check_date(year, month, day, weekday):
    _check("year", year, 2000, 2099)
    _check("month", month, 1, 12)
    _check("day", day, 1, 31)
    _check("weekday", weekday, 1, 7)


def _date_bytes(year, month, day, weekday):
    return bytes([weekday, _int_to_bcd(day), _int_to_bcd(month), _int_to_bcd(year - 2000)])


def _decode_date(buf):
    weekday = buf[0] & 0x07
    day = _bcd_to_int(buf[1] & 0x3F)
    month = _bcd_to_int(buf[2] & 0x1F)
    year = 2000 + _bcd_to_int(buf[3])
    return (year, month, day, weekday)


def _decode_time(buf):
    second = _bcd_to_int(buf[0] & 0x7F)
    minute = _bcd_to_int(buf[1] & 0x7F)
    hour = _decode_hour(buf[2])
    return (hour, minute, second)


class DS1307Minimal:
    """DS1307 real-time clock — minimal interface.

    Reads SECONDS once to confirm the chip answers (no identity register, no
    writes). set_datetime() writes 24-hour mode and starts the oscillator; the
    square-wave output is left as found.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    def __init__(self, connection):
        self._connection = connection
        self._connection.read_reg(_REG_SECONDS, 1)  # presence check (no identity register)

    def get_datetime(self):
        """Read the current calendar clock value in one 7-byte burst.

        The registers are returned as read; check valid() (Full) to know
        whether the clock runs (CH = 1 after a first power-up or battery loss).

        Returns:
            tuple: (year, month, day, weekday, hour, minute, second), all int.
            year is 2000-2099; hour is 0-23 (12-hour data is converted);
            weekday is ISO 8601 (1=Monday..7=Sunday).
        """
        buf = self._connection.read_reg(_REG_SECONDS, 7)
        hour, minute, second = _decode_time(buf[0:3])
        year, month, day, weekday = _decode_date(buf[3:7])
        return (year, month, day, weekday, hour, minute, second)

    def set_datetime(self, year, month, day, weekday, hour, minute, second):
        """Write the calendar clock in one 7-byte transaction starting at 0x00.

        Writes CH = 0 (starts the oscillator) and 24-hour mode.

        Args:
            year: Full year, 2000-2099.
            month: 1-12.
            day: Day of month, 1-31.
            weekday: ISO 8601 day of week, 1=Monday..7=Sunday.
            hour: 0-23.
            minute: 0-59.
            second: 0-59.

        Raises:
            ValueError: If any field is out of range.
        """
        _check_date(year, month, day, weekday)
        _check_time(hour, minute, second)
        buf = bytes([_int_to_bcd(second), _int_to_bcd(minute), _int_to_bcd(hour)]) \
            + _date_bytes(year, month, day, weekday)
        self._connection.write_reg(_REG_SECONDS, buf)
