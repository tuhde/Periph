"""MCP7940N — battery-backed I²C real-time clock/calendar with SRAM (Microchip).

A BCD calendar clock (years 2000-2099, leap years every fourth year) with
two alarms, a multifunction pin (MFP: square wave, alarm interrupt or
general-purpose output), digital trimming, an automatic switch-over to a
backup battery on VBAT with a power-fail time-stamp, and 64 bytes of
battery-backed SRAM. Fixed I²C address 0x6F. The same driver file is used on
MicroPython, CircuitPython, and Linux hosts.

The oscillator is off after power-up; set_datetime() starts it (ST = 1). The
backup battery input is off too (VBATEN = 0) until enable_battery(True).

Writing RTCWKDAY always clears PWRFAIL (and resets the power-fail
time-stamps): set_datetime() and enable_battery() do so; read
power_failed() / read_power_fail_times() first when they matter.

Weekday convention: 0 = Sunday .. 6 = Saturday; the chip's 1-7 WKDAY counter
holds weekday + 1.

Args:
    connection: RegisterConnection (I²C) pointing at the device (fixed address 0x6F).
"""

try:
    import threading as _threading
    _LINUX = True
except ImportError:
    _LINUX = False


I2C_ADDRESS = 0x6F

#: Interrupt source: alarm 0 match (ALM0IF).
SOURCE_ALARM0 = 0x01
#: Interrupt source: alarm 1 match (ALM1IF).
SOURCE_ALARM1 = 0x02

#: Size of the battery-backed SRAM in bytes.
SRAM_SIZE = 64

#: Alarm match modes accepted by set_alarm(), in ALMxMSK code order.
ALARM_MATCHES = ('seconds', 'minutes', 'hours', 'weekday', 'date', None, None, 'all')

_REG_RTCSEC = 0x00
_REG_RTCHOUR = 0x02
_REG_RTCWKDAY = 0x03
_REG_RTCMTH = 0x05
_REG_CONTROL = 0x07
_REG_OSCTRIM = 0x08
_REG_ALM0 = 0x0A
_REG_ALM1 = 0x11
_REG_PWRDN = 0x18
_REG_PWRUP = 0x1C
_REG_SRAM = 0x20

_ST = 0x80
_OSCRUN = 0x20
_PWRFAIL = 0x10
_VBATEN = 0x08
_LPYR = 0x20

_CTRL_OUT = 0x80
_CTRL_SQWEN = 0x40
_CTRL_ALM1EN = 0x20
_CTRL_ALM0EN = 0x10
_CTRL_EXTOSC = 0x08
_CTRL_CRSTRIM = 0x04
_CTRL_SQWFS = 0x03

_ALMPOL = 0x80
_ALMMSK = 0x70
_ALMIF = 0x08

_TRIM_SIGN = 0x80

#: Fine trim step: 2 clocks per minute of 32768 Hz, in ppm.
TRIM_FINE_PPM = 2.0 / (60 * 32768) * 1e6
#: Coarse trim step: 2 clocks 128 times per second of 32768 Hz, in ppm.
TRIM_COARSE_PPM = 2.0 * 128 / 32768 * 1e6

_SQW_RATES = {1: 0x00, 4096: 0x01, 8192: 0x02, 32768: 0x03}

_MATCH_FIELDS = {
    'seconds': ('second',),
    'minutes': ('minute',),
    'hours': ('hour',),
    'weekday': ('weekday',),
    'date': ('date',),
    'all': ('second', 'minute', 'hour', 'weekday', 'date', 'month'),
}


def _bcd_to_int(b):
    return (b >> 4) * 10 + (b & 0x0F)


