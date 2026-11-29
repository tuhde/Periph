//! DS1307 — 64 x 8 serial I²C real-time clock (Maxim Integrated).
//!
//! Fixed I²C address `0x68` (shared with the DS3231, PCF8523 and others — there is no identity
//! register), standard mode (100 kHz) only. BCD calendar clock (seconds..year, 12- or 24-hour
//! mode, leap years up to 2100) for a 32.768 kHz crystal, with 56 bytes of battery-backed SRAM
//! and an open-drain `SQW/OUT` pin that outputs a square wave (1 Hz, 4.096 kHz, 8.192 kHz,
//! 32.768 kHz) or a static level. No alarms, no interrupts, no calibration.
//!
//! [`Ds1307Minimal::new`] reads `SECONDS` once to confirm the chip answers and writes nothing.
//! `weekday` is ISO 8601, `1`=Monday … `7`=Sunday (stored as is in `DAY`); `hour` is always
//! 0–23 (12-hour register data is converted). See `specs/rtc/ds1307.md` for the register map.

use embedded_hal::i2c::I2c;

use crate::connection::register;

const REG_SECONDS: u8 = 0x00;
const REG_HOURS: u8 = 0x02;
const REG_DAY: u8 = 0x03;
const REG_CONTROL: u8 = 0x07;
const REG_RAM: u8 = 0x08;

const SECONDS_CH: u8 = 0x80;
const HOURS_12: u8 = 0x40;
const HOURS_PM: u8 = 0x20;

const CONTROL_OUT: u8 = 0x80;
const CONTROL_SQWE: u8 = 0x10;
const CONTROL_RS: u8 = 0x03;

/// Fixed 7-bit I²C address.
pub const I2C_ADDRESS: u8 = 0x68;
/// Size of the battery-backed SRAM in bytes (registers `0x08`–`0x3F`).
pub const RAM_SIZE: usize = 56;

/// Error returned by the argument-checking DS1307 methods.
#[derive(Debug, PartialEq, Eq)]
pub enum Ds1307Error<E> {
    /// The underlying I²C transfer failed.
    Bus(E),
    /// An argument was out of range (date/time field or RAM range); nothing was written.
    InvalidArgument,
}

impl<E> From<E> for Ds1307Error<E> {
    fn from(e: E) -> Self {
        Ds1307Error::Bus(e)
    }
}

/// Calendar clock reading/target: BCD-decoded, 24-hour, ISO 8601 weekday.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct DateTime {
    /// Full year, `2000`-`2099`.
    pub year: u16,
    /// Month, `1`-`12`.
    pub month: u8,
    /// Day of month, `1`-`31`.
    pub day: u8,
    /// Day of week, `1`=Monday … `7`=Sunday.
    pub weekday: u8,
    /// Hour, `0`-`23`.
    pub hour: u8,
    /// Minute, `0`-`59`.
    pub minute: u8,
    /// Second, `0`-`59`.
    pub second: u8,
}

/// Square-wave frequency on `SQW/OUT` (`CONTROL.RS`).
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum SquareWave {
    /// 1 Hz (the clock registers update on its falling edge).
    Hz1 = 0x00,
    /// 4.096 kHz.
    Hz4096 = 0x01,
    /// 8.192 kHz.
    Hz8192 = 0x02,
    /// 32.768 kHz.
    Hz32768 = 0x03,
}

fn bcd_to_bin(b: u8) -> u8 {
    (b >> 4) * 10 + (b & 0x0F)
}

fn bin_to_bcd(v: u8) -> u8 {
    ((v / 10) << 4) | (v % 10)
}

fn decode_hour(raw: u8) -> u8 {
    if raw & HOURS_12 != 0 {
        bcd_to_bin(raw & 0x1F) % 12 + if raw & HOURS_PM != 0 { 12 } else { 0 }
    } else {
        bcd_to_bin(raw & 0x3F)
    }
}

