//! MCP7940N — battery-backed I²C real-time clock/calendar with SRAM (Microchip).
//!
//! Fixed I²C address `0x6F`. A BCD calendar clock (years 2000–2099, leap years every fourth year)
//! with two alarms, a multifunction pin (`MFP`: square wave, alarm interrupt or general-purpose
//! output), digital trimming, an automatic switch-over to a backup battery on `VBAT` with a
//! power-fail time-stamp and 64 bytes of battery-backed SRAM.
//!
//! The oscillator is off after power-up; [`Mcp7940nMinimal::set_datetime`] starts it (`ST` = 1).
//! The battery input is off too (`VBATEN` = 0) until [`Mcp7940nFull::enable_battery`]. Writing
//! `RTCWKDAY` always clears `PWRFAIL` and the power-fail time-stamps, so read them first.
//!
//! `weekday` is `0`=Sunday … `6`=Saturday (stored as `weekday + 1` in the chip's 1–7 counter).
//! See `specs/rtc/mcp7940n.md`.
//!
//! ## Interrupts
//!
//! The alarm flags `ALMxIF` are not self-clearing. Rust exposes only the polled API (no callback
//! subscription — polling is always caller-managed in this crate's `no_std` Rust drivers):
//! [`Mcp7940nFull::poll_interrupt`] reads and clears both flags, and
//! [`Mcp7940nFull::enable_interrupt`] / [`Mcp7940nFull::disable_interrupt`] take the
//! `SOURCE_*` constants.

use embedded_hal::i2c::I2c;

use crate::connection::register;

const REG_RTCSEC: u8 = 0x00;
const REG_RTCWKDAY: u8 = 0x03;
const REG_RTCMTH: u8 = 0x05;
const REG_CONTROL: u8 = 0x07;
const REG_OSCTRIM: u8 = 0x08;
const REG_ALM0: u8 = 0x0A;
const REG_ALM1: u8 = 0x11;
const REG_PWRDN: u8 = 0x18;
const REG_SRAM: u8 = 0x20;

const ST: u8 = 0x80;
const OSCRUN: u8 = 0x20;
const PWRFAIL: u8 = 0x10;
const VBATEN: u8 = 0x08;
const LPYR: u8 = 0x20;

const CTRL_OUT: u8 = 0x80;
const CTRL_SQWEN: u8 = 0x40;
const CTRL_ALM1EN: u8 = 0x20;
const CTRL_ALM0EN: u8 = 0x10;
const CTRL_EXTOSC: u8 = 0x08;
const CTRL_CRSTRIM: u8 = 0x04;
const CTRL_SQWFS: u8 = 0x03;

const ALMPOL: u8 = 0x80;
const ALMMSK: u8 = 0x70;
const ALMIF: u8 = 0x08;
const TRIM_SIGN: u8 = 0x80;

/// Fixed 7-bit I²C address.
pub const I2C_ADDRESS: u8 = 0x6F;
/// Interrupt source: alarm 0 match (`ALM0IF`).
pub const SOURCE_ALARM0: u8 = 0x01;
/// Interrupt source: alarm 1 match (`ALM1IF`).
pub const SOURCE_ALARM1: u8 = 0x02;
/// Size of the battery-backed SRAM in bytes.
pub const SRAM_SIZE: usize = 64;
/// Fine trim step in ppm (2 clocks per minute of 32768 Hz).
pub const TRIM_FINE_PPM: f32 = 2.0 / (60.0 * 32768.0) * 1e6;
/// Coarse trim step in ppm (2 clocks 128 times per second of 32768 Hz).
pub const TRIM_COARSE_PPM: f32 = 2.0 * 128.0 / 32768.0 * 1e6;

/// Driver error.
#[derive(Debug, PartialEq, Eq)]
pub enum Mcp7940nError<E> {
    /// I²C bus error.
    Bus(E),
    /// An argument was out of range; nothing was written.
    InvalidArgument,
}

impl<E> From<E> for Mcp7940nError<E> {
    fn from(e: E) -> Self {
        Mcp7940nError::Bus(e)
    }
}

/// Calendar value. `weekday` is 0=Sunday..6=Saturday; `hour` is 0–23; `year` is 2000–2099.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct DateTime {
    /// Full year, 2000–2099.
    pub year: u16,
    /// 1–12.
    pub month: u8,
    /// 1–31.
    pub day: u8,
    /// 0=Sunday..6=Saturday.
    pub weekday: u8,
    /// 0–23.
    pub hour: u8,
    /// 0–59.
    pub minute: u8,
    /// 0–59.
    pub second: u8,
}

/// Alarm match mode (`ALMxMSK`): which fields are compared.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum AlarmMatch {
    /// Seconds.
    Seconds,
    /// Minutes.
    Minutes,
    /// Hours.
    Hours,
    /// Day of week.
    Weekday,
    /// Date.
    Date,
    /// Seconds, minutes, hours, weekday, date and month.
    All,
}

impl AlarmMatch {
    fn code(self) -> u8 {
        match self {
            AlarmMatch::Seconds => 0,
            AlarmMatch::Minutes => 1,
            AlarmMatch::Hours => 2,
            AlarmMatch::Weekday => 3,
            AlarmMatch::Date => 4,
            AlarmMatch::All => 7,
        }
    }

