//! PCF8573 — Clock/calendar with power-fail detector (NXP / Philips).
//!
//! I²C address `0x68`–`0x6B` (A1, A0). BCD time counter with minutes,
//! hours, days and months only (no seconds, weekday or year register), a
//! minutes/hours/days/months alarm register compared once per minute, and
//! three flags: `COMP` (alarm match, also the `COMP` output), `NODA`
//! (compare hours/minutes only) and `POWF` (power failure, latched).
//!
//! Every transfer starts with a mode-pointer byte `0 C2 C1 C0 0 B2 B1 B0`
//! (control nibble, address nibble), sent as the register byte. Only control
//! `000` (execute address) takes data bytes; the other controls (read flags,
//! reset prescaler, time adjust, reset/set `NODA`, reset `COMP`) are a single
//! mode-pointer byte. The constructors do no bus access. The application keeps
//! the year and writes 29 February itself with [`Pcf8573Full::set_day`] in a
//! leap year. See `specs/rtc/pcf8573.md`.
//!
//! ## Interrupts
//!
//! Rust exposes only [`Pcf8573Full::poll_interrupt`] (no callback
//! subscription — the caller wires it into an ISR on the `COMP` rising edge
//! or a polling loop).

use embedded_hal::i2c::I2c;

use crate::connection::register;

const MP_TIME: u8 = 0x00;
const MP_TIME_DAYS: u8 = 0x02;
const MP_ALARM: u8 = 0x04;
const MP_FLAGS: u8 = 0x10;
const MP_RESET_PRESCALER: u8 = 0x20;
const MP_TIME_ADJUST: u8 = 0x30;
const MP_RESET_NODA: u8 = 0x40;
const MP_SET_NODA: u8 = 0x50;
const MP_RESET_COMP: u8 = 0x60;

/// Default 7-bit I²C address (A1 = A0 = 0); `0x68`–`0x6B` selectable.
pub const I2C_ADDRESS: u8 = 0x68;

/// Flags byte bit — power failure (latched).
pub const FLAG_POWF: u8 = 0x01;
/// Flags byte bit — alarm matched (`COMP`, latched).
pub const FLAG_COMP: u8 = 0x02;
/// Flags byte bit — alarm compares hours and minutes only (`NODA`).
pub const FLAG_NODA: u8 = 0x04;
/// Flags byte bit — level of the `SEC` output.
pub const FLAG_SEC: u8 = 0x08;
/// Flags byte bit — level of the `MIN` output.
pub const FLAG_MIN: u8 = 0x10;

/// Error returned by the methods that validate their arguments.
#[derive(Debug, PartialEq, Eq)]
pub enum Pcf8573Error<E> {
    /// The underlying I²C transfer failed.
    Bus(E),
    /// An argument is out of range (month 1–12, day 1–31, hour 0–23,
    /// minute 0–59).
    InvalidArgument,
}

impl<E> From<E> for Pcf8573Error<E> {
    fn from(e: E) -> Self {
        Pcf8573Error::Bus(e)
    }
}

/// Time counter or alarm value (24-hour).
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct Time {
    /// Month, `1`-`12`.
    pub month: u8,
    /// Day of month, `1`-`31`.
    pub day: u8,
    /// Hour, `0`-`23`.
    pub hour: u8,
    /// Minute, `0`-`59`.
    pub minute: u8,
}

/// Decoded flags byte (mode pointer `0x10`).
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct Flags {
    /// `NODA` — the alarm compares hours and minutes only.
    pub noda: bool,
    /// `COMP` — the alarm matched since the flag was cleared.
    pub comp: bool,
    /// `POWF` — power failure since the last execute-address write.
    pub powf: bool,
    /// Instantaneous level of the `SEC` output.
    pub sec_level: bool,
    /// Instantaneous level of the `MIN` output.
    pub min_level: bool,
}

fn bcd_to_bin(b: u8) -> u8 {
    (b >> 4) * 10 + (b & 0x0F)
}

fn bin_to_bcd(v: u8) -> u8 {
    ((v / 10) << 4) | (v % 10)
}

fn encode(t: Time) -> Option<[u8; 4]> {
    let valid = (1..=12).contains(&t.month) && (1..=31).contains(&t.day) && t.hour <= 23 && t.minute <= 59;
    valid.then(|| [bin_to_bcd(t.hour), bin_to_bcd(t.minute), bin_to_bcd(t.day), bin_to_bcd(t.month)])
}

fn decode(buf: &[u8; 4]) -> Time {
    Time {
        hour: bcd_to_bin(buf[0] & 0x3F),
        minute: bcd_to_bin(buf[1] & 0x7F),
        day: bcd_to_bin(buf[2] & 0x3F),
        month: bcd_to_bin(buf[3] & 0x1F),
    }
}

