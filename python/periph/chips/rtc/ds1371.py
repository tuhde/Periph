"""DS1371 — I²C 32-bit binary counter watchdog clock (Maxim Integrated / Analog Devices).

A 32-bit binary seconds counter (no BCD calendar) plus a 24-bit counter that
works as a periodic alarm (1 s tick), as a watchdog (1/4096 s tick) or, when
disabled, as three bytes of RAM. The open-drain SQW/INT pin outputs a square
wave (1 Hz, 4.096 kHz, 8.192 kHz, 32.768 kHz) or the alarm/watchdog
interrupt. Fixed I²C address 0x68 (shared with the DS1307, DS3231 and
PCF8523 — there is no identity register). The same driver file is used on
MicroPython, CircuitPython, and Linux hosts.

Epoch convention: the chip has no epoch; this driver treats the counter as
Unix time (seconds since 1970-01-01 00:00:00 UTC), valid until 2106-02-07
06:28:15. Calendar conversion is done in the driver (UTC, no leap seconds).

Weekday convention: ISO 8601, 1=Monday..7=Sunday (computed from the date).

Args:
    connection: RegisterConnection (I²C) pointing at the device (fixed address 0x68).
"""

try:
    import threading as _threading
    _LINUX = True
except ImportError:
    _LINUX = False


I2C_ADDRESS = 0x68

#: Interrupt source: periodic alarm (WD/ALM = 0, one-second tick).
SOURCE_ALARM = 0x01
#: Interrupt source: watchdog timeout (WD/ALM = 1, 1/4096 s tick, 250 ms pulse).
SOURCE_WATCHDOG = 0x02

#: STATUS bit 7 — oscillator stop flag.
STATUS_OSC_STOP = 0x80
#: STATUS bit 0 — alarm/watchdog flag.
STATUS_ALARM = 0x01

#: Largest value of the 24-bit watchdog/alarm counter.
COUNTER_MAX = 0xFFFFFF
#: Watchdog counter ticks per second.
WATCHDOG_TICKS_PER_SECOND = 4096

_REG_TOD0 = 0x00
_REG_WDALM0 = 0x04
_REG_CONTROL = 0x07
_REG_STATUS = 0x08

_CTRL_EOSC = 0x80
_CTRL_WACE = 0x40
_CTRL_WDALM = 0x20
_CTRL_INTCN = 0x08
_CTRL_RS = 0x06
_CTRL_AIE = 0x01

_SQW_RATES = {1: 0x00, 4096: 0x02, 8192: 0x04, 32768: 0x06}

_SECONDS_MAX = 0xFFFFFFFF
_DAYS_IN_MONTH = (31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)


def _check(name, value, low, high):
    if not low <= value <= high:
        raise ValueError("%s must be %d-%d" % (name, low, high))


def _is_leap(year):
    return year % 4 == 0 and (year % 100 != 0 or year % 400 == 0)


def _days_from_civil(year, month, day):
    """Days since 1970-01-01 for a proleptic Gregorian date (year >= 1970)."""
    y = year - (1 if month <= 2 else 0)
    era = y // 400
    yoe = y - era * 400
    doy = (153 * (month + (-3 if month > 2 else 9)) + 2) // 5 + day - 1
    doe = yoe * 365 + yoe // 4 - yoe // 100 + doy
    return era * 146097 + doe - 719468