    fn from_code(code: u8) -> Option<Self> {
        match code {
            0 => Some(AlarmMatch::Seconds),
            1 => Some(AlarmMatch::Minutes),
            2 => Some(AlarmMatch::Hours),
            3 => Some(AlarmMatch::Weekday),
            4 => Some(AlarmMatch::Date),
            7 => Some(AlarmMatch::All),
            _ => None,
        }
    }
}

/// Alarm settings for [`Mcp7940nFull::set_alarm`]. All fields are written; only the ones
/// selected by `matching` are compared.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct Alarm {
    /// 0–59.
    pub second: u8,
    /// 0–59.
    pub minute: u8,
    /// 0–23.
    pub hour: u8,
    /// 0=Sunday..6=Saturday.
    pub weekday: u8,
    /// 1–31.
    pub date: u8,
    /// 1–12.
    pub month: u8,
    /// Compared fields.
    pub matching: AlarmMatch,
    /// `MFP` level when asserted (`ALMPOL`, shared by both alarms).
    pub active_high: bool,
}

/// Decoded alarm registers, flag and enable bit from [`Mcp7940nFull::get_alarm`].
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct AlarmStatus {
    /// 0–59.
    pub second: u8,
    /// 0–59.
    pub minute: u8,
    /// 0–23.
    pub hour: u8,
    /// 0=Sunday..6=Saturday.
    pub weekday: u8,
    /// 1–31.
    pub date: u8,
    /// 1–12.
    pub month: u8,
    /// Compared fields; `None` for a reserved mask code.
    pub matching: Option<AlarmMatch>,
    /// `ALMPOL`.
    pub active_high: bool,
    /// `ALMxIF`.
    pub flag: bool,
    /// `ALMxEN`.
    pub enabled: bool,
}

/// One power-fail time-stamp (minute resolution).
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct PowerFailTime {
    /// 1–12 (0 when no stamp was logged).
    pub month: u8,
    /// 1–31.
    pub day: u8,
    /// 0–23.
    pub hour: u8,
    /// 0–59.
    pub minute: u8,
}

/// Square-wave output rate on `MFP`.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum SquareWave {
    /// 1 Hz.
    Hz1,
    /// 4.096 kHz.
    Hz4096,
    /// 8.192 kHz.
    Hz8192,
    /// 32.768 kHz.
    Hz32768,
    /// 64 Hz coarse-trim output (`CRSTRIM` = 1).
    Hz64,
}

fn bcd_to_int(b: u8) -> u8 {
    (b >> 4) * 10 + (b & 0x0F)
}

fn int_to_bcd(v: u8) -> u8 {
    ((v / 10) << 4) | (v % 10)
}

fn hour_from_reg(b: u8) -> u8 {
    if b & 0x40 != 0 {
        // 12-hour mode: bit 5 = PM
        bcd_to_int(b & 0x1F) % 12 + if b & 0x20 != 0 { 12 } else { 0 }
    } else {
        bcd_to_int(b & 0x3F)
    }
}

fn weekday_from_reg(b: u8) -> u8 {
    ((b & 0x07) + 6) % 7
}

/// MCP7940N real-time clock — minimal interface: read and set the calendar.
pub struct Mcp7940nMinimal<I2C> {
    i2c: I2C,
    addr: u8,
}

impl<I2C: I2c> Mcp7940nMinimal<I2C> {
    /// Read `RTCSEC` and `RTCWKDAY` once to confirm the chip answers; no writes.
    ///
    /// # Arguments
    /// * `i2c` — I²C bus.
    /// * `addr` — 7-bit address, [`I2C_ADDRESS`].
    ///
    /// # Errors
    /// Bus error (the chip did not answer).
    pub fn new(i2c: I2C, addr: u8) -> Result<Self, I2C::Error> {
        let mut chip = Self { i2c, addr };
        chip.read_reg(REG_RTCSEC)?;
        chip.read_reg(REG_RTCWKDAY)?;
        Ok(chip)
    }

    fn read_regs(&mut self, reg: u8, buf: &mut [u8]) -> Result<(), I2C::Error> {
        register::read_register(&mut self.i2c, self.addr, reg.into(), 1, buf)
    }

    fn write_regs(&mut self, reg: u8, data: &[u8]) -> Result<(), I2C::Error> {
        register::write_register(&mut self.i2c, self.addr, reg.into(), 1, data)
    }

    fn read_reg(&mut self, reg: u8) -> Result<u8, I2C::Error> {
        let mut buf = [0u8; 1];
        self.read_regs(reg, &mut buf)?;
        Ok(buf[0])
    }

    fn write_reg(&mut self, reg: u8, value: u8) -> Result<(), I2C::Error> {
        self.write_regs(reg, &[value])
    }

    fn update_reg(&mut self, reg: u8, clear: u8, set: u8) -> Result<(), I2C::Error> {
        let v = self.read_reg(reg)?;
        self.write_reg(reg, (v & !clear) | set)
    }