/// PCF8573 minimal driver — read and set the clock, no configuration
/// required beyond the connection.
pub struct Pcf8573Minimal<I2C> {
    i2c: I2C,
    addr: u8,
}

impl<I2C: I2c> Pcf8573Minimal<I2C> {
    /// Create a new `Pcf8573Minimal`. No bus access.
    ///
    /// # Arguments
    /// * `i2c` — Configured I²C bus implementing [`embedded_hal::i2c::I2c`].
    /// * `addr` — 7-bit I²C address (`0x68`–`0x6B`, default [`I2C_ADDRESS`]).
    pub fn new(i2c: I2C, addr: u8) -> Self {
        Self { i2c, addr }
    }

    fn command(&mut self, mode_pointer: u8) -> Result<(), I2C::Error> {
        register::write_register(&mut self.i2c, self.addr, mode_pointer.into(), 1, &[])
    }

    fn read_time(&mut self, mode_pointer: u8) -> Result<Time, I2C::Error> {
        let mut buf = [0u8; 4];
        register::read_register(&mut self.i2c, self.addr, mode_pointer.into(), 1, &mut buf)?;
        Ok(decode(&buf))
    }

    fn write_time(&mut self, mode_pointer: u8, t: Time) -> Result<(), Pcf8573Error<I2C::Error>> {
        let buf = encode(t).ok_or(Pcf8573Error::InvalidArgument)?;
        register::write_register(&mut self.i2c, self.addr, mode_pointer.into(), 1, &buf)?;
        Ok(())
    }

    fn read_flags_byte(&mut self) -> Result<u8, I2C::Error> {
        let mut buf = [0u8; 1];
        register::read_register(&mut self.i2c, self.addr, MP_FLAGS.into(), 1, &mut buf)?;
        Ok(buf[0])
    }

    /// Read the time counter (mode pointer `0x00`, one 4-byte read).
    ///
    /// # Returns
    /// The current [`Time`] (24-hour).
    pub fn get_time(&mut self) -> Result<Time, I2C::Error> {
        self.read_time(MP_TIME)
    }

    /// Write the time counter (execute address `0x00`, also clears `POWF`)
    /// and reset the prescaler (`0x20`) so the seconds restart at 0.
    ///
    /// # Errors
    /// [`Pcf8573Error::InvalidArgument`] (nothing written) if a field is out
    /// of range.
    pub fn set_time(&mut self, time: Time) -> Result<(), Pcf8573Error<I2C::Error>> {
        self.write_time(MP_TIME, time)?;
        self.command(MP_RESET_PRESCALER)?;
        Ok(())
    }
}

/// PCF8573 full driver — extends [`Pcf8573Minimal`] with the power-fail
/// flag, the flags byte, the alarm register, `NODA`, the `COMP` flag, time
/// adjust, prescaler reset, the leap-day write and the interrupt poll.
pub struct Pcf8573Full<I2C> {
    inner: Pcf8573Minimal<I2C>,
}

impl<I2C: I2c> Pcf8573Full<I2C> {
    /// Create a new `Pcf8573Full`. No bus access.
    ///
    /// # Arguments
    /// * `i2c` — Configured I²C bus implementing [`embedded_hal::i2c::I2c`].
    /// * `addr` — 7-bit I²C address (`0x68`–`0x6B`, default [`I2C_ADDRESS`]).
    pub fn new(i2c: I2C, addr: u8) -> Self {
        Self { inner: Pcf8573Minimal::new(i2c, addr) }
    }

    /// Read the time counter — see [`Pcf8573Minimal::get_time`].
    pub fn get_time(&mut self) -> Result<Time, I2C::Error> {
        self.inner.get_time()
    }

    /// Write the time counter — see [`Pcf8573Minimal::set_time`].
    pub fn set_time(&mut self, time: Time) -> Result<(), Pcf8573Error<I2C::Error>> {
        self.inner.set_time(time)
    }

    /// Read the power-fail flag `POWF`.
    ///
    /// # Returns
    /// `true` after a power failure (the counters are then undefined).
    pub fn power_failed(&mut self) -> Result<bool, I2C::Error> {
        Ok(self.inner.read_flags_byte()? & FLAG_POWF != 0)
    }

    /// Clear `POWF` by rewriting the current time counter unchanged.
    pub fn clear_power_failed(&mut self) -> Result<(), I2C::Error> {
        let mut buf = [0u8; 4];
        register::read_register(&mut self.inner.i2c, self.inner.addr, MP_TIME.into(), 1, &mut buf)?;
        register::write_register(&mut self.inner.i2c, self.inner.addr, MP_TIME.into(), 1, &buf)
    }

