//! DS1371 — I²C 32-bit binary counter watchdog clock (Maxim Integrated).
//!
//! Fixed I²C address `0x68` (shared with the DS1307, DS3231 and PCF8523 — there is no identity
//! register). A 32-bit binary seconds counter (no BCD calendar) plus a 24-bit counter that works
//! as a periodic alarm (1 s tick), a watchdog (1/4096 s tick) or, when disabled, three bytes of
//! RAM. The open-drain `SQW/INT` pin outputs a square wave (1 Hz, 4.096 / 8.192 / 32.768 kHz) or
//! the alarm/watchdog interrupt.
//!
//! [`Ds1371Minimal::new`] reads `STATUS` once to confirm the chip answers and writes nothing; the
//! power-up defaults (oscillator running, 32.768 kHz square wave, counter disabled) are left as
//! found.
//!
//! Epoch convention: the counter is treated as Unix time (seconds since 1970-01-01 00:00:00 UTC),
//! valid until 2106-02-07 06:28:15. Calendar conversion is done by the driver (UTC, no leap
//! seconds); `weekday` is ISO 8601, `1`=Monday … `7`=Sunday. See `specs/rtc/ds1371.md`.
//!
//! ## Interrupts
//!
//! Rust exposes only [`Ds1371Full::poll_interrupt`] (no callback subscription — polling is
//! always caller-managed in this crate's `no_std` Rust drivers) plus
//! [`Ds1371Full::enable_interrupt`] / [`Ds1371Full::disable_interrupt`] with [`SOURCE_ALARM`] /
//! [`SOURCE_WATCHDOG`].

use embedded_hal::i2c::I2c;

use crate::connection::register;

const REG_TOD0: u8 = 0x00;
const REG_WDALM0: u8 = 0x04;
const REG_CONTROL: u8 = 0x07;
const REG_STATUS: u8 = 0x08;

const CTRL_EOSC: u8 = 0x80;
const CTRL_WACE: u8 = 0x40;
const CTRL_WDALM: u8 = 0x20;
const CTRL_INTCN: u8 = 0x08;
const CTRL_RS: u8 = 0x06;
const CTRL_AIE: u8 = 0x01;

/// Fixed 7-bit I²C address.
pub const I2C_ADDRESS: u8 = 0x68;
/// Interrupt source: periodic alarm (`WD/ALM` = 0, one-second tick).
pub const SOURCE_ALARM: u8 = 0x01;
/// Interrupt source: watchdog timeout (`WD/ALM` = 1, 1/4096 s tick, 250 ms pulse).
pub const SOURCE_WATCHDOG: u8 = 0x02;
/// `STATUS` bit 7 — oscillator stop flag.
pub const STATUS_OSC_STOP: u8 = 0x80;
/// `STATUS` bit 0 — alarm/watchdog flag.
pub const STATUS_ALARM: u8 = 0x01;
/// Largest value of the 24-bit watchdog/alarm counter.
pub const COUNTER_MAX: u32 = 0xFF_FFFF;
/// Size of the counter RAM in bytes.
pub const RAM_SIZE: usize = 3;

const DAYS_IN_MONTH: [u8; 12] = [31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31];

/// Error returned by the argument-checking DS1371 methods.
#[derive(Debug, PartialEq, Eq)]
pub enum Ds1371Error<E> {
    /// The underlying I²C transfer failed.
    Bus(E),
    /// An argument was out of range; nothing was written.
    InvalidArgument,
}

impl<E> From<E> for Ds1371Error<E> {
    fn from(e: E) -> Self {
        Ds1371Error::Bus(e)
    }
}

/// UTC calendar value of the counter.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct DateTime {
    /// Full year, `1970`-`2106`.
    pub year: u16,
    /// Month, `1`-`12`.
    pub month: u8,
    /// Day of month, `1`-`31`.
    pub day: u8,
    /// Day of week, `1`=Monday … `7`=Sunday (computed; ignored when writing).
    pub weekday: u8,
    /// Hour, `0`-`23`.
    pub hour: u8,
    /// Minute, `0`-`59`.
    pub minute: u8,
    /// Second, `0`-`59`.
    pub second: u8,
}