    /// Read the clock in one burst (`0x00`–`0x06`); a 12-hour setting is converted to 0–23.
    ///
    /// # Errors
    /// Bus error.
    pub fn get_datetime(&mut self) -> Result<DateTime, I2C::Error> {
        let mut b = [0u8; 7];
        self.read_regs(REG_RTCSEC, &mut b)?;
        Ok(DateTime {
            year: 2000 + u16::from(bcd_to_int(b[6])),
            month: bcd_to_int(b[5] & 0x1F),
            day: bcd_to_int(b[4] & 0x3F),
            weekday: weekday_from_reg(b[3]),
            hour: hour_from_reg(b[2]),
            minute: bcd_to_int(b[1] & 0x7F),
            second: bcd_to_int(b[0] & 0x7F),
        })
    }

    /// Write `0x00`–`0x06` in one transaction in 24-hour mode and start the oscillator (`ST` = 1).
    ///
    /// Keeps `VBATEN`; writing `RTCWKDAY` clears `PWRFAIL` and the power-fail time-stamps.
    ///
    /// # Errors
    /// [`Mcp7940nError::InvalidArgument`] (nothing written) if a field is out of range;
    /// [`Mcp7940nError::Bus`] on a bus error.
    pub fn set_datetime(&mut self, dt: DateTime) -> Result<(), Mcp7940nError<I2C::Error>> {
        if !(2000..=2099).contains(&dt.year)
            || !(1..=12).contains(&dt.month)
            || !(1..=31).contains(&dt.day)
            || dt.weekday > 6
            || dt.hour > 23
            || dt.minute > 59
            || dt.second > 59
        {
            return Err(Mcp7940nError::InvalidArgument);
        }
        let vbaten = self.read_reg(REG_RTCWKDAY)? & VBATEN;
        self.write_regs(
            REG_RTCSEC,
            &[
                ST | int_to_bcd(dt.second),
                int_to_bcd(dt.minute),
                int_to_bcd(dt.hour),
                vbaten | (dt.weekday + 1),
                int_to_bcd(dt.day),
                int_to_bcd(dt.month),
                int_to_bcd((dt.year - 2000) as u8),
            ],
        )?;
        Ok(())
    }

    /// Release the I²C bus.
    pub fn release(self) -> I2C {
        self.i2c
    }
}

/// MCP7940N full interface — extends [`Mcp7940nMinimal`] with the oscillator and battery control,
/// the power-fail time-stamps, both alarms, the `MFP` modes (square wave, general-purpose output),
/// trimming, the external clock input, the SRAM and the polled interrupt API.
pub struct Mcp7940nFull<I2C> {
    inner: Mcp7940nMinimal<I2C>,
}

impl<I2C: I2c> Mcp7940nFull<I2C> {
    /// Construct the driver (same reads as [`Mcp7940nMinimal::new`]).
    ///
    /// # Errors
    /// Bus error.
    pub fn new(i2c: I2C, addr: u8) -> Result<Self, I2C::Error> {
        Ok(Self { inner: Mcp7940nMinimal::new(i2c, addr)? })
    }

    /// Read the clock. See [`Mcp7940nMinimal::get_datetime`].
    ///
    /// # Errors
    /// Bus error.
    pub fn get_datetime(&mut self) -> Result<DateTime, I2C::Error> {
        self.inner.get_datetime()
    }

    /// Write the time and start the oscillator. See [`Mcp7940nMinimal::set_datetime`].
    ///
    /// # Errors
    /// See [`Mcp7940nMinimal::set_datetime`].
    pub fn set_datetime(&mut self, dt: DateTime) -> Result<(), Mcp7940nError<I2C::Error>> {
        self.inner.set_datetime(dt)
    }

    /// Release the I²C bus.
    pub fn release(self) -> I2C {
        self.inner.release()
    }

    fn check_index(index: u8) -> Result<(), Mcp7940nError<I2C::Error>> {
        if index <= 1 { Ok(()) } else { Err(Mcp7940nError::InvalidArgument) }
    }

    fn enable_bits(source: u8) -> Result<u8, Mcp7940nError<I2C::Error>> {
        if source == 0 || source & !(SOURCE_ALARM0 | SOURCE_ALARM1) != 0 {
            return Err(Mcp7940nError::InvalidArgument);
        }
        Ok((if source & SOURCE_ALARM0 != 0 { CTRL_ALM0EN } else { 0 })
            | (if source & SOURCE_ALARM1 != 0 { CTRL_ALM1EN } else { 0 }))
    }

    fn alarm_base(index: u8) -> u8 {
        if index == 0 { REG_ALM0 } else { REG_ALM1 }
    }

    fn alarm_enable(index: u8) -> u8 {
        if index == 0 { CTRL_ALM0EN } else { CTRL_ALM1EN }
    }

    /// Report `OSCRUN`: true if the oscillator is enabled and running.
    ///
    /// # Errors
    /// Bus error.
    pub fn oscillator_running(&mut self) -> Result<bool, I2C::Error> {
        Ok(self.inner.read_reg(REG_RTCWKDAY)? & OSCRUN != 0)
    }

    /// Start the oscillator (`ST` = 1); the seconds are kept.
    ///
    /// # Errors
    /// Bus error.
    pub fn start_oscillator(&mut self) -> Result<(), I2C::Error> {
        self.inner.update_reg(REG_RTCSEC, 0, ST)
    }