    /// Read and decode the flags byte (mode pointer `0x10`).
    pub fn read_flags(&mut self) -> Result<Flags, I2C::Error> {
        let f = self.inner.read_flags_byte()?;
        Ok(Flags {
            noda: f & FLAG_NODA != 0,
            comp: f & FLAG_COMP != 0,
            powf: f & FLAG_POWF != 0,
            sec_level: f & FLAG_SEC != 0,
            min_level: f & FLAG_MIN != 0,
        })
    }

    /// Write the alarm register (`0x04`–`0x07`, auto-increment).
    ///
    /// # Errors
    /// [`Pcf8573Error::InvalidArgument`] (nothing written) if a field is out
    /// of range.
    pub fn set_alarm(&mut self, alarm: Time) -> Result<(), Pcf8573Error<I2C::Error>> {
        self.inner.write_time(MP_ALARM, alarm)
    }

    /// Read the alarm register.
    pub fn get_alarm(&mut self) -> Result<Time, I2C::Error> {
        self.inner.read_time(MP_ALARM)
    }

    /// Select whether the alarm compares the date (`NODA`).
    ///
    /// # Arguments
    /// * `compare_date` — `true` resets `NODA` (`0x40`: month, day, hour and
    ///   minute compared); `false` sets `NODA` (`0x50`: hours and minutes
    ///   only, every day).
    pub fn set_compare_date(&mut self, compare_date: bool) -> Result<(), I2C::Error> {
        self.inner.command(if compare_date { MP_RESET_NODA } else { MP_SET_NODA })
    }

    /// Read the alarm flag `COMP`.
    pub fn alarm_flag(&mut self) -> Result<bool, I2C::Error> {
        Ok(self.inner.read_flags_byte()? & FLAG_COMP != 0)
    }

    /// Clear `COMP` (control `0x60`); the `COMP` output goes low.
    pub fn clear_alarm_flag(&mut self) -> Result<(), I2C::Error> {
        self.inner.command(MP_RESET_COMP)
    }

    /// Round the time to the nearest minute (control `0x30`): seconds below
    /// 30 are reset without a carry, 30 or more carry into the minutes.
    pub fn adjust_time(&mut self) -> Result<(), I2C::Error> {
        self.inner.command(MP_TIME_ADJUST)
    }

    /// Restart the seconds count from 0 without a minute carry (control `0x20`).
    pub fn reset_prescaler(&mut self) -> Result<(), I2C::Error> {
        self.inner.command(MP_RESET_PRESCALER)
    }

    /// Write only the days counter (execute address `0x02`), e.g. to insert
    /// 29 February in a leap year.
    ///
    /// # Errors
    /// [`Pcf8573Error::InvalidArgument`] (nothing written) if `day` is
    /// outside 1–31.
    pub fn set_day(&mut self, day: u8) -> Result<(), Pcf8573Error<I2C::Error>> {
        if !(1..=31).contains(&day) {
            return Err(Pcf8573Error::InvalidArgument);
        }
        register::write_register(&mut self.inner.i2c, self.inner.addr, MP_TIME_DAYS.into(), 1, &[bin_to_bcd(day)])?;
        Ok(())
    }

    /// Read the flags; if `COMP` is set, clear it (control `0x60`).
    ///
    /// # Returns
    /// `true` if the alarm had matched.
    pub fn poll_interrupt(&mut self) -> Result<bool, I2C::Error> {
        if self.inner.read_flags_byte()? & FLAG_COMP == 0 {
            return Ok(false);
        }
        self.inner.command(MP_RESET_COMP)?;
        Ok(true)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as I2cTransaction};

    const ADDR: u8 = 0x68;

    fn rd(reg: u8, data: Vec<u8>) -> I2cTransaction {
        I2cTransaction::write_read(ADDR, vec![reg], data)
    }

    fn wr(data: Vec<u8>) -> I2cTransaction {
        I2cTransaction::write(ADDR, data)
    }

    #[test]
    fn init_no_bus_access() {
        let t: Vec<I2cTransaction> = vec![];
        let mut i2c = I2cMock::new(&t);
        let _ = Pcf8573Minimal::new(i2c.clone(), ADDR);
        let _ = Pcf8573Full::new(i2c.clone(), ADDR);
        i2c.done();
    }

    #[test]
    fn minimal_get_and_set_time() {
        let t = vec![
            rd(MP_TIME, vec![0xD4, 0xB0, 0xE3, 0xE9]),
            wr(vec![MP_TIME, 0x23, 0x59, 0x31, 0x12]),
            wr(vec![MP_RESET_PRESCALER]),
        ];
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Pcf8573Minimal::new(i2c.clone(), ADDR);
        assert_eq!(rtc.get_time().unwrap(), Time { month: 9, day: 23, hour: 14, minute: 30 });
        rtc.set_time(Time { month: 12, day: 31, hour: 23, minute: 59 }).unwrap();
        i2c.done();
    }