/// Square-wave frequency on `SQW/INT` (`CONTROL.RS2:RS1`).
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum SquareWave {
    /// 1 Hz (restarted by every counter write).
    Hz1 = 0x00,
    /// 4.096 kHz.
    Hz4096 = 0x02,
    /// 8.192 kHz.
    Hz8192 = 0x04,
    /// 32.768 kHz (power-up default).
    Hz32768 = 0x06,
}

fn is_leap(year: u32) -> bool {
    year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)
}

/// Convert a Unix-time counter value to a UTC calendar date/time.
pub fn seconds_to_datetime(seconds: u32) -> DateTime {
    let days = seconds / 86_400;
    let rem = seconds % 86_400;
    // Civil-from-days (H. Hinnant); all values are non-negative here.
    let z = days + 719_468;
    let era = z / 146_097;
    let doe = z - era * 146_097;
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let month = if mp < 10 { mp + 3 } else { mp - 9 };
    DateTime {
        year: (yoe + era * 400 + u32::from(month <= 2)) as u16,
        month: month as u8,
        day: (doy - (153 * mp + 2) / 5 + 1) as u8,
        weekday: ((days + 3) % 7 + 1) as u8, // 1970-01-01 was a Thursday
        hour: (rem / 3600) as u8,
        minute: (rem / 60 % 60) as u8,
        second: (rem % 60) as u8,
    }
}

/// Convert a UTC calendar date/time to the Unix-time counter value (`weekday` is ignored).
///
/// Returns `None` if a field is out of range or the result is after 2106-02-07 06:28:15.
pub fn datetime_to_seconds(dt: &DateTime) -> Option<u32> {
    let year = u32::from(dt.year);
    let month = u32::from(dt.month);
    if !(1970..=2106).contains(&year) || !(1..=12).contains(&month) {
        return None;
    }
    let dim = if month == 2 && is_leap(year) { 29 } else { DAYS_IN_MONTH[(month - 1) as usize] };
    if dt.day < 1 || dt.day > dim || dt.hour > 23 || dt.minute > 59 || dt.second > 59 {
        return None;
    }
    let y = year - u32::from(month <= 2);
    let era = y / 400;
    let yoe = y - era * 400;
    let doy = (153 * if month > 2 { month - 3 } else { month + 9 } + 2) / 5 + u32::from(dt.day) - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    let days = u64::from(era * 146_097 + doe - 719_468);
    let total = days * 86_400 + u64::from(dt.hour) * 3600 + u64::from(dt.minute) * 60 + u64::from(dt.second);
    u32::try_from(total).ok()
}

/// DS1371 minimal driver — read and set the seconds counter, no configuration required beyond
/// the connection.
pub struct Ds1371Minimal<I2C> {
    i2c: I2C,
    addr: u8,
}

impl<I2C: I2c> Ds1371Minimal<I2C> {
    /// Create a new `Ds1371Minimal`: read `STATUS` once to confirm the device answers (no
    /// identity register, no writes).
    ///
    /// # Arguments
    /// * `i2c` — Configured I²C bus implementing [`embedded_hal::i2c::I2c`] (≤ 400 kHz).
    /// * `addr` — 7-bit I²C address (fixed [`I2C_ADDRESS`]).
    pub fn new(mut i2c: I2C, addr: u8) -> Result<Self, I2C::Error> {
        let mut buf = [0u8; 1];
        register::read_register(&mut i2c, addr, REG_STATUS.into(), 1, &mut buf)?;
        Ok(Self { i2c, addr })
    }

    fn read_regs(&mut self, reg: u8, buf: &mut [u8]) -> Result<(), I2C::Error> {
        register::read_register(&mut self.i2c, self.addr, reg.into(), 1, buf)
    }

    fn write_regs(&mut self, reg: u8, data: &[u8]) -> Result<(), I2C::Error> {
        register::write_register(&mut self.i2c, self.addr, reg.into(), 1, data)
    }

    /// Read the 32-bit time-of-day counter in one 4-byte burst: seconds since the Unix epoch.
    /// Check [`Ds1371Full::oscillator_stopped`] to know whether the value is valid.
    pub fn get_seconds(&mut self) -> Result<u32, I2C::Error> {
        let mut buf = [0u8; 4];
        self.read_regs(REG_TOD0, &mut buf)?;
        Ok(u32::from_le_bytes(buf))
    }

