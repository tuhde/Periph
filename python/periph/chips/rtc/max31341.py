"""MAX31341 — low-current I²C real-time clock with power management (Maxim / Analog Devices).

A BCD calendar clock (24-hour only, century bit, years 2000-2199) with two
time-of-day alarms, an 8-bit countdown timer, 64 bytes of RAM, a square-wave
output, an external-clock synchronisation input, an analog comparator /
backup-battery input with trickle charger, a digital interrupt input and a
5 nA data-retention mode. Fixed I²C address 0x69. The same driver file is
used on MicroPython, CircuitPython, and Linux hosts.

The chip powers up with its digital block in reset and the oscillator off;
the Minimal constructor starts it (without touching a clock that is already
running). A new time is loaded into the clock by a 0 -> 1 pulse of Set_RTC,
which set_datetime() performs.

Int_status_reg clears all flags on a read, so the Full driver keeps the flags
it has read but not yet reported: oscillator_stopped(), alarm_flag() and
poll_interrupt()/clear_flags() never lose a flag to one another.

Weekday convention: this driver defines 1=Monday..7=Sunday (ISO 8601) — the
chip's Day register is a free-running 1-7 counter with no fixed meaning.

Args:
    connection: RegisterConnection (I²C) pointing at the device (fixed address 0x69).
"""

try:
    import threading as _threading
    _LINUX = True
except ImportError:
    _LINUX = False


I2C_ADDRESS = 0x69

#: Interrupt source: alarm 1 match.
SOURCE_ALARM1 = 0x01
#: Interrupt source: alarm 2 match.
SOURCE_ALARM2 = 0x02
#: Interrupt source: countdown timer reached zero.
SOURCE_TIMER = 0x04
#: Interrupt source: edge on the D1 input.
SOURCE_DIGITAL = 0x10
#: Interrupt source: AIN crossed the threshold (power-fail flag in power-management mode).
SOURCE_ANALOG = 0x20

#: Int_status_reg bit 7 — external clock out of range (only with the external clock).
STATUS_LOSS_OF_SIGNAL = 0x80
#: Int_status_reg bit 6 — the oscillator has stopped.
STATUS_OSC_STOP = 0x40

#: Size of the battery-backed RAM in bytes.
RAM_SIZE = 64

_REVID = 0x1

_REG_CONFIG1 = 0x00
_REG_CONFIG2 = 0x01
_REG_INT_POLARITY = 0x02
_REG_TIMER_CONFIG = 0x03
_REG_INT_EN = 0x04
_REG_INT_STATUS = 0x05
_REG_SECONDS = 0x06
_REG_ALM1_SEC = 0x0D
_REG_ALM2_MIN = 0x11
_REG_TIMER_COUNT = 0x14
_REG_TIMER_INIT = 0x15
_REG_RAM = 0x16
_REG_PWR_MGMT = 0x56
_REG_TRICKLE = 0x57
_REG_CLOCK_SYNC = 0x58
_REG_REVID = 0x59

# Config_reg1
_CFG1_ECLK = 0x80
_CFG1_INTCN = 0x40
_CFG1_CLKSEL = 0x30
_CFG1_OSCONZ = 0x08
_CFG1_RS = 0x06
_CFG1_SWRSTN = 0x01

# Config_reg2
_CFG2_DATA_RETEN = 0x40
_CFG2_BREF = 0x30
_CFG2_I2C_TIMEOUT = 0x08
_CFG2_RD_RTC = 0x04
_CFG2_SET_RTC = 0x02

# Int_polarity_config
_POL_AIP = 0x40
_POL_EIP1 = 0x20

# Timer_config
_TMR_TPAUSE = 0x20
_TMR_TE = 0x10
_TMR_TRPT = 0x04

_SOURCE_MASK = SOURCE_ALARM1 | SOURCE_ALARM2 | SOURCE_TIMER | SOURCE_DIGITAL | SOURCE_ANALOG

_SQW_RATES = {1: 0x00, 4096: 0x02, 8192: 0x04, 32768: 0x06}
_TIMER_RATES = {1024: 0x00, 256: 0x01, 64: 0x02, 16: 0x03}
_EXT_CLOCKS = {1: 0x00, 50: 0x10, 60: 0x20, 32768: 0x30}
_THRESHOLDS = ((1.3, 0x00), (1.7, 0x10), (2.0, 0x20), (2.2, 0x30))
_TRICKLE = {3: 0x08, 6: 0x0A, 11: 0x0B}
_TRICKLE_DIODE = 0x04