    #[test]
    fn set_time_rejects_out_of_range() {
        let t: Vec<I2cTransaction> = vec![];
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Pcf8573Minimal::new(i2c.clone(), ADDR);
        for bad in [
            Time { month: 0, day: 1, hour: 0, minute: 0 },
            Time { month: 13, day: 1, hour: 0, minute: 0 },
            Time { month: 1, day: 0, hour: 0, minute: 0 },
            Time { month: 1, day: 32, hour: 0, minute: 0 },
            Time { month: 1, day: 1, hour: 24, minute: 0 },
            Time { month: 1, day: 1, hour: 0, minute: 60 },
        ] {
            assert!(matches!(rtc.set_time(bad), Err(Pcf8573Error::InvalidArgument)));
        }
        i2c.done();
    }

    #[test]
    fn flags() {
        let t = vec![
            rd(MP_FLAGS, vec![0x01]),
            rd(MP_FLAGS, vec![0x1E]),
            rd(MP_FLAGS, vec![0x1E]),
            rd(MP_FLAGS, vec![0x05]),
            rd(MP_FLAGS, vec![0x02]),
            rd(MP_FLAGS, vec![0x1D]),
        ];
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Pcf8573Full::new(i2c.clone(), ADDR);
        assert!(rtc.power_failed().unwrap());
        assert!(!rtc.power_failed().unwrap());
        assert_eq!(rtc.read_flags().unwrap(),
                   Flags { noda: true, comp: true, powf: false, sec_level: true, min_level: true });
        assert_eq!(rtc.read_flags().unwrap(),
                   Flags { noda: true, comp: false, powf: true, sec_level: false, min_level: false });
        assert!(rtc.alarm_flag().unwrap());
        assert!(!rtc.alarm_flag().unwrap());
        i2c.done();
    }

    #[test]
    fn clear_power_failed_rewrites_time() {
        let t = vec![
            rd(MP_TIME, vec![0x07, 0x45, 0x28, 0x02]),
            wr(vec![MP_TIME, 0x07, 0x45, 0x28, 0x02]),
        ];
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Pcf8573Full::new(i2c.clone(), ADDR);
        rtc.clear_power_failed().unwrap();
        i2c.done();
    }

    #[test]
    fn alarm_register() {
        let t = vec![
            wr(vec![MP_ALARM, 0x06, 0x05, 0x29, 0x02]),
            rd(MP_ALARM, vec![0x06, 0x05, 0x29, 0x02]),
        ];
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Pcf8573Full::new(i2c.clone(), ADDR);
        let alarm = Time { month: 2, day: 29, hour: 6, minute: 5 };
        rtc.set_alarm(alarm).unwrap();
        assert_eq!(rtc.get_alarm().unwrap(), alarm);
        assert!(matches!(rtc.set_alarm(Time { month: 1, day: 1, hour: 25, minute: 0 }),
                         Err(Pcf8573Error::InvalidArgument)));
        i2c.done();
    }

    #[test]
    fn single_byte_controls() {
        let t = vec![
            wr(vec![MP_RESET_NODA]),
            wr(vec![MP_SET_NODA]),
            wr(vec![MP_RESET_COMP]),
            wr(vec![MP_TIME_ADJUST]),
            wr(vec![MP_RESET_PRESCALER]),
        ];
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Pcf8573Full::new(i2c.clone(), ADDR);
        rtc.set_compare_date(true).unwrap();
        rtc.set_compare_date(false).unwrap();
        rtc.clear_alarm_flag().unwrap();
        rtc.adjust_time().unwrap();
        rtc.reset_prescaler().unwrap();
        i2c.done();
    }

    #[test]
    fn set_day() {
        let t = vec![wr(vec![MP_TIME_DAYS, 0x29])];
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Pcf8573Full::new(i2c.clone(), ADDR);
        rtc.set_day(29).unwrap();
        assert!(matches!(rtc.set_day(0), Err(Pcf8573Error::InvalidArgument)));
        assert!(matches!(rtc.set_day(32), Err(Pcf8573Error::InvalidArgument)));
        i2c.done();
    }

    #[test]
    fn poll_interrupt_clears_comp_only_when_set() {
        let t = vec![
            rd(MP_FLAGS, vec![0x00]),
            rd(MP_FLAGS, vec![0x0A]),
            wr(vec![MP_RESET_COMP]),
        ];
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Pcf8573Full::new(i2c.clone(), ADDR);
        assert!(!rtc.poll_interrupt().unwrap());
        assert!(rtc.poll_interrupt().unwrap());
        i2c.done();
    }
}