    /// Write the 32-bit counter in one transaction and clear `OSF`. The write resets the divider
    /// chain; the next increment follows one second later.
    pub fn set_seconds(&mut self, seconds: u32) -> Result<(), I2C::Error> {
        self.write_regs(REG_TOD0, &seconds.to_le_bytes())?;
        // OSF <- 0; writing AF = 1 leaves AF unchanged.
        self.write_regs(REG_STATUS, &[STATUS_ALARM])
    }

    /// Read the counter and convert it to a UTC calendar date/time (`OSF` is not checked).
    pub fn get_datetime(&mut self) -> Result<DateTime, I2C::Error> {
        Ok(seconds_to_datetime(self.get_seconds()?))
    }

    /// Convert a UTC calendar date/time to seconds and write the counter (clears `OSF`).
    /// `weekday` is range-checked (1–7) but otherwise ignored.
    ///
    /// Returns [`Ds1371Error::InvalidArgument`] (writing nothing) if any field is out of range or
    /// the time is after 2106-02-07 06:28:15.
    pub fn set_datetime(&mut self, dt: DateTime) -> Result<(), Ds1371Error<I2C::Error>> {
        if !(1..=7).contains(&dt.weekday) {
            return Err(Ds1371Error::InvalidArgument);
        }
        let seconds = datetime_to_seconds(&dt).ok_or(Ds1371Error::InvalidArgument)?;
        self.set_seconds(seconds)?;
        Ok(())
    }

    /// Release the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.i2c
    }
}

/// DS1371 full driver — extends minimal with oscillator control, the square wave, the periodic
/// alarm, the watchdog, the 3-byte RAM and the polled interrupt API.
///
/// `SQW/INT` is either the square wave (`INTCN` = 0) or the interrupt (`INTCN` = 1);
/// [`set_square_wave`](Self::set_square_wave) and the alarm/watchdog/interrupt methods switch it,
/// whichever call happens last wins.
pub struct Ds1371Full<I2C> {
    inner: Ds1371Minimal<I2C>,
}

impl<I2C: I2c> Ds1371Full<I2C> {
    /// Create a new `Ds1371Full`. See [`Ds1371Minimal::new`].
    pub fn new(i2c: I2C, addr: u8) -> Result<Self, I2C::Error> {
        Ok(Self { inner: Ds1371Minimal::new(i2c, addr)? })
    }

    /// Read the counter. Delegates to [`Ds1371Minimal::get_seconds`].
    pub fn get_seconds(&mut self) -> Result<u32, I2C::Error> {
        self.inner.get_seconds()
    }

    /// Write the counter. Delegates to [`Ds1371Minimal::set_seconds`].
    pub fn set_seconds(&mut self, seconds: u32) -> Result<(), I2C::Error> {
        self.inner.set_seconds(seconds)
    }

    /// Read the UTC date/time. Delegates to [`Ds1371Minimal::get_datetime`].
    pub fn get_datetime(&mut self) -> Result<DateTime, I2C::Error> {
        self.inner.get_datetime()
    }

    /// Write the UTC date/time. Delegates to [`Ds1371Minimal::set_datetime`].
    pub fn set_datetime(&mut self, dt: DateTime) -> Result<(), Ds1371Error<I2C::Error>> {
        self.inner.set_datetime(dt)
    }

    fn read_reg(&mut self, reg: u8) -> Result<u8, I2C::Error> {
        let mut buf = [0u8; 1];
        self.inner.read_regs(reg, &mut buf)?;
        Ok(buf[0])
    }

    fn write_reg(&mut self, reg: u8, value: u8) -> Result<(), I2C::Error> {
        self.inner.write_regs(reg, &[value])
    }

    fn write_counter(&mut self, value: u32) -> Result<(), I2C::Error> {
        let b = value.to_le_bytes();
        self.inner.write_regs(REG_WDALM0, &b[..3])
    }

    /// `true` if the oscillator is or was stopped since `OSF` was last cleared (first power-up,
    /// low VCC, [`stop_oscillator`](Self::stop_oscillator)); the counter is then not valid.
    pub fn oscillator_stopped(&mut self) -> Result<bool, I2C::Error> {
        Ok(self.read_reg(REG_STATUS)? & STATUS_OSC_STOP != 0)
    }

    /// Clear `OSF` (`AF` is left unchanged).
    pub fn clear_oscillator_flag(&mut self) -> Result<(), I2C::Error> {
        self.write_reg(REG_STATUS, STATUS_ALARM)
    }