fn encode_hour(hour: u8, hour12: bool) -> u8 {
    if !hour12 {
        return bin_to_bcd(hour);
    }
    let h12 = if hour % 12 == 0 { 12 } else { hour % 12 };
    HOURS_12 | if hour >= 12 { HOURS_PM } else { 0 } | bin_to_bcd(h12)
}

fn time_valid(hour: u8, minute: u8, second: u8) -> bool {
    hour <= 23 && minute <= 59 && second <= 59
}

fn date_valid(year: u16, month: u8, day: u8, weekday: u8) -> bool {
    (2000..=2099).contains(&year)
        && (1..=12).contains(&month)
        && (1..=31).contains(&day)
        && (1..=7).contains(&weekday)
}

fn date_bytes(year: u16, month: u8, day: u8, weekday: u8) -> [u8; 4] {
    [weekday, bin_to_bcd(day), bin_to_bcd(month), bin_to_bcd((year - 2000) as u8)]
}

/// DS1307 minimal driver — read and set the calendar clock, no configuration required beyond
/// the connection.
pub struct Ds1307Minimal<I2C> {
    i2c: I2C,
    addr: u8,
}

impl<I2C: I2c> Ds1307Minimal<I2C> {
    /// Create a new `Ds1307Minimal`: read `SECONDS` once to confirm the device answers (no
    /// identity register, no writes).
    ///
    /// # Arguments
    /// * `i2c` — Configured I²C bus implementing [`embedded_hal::i2c::I2c`] (100 kHz).
    /// * `addr` — 7-bit I²C address (fixed [`I2C_ADDRESS`]).
    pub fn new(mut i2c: I2C, addr: u8) -> Result<Self, I2C::Error> {
        let mut buf = [0u8; 1];
        register::read_register(&mut i2c, addr, REG_SECONDS.into(), 1, &mut buf)?;
        Ok(Self { i2c, addr })
    }

    fn read_regs(&mut self, reg: u8, buf: &mut [u8]) -> Result<(), I2C::Error> {
        register::read_register(&mut self.i2c, self.addr, reg.into(), 1, buf)
    }

    fn write_regs(&mut self, reg: u8, data: &[u8]) -> Result<(), I2C::Error> {
        register::write_register(&mut self.i2c, self.addr, reg.into(), 1, data)
    }

    /// Read the current calendar clock (one 7-byte burst from `0x00`). 12-hour data is
    /// converted to 0–23; check [`Ds1307Full::valid`] to know whether the clock runs.
    pub fn get_datetime(&mut self) -> Result<DateTime, I2C::Error> {
        let mut buf = [0u8; 7];
        self.read_regs(REG_SECONDS, &mut buf)?;
        Ok(DateTime {
            second: bcd_to_bin(buf[0] & 0x7F),
            minute: bcd_to_bin(buf[1] & 0x7F),
            hour: decode_hour(buf[2]),
            weekday: buf[3] & 0x07,
            day: bcd_to_bin(buf[4] & 0x3F),
            month: bcd_to_bin(buf[5] & 0x1F),
            year: 2000 + bcd_to_bin(buf[6]) as u16,
        })
    }

    /// Write the calendar clock in one 7-byte transaction starting at `0x00`, with `CH` = 0
    /// (starts the oscillator) and 24-hour mode.
    ///
    /// Returns [`Ds1307Error::InvalidArgument`] (writing nothing) if any field is out of range.
    pub fn set_datetime(&mut self, dt: DateTime) -> Result<(), Ds1307Error<I2C::Error>> {
        if !date_valid(dt.year, dt.month, dt.day, dt.weekday) || !time_valid(dt.hour, dt.minute, dt.second) {
            return Err(Ds1307Error::InvalidArgument);
        }
        let d = date_bytes(dt.year, dt.month, dt.day, dt.weekday);
        let buf = [bin_to_bcd(dt.second), bin_to_bcd(dt.minute), bin_to_bcd(dt.hour), d[0], d[1], d[2], d[3]];
        self.write_regs(REG_SECONDS, &buf)?;
        Ok(())
    }

    /// Release the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.i2c
    }
}
