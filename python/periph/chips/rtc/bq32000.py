"""BQ32000 — real-time clock with trickle charger and backup switchover (Texas Instruments).

Calendar clock (seconds..year, BCD, 24-hour only) for a 32.768 kHz crystal
with an oscillator-fail flag, a STOP bit, a century bit, a programmable
calibration of -126..+63 ppm, an automatic VCC/VBACK backup switchover and a
trickle charger for supercaps. The open-drain IRQ pin is a configurable
output (a logic level, or a 512 Hz / 1 Hz calibration test signal); the chip
has no alarms or timers. Fixed I²C address 0x68 (shared with the DS3231,
PCF8523 and others — there is no identity register). The same driver file is
used on MicroPython, CircuitPython, and Linux hosts.

Weekday convention: 0=Sunday..6=Saturday (the chip stores 1..7).

Registers 0x00-0x09 cannot be accessed while the chip runs from VBACK; bus
errors then surface as the connection's exception.

Args:
    connection: RegisterConnection (I²C) pointing at the device (fixed address 0x68).
"""

I2C_ADDRESS = 0x68

_REG_SECONDS = 0x00
_REG_MINUTES = 0x01
_REG_CENT_HOURS = 0x02
_REG_DAY = 0x03
_REG_DATE = 0x04
_REG_MONTH = 0x05
_REG_YEARS = 0x06
_REG_CAL_CFG1 = 0x07
_REG_TCH2 = 0x08
_REG_CFG2 = 0x09
_REG_SF_KEY1 = 0x20
_REG_SF_KEY2 = 0x21
_REG_SFR = 0x22

_SF_KEY1 = 0x5E
_SF_KEY2 = 0xC7

_SECONDS_STOP = 0x80
_MINUTES_OF = 0x80
_HOURS_CENT_EN = 0x80
_HOURS_CENT = 0x40

_CFG1_OUT = 0x80
_CFG1_FT = 0x40
_CFG1_S = 0x20
_CFG1_CAL = 0x1F

_TCH2_SWITCH = 0x20
_CFG2_TCFE = 0x40
_CFG2_TCHE = 0x0F
_CFG2_MASK = _CFG2_TCFE | _CFG2_TCHE
_TCHE_ACTIVE = 0x05
_TCHE_INACTIVE = 0x0A

_SFR_FTF = 0x01

# ppm per CAL step: S = 0 slows the RTC (+), S = 1 speeds it up (-).
_PPM_PER_STEP_SLOW = 1e6 / 491520.0
_PPM_PER_STEP_FAST = 1e6 / 245760.0

#: Accepted set_calibration() range in ppm (reachable -126.1..+63.1 plus rounding margin).
CALIBRATION_MIN_PPM = -126.5
CALIBRATION_MAX_PPM = 63.5


def _bcd_to_int(bcd):
    return ((bcd >> 4) & 0x0F) * 10 + (bcd & 0x0F)