    /// Start the oscillator (`EOSC` = 0).
    pub fn start_oscillator(&mut self) -> Result<(), I2C::Error> {
        let v = self.read_reg(REG_CONTROL)?;
        self.write_reg(REG_CONTROL, v & !CTRL_EOSC)
    }

    /// Stop the oscillator (`EOSC` = 1) for low-power standby; the counter halts and `OSF` is set.
    pub fn stop_oscillator(&mut self) -> Result<(), I2C::Error> {
        let v = self.read_reg(REG_CONTROL)?;
        self.write_reg(REG_CONTROL, v | CTRL_EOSC)
    }

    /// Output a square wave on `SQW/INT` (`Some`: `INTCN` = 0, `RS2:RS1`), or turn it off
    /// (`None`: interrupt mode with `AIE` = 0, the pin stays high impedance).
    pub fn set_square_wave(&mut self, frequency: Option<SquareWave>) -> Result<(), I2C::Error> {
        let control = self.read_reg(REG_CONTROL)?;
        let value = match frequency {
            None => (control | CTRL_INTCN) & !CTRL_AIE,
            Some(f) => (control & !(CTRL_INTCN | CTRL_RS)) | f as u8,
        };
        self.write_reg(REG_CONTROL, value)
    }

    /// Start the periodic alarm: `AF` is set every `seconds` seconds (1–16 777 215).
    ///
    /// Clears `WACE` and `WD/ALM`, writes the 24-bit value, then sets `WACE` = 1. With
    /// `enable_interrupt` also sets `INTCN` = `AIE` = 1 (`SQW/INT` low until `AF` is cleared),
    /// otherwise `AIE` = 0. Returns [`Ds1371Error::InvalidArgument`] (writing nothing) if
    /// `seconds` is out of range.
    pub fn set_alarm(&mut self, seconds: u32, enable_interrupt: bool) -> Result<(), Ds1371Error<I2C::Error>> {
        if !(1..=COUNTER_MAX).contains(&seconds) {
            return Err(Ds1371Error::InvalidArgument);
        }
        let mut control = self.read_reg(REG_CONTROL)? & !(CTRL_WACE | CTRL_WDALM);
        self.write_reg(REG_CONTROL, control)?;
        self.write_counter(seconds)?;
        control |= CTRL_WACE;
        if enable_interrupt {
            control |= CTRL_INTCN | CTRL_AIE;
        } else {
            control &= !CTRL_AIE;
        }
        self.write_reg(REG_CONTROL, control)?;
        Ok(())
    }

    /// Arm the watchdog: timeout = `ticks` / 4096 s (`ticks` 1–16 777 215).
    ///
    /// Clears `WACE`, sets `WD/ALM`, writes the 24-bit value (`WDS` must be low meanwhile), then
    /// toggles `WACE` 0 → 1 with `INTCN` = `AIE` = 1. On timeout `AF` is set and `SQW/INT` pulses
    /// low for 250 ms. Keep it alive with [`feed_watchdog`](Self::feed_watchdog) or a rising
    /// edge on `WDS`. Returns [`Ds1371Error::InvalidArgument`] (writing nothing) if `ticks` is out
    /// of range.
    pub fn set_watchdog(&mut self, ticks: u32) -> Result<(), Ds1371Error<I2C::Error>> {
        if !(1..=COUNTER_MAX).contains(&ticks) {
            return Err(Ds1371Error::InvalidArgument);
        }
        let control = (self.read_reg(REG_CONTROL)? & !CTRL_WACE) | CTRL_WDALM;
        self.write_reg(REG_CONTROL, control)?;
        self.write_counter(ticks)?;
        self.write_reg(REG_CONTROL, control | CTRL_WACE | CTRL_INTCN | CTRL_AIE)?;
        Ok(())
    }

    /// Reload and restart the watchdog by reading one counter byte.
    pub fn feed_watchdog(&mut self) -> Result<(), I2C::Error> {
        self.read_reg(REG_WDALM0).map(|_| ())
    }

    /// Read the 24-bit watchdog/alarm counter seed (seconds in alarm mode, 1/4096 s ticks in
    /// watchdog mode). Reading the counter reloads it, so in watchdog mode this also feeds the
    /// watchdog.
    pub fn get_watchdog(&mut self) -> Result<u32, I2C::Error> {
        let mut buf = [0u8; 4];
        self.inner.read_regs(REG_WDALM0, &mut buf[..3])?;
        Ok(u32::from_le_bytes(buf))
    }

