"""PCF8563 — Real-time clock/calendar (NXP).

BCD calendar clock (seconds..year, 24-hour, valid 2000-2099) with a
minute/hour/day/weekday alarm, an 8-bit countdown timer, a programmable
CLKOUT output, an open-drain INT output for alarm and timer, and a
voltage-low (VL) flag that marks lost clock integrity. Fixed I2C address
0x51. There is no battery switch-over circuit. The same driver file is used
on MicroPython, CircuitPython, and Linux hosts.

The time registers are frozen during an I2C access and must be read and
written in one transaction that finishes within 1 s; the driver always
transfers 0x02-0x08 as a single burst.

Weekday convention: 0=Sunday..6=Saturday. The chip does not derive the
weekday from the date; the host sets it.

Args:
    connection: RegisterConnection (I²C or SMBus) pointing at the device (fixed
        address 0x51).
"""

try:
    import threading as _threading
    _LINUX = True
except ImportError:
    _LINUX = False


I2C_ADDRESS = 0x51

# Interrupt sources (equal to the AF / TF bits of Control_status_2).
SOURCE_ALARM = 0x08
SOURCE_TIMER = 0x04


def _bcd_to_int(bcd):
    return ((bcd >> 4) & 0x0F) * 10 + (bcd & 0x0F)