_SYNC_EXT_1HZ = 0x00
_SYNC_EXT_FAST = 0x01
_SYNC_INTERNAL = 0x02

_SET_RTC_MS = 10


def _delay_ms(ms):
    import time
    if hasattr(time, 'sleep_ms'):
        time.sleep_ms(ms)
    else:
        time.sleep(ms / 1000.0)


def _bcd_to_int(b):
    return (b >> 4) * 10 + (b & 0x0F)


def _int_to_bcd(v):
    return ((v // 10) << 4) | (v % 10)


def _check(name, value, low, high):
    if not low <= value <= high:
        raise ValueError("%s must be %d-%d" % (name, low, high))


class MAX31341Minimal:
    """MAX31341 real-time clock — minimal interface.

    Checks the revision ID, starts the digital block and the oscillator if
    they are still in their power-up state (SWRSTN = 0 or OSCONZ = 1) and
    keeps Rd_RTC = 1 so the time registers show the running clock. A clock
    that is already running is left untouched (no software reset).

    Args:
        connection: RegisterConnection (I²C) pointing at the device.

    Raises:
        ValueError: If RevID_reg does not report revision 0x1.
    """

    def __init__(self, connection):
        self._connection = connection
        revid = self._read_reg(_REG_REVID) >> 4
        if revid != _REVID:
            raise ValueError('MAX31341 REVID: expected 0x{:X}, got 0x{:X}'.format(_REVID, revid))
        cfg1 = self._read_reg(_REG_CONFIG1)
        if not cfg1 & _CFG1_SWRSTN or cfg1 & _CFG1_OSCONZ:
            self._write_reg(_REG_CONFIG1, (cfg1 | _CFG1_SWRSTN) & ~_CFG1_OSCONZ)
        cfg2 = self._read_reg(_REG_CONFIG2)
        if not cfg2 & _CFG2_RD_RTC:
            self._write_reg(_REG_CONFIG2, cfg2 | _CFG2_RD_RTC)

    def _read_reg(self, reg):
        return self._connection.read_reg(reg, 1)[0]

    def _write_reg(self, reg, value):
        self._connection.write_reg(reg, bytes([value & 0xFF]))

    def _update_reg(self, reg, clear, set_bits):
        self._write_reg(reg, (self._read_reg(reg) & ~clear) | set_bits)

    def get_datetime(self):
        """Read the running clock in one burst (0x06-0x0C).

        Returns:
            tuple: (year, month, day, weekday, hour, minute, second), all int;
            year 2000-2199 (century bit = +100), weekday 1=Monday..7=Sunday.
        """
        b = self._connection.read_reg(_REG_SECONDS, 7)
        second = _bcd_to_int(b[0] & 0x7F)
        minute = _bcd_to_int(b[1] & 0x7F)
        hour = _bcd_to_int(b[2] & 0x3F)
        weekday = b[3] & 0x07
        day = _bcd_to_int(b[4] & 0x3F)
        month = _bcd_to_int(b[5] & 0x1F)
        year = 2000 + _bcd_to_int(b[6]) + (100 if b[5] & 0x80 else 0)
        return (year, month, day, weekday, hour, minute, second)

    def set_datetime(self, year, month, day, weekday, hour, minute, second):
        """Write the time registers in one transaction and load them into the clock.

        Pulses Set_RTC (1, wait 10 ms, 0); the new time starts counting one
        second later.

        Args:
            year: 2000-2199.
            month: 1-12.
            day: 1-31.
            weekday: 1=Monday..7=Sunday.
            hour: 0-23.
            minute: 0-59.
            second: 0-59.

        Raises:
            ValueError: If any field is out of range.
        """
        _check("year", year, 2000, 2199)
        _check("month", month, 1, 12)
        _check("day", day, 1, 31)
        _check("weekday", weekday, 1, 7)
        _check("hour", hour, 0, 23)
        _check("minute", minute, 0, 59)
        _check("second", second, 0, 59)
        century = 0x80 if year >= 2100 else 0x00
        self._connection.write_reg(_REG_SECONDS, bytes([
            _int_to_bcd(second), _int_to_bcd(minute), _int_to_bcd(hour), weekday,
            _int_to_bcd(day), century | _int_to_bcd(month), _int_to_bcd(year % 100)]))
        cfg2 = self._read_reg(_REG_CONFIG2) & ~_CFG2_SET_RTC
        self._write_reg(_REG_CONFIG2, cfg2 | _CFG2_SET_RTC)
        _delay_ms(_SET_RTC_MS)
        self._write_reg(_REG_CONFIG2, cfg2)


class MAX31341Full(MAX31341Minimal):
    """MAX31341 full interface — extends Minimal with the oscillator flag and
    control, both alarms, the countdown timer, square wave and external clock,
    the comparator / power management / trickle charger, the D1 input, the bus
    timeout, data retention, the RAM and the interrupt API.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    def __init__(self, connection):
        super().__init__(connection)
        self._pending = 0
        self._callback = None
        self._int_pin_used = None
        self._poll_stop = True
        self._poll_thread = None

    def _read_status(self):
        self._pending |= self._read_reg(_REG_INT_STATUS)
        return self._pending

    def _take_flag(self, mask):
        flag = bool(self._read_status() & mask)
        self._pending &= ~mask
        return flag

    # -- oscillator -----------------------------------------------------------

    def oscillator_stopped(self):
        """Report (and consume) the oscillator stop flag OSF.

        Reading Int_status_reg clears every flag on the chip; the other flags
        read along the way are kept for alarm_flag()/poll_interrupt().

        Returns:
            bool: True if the oscillator stopped since the flag was last
            reported (always after the first power-up); the time is then not
            valid.
        """
        return self._take_flag(STATUS_OSC_STOP)

    def start_oscillator(self):
        """Start the oscillator (OSCONZ = 0)."""
        self._update_reg(_REG_CONFIG1, _CFG1_OSCONZ, 0)

    def stop_oscillator(self):
        """Stop the oscillator (OSCONZ = 1); the clock stops counting."""
        self._update_reg(_REG_CONFIG1, 0, _CFG1_OSCONZ)

    def soft_reset(self):
        """Reset the digital block (SWRSTN 0 -> 1), keeping Config_reg1."""
        cfg1 = self._read_reg(_REG_CONFIG1)
        self._write_reg(_REG_CONFIG1, cfg1 & ~_CFG1_SWRSTN)
        self._write_reg(_REG_CONFIG1, cfg1 | _CFG1_SWRSTN)

    # -- alarms ---------------------------------------------------------------

    def set_alarm(self, index, second=None, minute=None, hour=None, day=None, date=None):
        """Program alarm 1 or 2 and enable its flag/interrupt (A1IE/A2IE = 1).

        Fields left as None are masked (don't care). Only the datasheet's
        rate-table combinations are accepted: the given fields must be a
        contiguous run starting at the lowest field (second for alarm 1,
        minute for alarm 2), e.g. all None = every second (alarm 1) / every
        minute (alarm 2), only second = seconds match, second+minute+hour+day
        = day-of-week and time match.

        Args:
            index: 1 or 2.
            second: 0-59 (alarm 1 only; must be None for alarm 2).
            minute: 0-59.
            hour: 0-23.
            day: Day of week 1-7 (DY_DT = 1); exclusive with date.
            date: Day of month 1-31 (DY_DT = 0); exclusive with day.

        Raises:
            ValueError: On a bad index, an out-of-range field, a second for
                alarm 2, both day and date, or a combination outside the
                rate table.
        """
        if index not in (1, 2):
            raise ValueError("index must be 1 or 2")
        if index == 2 and second is not None:
            raise ValueError("alarm 2 has no seconds")
        if day is not None and date is not None:
            raise ValueError("give day or date, not both")
        if second is not None:
            _check("second", second, 0, 59)
        if minute is not None:
            _check("minute", minute, 0, 59)
        if hour is not None:
            _check("hour", hour, 0, 23)
        if day is not None:
            _check("day", day, 1, 7)
        if date is not None:
            _check("date", date, 1, 31)
        daydate = day if day is not None else date
        fields = [second, minute, hour, daydate] if index == 1 else [minute, hour, daydate]
        seen_masked = False
        for value in fields:
            if value is None:
                seen_masked = True
            elif seen_masked:
                raise ValueError("unsupported alarm combination: fields must be given from the lowest up")
        regs = []
        for i, value in enumerate(fields):
            if value is None:
                regs.append(0x80)
            elif i == len(fields) - 1:
                regs.append((0x40 if day is not None else 0x00) | _int_to_bcd(value))
            else:
                regs.append(_int_to_bcd(value))
        start = _REG_ALM1_SEC if index == 1 else _REG_ALM2_MIN
        self._connection.write_reg(start, bytes(regs))
        self._update_reg(_REG_INT_EN, 0, SOURCE_ALARM1 if index == 1 else SOURCE_ALARM2)

    def get_alarm(self, index):
        """Decode the alarm registers.

        Args:
            index: 1 or 2.

        Returns:
            dict: {second, minute, hour, day, date}; masked fields (and second
            for alarm 2) are None; only one of day/date is set.

        Raises:
            ValueError: If index is not 1 or 2.
        """
        if index not in (1, 2):
            raise ValueError("index must be 1 or 2")
        if index == 1:
            b = self._connection.read_reg(_REG_ALM1_SEC, 4)
        else:
            b = bytes([0x80]) + bytes(self._connection.read_reg(_REG_ALM2_MIN, 3))

        def field(raw, mask):
            return None if raw & 0x80 else _bcd_to_int(raw & mask)

        dd = field(b[3], 0x3F)
        dy = bool(b[3] & 0x40)
        return {
            'second': field(b[0], 0x7F),
            'minute': field(b[1], 0x7F),
            'hour': field(b[2], 0x3F),
            'day': dd if dy else None,
            'date': None if dy else dd,
        }

    def disable_alarm(self, index):
        """Disable an alarm's interrupt and flag (A1IE/A2IE = 0).

        Args:
            index: 1 or 2.

        Raises:
            ValueError: If index is not 1 or 2.
        """
        if index not in (1, 2):
            raise ValueError("index must be 1 or 2")
        self._update_reg(_REG_INT_EN, SOURCE_ALARM1 if index == 1 else SOURCE_ALARM2, 0)

    def alarm_flag(self, index):
        """Report (and consume) an alarm flag A1F/A2F.

        Args:
            index: 1 or 2.

        Returns:
            bool: True if the alarm matched since the flag was last reported.

        Raises:
            ValueError: If index is not 1 or 2.
        """
        if index not in (1, 2):
            raise ValueError("index must be 1 or 2")
        return self._take_flag(SOURCE_ALARM1 if index == 1 else SOURCE_ALARM2)

    def clear_flags(self):
        """Read Int_status_reg (clearing it) and drop all kept flags.

        Returns:
            int: Every flag set since the flags were last reported — mask with
            the SOURCE_* and STATUS_* constants.
        """
        status = self._read_status()
        self._pending = 0
        return status

    # -- outputs and clock source ---------------------------------------------

    def set_square_wave(self, frequency_hz):
        """Output a square wave on INTB/CLKOUT, or switch it to interrupt output.

        Args:
            frequency_hz: 1, 4096, 8192 or 32768 (RS, INTCN = 0); None sets
                INTCN = 1 (INTB carries interrupts).

        Raises:
            ValueError: If frequency_hz is not a supported rate or None.
        """
        if frequency_hz is None:
            self._update_reg(_REG_CONFIG1, 0, _CFG1_INTCN)
            return
        if frequency_hz not in _SQW_RATES:
            raise ValueError("frequency_hz must be 1, 4096, 8192, 32768 or None")
        self._update_reg(_REG_CONFIG1, _CFG1_INTCN | _CFG1_RS, _SQW_RATES[frequency_hz])

    def set_external_clock(self, frequency):
        """Synchronise the clock to a reference on INTA/CLKIN, or use the crystal.

        Args:
            frequency: 1, 50, 60 or 32768 Hz (ECLK = 1, CLKSEL, Clock_sync_reg
                = 00 for 1 Hz, 01 otherwise); None returns to the internal
                oscillator (ECLK = 0, Clock_sync_reg = 10).

        Raises:
            ValueError: If frequency is not supported or None.
        """
        if frequency is None:
            self._update_reg(_REG_CONFIG1, _CFG1_ECLK, 0)
            self._write_reg(_REG_CLOCK_SYNC, _SYNC_INTERNAL)
            return
        if frequency not in _EXT_CLOCKS:
            raise ValueError("frequency must be 1, 50, 60, 32768 or None")
        self._write_reg(_REG_CLOCK_SYNC, _SYNC_EXT_1HZ if frequency == 1 else _SYNC_EXT_FAST)
        self._update_reg(_REG_CONFIG1, _CFG1_CLKSEL, _CFG1_ECLK | _EXT_CLOCKS[frequency])

    # -- countdown timer ------------------------------------------------------

    def set_timer(self, count, frequency_hz, repeat=False):
        """Start the countdown timer: TIF is set after count / frequency_hz seconds.

        Resets the timer (TE = 0), writes Timer_Init, then sets TFS/TRPT and
        TE = 1.

        Args:
            count: 1-255.
            frequency_hz: 1024, 256, 64 or 16.
            repeat: Reload Timer_Init at zero and keep counting.

        Raises:
            ValueError: If count or frequency_hz is out of range.
        """
        _check("count", count, 1, 255)
        if frequency_hz not in _TIMER_RATES:
            raise ValueError("frequency_hz must be 1024, 256, 64 or 16")
        cfg = _TIMER_RATES[frequency_hz] | (_TMR_TRPT if repeat else 0)
        self._write_reg(_REG_TIMER_CONFIG, cfg)
        self._write_reg(_REG_TIMER_INIT, count)
        self._write_reg(_REG_TIMER_CONFIG, cfg | _TMR_TE)

    def pause_timer(self):
        """Pause the running countdown (TPAUSE = 1)."""
        self._update_reg(_REG_TIMER_CONFIG, 0, _TMR_TPAUSE)

    def resume_timer(self):
        """Resume a paused countdown (TPAUSE = 0)."""
        self._update_reg(_REG_TIMER_CONFIG, _TMR_TPAUSE, 0)

    def stop_timer(self):
        """Stop and reset the countdown (TE = 0, TPAUSE = 0)."""
        self._update_reg(_REG_TIMER_CONFIG, _TMR_TE | _TMR_TPAUSE, 0)

    def read_timer(self):
        """Read the current countdown value.

        Returns:
            int: Timer_Count, 0-255.
        """
        return self._read_reg(_REG_TIMER_COUNT)

    # -- analog input, power management, digital input ------------------------

    def set_comparator(self, threshold_v, rising=False):
        """Use AIN as a threshold comparator (D_MODE = 00).

        Args:
            threshold_v: 1.3, 1.7, 2.0 or 2.2 V (BREF).
            rising: Flag on a rising (True) or falling (False) crossing (AIP).

        Raises:
            ValueError: If threshold_v is not one of the four thresholds.
        """
        bref = None
        for volts, bits in _THRESHOLDS:
            if abs(threshold_v - volts) < 0.05:
                bref = bits
        if bref is None:
            raise ValueError("threshold_v must be 1.3, 1.7, 2.0 or 2.2")
        self._update_reg(_REG_PWR_MGMT, 0x03, 0x00)
        self._update_reg(_REG_CONFIG2, _CFG2_BREF, bref)
        self._update_reg(_REG_INT_POLARITY, _POL_AIP, _POL_AIP if rising else 0)

    def set_power_management(self, manual_backup=None):
        """Use AIN as backup supply with power management (D_MODE = 01).

        The analog flag then serves as the power-fail flag.

        Args:
            manual_backup: None = automatic supply selection; True = run from
                AIN, False = run from VCC (manual, D_MAN_SEL = 1).
        """
        value = 0x01
        if manual_backup is not None:
            value |= 0x04 | (0x08 if manual_backup else 0x00)
        self._write_reg(_REG_PWR_MGMT, value)

    def set_trickle_charger(self, resistor_kohm, diode=False):
        """Configure the trickle charger from VCC to AIN.

        Only active in power-management mode (set_power_management()).
        Maximum current = (VCC - Vdiode - VAIN) / R.

        Args:
            resistor_kohm: 3, 6 or 11; None turns the charger off.
            diode: Add a series diode to the Schottky diode.

        Raises:
            ValueError: If resistor_kohm is not 3, 6, 11 or None.
        """
        if resistor_kohm is None:
            self._write_reg(_REG_TRICKLE, 0x00)
            return
        if resistor_kohm not in _TRICKLE:
            raise ValueError("resistor_kohm must be 3, 6, 11 or None")
        self._write_reg(_REG_TRICKLE, _TRICKLE[resistor_kohm] | (_TRICKLE_DIODE if diode else 0))

    def set_digital_interrupt_polarity(self, rising):
        """Select the D1 edge that sets EIF1 (EIP1).

        Args:
            rising: True = rising edge, False = falling edge.
        """
        self._update_reg(_REG_INT_POLARITY, _POL_EIP1, _POL_EIP1 if rising else 0)

    def set_timeout(self, enabled):
        """Enable or disable the I²C bus timeout (SCL low 25-35 ms resets the interface).

        Args:
            enabled: True keeps the timeout (power-up default).
        """
        self._update_reg(_REG_CONFIG2, _CFG2_I2C_TIMEOUT, _CFG2_I2C_TIMEOUT if enabled else 0)

    def enter_data_retention(self):
        """Enter the 5 nA data-retention mode (DATA_RETEN = 1, then OSCONZ = 1).

        RAM and registers are kept; the clock stops counting.
        """
        self._update_reg(_REG_CONFIG2, 0, _CFG2_DATA_RETEN)
        self._update_reg(_REG_CONFIG1, 0, _CFG1_OSCONZ)

    def exit_data_retention(self):
        """Leave data-retention mode (DATA_RETEN = 0, then OSCONZ = 0)."""
        self._update_reg(_REG_CONFIG2, _CFG2_DATA_RETEN, 0)
        self._update_reg(_REG_CONFIG1, _CFG1_OSCONZ, 0)

    # -- RAM and identity -----------------------------------------------------

    def read_ram(self, address, length):
        """Read RAM bytes in one burst.

        Args:
            address: 0-63.
            length: 1..64 - address.

        Returns:
            bytes: The RAM contents.

        Raises:
            ValueError: If the range leaves the 64-byte RAM.
        """
        _check("address", address, 0, RAM_SIZE - 1)
        _check("length", length, 1, RAM_SIZE - address)
        return bytes(self._connection.read_reg(_REG_RAM + address, length))

    def write_ram(self, address, data):
        """Write RAM bytes in one transaction.

        Args:
            address: 0-63.
            data: 1..64 - address bytes.

        Raises:
            ValueError: If the range leaves the 64-byte RAM.
        """
        _check("address", address, 0, RAM_SIZE - 1)
        _check("length", len(data), 1, RAM_SIZE - address)
        self._connection.write_reg(_REG_RAM + address, bytes(data))

    def revision(self):
        """Read the chip revision.

        Returns:
            int: REVID (RevID_reg bits 7:4), 0x1 for the MAX31341B/C.
        """
        return self._read_reg(_REG_REVID) >> 4

    # -- interrupts -----------------------------------------------------------

    def on_interrupt(self, callback, int_pin=None):
        """Subscribe to interrupts.

        Delivery: if int_pin is given, it is wired directly (falling edge on
        INTA or INTB). Otherwise falls back to connection.int_pin, or a 5 ms
        polling thread on Linux if neither is available.

        Args:
            callback: Callable(status: int) — called with the Int_status_reg
                flags when any is set; mask with the SOURCE_*/STATUS_* constants.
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
        status = self.poll_interrupt()
        if status and self._callback:
            self._callback(status)

    def _poll_loop(self):
        import time
        while not self._poll_stop:
            self._int_handler()
            time.sleep(0.005)

    def poll_interrupt(self):
        """Read (and thereby clear) Int_status_reg.

        Returns:
            int: Every flag set since the flags were last reported (including
            ones kept by oscillator_stopped()/alarm_flag()); mask with the
            SOURCE_* and STATUS_* constants.
        """
        return self.clear_flags()

    def enable_interrupt(self, source):
        """Enable interrupt sources (Int_en_reg) and set INTCN = 1.

        With INTCN = 1 alarm 2 drives INTB and the other sources INTA (or all
        on INTB while the external clock uses INTA/CLKIN).

        Args:
            source: Bitwise OR of SOURCE_* constants.

        Raises:
            ValueError: If source is empty or has unknown bits.
        """
        if source == 0 or source & ~_SOURCE_MASK:
            raise ValueError("source must be a combination of SOURCE_* constants")
        self._update_reg(_REG_INT_EN, 0, source)
        self._update_reg(_REG_CONFIG1, 0, _CFG1_INTCN)

    def disable_interrupt(self, source):
        """Disable interrupt sources (clear their Int_en_reg bits).

        Args:
            source: Bitwise OR of SOURCE_* constants.

        Raises:
            ValueError: If source is empty or has unknown bits.
        """
        if source == 0 or source & ~_SOURCE_MASK:
            raise ValueError("source must be a combination of SOURCE_* constants")
        self._update_reg(_REG_INT_EN, source, 0)