    /// Stop the alarm or watchdog (`WACE` = 0, `AIE` = 0).
    pub fn disable_alarm(&mut self) -> Result<(), I2C::Error> {
        let v = self.read_reg(REG_CONTROL)?;
        self.write_reg(REG_CONTROL, v & !(CTRL_WACE | CTRL_AIE))
    }

    /// `true` when the counter reached zero (`AF` = 1).
    pub fn alarm_flag(&mut self) -> Result<bool, I2C::Error> {
        Ok(self.read_reg(REG_STATUS)? & STATUS_ALARM != 0)
    }

    /// Clear `AF` (`OSF` is written back unchanged); a watchdog pulse is not shortened.
    pub fn clear_alarm_flag(&mut self) -> Result<(), I2C::Error> {
        let v = self.read_reg(REG_STATUS)?;
        self.write_reg(REG_STATUS, v & STATUS_OSC_STOP)
    }

    /// Read the three watchdog/alarm bytes as RAM (only meaningful while `WACE` = 0).
    pub fn read_ram(&mut self) -> Result<[u8; RAM_SIZE], I2C::Error> {
        let mut buf = [0u8; RAM_SIZE];
        self.inner.read_regs(REG_WDALM0, &mut buf)?;
        Ok(buf)
    }

    /// Write the three watchdog/alarm bytes as RAM in one transaction (only while `WACE` = 0).
    pub fn write_ram(&mut self, data: &[u8; RAM_SIZE]) -> Result<(), I2C::Error> {
        self.inner.write_regs(REG_WDALM0, data)
    }

    /// Raw `CONTROL` byte (`EOSC` bit 7, `WACE` 6, `WD/ALM` 5, `INTCN` 3, `RS2:RS1` 2:1, `AIE` 0).
    pub fn get_control(&mut self) -> Result<u8, I2C::Error> {
        self.read_reg(REG_CONTROL)
    }

    /// Read `STATUS` and clear `AF` if it is set; returns the pre-clear byte (mask with
    /// [`STATUS_ALARM`] / [`STATUS_OSC_STOP`]).
    pub fn poll_interrupt(&mut self) -> Result<u8, I2C::Error> {
        let status = self.read_reg(REG_STATUS)?;
        if status & STATUS_ALARM != 0 {
            self.write_reg(REG_STATUS, status & STATUS_OSC_STOP)?;
        }
        Ok(status)
    }

    /// Select the counter mode for `source` ([`SOURCE_ALARM`] or [`SOURCE_WATCHDOG`]), set
    /// `INTCN` = `AIE` = 1 and toggle `WACE` 0 → 1 so a value written earlier runs.
    ///
    /// Returns [`Ds1371Error::InvalidArgument`] (writing nothing) for any other `source`.
    pub fn enable_interrupt(&mut self, source: u8) -> Result<(), Ds1371Error<I2C::Error>> {
        if source != SOURCE_ALARM && source != SOURCE_WATCHDOG {
            return Err(Ds1371Error::InvalidArgument);
        }
        let mut control = self.read_reg(REG_CONTROL)? & !(CTRL_WACE | CTRL_WDALM);
        if source == SOURCE_WATCHDOG {
            control |= CTRL_WDALM;
        }
        self.write_reg(REG_CONTROL, control)?;
        self.write_reg(REG_CONTROL, control | CTRL_WACE | CTRL_INTCN | CTRL_AIE)?;
        Ok(())
    }

    /// Disable the alarm/watchdog interrupt (`AIE` = `WACE` = `INTCN` = 0); `SQW/INT` returns to
    /// the square wave.
    ///
    /// Returns [`Ds1371Error::InvalidArgument`] (writing nothing) unless `source` is
    /// [`SOURCE_ALARM`] or [`SOURCE_WATCHDOG`].
    pub fn disable_interrupt(&mut self, source: u8) -> Result<(), Ds1371Error<I2C::Error>> {
        if source != SOURCE_ALARM && source != SOURCE_WATCHDOG {
            return Err(Ds1371Error::InvalidArgument);
        }
        let v = self.read_reg(REG_CONTROL)?;
        self.write_reg(REG_CONTROL, v & !(CTRL_AIE | CTRL_WACE | CTRL_INTCN))?;
        Ok(())
    }