def _int_to_bcd(value):
    return ((value // 10) << 4) | (value % 10)


class PCF8563Minimal:
    """PCF8563 real-time clock — minimal interface.

    Reads the two control registers as a bus check (the chip has no
    identity register); writes nothing. 24-hour time is the only format,
    alarm/timer interrupts stay disabled and CLKOUT stays at its power-on
    32.768 kHz.

    Args:
        connection: RegisterConnection (I²C or SMBus) pointing at the device.
    """

    _REG_CONTROL_STATUS_1 = 0x00
    _REG_CONTROL_STATUS_2 = 0x01
    _REG_VL_SECONDS       = 0x02
    _REG_MINUTES          = 0x03
    _REG_HOURS            = 0x04
    _REG_DAYS             = 0x05
    _REG_WEEKDAYS         = 0x06
    _REG_CENTURY_MONTHS   = 0x07
    _REG_YEARS            = 0x08
    _REG_MINUTE_ALARM     = 0x09
    _REG_HOUR_ALARM       = 0x0A
    _REG_DAY_ALARM        = 0x0B
    _REG_WEEKDAY_ALARM    = 0x0C
    _REG_CLKOUT_CONTROL   = 0x0D
    _REG_TIMER_CONTROL    = 0x0E
    _REG_TIMER            = 0x0F

    def __init__(self, connection):
        self._connection = connection
        self._read_regs(self._REG_CONTROL_STATUS_1, 2)  # presence check (no identity register)

    def _write_reg(self, reg, value):
        self._connection.write_reg(reg, value & 0xFF)

    def _read_reg(self, reg):
        return self._connection.read_reg(reg, 1)[0]

    def _write_regs(self, start_reg, data):
        self._connection.write_reg(start_reg, bytes(data))

    def _read_regs(self, start_reg, length):
        return self._connection.read_reg(start_reg, length)

    def get_datetime(self):
        """Read the current calendar clock value in one burst (0x02-0x08).

        Returns:
            tuple: (year, month, day, weekday, hour, minute, second), all
            int. year is 2000-2099 (century bit ignored); hour is 0-23;
            weekday is 0=Sunday..6=Saturday.
        """
        buf = self._read_regs(self._REG_VL_SECONDS, 7)
        second  = _bcd_to_int(buf[0] & 0x7F)
        minute  = _bcd_to_int(buf[1] & 0x7F)
        hour    = _bcd_to_int(buf[2] & 0x3F)
        day     = _bcd_to_int(buf[3] & 0x3F)
        weekday = buf[4] & 0x07
        month   = _bcd_to_int(buf[5] & 0x1F)
        year    = 2000 + _bcd_to_int(buf[6])
        return (year, month, day, weekday, hour, minute, second)

    def set_datetime(self, year, month, day, weekday, hour, minute, second):
        """Write the calendar clock in one transaction (0x02-0x08).

        The seconds register is written with VL=0 (clock integrity now
        guaranteed) and the century bit C=0.

        Args:
            year: Full year, 2000-2099.
            month: 1-12.
            day: Day of month, 1-31.
            weekday: 0=Sunday..6=Saturday.
            hour: 0-23.
            minute: 0-59.
            second: 0-59.

        Raises:
            ValueError: If year is outside 2000-2099.
        """
        if not 2000 <= year <= 2099:
            raise ValueError("year must be 2000-2099")
        self._write_regs(self._REG_VL_SECONDS, bytes([
            _int_to_bcd(second) & 0x7F,  # VL = 0
            _int_to_bcd(minute) & 0x7F,
            _int_to_bcd(hour) & 0x3F,
            _int_to_bcd(day) & 0x3F,
            weekday & 0x07,
            _int_to_bcd(month) & 0x1F,   # C = 0
            _int_to_bcd(year - 2000),
        ]))


_SOURCE_CLOCKS = {
    '4096hz': 0x00,
    '64hz':   0x01,
    '1hz':    0x02,
    '1_60hz': 0x03,
}

_CLKOUT_FD = {
    32768: 0x00,
    1024:  0x01,
    32:    0x02,
    1:     0x03,
}


class PCF8563Full(PCF8563Minimal):
    """PCF8563 full interface — extends Minimal with the voltage-low flag,
    clock stop/start, the minute/hour/day/weekday alarm, the countdown
    timer, programmable CLKOUT, the century bit, the alarm/timer flags and
    the interrupt API.

    The INT pin is open-drain and active-low; CLKOUT is a separate pin.

    Args:
        connection: RegisterConnection (I²C or SMBus) pointing at the device.
    """

    # Control_status_1 (0x00) bits.
    _CS1_STOP  = 0x20
    _CS1_TESTC = 0x08

    # Control_status_2 (0x01) bits; bits 7:5 must be written 0.
    _CS2_TI_TP  = 0x10
    _CS2_AF     = 0x08
    _CS2_TF     = 0x04
    _CS2_AIE    = 0x02
    _CS2_TIE    = 0x01
    _CS2_FLAGS  = 0x0C  # AF | TF (write 0 clears, 1 keeps)
    _CS2_CONFIG = 0x13  # TI_TP | AIE | TIE

    _VL = 0x80
    _CENTURY = 0x80
    _ALARM_AE = 0x80
    _CLKOUT_FE = 0x80
    _TIMER_TE = 0x80
    _TIMER_TD_1_60HZ = 0x03

    def __init__(self, connection):
        super().__init__(connection)
        self._callback = None
        self._int_pin_used = None
        self._poll_stop = False
        self._poll_thread = None

    def _update_control_2(self, clear_mask, set_bits, clear_flags=0):
        # AF and TF are written 1 (unchanged) unless listed in clear_flags.
        reg = self._read_reg(self._REG_CONTROL_STATUS_2) & self._CS2_CONFIG
        value = (reg & ~clear_mask & 0xFF) | set_bits
        self._write_reg(self._REG_CONTROL_STATUS_2,
                        value | (self._CS2_FLAGS & ~clear_flags & 0xFF))

    def _update_control_1(self, clear_mask, set_bits):
        # Keep STOP and TESTC; TEST1 and the N bits are written 0.
        reg = self._read_reg(self._REG_CONTROL_STATUS_1) & (self._CS1_STOP | self._CS1_TESTC)
        self._write_reg(self._REG_CONTROL_STATUS_1, (reg & ~clear_mask & 0xFF) | set_bits)

    def clock_valid(self):
        """Read the voltage-low flag (VL, bit 7 of VL_seconds).

        Returns:
            bool: True if clock integrity is guaranteed (VL=0); False after
            power-up, a brown-out or an oscillator stop until the time is
            set or clear_vl() is called.
        """
        return not self._read_reg(self._REG_VL_SECONDS) & self._VL

    def clear_vl(self):
        """Clear VL without changing the time (the seconds value is rewritten unchanged)."""
        sec = self._read_reg(self._REG_VL_SECONDS)
        self._write_reg(self._REG_VL_SECONDS, sec & 0x7F)

    def stop(self):
        """Stop the RTC divider chain (STOP=1); CLKOUT at 32.768 kHz stays available."""
        self._update_control_1(0, self._CS1_STOP)

    def start(self):
        """Release the RTC divider chain (STOP=0); the first increment follows within one 8.192 kHz cycle."""
        self._update_control_1(self._CS1_STOP, 0)

    def set_alarm(self, minute=None, hour=None, day=None, weekday=None):
        """Write the alarm registers (0x09-0x0C) and clear AF.

        A field left None is disabled (AE_x=1); a value enables it
        (AE_x=0). The alarm fires when every enabled field matches; it has
        minute resolution (no seconds field).

        Args:
            minute: 0-59, or None.
            hour: 0-23, or None.
            day: Day of month 1-31, or None.
            weekday: 0=Sunday..6=Saturday, or None.
        """
        self._write_regs(self._REG_MINUTE_ALARM, bytes([
            self._ALARM_AE if minute is None else _int_to_bcd(minute) & 0x7F,
            self._ALARM_AE if hour is None else _int_to_bcd(hour) & 0x3F,
            self._ALARM_AE if day is None else _int_to_bcd(day) & 0x3F,
            self._ALARM_AE if weekday is None else weekday & 0x07,
        ]))
        self._update_control_2(0, 0, self._CS2_AF)

    def get_alarm(self):
        """Decode the alarm registers (0x09-0x0C).

        Returns:
            tuple: (minute, hour, day, weekday) — each int, or None if that
            field is disabled (AE_x=1).
        """
        buf = self._read_regs(self._REG_MINUTE_ALARM, 4)
        minute  = None if buf[0] & 0x80 else _bcd_to_int(buf[0] & 0x7F)
        hour    = None if buf[1] & 0x80 else _bcd_to_int(buf[1] & 0x3F)
        day     = None if buf[2] & 0x80 else _bcd_to_int(buf[2] & 0x3F)
        weekday = None if buf[3] & 0x80 else buf[3] & 0x07
        return (minute, hour, day, weekday)

    def disable_alarm(self):
        """Disable all four alarm fields (AE_x=1) and the alarm interrupt (AIE=0)."""
        self._write_regs(self._REG_MINUTE_ALARM, bytes([self._ALARM_AE] * 4))
        self._update_control_2(self._CS2_AIE, 0)

    def configure_timer(self, value, source, pulsed=False):
        """Configure and start the countdown timer.

        Stops the timer, loads the value, then sets the source clock and
        TE. TF is set at the end of every countdown period (value / source
        clock). Does not set TIE — call enable_interrupt(SOURCE_TIMER) to
        route it to INT.

        Args:
            value: Countdown value, 1-255.
            source: "4096hz", "64hz", "1hz" or "1_60hz".
            pulsed: True makes INT pulse per period (TI_TP=1); False keeps
                INT active while TF is set.

        Raises:
            ValueError: If value or source is out of range.
        """
        if not 1 <= value <= 255:
            raise ValueError("value must be 1-255")
        if source not in _SOURCE_CLOCKS:
            raise ValueError("source must be 4096hz, 64hz, 1hz or 1_60hz")
        td = _SOURCE_CLOCKS[source]
        self._write_reg(self._REG_TIMER_CONTROL, td)
        self._write_reg(self._REG_TIMER, value)
        self._update_control_2(self._CS2_TI_TP, self._CS2_TI_TP if pulsed else 0)
        self._write_reg(self._REG_TIMER_CONTROL, self._TIMER_TE | td)

    def disable_timer(self):
        """Stop the timer (TE=0) and select the 1/60 Hz source for power saving."""
        self._write_reg(self._REG_TIMER_CONTROL, self._TIMER_TD_1_60HZ)

    def read_timer(self):
        """Read the live countdown value.

        Reads until two consecutive reads agree, since the counter cannot be
        frozen for reading.

        Returns:
            int: Current counter value, 0-255.
        """
        prev = self._read_reg(self._REG_TIMER)
        while True:
            cur = self._read_reg(self._REG_TIMER)
            if cur == prev:
                return cur
            prev = cur

    def set_clock_output(self, frequency_hz):
        """Drive CLKOUT at the given frequency, or disable it.

        Args:
            frequency_hz: 32768, 1024, 32 or 1 Hz, or None to disable
                CLKOUT (high impedance).

        Raises:
            ValueError: If frequency_hz is not supported.
        """
        if frequency_hz is None:
            self._write_reg(self._REG_CLKOUT_CONTROL, 0x00)
            return
        if frequency_hz not in _CLKOUT_FD:
            raise ValueError("frequency_hz must be 32768, 1024, 32, 1 or None")
        self._write_reg(self._REG_CLKOUT_CONTROL, self._CLKOUT_FE | _CLKOUT_FD[frequency_hz])

    def set_century(self, value):
        """Write the century bit C (bit 7 of Century_months).

        The chip toggles C at the 99 -> 00 year rollover; its meaning is
        user-assigned.

        Args:
            value: 0 or 1.
        """
        reg = self._read_reg(self._REG_CENTURY_MONTHS) & 0x1F
        self._write_reg(self._REG_CENTURY_MONTHS, reg | (self._CENTURY if value else 0))

    def alarm_flag(self):
        """Read the alarm flag AF.

        Returns:
            bool: True if the alarm has matched since the flag was cleared.
        """
        return bool(self._read_reg(self._REG_CONTROL_STATUS_2) & self._CS2_AF)

    def timer_flag(self):
        """Read the timer flag TF.

        Returns:
            bool: True if a countdown period has ended since the flag was cleared.
        """
        return bool(self._read_reg(self._REG_CONTROL_STATUS_2) & self._CS2_TF)

    def clear_alarm_flag(self):
        """Clear AF (written 0; TF is written 1 and stays unchanged)."""
        self._update_control_2(0, 0, self._CS2_AF)

    def clear_timer_flag(self):
        """Clear TF (written 0; AF is written 1 and stays unchanged)."""
        self._update_control_2(0, 0, self._CS2_TF)

    def on_interrupt(self, callback, int_pin=None):
        """Subscribe to interrupts on the INT pin (falling edge).

        Delivery: if int_pin is given, it is wired directly. Otherwise falls
        back to connection.int_pin, or a 1 s polling thread on Linux if
        neither is available.

        Args:
            callback: Callable(flags: int) — called with the AF/TF bitmask;
                test it against SOURCE_ALARM / SOURCE_TIMER.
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
            time.sleep(1)

    def poll_interrupt(self):
        """Read Control_status_2, clear the reported AF/TF flags and return them.

        Only the flags seen set are written 0; the other flag is written 1 so
        a flag that sets between the read and the write is not lost. TI_TP,
        AIE and TIE are preserved.

        Returns:
            int: SOURCE_ALARM and/or SOURCE_TIMER bitmask (0 if none).
        """
        reg = self._read_reg(self._REG_CONTROL_STATUS_2)
        flags = reg & self._CS2_FLAGS
        if flags:
            self._write_reg(self._REG_CONTROL_STATUS_2,
                            (reg & self._CS2_CONFIG) | (self._CS2_FLAGS & ~flags & 0xFF))
        return flags

    def enable_interrupt(self, source):
        """Enable one or more interrupt sources (AIE / TIE).

        Args:
            source: Bitwise OR of SOURCE_ALARM and SOURCE_TIMER.
        """
        bits = self._enable_bits(source)
        self._update_control_2(0, bits)

    def disable_interrupt(self, source):
        """Disable one or more interrupt sources (AIE / TIE).

        Args:
            source: Bitwise OR of SOURCE_ALARM and SOURCE_TIMER.
        """
        self._update_control_2(self._enable_bits(source), 0)

    def _enable_bits(self, source):
        return ((self._CS2_AIE if source & SOURCE_ALARM else 0)
                | (self._CS2_TIE if source & SOURCE_TIMER else 0))