    /// Stop the oscillator (`ST` = 0); the clock stops counting.
    ///
    /// # Errors
    /// Bus error.
    pub fn stop_oscillator(&mut self) -> Result<(), I2C::Error> {
        self.inner.update_reg(REG_RTCSEC, ST, 0)
    }

    /// Enable or disable the `VBAT` backup input (`VBATEN`); keeps `WKDAY`, clears `PWRFAIL`.
    ///
    /// # Errors
    /// Bus error.
    pub fn enable_battery(&mut self, on: bool) -> Result<(), I2C::Error> {
        self.inner.update_reg(REG_RTCWKDAY, VBATEN | PWRFAIL, if on { VBATEN } else { 0 })
    }

    /// Report `PWRFAIL`: true if primary power was lost and the time-stamps were logged.
    ///
    /// # Errors
    /// Bus error.
    pub fn power_failed(&mut self) -> Result<bool, I2C::Error> {
        Ok(self.inner.read_reg(REG_RTCWKDAY)? & PWRFAIL != 0)
    }

    /// Read the power-down and power-up time-stamps (`0x18`–`0x1F`); all zero when `PWRFAIL`
    /// is clear.
    ///
    /// # Errors
    /// Bus error.
    pub fn read_power_fail_times(&mut self) -> Result<(PowerFailTime, PowerFailTime), I2C::Error> {
        let mut b = [0u8; 8];
        self.inner.read_regs(REG_PWRDN, &mut b)?;
        let stamp = |r: &[u8]| PowerFailTime {
            month: bcd_to_int(r[3] & 0x1F),
            day: bcd_to_int(r[2] & 0x3F),
            hour: hour_from_reg(r[1]),
            minute: bcd_to_int(r[0] & 0x7F),
        };
        Ok((stamp(&b[0..4]), stamp(&b[4..8])))
    }

    /// Clear `PWRFAIL`, which also resets the time-stamps to 0.
    ///
    /// # Errors
    /// Bus error.
    pub fn clear_power_fail(&mut self) -> Result<(), I2C::Error> {
        self.inner.update_reg(REG_RTCWKDAY, PWRFAIL, 0)
    }

    /// Report `LPYR`: true if the current year is a leap year.
    ///
    /// # Errors
    /// Bus error.
    pub fn is_leap_year(&mut self) -> Result<bool, I2C::Error> {
        Ok(self.inner.read_reg(REG_RTCMTH)? & LPYR != 0)
    }

    /// Program an alarm, clear its flag and enable it (`ALMxEN` = 1, `SQWEN` = 0).
    ///
    /// `ALMPOL` is shared by both alarms (stored in alarm 0's weekday register).
    ///
    /// # Errors
    /// [`Mcp7940nError::InvalidArgument`] (nothing written) on a bad index or field;
    /// [`Mcp7940nError::Bus`] on a bus error.
    pub fn set_alarm(&mut self, index: u8, alarm: Alarm) -> Result<(), Mcp7940nError<I2C::Error>> {
        Self::check_index(index)?;
        if alarm.second > 59
            || alarm.minute > 59
            || alarm.hour > 23
            || alarm.weekday > 6
            || !(1..=31).contains(&alarm.date)
            || !(1..=12).contains(&alarm.month)
        {
            return Err(Mcp7940nError::InvalidArgument);
        }
        let pol = if alarm.active_high { ALMPOL } else { 0 };
        let mut wkday = (alarm.matching.code() << 4) | (alarm.weekday + 1);
        if index == 0 {
            wkday |= pol;
        } else {
            self.inner.update_reg(REG_ALM0 + 3, ALMPOL, pol)?;
        }
        self.inner.write_regs(
            Self::alarm_base(index),
            &[
                int_to_bcd(alarm.second),
                int_to_bcd(alarm.minute),
                int_to_bcd(alarm.hour),
                wkday,
                int_to_bcd(alarm.date),
                int_to_bcd(alarm.month),
            ],
        )?;
        self.inner.update_reg(REG_CONTROL, CTRL_SQWEN, Self::alarm_enable(index))?;
        Ok(())
    }

    /// Decode an alarm, its flag and its enable bit.
    ///
    /// # Errors
    /// [`Mcp7940nError::InvalidArgument`] on a bad index; [`Mcp7940nError::Bus`] on a bus error.
    pub fn get_alarm(&mut self, index: u8) -> Result<AlarmStatus, Mcp7940nError<I2C::Error>> {
        Self::check_index(index)?;
        let mut b = [0u8; 6];
        self.inner.read_regs(Self::alarm_base(index), &mut b)?;
        let ctrl = self.inner.read_reg(REG_CONTROL)?;
        Ok(AlarmStatus {
            second: bcd_to_int(b[0] & 0x7F),
            minute: bcd_to_int(b[1] & 0x7F),
            hour: hour_from_reg(b[2]),
            weekday: weekday_from_reg(b[3]),
            date: bcd_to_int(b[4] & 0x3F),
            month: bcd_to_int(b[5] & 0x1F),
            matching: AlarmMatch::from_code((b[3] & ALMMSK) >> 4),
            active_high: b[3] & ALMPOL != 0,
            flag: b[3] & ALMIF != 0,
            enabled: ctrl & Self::alarm_enable(index) != 0,
        })
    }