    /// Release the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.inner.release()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as I2cTransaction};

    const ADDR: u8 = 0x68;

    fn init() -> Vec<I2cTransaction> {
        vec![I2cTransaction::write_read(ADDR, vec![REG_STATUS], vec![0x80])]
    }

    fn rd(reg: u8, value: u8) -> I2cTransaction {
        I2cTransaction::write_read(ADDR, vec![reg], vec![value])
    }

    fn wr(data: Vec<u8>) -> I2cTransaction {
        I2cTransaction::write(ADDR, data)
    }

    fn dt(year: u16, month: u8, day: u8, weekday: u8, hour: u8, minute: u8, second: u8) -> DateTime {
        DateTime { year, month, day, weekday, hour, minute, second }
    }

    #[test]
    fn init_reads_only() {
        let mut i2c = I2cMock::new(&init());
        Ds1371Minimal::new(i2c.clone(), ADDR).expect("init");
        i2c.done();
    }

    #[test]
    fn calendar_conversion() {
        assert_eq!(seconds_to_datetime(0), dt(1970, 1, 1, 4, 0, 0, 0));
        assert_eq!(seconds_to_datetime(0x7FFF_FFFF), dt(2038, 1, 19, 2, 3, 14, 7));
        assert_eq!(seconds_to_datetime(0xFFFF_FFFF), dt(2106, 2, 7, 7, 6, 28, 15));
        assert_eq!(seconds_to_datetime(951_782_400), dt(2000, 2, 29, 2, 0, 0, 0));
        assert_eq!(datetime_to_seconds(&dt(2027, 1, 1, 5, 12, 0, 0)), Some(1_798_804_800));
        assert_eq!(datetime_to_seconds(&dt(2106, 2, 7, 7, 6, 28, 15)), Some(0xFFFF_FFFF));
        assert_eq!(datetime_to_seconds(&dt(2106, 2, 7, 7, 6, 28, 16)), None);
        assert_eq!(datetime_to_seconds(&dt(2027, 2, 29, 1, 0, 0, 0)), None);
        assert_eq!(datetime_to_seconds(&dt(1969, 12, 31, 3, 0, 0, 0)), None);
    }

    #[test]
    fn counter_and_datetime() {
        let mut t = init();
        t.extend([
            I2cTransaction::write_read(ADDR, vec![REG_TOD0], vec![0x80, 0x1C, 0x3E, 0x6B]),
            wr(vec![REG_TOD0, 0x78, 0x56, 0x34, 0x12]),
            wr(vec![REG_STATUS, 0x01]),
            I2cTransaction::write_read(ADDR, vec![REG_TOD0], vec![0xC0, 0x87, 0x37, 0x6B]),
            wr(vec![REG_TOD0, 0x40, 0x95, 0x37, 0x6B]),
            wr(vec![REG_STATUS, 0x01]),
        ]);
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Ds1371Minimal::new(i2c.clone(), ADDR).unwrap();
        assert_eq!(rtc.get_seconds().unwrap(), 0x6B3E_1C80);
        rtc.set_seconds(0x1234_5678).unwrap();
        assert_eq!(rtc.get_datetime().unwrap(), dt(2027, 1, 1, 5, 11, 2, 24));
        rtc.set_datetime(dt(2027, 1, 1, 5, 12, 0, 0)).unwrap();
        assert_eq!(rtc.set_datetime(dt(2027, 1, 1, 0, 12, 0, 0)), Err(Ds1371Error::InvalidArgument));
        i2c.done();
    }

    #[test]
    fn oscillator_and_square_wave() {
        let mut t = init();
        t.extend([
            rd(REG_STATUS, 0x81),
            wr(vec![REG_STATUS, 0x01]),
            rd(REG_CONTROL, 0x06),
            wr(vec![REG_CONTROL, 0x86]),
            rd(REG_CONTROL, 0x86),
            wr(vec![REG_CONTROL, 0x06]),
            rd(REG_CONTROL, 0x06),
            wr(vec![REG_CONTROL, 0x02]),
            rd(REG_CONTROL, 0x03),
            wr(vec![REG_CONTROL, 0x0A]),
        ]);
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Ds1371Full::new(i2c.clone(), ADDR).unwrap();
        assert!(rtc.oscillator_stopped().unwrap());
        rtc.clear_oscillator_flag().unwrap();
        rtc.stop_oscillator().unwrap();
        rtc.start_oscillator().unwrap();
        rtc.set_square_wave(Some(SquareWave::Hz4096)).unwrap();
        rtc.set_square_wave(None).unwrap();
        i2c.done();
    }

