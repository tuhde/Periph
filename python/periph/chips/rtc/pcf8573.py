"""PCF8573 — Clock/calendar with power-fail detector (NXP / Philips).

BCD time counter with minutes, hours, days and months only (no seconds,
weekday or year register), a minutes/hours/days/months alarm register that
is compared once per minute, and three flags: COMP (alarm match, also the
COMP output), NODA (compare hours/minutes only) and POWF (power failure,
latched). The I2C address is 0x68-0x6B (A1, A0). The same driver file is used
on MicroPython, CircuitPython and Linux hosts.

Every transfer starts with a mode-pointer byte ``0 C2 C1 C0 0 B2 B1 B0``
(control nibble, address nibble); the driver passes it as the register
argument of the RegisterConnection. Only control 000 (execute address) takes
data bytes; the other controls (read flags, reset prescaler, time adjust,
reset/set NODA, reset COMP) are a single mode-pointer byte.

There is no year register: the application keeps the year and writes
29 February itself with set_day(29) in a leap year.

Args:
    connection: RegisterConnection (I²C) pointing at the device (0x68-0x6B).
"""

try:
    import threading as _threading
    _LINUX = True
except ImportError:
    _LINUX = False


I2C_ADDRESS = 0x68

# Flags byte (mode pointer 0x10) bits.
FLAG_POWF = 0x01
FLAG_COMP = 0x02
FLAG_NODA = 0x04
FLAG_SEC = 0x08
FLAG_MIN = 0x10

# Mode pointers: control nibble in bits 6:4, address nibble in bits 2:0.
_MP_TIME = 0x00          # execute address, time hours (auto-increments)
_MP_TIME_DAYS = 0x02     # execute address, time days
_MP_ALARM = 0x04         # execute address, alarm hours
_MP_FLAGS = 0x10         # read control/status flags
_MP_RESET_PRESCALER = 0x20
_MP_TIME_ADJUST = 0x30
_MP_RESET_NODA = 0x40
_MP_SET_NODA = 0x50
_MP_RESET_COMP = 0x60


def _bcd_to_int(bcd):
    return ((bcd >> 4) & 0x0F) * 10 + (bcd & 0x0F)