    /// Disable an alarm (`ALMxEN` = 0).
    ///
    /// # Errors
    /// [`Mcp7940nError::InvalidArgument`] on a bad index; [`Mcp7940nError::Bus`] on a bus error.
    pub fn disable_alarm(&mut self, index: u8) -> Result<(), Mcp7940nError<I2C::Error>> {
        Self::check_index(index)?;
        self.inner.update_reg(REG_CONTROL, Self::alarm_enable(index), 0)?;
        Ok(())
    }

    /// Report an alarm flag `ALMxIF` (not cleared).
    ///
    /// # Errors
    /// [`Mcp7940nError::InvalidArgument`] on a bad index; [`Mcp7940nError::Bus`] on a bus error.
    pub fn alarm_flag(&mut self, index: u8) -> Result<bool, Mcp7940nError<I2C::Error>> {
        Self::check_index(index)?;
        Ok(self.inner.read_reg(Self::alarm_base(index) + 3)? & ALMIF != 0)
    }

    /// Clear an alarm flag (`ALMxIF` = 0, other bits kept); it sets again while the match persists.
    ///
    /// # Errors
    /// [`Mcp7940nError::InvalidArgument`] on a bad index; [`Mcp7940nError::Bus`] on a bus error.
    pub fn clear_alarm_flag(&mut self, index: u8) -> Result<(), Mcp7940nError<I2C::Error>> {
        Self::check_index(index)?;
        self.inner.update_reg(Self::alarm_base(index) + 3, ALMIF, 0)?;
        Ok(())
    }

    /// Output a square wave on `MFP` (`Some`), or switch it off (`None`, `SQWEN` = 0).
    ///
    /// Enabling clears both alarm enables; [`SquareWave::Hz64`] is the coarse-trim output
    /// (`CRSTRIM` = 1), the other rates clear `CRSTRIM`.
    ///
    /// # Errors
    /// Bus error.
    pub fn set_square_wave(&mut self, frequency: Option<SquareWave>) -> Result<(), I2C::Error> {
        let bits = match frequency {
            None => return self.inner.update_reg(REG_CONTROL, CTRL_SQWEN, 0),
            Some(SquareWave::Hz1) => CTRL_SQWEN,
            Some(SquareWave::Hz4096) => CTRL_SQWEN | 0x01,
            Some(SquareWave::Hz8192) => CTRL_SQWEN | 0x02,
            Some(SquareWave::Hz32768) => CTRL_SQWEN | 0x03,
            Some(SquareWave::Hz64) => CTRL_SQWEN | CTRL_CRSTRIM,
        };
        self.inner.update_reg(
            REG_CONTROL,
            CTRL_SQWEN | CTRL_ALM0EN | CTRL_ALM1EN | CTRL_CRSTRIM | CTRL_SQWFS,
            bits,
        )
    }

    /// Set the `MFP` general-purpose output level (`OUT`); only effective with the square wave
    /// and both alarms disabled.
    ///
    /// # Errors
    /// Bus error.
    pub fn set_output(&mut self, level: bool) -> Result<(), I2C::Error> {
        self.inner.update_reg(REG_CONTROL, CTRL_OUT, if level { CTRL_OUT } else { 0 })
    }

    /// Set digital trimming to the nearest achievable correction: positive `ppm` adds clocks
    /// (`SIGN` = 1), 0 disables trimming; `coarse` selects coarse mode (`CRSTRIM` = 1).
    ///
    /// # Errors
    /// [`Mcp7940nError::InvalidArgument`] (nothing written) if `ppm` needs more than 127 steps of
    /// [`TRIM_FINE_PPM`] / [`TRIM_COARSE_PPM`]; [`Mcp7940nError::Bus`] on a bus error.
    pub fn set_trim(&mut self, ppm: f32, coarse: bool) -> Result<(), Mcp7940nError<I2C::Error>> {
        let step = if coarse { TRIM_COARSE_PPM } else { TRIM_FINE_PPM };
        let steps = if ppm < 0.0 { -ppm } else { ppm } / step + 0.5;
        if !(steps < 128.0) {
            return Err(Mcp7940nError::InvalidArgument);
        }
        let n = steps as u8;
        self.inner.write_reg(REG_OSCTRIM, if ppm > 0.0 { TRIM_SIGN } else { 0 } | n)?;
        self.inner.update_reg(REG_CONTROL, CTRL_CRSTRIM, if coarse { CTRL_CRSTRIM } else { 0 })?;
        Ok(())
    }

    /// Read the trim correction in ppm (positive = clocks added), using the `CRSTRIM` mode.
    ///
    /// # Errors
    /// Bus error.
    pub fn get_trim(&mut self) -> Result<f32, I2C::Error> {
        let t = self.inner.read_reg(REG_OSCTRIM)?;
        let step = if self.inner.read_reg(REG_CONTROL)? & CTRL_CRSTRIM != 0 { TRIM_COARSE_PPM } else { TRIM_FINE_PPM };
        let sign = if t & TRIM_SIGN != 0 { 1.0 } else { -1.0 };
        Ok(sign * f32::from(t & 0x7F) * step)
    }