def _int_to_bcd(v):
    return ((v // 10) << 4) | (v % 10)


def _hour_from_reg(b):
    if b & 0x40:  # 12-hour mode: bit 5 = PM
        return _bcd_to_int(b & 0x1F) % 12 + (12 if b & 0x20 else 0)
    return _bcd_to_int(b & 0x3F)


def _check(name, value, low, high):
    if not low <= value <= high:
        raise ValueError("%s must be %d-%d" % (name, low, high))


def _check_index(index):
    if index not in (0, 1):
        raise ValueError("index must be 0 or 1")


class MCP7940NMinimal:
    """MCP7940N real-time clock — minimal interface.

    The constructor reads RTCSEC and RTCWKDAY once to confirm the chip
    answers; it writes nothing. set_datetime() writes the time in 24-hour
    mode and starts the oscillator.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    def __init__(self, connection):
        self._connection = connection
        self._connection.read_reg(_REG_RTCSEC, 1)
        self._connection.read_reg(_REG_RTCWKDAY, 1)

    def _read_reg(self, reg):
        return self._connection.read_reg(reg, 1)[0]

    def _write_reg(self, reg, value):
        self._connection.write_reg(reg, bytes([value & 0xFF]))

    def _update_reg(self, reg, clear, set_bits):
        self._write_reg(reg, (self._read_reg(reg) & ~clear) | set_bits)

    def get_datetime(self):
        """Read the clock in one burst (0x00-0x06).

        Returns:
            tuple: (year, month, day, weekday, hour, minute, second), all int;
            year 2000-2099, weekday 0=Sunday..6=Saturday, hour 0-23 (a
            12-hour setting is converted).
        """
        b = self._connection.read_reg(_REG_RTCSEC, 7)
        second = _bcd_to_int(b[0] & 0x7F)
        minute = _bcd_to_int(b[1] & 0x7F)
        hour = _hour_from_reg(b[2])
        weekday = ((b[3] & 0x07) - 1) % 7
        day = _bcd_to_int(b[4] & 0x3F)
        month = _bcd_to_int(b[5] & 0x1F)
        year = 2000 + _bcd_to_int(b[6])
        return (year, month, day, weekday, hour, minute, second)

    def set_datetime(self, year, month, day, weekday, hour, minute, second):
        """Write 0x00-0x06 in one transaction in 24-hour mode and start the oscillator (ST = 1).

        Keeps VBATEN; writing RTCWKDAY clears PWRFAIL and the power-fail
        time-stamps.

        Args:
            year: 2000-2099.
            month: 1-12.
            day: 1-31.
            weekday: 0=Sunday..6=Saturday.
            hour: 0-23.
            minute: 0-59.
            second: 0-59.

        Raises:
            ValueError: If any field is out of range.
        """
        _check("year", year, 2000, 2099)
        _check("month", month, 1, 12)
        _check("day", day, 1, 31)
        _check("weekday", weekday, 0, 6)
        _check("hour", hour, 0, 23)
        _check("minute", minute, 0, 59)
        _check("second", second, 0, 59)
        vbaten = self._read_reg(_REG_RTCWKDAY) & _VBATEN
        self._connection.write_reg(_REG_RTCSEC, bytes([
            _ST | _int_to_bcd(second), _int_to_bcd(minute), _int_to_bcd(hour),
            vbaten | (weekday + 1), _int_to_bcd(day), _int_to_bcd(month),
            _int_to_bcd(year - 2000)]))


class MCP7940NFull(MCP7940NMinimal):
    """MCP7940N full interface — extends Minimal with the oscillator and
    battery control, the power-fail time-stamps, both alarms, the MFP modes
    (square wave, general-purpose output), trimming, the external clock
    input, the SRAM and the interrupt API.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    def __init__(self, connection):
        super().__init__(connection)
        self._callback = None
        self._int_pin_used = None
        self._poll_stop = True
        self._poll_thread = None

    # -- oscillator, battery, power fail --------------------------------------

    def oscillator_running(self):
        """Report OSCRUN.

        Returns:
            bool: True if the oscillator is enabled and running.
        """
        return bool(self._read_reg(_REG_RTCWKDAY) & _OSCRUN)

    def start_oscillator(self):
        """Start the oscillator (ST = 1); the seconds are kept."""
        self._update_reg(_REG_RTCSEC, 0, _ST)

    def stop_oscillator(self):
        """Stop the oscillator (ST = 0); the clock stops counting."""
        self._update_reg(_REG_RTCSEC, _ST, 0)

    def enable_battery(self, on):
        """Enable or disable the VBAT backup input (VBATEN).

        Keeps WKDAY; writing RTCWKDAY clears PWRFAIL and the time-stamps.

        Args:
            on: True to switch to VBAT when VCC fails.
        """
        self._update_reg(_REG_RTCWKDAY, _VBATEN | _PWRFAIL, _VBATEN if on else 0)

    def power_failed(self):
        """Report PWRFAIL.

        Returns:
            bool: True if primary power was lost and the time-stamps were logged.
        """
        return bool(self._read_reg(_REG_RTCWKDAY) & _PWRFAIL)

    def read_power_fail_times(self):
        """Read the power-down and power-up time-stamps (0x18-0x1F).

        Returns:
            dict: {'power_down': (month, day, hour, minute), 'power_up': (...)};
            all zero when PWRFAIL is clear.
        """
        b = self._connection.read_reg(_REG_PWRDN, 8)

        def stamp(r):
            return (_bcd_to_int(r[3] & 0x1F), _bcd_to_int(r[2] & 0x3F),
                    _hour_from_reg(r[1]), _bcd_to_int(r[0] & 0x7F))

        return {'power_down': stamp(b[0:4]), 'power_up': stamp(b[4:8])}

    def clear_power_fail(self):
        """Clear PWRFAIL, which also resets the time-stamps to 0."""
        self._update_reg(_REG_RTCWKDAY, _PWRFAIL, 0)

    def is_leap_year(self):
        """Report LPYR.

        Returns:
            bool: True if the current year is a leap year.
        """
        return bool(self._read_reg(_REG_RTCMTH) & _LPYR)

    # -- alarms ---------------------------------------------------------------

    def set_alarm(self, index, second=None, minute=None, hour=None, weekday=None,
                  date=None, month=None, match='all', active_high=False):
        """Program an alarm, clear its flag and enable it (ALMxEN = 1).

        The fields compared by match must be given; others default to the
        lowest valid value. The alarm polarity ALMPOL is shared: it is stored
        in alarm 0's weekday register and applies to both alarms.

        Args:
            index: 0 or 1.
            second: 0-59.
            minute: 0-59.
            hour: 0-23.
            weekday: 0=Sunday..6=Saturday.
            date: 1-31.
            month: 1-12.
            match: 'seconds', 'minutes', 'hours', 'weekday', 'date' or 'all'
                (seconds, minutes, hours, weekday, date and month).
            active_high: MFP level when asserted (ALMPOL).

        Raises:
            ValueError: On a bad index, match, missing matched field or an
                out-of-range field.
        """
        _check_index(index)
        if match not in _MATCH_FIELDS:
            raise ValueError("match must be seconds, minutes, hours, weekday, date or all")
        values = {'second': second, 'minute': minute, 'hour': hour,
                  'weekday': weekday, 'date': date, 'month': month}
        for name in _MATCH_FIELDS[match]:
            if values[name] is None:
                raise ValueError("match %r needs %s" % (match, name))
        limits = {'second': (0, 59), 'minute': (0, 59), 'hour': (0, 23),
                  'weekday': (0, 6), 'date': (1, 31), 'month': (1, 12)}
        for name, value in values.items():
            if value is None:
                values[name] = limits[name][0]
            else:
                _check(name, value, *limits[name])
        code = ALARM_MATCHES.index(match)
        pol = _ALMPOL if active_high else 0
        wkday = (code << 4) | (values['weekday'] + 1)
        if index == 0:
            wkday |= pol
        else:
            self._update_reg(_REG_ALM0 + 3, _ALMPOL, pol)
        start = _REG_ALM0 if index == 0 else _REG_ALM1
        self._connection.write_reg(start, bytes([
            _int_to_bcd(values['second']), _int_to_bcd(values['minute']),
            _int_to_bcd(values['hour']), wkday, _int_to_bcd(values['date']),
            _int_to_bcd(values['month'])]))
        self._update_reg(_REG_CONTROL, _CTRL_SQWEN, _CTRL_ALM0EN if index == 0 else _CTRL_ALM1EN)

    def get_alarm(self, index):
        """Decode an alarm.

        Args:
            index: 0 or 1.

        Returns:
            dict: {second, minute, hour, weekday, date, month, match,
            active_high, flag, enabled}; match is None for a reserved mask.

        Raises:
            ValueError: If index is not 0 or 1.
        """
        _check_index(index)
        b = self._connection.read_reg(_REG_ALM0 if index == 0 else _REG_ALM1, 6)
        ctrl = self._read_reg(_REG_CONTROL)
        return {
            'second': _bcd_to_int(b[0] & 0x7F),
            'minute': _bcd_to_int(b[1] & 0x7F),
            'hour': _hour_from_reg(b[2]),
            'weekday': ((b[3] & 0x07) - 1) % 7,
            'date': _bcd_to_int(b[4] & 0x3F),
            'month': _bcd_to_int(b[5] & 0x1F),
            'match': ALARM_MATCHES[(b[3] & _ALMMSK) >> 4],
            'active_high': bool(b[3] & _ALMPOL),
            'flag': bool(b[3] & _ALMIF),
            'enabled': bool(ctrl & (_CTRL_ALM0EN if index == 0 else _CTRL_ALM1EN)),
        }

    def disable_alarm(self, index):
        """Disable an alarm (ALMxEN = 0).

        Args:
            index: 0 or 1.

        Raises:
            ValueError: If index is not 0 or 1.
        """
        _check_index(index)
        self._update_reg(_REG_CONTROL, _CTRL_ALM0EN if index == 0 else _CTRL_ALM1EN, 0)

    def alarm_flag(self, index):
        """Report an alarm flag ALMxIF (not cleared).

        Args:
            index: 0 or 1.

        Returns:
            bool: True if the alarm matched since the flag was cleared.

        Raises:
            ValueError: If index is not 0 or 1.
        """
        _check_index(index)
        return bool(self._read_reg((_REG_ALM0 if index == 0 else _REG_ALM1) + 3) & _ALMIF)

    def clear_alarm_flag(self, index):
        """Clear an alarm flag (ALMxIF = 0, other bits kept).

        The flag sets again while the match persists.

        Args:
            index: 0 or 1.

        Raises:
            ValueError: If index is not 0 or 1.
        """
        _check_index(index)
        self._update_reg((_REG_ALM0 if index == 0 else _REG_ALM1) + 3, _ALMIF, 0)

    # -- MFP, trimming, clock source ------------------------------------------

    def set_square_wave(self, frequency_hz):
        """Output a square wave on MFP, or switch it off.

        Enabling clears both alarm enables (the square wave overrides the
        alarm output). 64 Hz is the coarse-trim output (CRSTRIM = 1); the
        other rates clear CRSTRIM.

        Args:
            frequency_hz: 1, 4096, 8192, 32768 or 64; None sets SQWEN = 0.

        Raises:
            ValueError: If frequency_hz is not a supported rate or None.
        """
        if frequency_hz is None:
            self._update_reg(_REG_CONTROL, _CTRL_SQWEN, 0)
            return
        if frequency_hz == 64:
            bits = _CTRL_SQWEN | _CTRL_CRSTRIM
        elif frequency_hz in _SQW_RATES:
            bits = _CTRL_SQWEN | _SQW_RATES[frequency_hz]
        else:
            raise ValueError("frequency_hz must be 1, 4096, 8192, 32768, 64 or None")
        self._update_reg(_REG_CONTROL, _CTRL_SQWEN | _CTRL_ALM0EN | _CTRL_ALM1EN |
                         _CTRL_CRSTRIM | _CTRL_SQWFS, bits)

    def set_output(self, level):
        """Set the MFP general-purpose output level (OUT).

        Only effective with the square wave and both alarms disabled.

        Args:
            level: True = high (open drain released), False = low.
        """
        self._update_reg(_REG_CONTROL, _CTRL_OUT, _CTRL_OUT if level else 0)

    def set_trim(self, ppm, coarse=False):
        """Set digital trimming to the nearest achievable correction.

        Positive ppm adds clocks (speeds up a slow clock, SIGN = 1). 0
        disables trimming.

        Args:
            ppm: Correction in ppm; up to 127 steps of TRIM_FINE_PPM
                (≈ 129 ppm) or TRIM_COARSE_PPM.
            coarse: Coarse mode (CRSTRIM = 1).

        Raises:
            ValueError: If ppm needs more than 127 steps.
        """
        step = TRIM_COARSE_PPM if coarse else TRIM_FINE_PPM
        n = int(abs(ppm) / step + 0.5)
        if n > 127:
            raise ValueError("ppm out of range (max %.1f)" % (127 * step))
        self._write_reg(_REG_OSCTRIM, (_TRIM_SIGN if ppm > 0 else 0) | n)
        self._update_reg(_REG_CONTROL, _CTRL_CRSTRIM, _CTRL_CRSTRIM if coarse else 0)

    def get_trim(self):
        """Read the trim correction.

        Returns:
            float: ppm (positive = clocks added), using the CRSTRIM mode.
        """
        t = self._read_reg(_REG_OSCTRIM)
        step = TRIM_COARSE_PPM if self._read_reg(_REG_CONTROL) & _CTRL_CRSTRIM else TRIM_FINE_PPM
        return (1 if t & _TRIM_SIGN else -1) * (t & 0x7F) * step

    def use_external_clock(self, on):
        """Select an external 32.768 kHz clock on X1 (EXTOSC).

        Args:
            on: True = external clock, False = crystal.
        """
        self._update_reg(_REG_CONTROL, _CTRL_EXTOSC, _CTRL_EXTOSC if on else 0)

    # -- SRAM -----------------------------------------------------------------

    def read_sram(self, address, length):
        """Read SRAM bytes in one burst.

        Args:
            address: 0-63.
            length: 1..64 - address.

        Returns:
            bytes: The SRAM contents.

        Raises:
            ValueError: If the range leaves the 64-byte SRAM.
        """
        _check("address", address, 0, SRAM_SIZE - 1)
        _check("length", length, 1, SRAM_SIZE - address)
        return bytes(self._connection.read_reg(_REG_SRAM + address, length))

    def write_sram(self, address, data):
        """Write SRAM bytes in one transaction.

        Args:
            address: 0-63.
            data: 1..64 - address bytes.

        Raises:
            ValueError: If the range leaves the 64-byte SRAM.
        """
        _check("address", address, 0, SRAM_SIZE - 1)
        _check("length", len(data), 1, SRAM_SIZE - address)
        self._connection.write_reg(_REG_SRAM + address, bytes(data))

    # -- interrupts -----------------------------------------------------------

    def on_interrupt(self, callback, int_pin=None):
        """Subscribe to alarm interrupts.

        Delivery: if int_pin is given, it is wired directly (MFP; rising edge
        when ALMPOL = 1, falling otherwise). Otherwise falls back to
        connection.int_pin, or a 1 s polling thread on Linux.

        Args:
            callback: Callable(flags: int) — called with the SOURCE_* bitmask
                of the alarms that fired (their flags are cleared).
            int_pin: Optional InputPin for this call, overriding connection.int_pin.
        """
        self._callback = callback
        pin = int_pin if int_pin is not None else getattr(self._connection, 'int_pin', None)
        self._int_pin_used = pin
        if pin is not None:
            from periph.connection.input_pin import InputPin
            rising = self._read_reg(_REG_ALM0 + 3) & _ALMPOL
            pin.on_edge(self._int_handler, InputPin.RISING if rising else InputPin.FALLING)
        elif _LINUX:
            self._poll_stop = False
            self._poll_thread = _threading.Thread(target=self._poll_loop, daemon=True)
            self._poll_thread.start()

    def off_interrupt(self):
        """Unsubscribe and stop delivery."""
        if self._int_pin_used is not None:
            self._int_pin_used.off_edge(self._int_handler)
            self._int_pin_used = None
        elif _LINUX:
            self._poll_stop = True
        self._callback = None

    def _int_handler(self):
        flags = self.poll_interrupt()
        if flags and self._callback:
            self._callback(flags)

    def _poll_loop(self):
        import time
        while not self._poll_stop:
            self._int_handler()
            time.sleep(1.0)

    def poll_interrupt(self):
        """Read both alarm flags and clear the ones that are set.

        Returns:
            int: SOURCE_ALARM0 | SOURCE_ALARM1 bitmask of the set flags.
        """
        flags = 0
        for source, reg in ((SOURCE_ALARM0, _REG_ALM0 + 3), (SOURCE_ALARM1, _REG_ALM1 + 3)):
            value = self._read_reg(reg)
            if value & _ALMIF:
                flags |= source
                self._write_reg(reg, value & ~_ALMIF)
        return flags

    def enable_interrupt(self, source):
        """Enable alarm interrupts on MFP (ALMxEN = 1, SQWEN = 0).

        Args:
            source: Bitwise OR of SOURCE_ALARM0 / SOURCE_ALARM1.

        Raises:
            ValueError: If source is empty or has unknown bits.
        """
        self._update_reg(_REG_CONTROL, _CTRL_SQWEN, self._enable_bits(source))

    def disable_interrupt(self, source):
        """Disable alarm interrupts (ALMxEN = 0, SQWEN = 0).

        Args:
            source: Bitwise OR of SOURCE_ALARM0 / SOURCE_ALARM1.

        Raises:
            ValueError: If source is empty or has unknown bits.
        """
        self._update_reg(_REG_CONTROL, _CTRL_SQWEN | self._enable_bits(source), 0)

    @staticmethod
    def _enable_bits(source):
        if source == 0 or source & ~(SOURCE_ALARM0 | SOURCE_ALARM1):
            raise ValueError("source must be a combination of SOURCE_ALARM0 / SOURCE_ALARM1")
        return ((_CTRL_ALM0EN if source & SOURCE_ALARM0 else 0) |
                (_CTRL_ALM1EN if source & SOURCE_ALARM1 else 0))