def _int_to_bcd(value):
    return ((value // 10) << 4) | (value % 10)


def _check(name, value, low, high):
    if not low <= value <= high:
        raise ValueError('{} must be {}-{}'.format(name, low, high))


def _encode(month, day, hour, minute):
    _check('month', month, 1, 12)
    _check('day', day, 1, 31)
    _check('hour', hour, 0, 23)
    _check('minute', minute, 0, 59)
    return bytes([_int_to_bcd(hour), _int_to_bcd(minute),
                  _int_to_bcd(day), _int_to_bcd(month)])


def _decode(buf):
    return (_bcd_to_int(buf[3] & 0x1F), _bcd_to_int(buf[2] & 0x3F),
            _bcd_to_int(buf[0] & 0x3F), _bcd_to_int(buf[1] & 0x7F))


class PCF8573Minimal:
    """PCF8573 clock/calendar — minimal interface.

    Reads and sets month, day, hour and minute (24-hour). The constructor
    does no bus access; set_time restarts the seconds at 0 and clears POWF.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    def __init__(self, connection):
        self._connection = connection

    def _command(self, mode_pointer):
        self._connection.write_reg(mode_pointer, b'')

    def get_time(self):
        """Read the time counter (mode pointer 0x00, one 4-byte read).

        Returns:
            tuple: (month, day, hour, minute), all int; hour is 0-23.
        """
        return _decode(self._connection.read_reg(_MP_TIME, 4))

    def set_time(self, month, day, hour, minute):
        """Write the time counter and restart the seconds at 0.

        One execute-address write (hours, minutes, days, months, which also
        clears POWF), then a prescaler reset (0x20) so the seconds count
        starts from 0.

        Args:
            month: 1-12.
            day: 1-31.
            hour: 0-23.
            minute: 0-59.

        Raises:
            ValueError: if a value is out of range.
        """
        self._connection.write_reg(_MP_TIME, _encode(month, day, hour, minute))
        self._command(_MP_RESET_PRESCALER)


class PCF8573Full(PCF8573Minimal):
    """PCF8573 full interface — extends Minimal with the power-fail flag,
    the flags byte, the alarm register, NODA, the COMP flag, time adjust,
    prescaler reset, the leap-day write and the interrupt API.

    The COMP output is high while the COMP flag is set.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    def __init__(self, connection):
        super().__init__(connection)
        self._callback = None
        self._int_pin_used = None
        self._poll_stop = False
        self._poll_thread = None

    def _read_flags_byte(self):
        return self._connection.read_reg(_MP_FLAGS, 1)[0]

    def power_failed(self):
        """Read the power-fail flag POWF.

        Returns:
            bool: True after a power failure; the counters are then undefined
            until the time is set.
        """
        return bool(self._read_flags_byte() & FLAG_POWF)

    def clear_power_failed(self):
        """Clear POWF by rewriting the current time counter unchanged."""
        buf = self._connection.read_reg(_MP_TIME, 4)
        self._connection.write_reg(_MP_TIME, bytes(buf))

    def read_flags(self):
        """Read and decode the flags byte (mode pointer 0x10).

        Returns:
            tuple: (noda, comp, powf, sec_level, min_level), all bool.
        """
        f = self._read_flags_byte()
        return (bool(f & FLAG_NODA), bool(f & FLAG_COMP), bool(f & FLAG_POWF),
                bool(f & FLAG_SEC), bool(f & FLAG_MIN))

    def set_alarm(self, month, day, hour, minute):
        """Write the alarm register (0x04-0x07, auto-increment).

        Args:
            month: 1-12.
            day: 1-31.
            hour: 0-23.
            minute: 0-59.

        Raises:
            ValueError: if a value is out of range.
        """
        self._connection.write_reg(_MP_ALARM, _encode(month, day, hour, minute))

    def get_alarm(self):
        """Read the alarm register.

        Returns:
            tuple: (month, day, hour, minute), all int.
        """
        return _decode(self._connection.read_reg(_MP_ALARM, 4))

    def set_compare_date(self, compare_date):
        """Select whether the alarm compares the date (NODA).

        Args:
            compare_date: True compares month, day, hour and minute (reset
                NODA, 0x40); False compares hours and minutes only, so the
                alarm fires every day (set NODA, 0x50).
        """
        self._command(_MP_RESET_NODA if compare_date else _MP_SET_NODA)

    def alarm_flag(self):
        """Read the alarm flag COMP.

        Returns:
            bool: True if the alarm has matched since the flag was cleared.
        """
        return bool(self._read_flags_byte() & FLAG_COMP)

    def clear_alarm_flag(self):
        """Clear COMP (control 0x60); the COMP output goes low."""
        self._command(_MP_RESET_COMP)

    def adjust_time(self):
        """Round the time to the nearest minute (control 0x30).

        Seconds below 30 are reset without a carry (at most -30 s); 30 or
        more carry into the minutes (at most +30 s).
        """
        self._command(_MP_TIME_ADJUST)

    def reset_prescaler(self):
        """Restart the seconds count from 0 without a minute carry (control 0x20)."""
        self._command(_MP_RESET_PRESCALER)

    def set_day(self, day):
        """Write only the days counter (execute address 0x02).

        Use it to insert 29 February in a leap year: the counter rolls from
        28 February to 1 March otherwise.

        Args:
            day: 1-31.

        Raises:
            ValueError: if day is outside 1-31.
        """
        _check('day', day, 1, 31)
        self._connection.write_reg(_MP_TIME_DAYS, bytes([_int_to_bcd(day)]))

    def on_interrupt(self, callback, int_pin=None):
        """Subscribe to alarm events on the COMP output (rising edge).

        Delivery: if int_pin is given, it is wired directly. Otherwise falls
        back to connection.int_pin, or a 1 s polling thread on Linux if
        neither is available.

        Args:
            callback: Callable(flags: int) — called with the flags byte read
                when COMP was found set (test it against FLAG_COMP).
            int_pin: Optional InputPin for this call, overriding connection.int_pin.
        """
        self._callback = callback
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
        """Unsubscribe and stop delivery."""
        if self._int_pin_used is not None:
            self._int_pin_used.off_edge(self._int_handler)
            self._int_pin_used = None
        elif _LINUX:
            self._poll_stop = True
        self._callback = None

    def _poll_flags(self):
        flags = self._read_flags_byte()
        if flags & FLAG_COMP:
            self._command(_MP_RESET_COMP)
            return flags
        return 0

    def _int_handler(self):
        flags = self._poll_flags()
        if flags and self._callback:
            self._callback(flags)

    def _poll_loop(self):
        import time
        while not self._poll_stop:
            self._int_handler()
            time.sleep(1)

    def poll_interrupt(self):
        """Read the flags; if COMP is set, clear it.

        Returns:
            bool: True if the alarm had matched (COMP was set).
        """
        return bool(self._poll_flags())