    /// Select an external 32.768 kHz clock on `X1` (`EXTOSC`; `false` = crystal).
    ///
    /// # Errors
    /// Bus error.
    pub fn use_external_clock(&mut self, on: bool) -> Result<(), I2C::Error> {
        self.inner.update_reg(REG_CONTROL, CTRL_EXTOSC, if on { CTRL_EXTOSC } else { 0 })
    }

    /// Read `buf.len()` SRAM bytes from `address` (0–63) in one burst.
    ///
    /// # Errors
    /// [`Mcp7940nError::InvalidArgument`] if the range leaves the SRAM or is empty;
    /// [`Mcp7940nError::Bus`] on a bus error.
    pub fn read_sram(&mut self, address: u8, buf: &mut [u8]) -> Result<(), Mcp7940nError<I2C::Error>> {
        if usize::from(address) >= SRAM_SIZE || buf.is_empty() || buf.len() > SRAM_SIZE - usize::from(address) {
            return Err(Mcp7940nError::InvalidArgument);
        }
        self.inner.read_regs(REG_SRAM + address, buf)?;
        Ok(())
    }

    /// Write `data` to the SRAM at `address` (0–63) in one transaction.
    ///
    /// # Errors
    /// [`Mcp7940nError::InvalidArgument`] if the range leaves the SRAM or is empty;
    /// [`Mcp7940nError::Bus`] on a bus error.
    pub fn write_sram(&mut self, address: u8, data: &[u8]) -> Result<(), Mcp7940nError<I2C::Error>> {
        if usize::from(address) >= SRAM_SIZE || data.is_empty() || data.len() > SRAM_SIZE - usize::from(address) {
            return Err(Mcp7940nError::InvalidArgument);
        }
        self.inner.write_regs(REG_SRAM + address, data)?;
        Ok(())
    }

    /// Read both alarm flags and clear the ones that are set; returns the
    /// [`SOURCE_ALARM0`] | [`SOURCE_ALARM1`] bitmask.
    ///
    /// # Errors
    /// Bus error.
    pub fn poll_interrupt(&mut self) -> Result<u8, I2C::Error> {
        let mut flags = 0;
        for (source, reg) in [(SOURCE_ALARM0, REG_ALM0 + 3), (SOURCE_ALARM1, REG_ALM1 + 3)] {
            let value = self.inner.read_reg(reg)?;
            if value & ALMIF != 0 {
                flags |= source;
                self.inner.write_reg(reg, value & !ALMIF)?;
            }
        }
        Ok(flags)
    }

    /// Enable alarm interrupts on `MFP` (`ALMxEN` = 1, `SQWEN` = 0).
    ///
    /// # Errors
    /// [`Mcp7940nError::InvalidArgument`] if `source` is empty or has unknown bits;
    /// [`Mcp7940nError::Bus`] on a bus error.
    pub fn enable_interrupt(&mut self, source: u8) -> Result<(), Mcp7940nError<I2C::Error>> {
        let bits = Self::enable_bits(source)?;
        self.inner.update_reg(REG_CONTROL, CTRL_SQWEN, bits)?;
        Ok(())
    }

    /// Disable alarm interrupts (`ALMxEN` = 0, `SQWEN` = 0).
    ///
    /// # Errors
    /// [`Mcp7940nError::InvalidArgument`] if `source` is empty or has unknown bits;
    /// [`Mcp7940nError::Bus`] on a bus error.
    pub fn disable_interrupt(&mut self, source: u8) -> Result<(), Mcp7940nError<I2C::Error>> {
        let bits = Self::enable_bits(source)?;
        self.inner.update_reg(REG_CONTROL, CTRL_SQWEN | bits, 0)?;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as T};

    const ADDR: u8 = I2C_ADDRESS;

    fn rd(reg: u8, value: u8) -> T {
        T::write_read(ADDR, vec![reg], vec![value])
    }

    fn rdn(reg: u8, values: Vec<u8>) -> T {
        T::write_read(ADDR, vec![reg], values)
    }

    fn wr(data: Vec<u8>) -> T {
        T::write(ADDR, data)
    }

    fn init() -> Vec<T> {
        vec![rd(REG_RTCSEC, 0x80), rd(REG_RTCWKDAY, 0x21)]
    }

    fn full(extra: Vec<T>) -> Mcp7940nFull<I2cMock> {
        let mut t = init();
        t.extend(extra);
        Mcp7940nFull::new(I2cMock::new(&t), ADDR).expect("new")
    }

    fn done(chip: Mcp7940nFull<I2cMock>) {
        chip.release().done();
    }

    fn al(second: u8, minute: u8, hour: u8, weekday: u8, date: u8, month: u8, matching: AlarmMatch, active_high: bool) -> Alarm {
        Alarm { second, minute, hour, weekday, date, month, matching, active_high }
    }

    #[test]
    fn init_reads_only() {
        let chip = Mcp7940nMinimal::new(I2cMock::new(&init()), ADDR).unwrap();
        chip.release().done();
    }