def _civil_from_days(days):
    """(year, month, day) for a day count since 1970-01-01 (days >= 0)."""
    z = days + 719468
    era = z // 146097
    doe = z - era * 146097
    yoe = (doe - doe // 1460 + doe // 36524 - doe // 146096) // 365
    doy = doe - (365 * yoe + yoe // 4 - yoe // 100)
    mp = (5 * doy + 2) // 153
    day = doy - (153 * mp + 2) // 5 + 1
    month = mp + 3 if mp < 10 else mp - 9
    year = yoe + era * 400 + (1 if month <= 2 else 0)
    return (year, month, day)


def seconds_to_datetime(seconds):
    """Convert a Unix-time counter value to a UTC calendar tuple.

    Args:
        seconds: 0..4294967295.

    Returns:
        tuple: (year, month, day, weekday, hour, minute, second); weekday is
        ISO 8601 (1=Monday..7=Sunday).
    """
    days, rem = divmod(seconds, 86400)
    year, month, day = _civil_from_days(days)
    weekday = (days + 3) % 7 + 1  # 1970-01-01 was a Thursday (4)
    return (year, month, day, weekday, rem // 3600, (rem // 60) % 60, rem % 60)


def datetime_to_seconds(year, month, day, hour, minute, second):
    """Convert a UTC calendar date/time to the Unix-time counter value.

    Args:
        year: 1970-2106.
        month: 1-12.
        day: 1..days in month.
        hour: 0-23.
        minute: 0-59.
        second: 0-59.

    Returns:
        int: Seconds since 1970-01-01 00:00:00 UTC.

    Raises:
        ValueError: If a field is out of range or the result exceeds 32 bits.
    """
    _check("year", year, 1970, 2106)
    _check("month", month, 1, 12)
    days_in_month = 29 if month == 2 and _is_leap(year) else _DAYS_IN_MONTH[month - 1]
    _check("day", day, 1, days_in_month)
    _check("hour", hour, 0, 23)
    _check("minute", minute, 0, 59)
    _check("second", second, 0, 59)
    seconds = _days_from_civil(year, month, day) * 86400 + hour * 3600 + minute * 60 + second
    if seconds > _SECONDS_MAX:
        raise ValueError("date/time must not be after 2106-02-07 06:28:15")
    return seconds


class DS1371Minimal:
    """DS1371 binary counter clock — minimal interface.

    Reads STATUS once to confirm the chip answers (no identity register, no
    writes). Leaves the power-up defaults: oscillator running, 32.768 kHz
    square wave on SQW/INT, watchdog/alarm counter disabled.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    def __init__(self, connection):
        self._connection = connection
        self._connection.read_reg(_REG_STATUS, 1)  # presence check (no identity register)

    def get_seconds(self):
        """Read the 32-bit time-of-day counter in one 4-byte burst.

        Returns:
            int: Seconds since the Unix epoch, 0..4294967295. Check
            oscillator_stopped() (Full) to know whether the value is valid.
        """
        b = self._connection.read_reg(_REG_TOD0, 4)
        return b[0] | (b[1] << 8) | (b[2] << 16) | (b[3] << 24)

    def set_seconds(self, seconds):
        """Write the 32-bit counter in one transaction and clear OSF.

        The write resets the divider chain; the next increment follows one
        second later.

        Args:
            seconds: 0..4294967295 (Unix time).

        Raises:
            ValueError: If seconds is out of range.
        """
        _check("seconds", seconds, 0, _SECONDS_MAX)
        self._connection.write_reg(_REG_TOD0, bytes([
            seconds & 0xFF, (seconds >> 8) & 0xFF, (seconds >> 16) & 0xFF, (seconds >> 24) & 0xFF]))
        # OSF <- 0; writing AF = 1 leaves AF unchanged.
        self._connection.write_reg(_REG_STATUS, bytes([STATUS_ALARM]))

    def get_datetime(self):
        """Read the counter and convert it to a UTC calendar date/time.

        Does not raise on OSF; use oscillator_stopped() (Full) for that.

        Returns:
            tuple: (year, month, day, weekday, hour, minute, second), all int;
            year 1970-2106, hour 0-23, weekday 1=Monday..7=Sunday.
        """
        return seconds_to_datetime(self.get_seconds())

    def set_datetime(self, year, month, day, weekday, hour, minute, second):
        """Convert a UTC calendar date/time to seconds and write the counter.

        Also clears OSF. weekday is range-checked but otherwise ignored (the
        chip has no weekday register; get_datetime() computes it).

        Args:
            year: 1970-2106 (up to 2106-02-07 06:28:15).
            month: 1-12.
            day: 1..days in month.
            weekday: 1-7 (ignored).
            hour: 0-23.
            minute: 0-59.
            second: 0-59.

        Raises:
            ValueError: If any field is out of range.
        """
        _check("weekday", weekday, 1, 7)
        self.set_seconds(datetime_to_seconds(year, month, day, hour, minute, second))


class DS1371Full(DS1371Minimal):
    """DS1371 full interface — extends Minimal with the oscillator control,
    the square wave, the periodic alarm, the watchdog, the 3-byte RAM and the
    interrupt API.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    def __init__(self, connection):
        super().__init__(connection)
        self._callback = None
        self._int_pin_used = None
        self._poll_stop = True
        self._poll_thread = None

    def _read_reg(self, reg):
        return self._connection.read_reg(reg, 1)[0]

    def _write_reg(self, reg, value):
        self._connection.write_reg(reg, bytes([value & 0xFF]))

    def _write_counter(self, value):
        self._connection.write_reg(_REG_WDALM0, bytes([
            value & 0xFF, (value >> 8) & 0xFF, (value >> 16) & 0xFF]))

    def oscillator_stopped(self):
        """Report the oscillator stop flag.

        Returns:
            bool: True if the oscillator is or was stopped since OSF was last
            cleared (first power-up, low VCC, stop_oscillator()); the counter
            value is then not valid.
        """
        return bool(self._read_reg(_REG_STATUS) & STATUS_OSC_STOP)

    def clear_oscillator_flag(self):
        """Clear OSF (AF is left unchanged)."""
        self._write_reg(_REG_STATUS, STATUS_ALARM)

    def start_oscillator(self):
        """Start the oscillator (EOSC = 0)."""
        self._write_reg(_REG_CONTROL, self._read_reg(_REG_CONTROL) & ~_CTRL_EOSC)

    def stop_oscillator(self):
        """Stop the oscillator (EOSC = 1) for low-power standby; sets OSF.

        The counter stops counting until start_oscillator().
        """
        self._write_reg(_REG_CONTROL, self._read_reg(_REG_CONTROL) | _CTRL_EOSC)

    def set_square_wave(self, frequency_hz):
        """Output a square wave on SQW/INT, or turn it off.

        Args:
            frequency_hz: 1, 4096, 8192 or 32768 (INTCN = 0, RS2:RS1); None
                selects the interrupt mode with AIE = 0 so the pin stays high
                impedance.

        Raises:
            ValueError: If frequency_hz is not a supported rate or None.
        """
        control = self._read_reg(_REG_CONTROL)
        if frequency_hz is None:
            self._write_reg(_REG_CONTROL, (control | _CTRL_INTCN) & ~_CTRL_AIE)
            return
        if frequency_hz not in _SQW_RATES:
            raise ValueError("frequency_hz must be 1, 4096, 8192, 32768 or None")
        control = (control & ~(_CTRL_INTCN | _CTRL_RS)) | _SQW_RATES[frequency_hz]
        self._write_reg(_REG_CONTROL, control)

    def set_alarm(self, seconds, enable_interrupt=True):
        """Start the periodic alarm: AF is set every `seconds` seconds.

        Disables the counter (WACE = 0, WD/ALM = 0), writes the 24-bit value,
        then sets WACE = 1. With enable_interrupt also sets INTCN = AIE = 1 so
        SQW/INT goes low (until AF is cleared) on each alarm; otherwise AIE = 0.

        Args:
            seconds: Alarm period, 1-16777215.
            enable_interrupt: Drive SQW/INT on the alarm.

        Raises:
            ValueError: If seconds is out of range.
        """
        _check("seconds", seconds, 1, COUNTER_MAX)
        control = self._read_reg(_REG_CONTROL) & ~(_CTRL_WACE | _CTRL_WDALM)
        self._write_reg(_REG_CONTROL, control)
        self._write_counter(seconds)
        control |= _CTRL_WACE
        if enable_interrupt:
            control |= _CTRL_INTCN | _CTRL_AIE
        else:
            control &= ~_CTRL_AIE
        self._write_reg(_REG_CONTROL, control)

    def set_watchdog(self, ticks):
        """Arm the watchdog: timeout = ticks / 4096 s.

        Disables the counter (WACE = 0), selects WD/ALM = 1, writes the
        24-bit value (the WDS pin must be low meanwhile), then toggles WACE
        0 -> 1 with INTCN = AIE = 1. On timeout AF is set and SQW/INT pulses
        low for 250 ms. Keep it alive with feed_watchdog() or a rising edge
        on WDS.

        Args:
            ticks: Timeout in 1/4096 s ticks, 1-16777215 (244 us..4096 s).

        Raises:
            ValueError: If ticks is out of range.
        """
        _check("ticks", ticks, 1, COUNTER_MAX)
        control = (self._read_reg(_REG_CONTROL) & ~_CTRL_WACE) | _CTRL_WDALM
        self._write_reg(_REG_CONTROL, control)
        self._write_counter(ticks)
        self._write_reg(_REG_CONTROL, control | _CTRL_WACE | _CTRL_INTCN | _CTRL_AIE)

    def feed_watchdog(self):
        """Reload and restart the watchdog by reading one counter byte."""
        self._connection.read_reg(_REG_WDALM0, 1)

    def get_watchdog(self):
        """Read the 24-bit watchdog/alarm counter seed.

        Reading the counter reloads it, so in watchdog mode this also feeds
        the watchdog.

        Returns:
            int: Counter value, 0-16777215 (seconds in alarm mode, 1/4096 s
            ticks in watchdog mode).
        """
        b = self._connection.read_reg(_REG_WDALM0, 3)
        return b[0] | (b[1] << 8) | (b[2] << 16)

    def disable_alarm(self):
        """Stop the alarm or watchdog (WACE = 0, AIE = 0)."""
        self._write_reg(_REG_CONTROL, self._read_reg(_REG_CONTROL) & ~(_CTRL_WACE | _CTRL_AIE))

    def alarm_flag(self):
        """Report the alarm/watchdog flag.

        Returns:
            bool: True when the counter reached zero (AF = 1).
        """
        return bool(self._read_reg(_REG_STATUS) & STATUS_ALARM)

    def clear_alarm_flag(self):
        """Clear AF (OSF is written back unchanged).

        In alarm mode this releases SQW/INT; a watchdog pulse is not shortened.
        """
        self._write_reg(_REG_STATUS, self._read_reg(_REG_STATUS) & STATUS_OSC_STOP)

    def read_ram(self):
        """Read the three watchdog/alarm bytes as RAM.

        Only meaningful while the counter is disabled (WACE = 0, see
        disable_alarm()).

        Returns:
            bytes: 3 bytes (WDALM0..WDALM2).
        """
        return bytes(self._connection.read_reg(_REG_WDALM0, 3))

    def write_ram(self, data):
        """Write the three watchdog/alarm bytes as RAM in one transaction.

        Only use while the counter is disabled (WACE = 0, see disable_alarm()).

        Args:
            data: Exactly 3 bytes.

        Raises:
            ValueError: If data is not 3 bytes long.
        """
        if len(data) != 3:
            raise ValueError("data must be 3 bytes")
        self._connection.write_reg(_REG_WDALM0, bytes(data))

    def get_control(self):
        """Read the CONTROL register.

        Returns:
            int: Raw CONTROL byte (EOSC bit 7, WACE 6, WD/ALM 5, INTCN 3,
            RS2:RS1 2:1, AIE 0).
        """
        return self._read_reg(_REG_CONTROL)

    def on_interrupt(self, callback, int_pin=None):
        """Subscribe to alarm/watchdog interrupts.

        Delivery: if int_pin is given, it is wired directly (falling edge on
        SQW/INT). Otherwise falls back to connection.int_pin, or a 5 ms
        polling thread on Linux if neither is available.

        Args:
            callback: Callable(status: int) — called with the pre-clear STATUS
                byte when AF was set; mask with STATUS_ALARM/STATUS_OSC_STOP.
            int_pin: Optional InputPin for this call, overriding connection.int_pin.
        """
        self._callback = callback
        pin = int_pin if int_pin is not None else getattr(self._connection, 'int_pin', None)
        self._int_pin_used = pin
        if pin is not None:
            from periph.connection.input_pin import InputPin
            pin.on_edge(self._int_handler, InputPin.FALLING)
        elif _LINUX:
            self._poll_stop = False
            self._poll_thread = _threading.Thread(target=self._poll_loop, daemon=True)
            self._poll_thread.start()

    def off_interrupt(self):
        """Unsubscribe and stop delivery."""
        if self._int_pin_used is not None:
            from periph.connection.input_pin import InputPin
            self._int_pin_used.off_edge(self._int_handler)
            self._int_pin_used = None
        elif _LINUX:
            self._poll_stop = True
        self._callback = None

    def _int_handler(self):
        status = self.poll_interrupt()
        if status & STATUS_ALARM and self._callback:
            self._callback(status)

    def _poll_loop(self):
        import time
        while not self._poll_stop:
            self._int_handler()
            time.sleep(0.005)

    def poll_interrupt(self):
        """Read STATUS and clear AF if it is set.

        Returns:
            int: Pre-clear STATUS byte — mask with STATUS_ALARM (alarm or
            watchdog fired) and STATUS_OSC_STOP.
        """
        status = self._read_reg(_REG_STATUS)
        if status & STATUS_ALARM:
            self._write_reg(_REG_STATUS, status & STATUS_OSC_STOP)
        return status

    def enable_interrupt(self, source):
        """Select the counter mode for source and enable its interrupt.

        Sets WD/ALM per source, INTCN = AIE = 1 and toggles WACE 0 -> 1 so a
        counter value written earlier (set_alarm()/set_watchdog()) runs.

        Args:
            source: SOURCE_ALARM or SOURCE_WATCHDOG.

        Raises:
            ValueError: If source is not exactly one of the two.
        """
        if source not in (SOURCE_ALARM, SOURCE_WATCHDOG):
            raise ValueError("source must be SOURCE_ALARM or SOURCE_WATCHDOG")
        control = self._read_reg(_REG_CONTROL) & ~(_CTRL_WACE | _CTRL_WDALM)
        if source == SOURCE_WATCHDOG:
            control |= _CTRL_WDALM
        self._write_reg(_REG_CONTROL, control)
        self._write_reg(_REG_CONTROL, control | _CTRL_WACE | _CTRL_INTCN | _CTRL_AIE)

    def disable_interrupt(self, source):
        """Disable the alarm/watchdog interrupt (AIE = WACE = INTCN = 0).

        SQW/INT returns to the square-wave output.

        Args:
            source: SOURCE_ALARM or SOURCE_WATCHDOG.

        Raises:
            ValueError: If source is not exactly one of the two.
        """
        if source not in (SOURCE_ALARM, SOURCE_WATCHDOG):
            raise ValueError("source must be SOURCE_ALARM or SOURCE_WATCHDOG")
        control = self._read_reg(_REG_CONTROL) & ~(_CTRL_AIE | _CTRL_WACE | _CTRL_INTCN)
        self._write_reg(_REG_CONTROL, control)
