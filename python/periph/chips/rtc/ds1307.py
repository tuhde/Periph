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


class DS1307Full(DS1307Minimal):
    """DS1307 full interface — extends Minimal with clock halt/start, partial
    time and date access, 12/24-hour mode, the square-wave / static output on
    SQW/OUT and the 56-byte battery-backed RAM.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    def _read_reg(self, reg):
        return self._connection.read_reg(reg, 1)[0]

    def _write_reg(self, reg, value):
        self._connection.write_reg(reg, bytes([value & 0xFF]))

    def is_running(self):
        """Report whether the oscillator runs.

        Returns:
            bool: True when SECONDS.CH = 0.
        """
        return not self._read_reg(_REG_SECONDS) & _SECONDS_CH

    def halt(self):
        """Stop the oscillator (CH = 1, keeping the seconds value).

        Minimises the backup current while the clock is not needed.
        """
        self._write_reg(_REG_SECONDS, self._read_reg(_REG_SECONDS) | _SECONDS_CH)

    def start(self):
        """Start the oscillator (CH = 0, keeping the seconds value)."""
        self._write_reg(_REG_SECONDS, self._read_reg(_REG_SECONDS) & ~_SECONDS_CH)

    def valid(self):
        """Report whether the clock holds a valid time.

        CH = 1 after the first power-up or a lost backup supply; the chip gives
        no other sign of an earlier power loss.

        Returns:
            bool: True when CH = 0.
        """
        return self.is_running()

    def get_time(self):
        """Read the time registers (0x00-0x02).

        Returns:
            tuple: (hour, minute, second); hour is 0-23.
        """
        return _decode_time(self._connection.read_reg(_REG_SECONDS, 3))

    def get_date(self):
        """Read the date registers (0x03-0x06).

        Returns:
            tuple: (year, month, day, weekday); weekday is 1=Monday..7=Sunday.
        """
        return _decode_date(self._connection.read_reg(_REG_DAY, 4))

    def set_time(self, hour, minute, second):
        """Write SECONDS, MINUTES and HOURS in one transaction.

        Keeps CH (a halted clock stays halted) and the current 12/24-hour mode.

        Args:
            hour: 0-23.
            minute: 0-59.
            second: 0-59.

        Raises:
            ValueError: If any field is out of range.
        """
        _check_time(hour, minute, second)
        cur = self._connection.read_reg(_REG_SECONDS, 3)
        buf = bytes([
            (cur[0] & _SECONDS_CH) | _int_to_bcd(second),
            _int_to_bcd(minute),
            _encode_hour(hour, bool(cur[2] & _HOURS_12)),
        ])
        self._connection.write_reg(_REG_SECONDS, buf)

    def set_date(self, year, month, day, weekday):
        """Write DAY, DATE, MONTH and YEAR in one transaction.

        Args:
            year: Full year, 2000-2099.
            month: 1-12.
            day: Day of month, 1-31.
            weekday: ISO 8601 day of week, 1=Monday..7=Sunday.

        Raises:
            ValueError: If any field is out of range.
        """
        _check_date(year, month, day, weekday)
        self._connection.write_reg(_REG_DAY, _date_bytes(year, month, day, weekday))

    def set_hour_mode(self, hour12):
        """Switch between 12- and 24-hour mode, re-entering the current hour.

        get_datetime() and get_time() always return 0-23 either way.

        Args:
            hour12: True selects 12-hour (AM/PM) mode, False 24-hour mode.
        """
        hour = _decode_hour(self._read_reg(_REG_HOURS))
        self._write_reg(_REG_HOURS, _encode_hour(hour, bool(hour12)))

    def set_square_wave(self, frequency_hz):
        """Enable the square wave on SQW/OUT, or turn it off.

        Args:
            frequency_hz: 1, 4096, 8192 or 32768; None clears SQWE (the pin
                then follows OUT).

        Raises:
            ValueError: If frequency_hz is not a supported rate or None.
        """
        control = self._read_reg(_REG_CONTROL)
        if frequency_hz is None:
            self._write_reg(_REG_CONTROL, control & ~_CONTROL_SQWE)
            return
        if frequency_hz not in _SQW_RATES:
            raise ValueError("frequency_hz must be 1, 4096, 8192, 32768 or None")
        control = (control & ~_CONTROL_RS) | _CONTROL_SQWE | _SQW_RATES[frequency_hz]
        self._write_reg(_REG_CONTROL, control)

    def set_output(self, level):
        """Drive SQW/OUT as a static level (SQWE = 0, OUT = level).

        Args:
            level: True releases the open-drain pin (high via the pull-up),
                False pulls it low.
        """
        control = self._read_reg(_REG_CONTROL) & ~(_CONTROL_SQWE | _CONTROL_OUT)
        self._write_reg(_REG_CONTROL, control | (_CONTROL_OUT if level else 0))

    def get_control(self):
        """Read the CONTROL register.

        Returns:
            int: Raw CONTROL byte (OUT bit 7, SQWE bit 4, RS bits 1:0).
        """
        return self._read_reg(_REG_CONTROL)

    def read_ram(self, address, length):
        """Read battery-backed SRAM.

        Args:
            address: RAM offset 0-55 (register 0x08 + address).
            length: Number of bytes, 1..56-address (no wrap past offset 55).

        Returns:
            bytes: The RAM contents.

        Raises:
            ValueError: If the range is outside the 56-byte RAM.
        """
        _check_ram(address, length)
        return bytes(self._connection.read_reg(_REG_RAM + address, length))

    def write_ram(self, address, data):
        """Write battery-backed SRAM in one transaction.

        Args:
            address: RAM offset 0-55 (register 0x08 + address).
            data: Bytes to write, 1..56-address of them (no wrap past offset 55).

        Raises:
            ValueError: If the range is outside the 56-byte RAM.
        """
        _check_ram(address, len(data))
        self._connection.write_reg(_REG_RAM + address, bytes(data))


def _check_ram(address, length):
    if not 0 <= address < RAM_SIZE:
        raise ValueError("address must be 0-55")
    if not 1 <= length <= RAM_SIZE - address:
        raise ValueError("length must be 1..56-address")