    #[test]
    fn datetime() {
        let mut chip = full(vec![
            rdn(REG_RTCSEC, vec![0x87, 0x45, 0x13, 0x29, 0x29, 0x11, 0x26]),
            rdn(REG_RTCSEC, vec![0x87, 0x45, 0x71, 0x07, 0x29, 0x11, 0x26]),
            rdn(REG_RTCSEC, vec![0x87, 0x45, 0x52, 0x07, 0x29, 0x11, 0x26]),
            rd(REG_RTCWKDAY, 0x1B),
            wr(vec![0x00, 0xD8, 0x59, 0x23, 0x0F, 0x02, 0x01, 0x27]),
        ]);
        let dt = chip.get_datetime().unwrap();
        assert_eq!(dt, DateTime { year: 2026, month: 11, day: 29, weekday: 0, hour: 13, minute: 45, second: 7 });
        let pm = chip.get_datetime().unwrap();
        assert_eq!((pm.hour, pm.weekday), (23, 6));
        assert_eq!(chip.get_datetime().unwrap().hour, 0);
        chip.set_datetime(DateTime { year: 2027, month: 1, day: 2, weekday: 6, hour: 23, minute: 59, second: 58 }).unwrap();
        let bad = DateTime { year: 2100, month: 1, day: 1, weekday: 0, hour: 0, minute: 0, second: 0 };
        assert_eq!(chip.set_datetime(bad), Err(Mcp7940nError::InvalidArgument));
        assert_eq!(chip.set_datetime(DateTime { weekday: 7, year: 2027, ..bad }), Err(Mcp7940nError::InvalidArgument));
        done(chip);
    }

    #[test]
    fn oscillator_battery_power_fail() {
        let mut chip = full(vec![
            rd(REG_RTCWKDAY, 0x34),
            rd(REG_RTCSEC, 0x45),
            wr(vec![0x00, 0xC5]),
            rd(REG_RTCSEC, 0xC5),
            wr(vec![0x00, 0x45]),
            rd(REG_RTCWKDAY, 0x14),
            rd(REG_RTCWKDAY, 0x34),
            wr(vec![0x03, 0x2C]),
            rd(REG_RTCWKDAY, 0x1C),
            wr(vec![0x03, 0x0C]),
            rd(REG_RTCMTH, 0x22),
            rdn(REG_PWRDN, vec![0x26, 0x09, 0x14, 0x63, 0x05, 0x69, 0x15, 0x63]),
        ]);
        assert!(chip.oscillator_running().unwrap());
        chip.start_oscillator().unwrap();
        chip.stop_oscillator().unwrap();
        assert!(chip.power_failed().unwrap());
        chip.enable_battery(true).unwrap();
        chip.clear_power_fail().unwrap();
        assert!(chip.is_leap_year().unwrap());
        let (down, up) = chip.read_power_fail_times().unwrap();
        assert_eq!(down, PowerFailTime { month: 3, day: 14, hour: 9, minute: 26 });
        assert_eq!(up, PowerFailTime { month: 3, day: 15, hour: 21, minute: 5 });
        done(chip);
    }

    #[test]
    fn alarms() {
        let mut chip = full(vec![
            wr(vec![0x0A, 0x30, 0x15, 0x07, 0x72, 0x24, 0x12]),
            rd(REG_CONTROL, 0xC0),
            wr(vec![0x07, 0x90]),
            rdn(REG_ALM0, vec![0x30, 0x15, 0x07, 0x72, 0x24, 0x12]),
            rd(REG_CONTROL, 0x90),
            rd(REG_ALM0 + 3, 0x7A),
            wr(vec![0x0D, 0xFA]),
            wr(vec![0x11, 0x05, 0x00, 0x00, 0x01, 0x01, 0x01]),
            rd(REG_CONTROL, 0x90),
            wr(vec![0x07, 0xB0]),
            rdn(REG_ALM1, vec![0x05, 0x00, 0x00, 0x51, 0x01, 0x01]),
            rd(REG_CONTROL, 0xB0),
            rd(REG_ALM0 + 3, 0x7B),
            rd(REG_ALM0 + 3, 0x7B),
            wr(vec![0x0D, 0x73]),
            rd(REG_CONTROL, 0xB0),
            wr(vec![0x07, 0x90]),
        ]);
        chip.set_alarm(0, al(30, 15, 7, 1, 24, 12, AlarmMatch::All, false)).unwrap();
        let a = chip.get_alarm(0).unwrap();
        assert_eq!(a, AlarmStatus {
            second: 30, minute: 15, hour: 7, weekday: 1, date: 24, month: 12,
            matching: Some(AlarmMatch::All), active_high: false, flag: false, enabled: true,
        });
        chip.set_alarm(1, al(5, 0, 0, 0, 1, 1, AlarmMatch::Seconds, true)).unwrap();
        assert_eq!(chip.get_alarm(1).unwrap().matching, None);
        assert!(chip.alarm_flag(0).unwrap());
        chip.clear_alarm_flag(0).unwrap();
        chip.disable_alarm(1).unwrap();
        assert_eq!(chip.set_alarm(2, al(0, 0, 0, 0, 1, 1, AlarmMatch::All, false)), Err(Mcp7940nError::InvalidArgument));
        assert_eq!(chip.set_alarm(0, al(0, 0, 24, 0, 1, 1, AlarmMatch::All, false)), Err(Mcp7940nError::InvalidArgument));
        assert_eq!(chip.set_alarm(0, al(0, 0, 0, 0, 0, 1, AlarmMatch::All, false)), Err(Mcp7940nError::InvalidArgument));
        assert_eq!(chip.alarm_flag(2), Err(Mcp7940nError::InvalidArgument));
        done(chip);
    }