def _int_to_bcd(value):
    return ((value // 10) << 4) | (value % 10)


def calibration_to_ppm(cal_cfg1):
    """Convert a CAL_CFG1 register value into the calibration adjustment.

    Args:
        cal_cfg1: CAL_CFG1 byte (only S and CAL are used).

    Returns:
        float: Adjustment in ppm (positive slows the RTC, negative speeds it up).
    """
    cal = cal_cfg1 & _CFG1_CAL
    if cal_cfg1 & _CFG1_S:
        return -cal * _PPM_PER_STEP_FAST
    return cal * _PPM_PER_STEP_SLOW


def ppm_to_calibration(ppm):
    """Pick the S bit and CAL step for the nearest achievable adjustment.

    Args:
        ppm: Requested adjustment, -126.5..+63.5 (positive slows the RTC).

    Returns:
        int: S and CAL bits (``S << 5 | CAL``) for CAL_CFG1.

    Raises:
        ValueError: If ppm is outside the accepted range.
    """
    if not CALIBRATION_MIN_PPM <= ppm <= CALIBRATION_MAX_PPM:
        raise ValueError("ppm must be -126.5..+63.5")
    if ppm >= 0:
        cal = min(int(ppm / _PPM_PER_STEP_SLOW + 0.5), 31)
        return cal
    cal = min(int(-ppm / _PPM_PER_STEP_FAST + 0.5), 31)
    return (_CFG1_S | cal) if cal else 0


class BQ32000Minimal:
    """BQ32000 real-time clock — minimal interface.

    Reads the seven clock registers once to confirm the chip answers (no
    identity register, no writes). 24-hour format only; century tracking,
    calibration, trickle charger and IRQ stay at their power-on state.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    def __init__(self, connection):
        self._connection = connection
        self._connection.read_reg(_REG_SECONDS, 7)  # presence check (no identity register)

    def _read_reg(self, reg):
        return self._connection.read_reg(reg, 1)[0]

    def _write_reg(self, reg, value):
        self._connection.write_reg(reg, bytes([value & 0xFF]))

    def get_datetime(self):
        """Read the current calendar clock value.

        The registers are returned as read; check oscillator_failed() (Full)
        to know whether the time is valid.

        Returns:
            tuple: (year, month, day, weekday, hour, minute, second), all int.
            year is 2000-2099 (century bit ignored); hour is 0-23; weekday is
            0=Sunday..6=Saturday.
        """
        buf = self._connection.read_reg(_REG_SECONDS, 7)
        second = _bcd_to_int(buf[0] & 0x7F)
        minute = _bcd_to_int(buf[1] & 0x7F)
        hour = _bcd_to_int(buf[2] & 0x3F)
        weekday = ((buf[3] & 0x07) - 1) % 7
        day = _bcd_to_int(buf[4] & 0x3F)
        month = _bcd_to_int(buf[5] & 0x1F)
        year = 2000 + _bcd_to_int(buf[6])
        return (year, month, day, weekday, hour, minute, second)

    def set_datetime(self, year, month, day, weekday, hour, minute, second):
        """Write the calendar clock in one 7-byte transaction starting at 0x00.

        Writes STOP = 0 (oscillator running), OF = 0 (clears the
        oscillator-fail flag) and CENT_EN = CENT = 0 (century tracking off).

        Args:
            year: Full year, 2000-2099.
            month: 1-12.
            day: Day of month, 1-31.
            weekday: 0=Sunday..6=Saturday (stored as 1-7).
            hour: 0-23.
            minute: 0-59.
            second: 0-59.

        Raises:
            ValueError: If year is outside 2000-2099 or weekday outside 0-6.
        """
        if not 2000 <= year <= 2099:
            raise ValueError("year must be 2000-2099")
        if not 0 <= weekday <= 6:
            raise ValueError("weekday must be 0-6")
        buf = bytes([
            _int_to_bcd(second) & 0x7F,
            _int_to_bcd(minute) & 0x7F,
            _int_to_bcd(hour) & 0x3F,
            weekday + 1,
            _int_to_bcd(day) & 0x3F,
            _int_to_bcd(month) & 0x1F,
            _int_to_bcd(year - 2000),
        ])
        self._connection.write_reg(_REG_SECONDS, buf)


class BQ32000Full(BQ32000Minimal):
    """BQ32000 full interface — extends Minimal with the oscillator-fail flag,
    oscillator stop/start, the century bit, ppm calibration, the IRQ output
    level and calibration test signal, the trickle charger and raw register
    access.

    IRQ is an open-drain output, not an interrupt: the chip has no alarms or
    timers. Its pull-up must go to VCC.

    Args:
        connection: RegisterConnection (I²C) pointing at the device.
    """

    def _update(self, reg, clear_mask, set_bits):
        value = self._read_reg(reg)
        self._write_reg(reg, (value & ~clear_mask & 0xFF) | set_bits)

    def oscillator_failed(self):
        """Read the oscillator-fail flag (MINUTES.OF).

        Returns:
            bool: True after the first power-up or an oscillator interruption —
            the time is invalid until set_datetime() or clear_oscillator_fail().
        """
        return bool(self._read_reg(_REG_MINUTES) & _MINUTES_OF)

    def clear_oscillator_fail(self):
        """Clear OF (read-modify-write of MINUTES, keeping the minutes value)."""
        self._update(_REG_MINUTES, _MINUTES_OF, 0)

    def stop_oscillator(self):
        """Stop the oscillator (SECONDS.STOP = 1); the clock no longer advances."""
        self._update(_REG_SECONDS, 0, _SECONDS_STOP)

    def start_oscillator(self):
        """Start the oscillator (SECONDS.STOP = 0).

        After the very first power application write stop_oscillator() then
        start_oscillator() once to make sure the oscillator runs.
        """
        self._update(_REG_SECONDS, _SECONDS_STOP, 0)

    def set_century(self, enable, century=0):
        """Write the century bits (CENT_EN, CENT) of CENT_HOURS, keeping the hours.

        Args:
            enable: True enables century tracking (CENT toggles on 99 -> 00).
            century: Century bit value 0 or 1 (meaning is user-defined).
        """
        bits = (_HOURS_CENT_EN if enable else 0) | (_HOURS_CENT if century else 0)
        self._update(_REG_CENT_HOURS, _HOURS_CENT_EN | _HOURS_CENT, bits)

    def get_century(self):
        """Read the century bits.

        Returns:
            tuple: (enabled: bool, century_bit: int 0/1).
        """
        reg = self._read_reg(_REG_CENT_HOURS)
        return (bool(reg & _HOURS_CENT_EN), 1 if reg & _HOURS_CENT else 0)

    def set_calibration(self, ppm):
        """Set the clock calibration to the nearest achievable adjustment.

        Positive values slow the RTC (S = 0, ~2.03 ppm per step, up to +63.1),
        negative values speed it up (S = 1, ~4.07 ppm per step, down to
        -126.1). OUT and FT are kept.

        Args:
            ppm: Adjustment in ppm, -126.5..+63.5.

        Raises:
            ValueError: If ppm is outside the accepted range.
        """
        self._update(_REG_CAL_CFG1, _CFG1_S | _CFG1_CAL, ppm_to_calibration(ppm))

    def get_calibration(self):
        """Read the current calibration adjustment.

        Returns:
            float: Adjustment in ppm (positive slows the RTC).
        """
        return calibration_to_ppm(self._read_reg(_REG_CAL_CFG1))

    def set_irq(self, level):
        """Drive IRQ as a static level (FT = 0, OUT = level).

        Args:
            level: True releases the open-drain output (high via the pull-up),
                False pulls it low.
        """
        self._update(_REG_CAL_CFG1, _CFG1_FT | _CFG1_OUT, _CFG1_OUT if level else 0)

    def set_calibration_output(self, hz):
        """Output the calibration test signal on IRQ, or turn it off.

        512 Hz excludes the ppm adjustment; 1 Hz includes it (observable only
        every 8 or 16 minutes). The SFR write uses the special-function key
        sequence (0x5E to 0x20, 0xC7 to 0x21).

        Args:
            hz: 512, 1, or None to return IRQ to the OUT level.

        Raises:
            ValueError: If hz is not 512, 1 or None.
        """
        if hz is None:
            self._update(_REG_CAL_CFG1, _CFG1_FT, 0)
            return
        if hz not in (512, 1):
            raise ValueError("hz must be 512, 1 or None")
        self._write_sfr(_SFR_FTF if hz == 1 else 0)
        self._update(_REG_CAL_CFG1, 0, _CFG1_FT)

    def _write_sfr(self, value):
        self._write_reg(_REG_SF_KEY1, _SF_KEY1)
        self._write_reg(_REG_SF_KEY2, _SF_KEY2)
        self._write_reg(_REG_SFR, value)

    def enable_trickle_charge(self, fet_bypass=False):
        """Enable the trickle charger (TCHE = 0x5, TCH2 = 1, TCFE = fet_bypass).

        Only for a supercap or a suitable rechargeable cell — never a primary
        coin cell. Reserved bits of TCH2 and CFG2 are preserved. The switches
        open again on every switch from main to backup supply.

        Args:
            fet_bypass: True also closes the FET bypass switch (TCFE) for the
                higher charge voltage (no diode drop).
        """
        self._update(_REG_CFG2, _CFG2_MASK,
                     _TCHE_ACTIVE | (_CFG2_TCFE if fet_bypass else 0))
        self._update(_REG_TCH2, 0, _TCH2_SWITCH)

    def disable_trickle_charge(self):
        """Disable the trickle charger (TCHE = 0xA, TCH2 = 0, TCFE = 0)."""
        self._update(_REG_CFG2, _CFG2_MASK, _TCHE_INACTIVE)
        self._update(_REG_TCH2, _TCH2_SWITCH, 0)

    def read_register(self, reg):
        """Read one register.

        Args:
            reg: Register address 0x00-0x09.

        Returns:
            int: Register value 0-255.

        Raises:
            ValueError: If reg is outside 0x00-0x09.
        """
        self._check_reg(reg)
        return self._read_reg(reg)

    def write_register(self, reg, value):
        """Write one register.

        For TCH2 (0x08) only bit 5 and for CFG2 (0x09) only bits 6 and 3:0
        are taken from value; the reserved bits keep their read values.

        Args:
            reg: Register address 0x00-0x09.
            value: Register value 0-255.

        Raises:
            ValueError: If reg is outside 0x00-0x09.
        """
        self._check_reg(reg)
        if reg == _REG_TCH2:
            self._update(reg, _TCH2_SWITCH, value & _TCH2_SWITCH)
        elif reg == _REG_CFG2:
            self._update(reg, _CFG2_MASK, value & _CFG2_MASK)
        else:
            self._write_reg(reg, value)

    @staticmethod
    def _check_reg(reg):
        if not 0x00 <= reg <= _REG_CFG2:
            raise ValueError("reg must be 0x00-0x09")