    #[test]
    fn alarm_and_watchdog_sequences() {
        let mut t = init();
        t.extend([
            // set_alarm(5, true): WACE cleared before the counter write, set after.
            rd(REG_CONTROL, 0x66),
            wr(vec![REG_CONTROL, 0x06]),
            wr(vec![REG_WDALM0, 5, 0, 0]),
            wr(vec![REG_CONTROL, 0x4F]),
            // set_watchdog(2048): WD/ALM set, WACE toggled 0 -> 1, INTCN = AIE = 1.
            rd(REG_CONTROL, 0x46),
            wr(vec![REG_CONTROL, 0x26]),
            wr(vec![REG_WDALM0, 0x00, 0x08, 0x00]),
            wr(vec![REG_CONTROL, 0x6F]),
            I2cTransaction::write_read(ADDR, vec![REG_WDALM0], vec![0x00, 0x08, 0x00]),
            rd(REG_WDALM0, 0x00),
            rd(REG_CONTROL, 0x6F),
            wr(vec![REG_CONTROL, 0x2E]),
            wr(vec![REG_WDALM0, 1, 2, 3]),
            I2cTransaction::write_read(ADDR, vec![REG_WDALM0], vec![1, 2, 3]),
            rd(REG_CONTROL, 0x2E),
        ]);
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Ds1371Full::new(i2c.clone(), ADDR).unwrap();
        rtc.set_alarm(5, true).unwrap();
        assert_eq!(rtc.set_alarm(0, true), Err(Ds1371Error::InvalidArgument));
        assert_eq!(rtc.set_alarm(0x100_0000, true), Err(Ds1371Error::InvalidArgument));
        rtc.set_watchdog(2048).unwrap();
        assert_eq!(rtc.set_watchdog(0), Err(Ds1371Error::InvalidArgument));
        assert_eq!(rtc.get_watchdog().unwrap(), 2048);
        rtc.feed_watchdog().unwrap();
        rtc.disable_alarm().unwrap();
        rtc.write_ram(&[1, 2, 3]).unwrap();
        assert_eq!(rtc.read_ram().unwrap(), [1, 2, 3]);
        assert_eq!(rtc.get_control().unwrap(), 0x2E);
        i2c.done();
    }

    #[test]
    fn alarm_flag_and_interrupts() {
        let mut t = init();
        t.extend([
            rd(REG_STATUS, 0x81),
            rd(REG_STATUS, 0x81),
            wr(vec![REG_STATUS, 0x80]),
            rd(REG_STATUS, 0x01),
            wr(vec![REG_STATUS, 0x00]),
            rd(REG_STATUS, 0x00),
            rd(REG_CONTROL, 0x06),
            wr(vec![REG_CONTROL, 0x26]),
            wr(vec![REG_CONTROL, 0x6F]),
            rd(REG_CONTROL, 0x6F),
            wr(vec![REG_CONTROL, 0x0F]),
            wr(vec![REG_CONTROL, 0x4F]),
            rd(REG_CONTROL, 0x4F),
            wr(vec![REG_CONTROL, 0x06]),
        ]);
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Ds1371Full::new(i2c.clone(), ADDR).unwrap();
        assert!(rtc.alarm_flag().unwrap());
        rtc.clear_alarm_flag().unwrap();
        assert_eq!(rtc.poll_interrupt().unwrap(), STATUS_ALARM);
        assert_eq!(rtc.poll_interrupt().unwrap(), 0);
        rtc.enable_interrupt(SOURCE_WATCHDOG).unwrap();
        rtc.enable_interrupt(SOURCE_ALARM).unwrap();
        rtc.disable_interrupt(SOURCE_ALARM).unwrap();
        assert_eq!(rtc.enable_interrupt(3), Err(Ds1371Error::InvalidArgument));
        assert_eq!(rtc.disable_interrupt(0), Err(Ds1371Error::InvalidArgument));
        i2c.done();
    }
}