    #[test]
    fn match_codes() {
        let matches = [AlarmMatch::Seconds, AlarmMatch::Minutes, AlarmMatch::Hours, AlarmMatch::Weekday, AlarmMatch::Date];
        let mut t = Vec::new();
        for (code, _) in matches.iter().enumerate() {
            t.push(wr(vec![0x0A, 0, 0, 0, ((code as u8) << 4) | 1, 0x01, 0x01]));
            t.push(rd(REG_CONTROL, 0x80));
            t.push(wr(vec![0x07, 0x90]));
        }
        let mut chip = full(t);
        for m in matches {
            chip.set_alarm(0, al(0, 0, 0, 0, 1, 1, m, false)).unwrap();
        }
        done(chip);
    }

    #[test]
    fn mfp_trim_clock() {
        let mut chip = full(vec![
            rd(REG_CONTROL, 0xB4),
            wr(vec![0x07, 0xC1]),
            rd(REG_CONTROL, 0xC1),
            wr(vec![0x07, 0xC4]),
            rd(REG_CONTROL, 0xC4),
            wr(vec![0x07, 0x84]),
            rd(REG_CONTROL, 0x84),
            wr(vec![0x07, 0x04]),
            rd(REG_CONTROL, 0x04),
            wr(vec![0x07, 0x0C]),
            wr(vec![0x08, 0x8A]),
            rd(REG_CONTROL, 0x0C),
            wr(vec![0x07, 0x08]),
            rd(REG_OSCTRIM, 0x8A),
            rd(REG_CONTROL, 0x08),
            wr(vec![0x08, 0x05]),
            rd(REG_CONTROL, 0x08),
            wr(vec![0x07, 0x08]),
            wr(vec![0x08, 0x82]),
            rd(REG_CONTROL, 0x08),
            wr(vec![0x07, 0x0C]),
            rd(REG_OSCTRIM, 0x82),
            rd(REG_CONTROL, 0x0C),
        ]);
        chip.set_square_wave(Some(SquareWave::Hz4096)).unwrap();
        chip.set_square_wave(Some(SquareWave::Hz64)).unwrap();
        chip.set_square_wave(None).unwrap();
        chip.set_output(false).unwrap();
        chip.use_external_clock(true).unwrap();
        chip.set_trim(10.0, false).unwrap();
        assert!((chip.get_trim().unwrap() - 10.0 * TRIM_FINE_PPM).abs() < 1e-4);
        chip.set_trim(-5.2, false).unwrap();
        chip.set_trim(2.0 * TRIM_COARSE_PPM, true).unwrap();
        assert!((chip.get_trim().unwrap() - 2.0 * TRIM_COARSE_PPM).abs() < 0.1);
        assert_eq!(chip.set_trim(130.0, false), Err(Mcp7940nError::InvalidArgument));
        assert!((TRIM_FINE_PPM - 1.0173).abs() < 1e-4);
        done(chip);
    }

    #[test]
    fn sram_and_interrupts() {
        let mut chip = full(vec![
            wr(vec![0x20, 1, 2, 3]),
            rdn(0x21, vec![2, 3]),
            wr(vec![0x5F, 0xAA]),
            rd(REG_CONTROL, 0x40),
            wr(vec![0x07, 0x30]),
            rd(REG_CONTROL, 0x30),
            wr(vec![0x07, 0x10]),
            rd(REG_ALM0 + 3, 0xF9),
            wr(vec![0x0D, 0xF1]),
            rd(REG_ALM1 + 3, 0x09),
            wr(vec![0x14, 0x01]),
            rd(REG_ALM0 + 3, 0xF1),
            rd(REG_ALM1 + 3, 0x01),
        ]);
        chip.write_sram(0, &[1, 2, 3]).unwrap();
        let mut buf = [0u8; 2];
        chip.read_sram(1, &mut buf).unwrap();
        assert_eq!(buf, [2, 3]);
        chip.write_sram(63, &[0xAA]).unwrap();
        let mut five = [0u8; 5];
        assert_eq!(chip.read_sram(60, &mut five), Err(Mcp7940nError::InvalidArgument));
        assert_eq!(chip.read_sram(64, &mut buf[..1]), Err(Mcp7940nError::InvalidArgument));
        assert_eq!(chip.write_sram(0, &[]), Err(Mcp7940nError::InvalidArgument));
        chip.enable_interrupt(SOURCE_ALARM0 | SOURCE_ALARM1).unwrap();
        chip.disable_interrupt(SOURCE_ALARM1).unwrap();
        assert_eq!(chip.enable_interrupt(0), Err(Mcp7940nError::InvalidArgument));
        assert_eq!(chip.disable_interrupt(4), Err(Mcp7940nError::InvalidArgument));
        assert_eq!(chip.poll_interrupt().unwrap(), SOURCE_ALARM0 | SOURCE_ALARM1);
        assert_eq!(chip.poll_interrupt().unwrap(), 0);
        done(chip);
    }
}
