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
    let h12 = match hour % 12 {
        0 => 12,
        h => h,
    };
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

/// DS1307 full driver — extends minimal with clock halt/start, partial time and date access,
/// 12/24-hour mode, the square-wave / static output on `SQW/OUT` and the 56-byte battery-backed
/// RAM.
pub struct Ds1307Full<I2C> {
    inner: Ds1307Minimal<I2C>,
}

impl<I2C: I2c> Ds1307Full<I2C> {
    /// Create a new `Ds1307Full`. See [`Ds1307Minimal::new`].
    pub fn new(i2c: I2C, addr: u8) -> Result<Self, I2C::Error> {
        Ok(Self { inner: Ds1307Minimal::new(i2c, addr)? })
    }

    /// Read the current calendar clock. Delegates to [`Ds1307Minimal::get_datetime`].
    pub fn get_datetime(&mut self) -> Result<DateTime, I2C::Error> {
        self.inner.get_datetime()
    }

    /// Set the calendar clock. Delegates to [`Ds1307Minimal::set_datetime`].
    pub fn set_datetime(&mut self, dt: DateTime) -> Result<(), Ds1307Error<I2C::Error>> {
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

    /// `true` when the oscillator runs (`SECONDS.CH` = 0).
    pub fn is_running(&mut self) -> Result<bool, I2C::Error> {
        Ok(self.read_reg(REG_SECONDS)? & SECONDS_CH == 0)
    }

    /// Stop the oscillator (`CH` = 1, keeping the seconds value); minimises the backup current.
    pub fn halt(&mut self) -> Result<(), I2C::Error> {
        let v = self.read_reg(REG_SECONDS)?;
        self.write_reg(REG_SECONDS, v | SECONDS_CH)
    }

    /// Start the oscillator (`CH` = 0, keeping the seconds value).
    pub fn start(&mut self) -> Result<(), I2C::Error> {
        let v = self.read_reg(REG_SECONDS)?;
        self.write_reg(REG_SECONDS, v & !SECONDS_CH)
    }

    /// `true` when the clock holds a valid time (`CH` = 0). `CH` = 1 after the first power-up or
    /// a lost backup supply; the chip gives no other sign of an earlier power loss.
    pub fn valid(&mut self) -> Result<bool, I2C::Error> {
        self.is_running()
    }

    /// Read the time registers (`0x00`–`0x02`) as `(hour 0–23, minute, second)`.
    pub fn get_time(&mut self) -> Result<(u8, u8, u8), I2C::Error> {
        let mut buf = [0u8; 3];
        self.inner.read_regs(REG_SECONDS, &mut buf)?;
        Ok((decode_hour(buf[2]), bcd_to_bin(buf[1] & 0x7F), bcd_to_bin(buf[0] & 0x7F)))
    }

    /// Read the date registers (`0x03`–`0x06`) as `(year, month, day, weekday 1=Monday…7=Sunday)`.
    pub fn get_date(&mut self) -> Result<(u16, u8, u8, u8), I2C::Error> {
        let mut buf = [0u8; 4];
        self.inner.read_regs(REG_DAY, &mut buf)?;
        Ok((2000 + bcd_to_bin(buf[3]) as u16, bcd_to_bin(buf[2] & 0x1F), bcd_to_bin(buf[1] & 0x3F), buf[0] & 0x07))
    }

    /// Write `SECONDS`, `MINUTES` and `HOURS` in one transaction, keeping `CH` (a halted clock
    /// stays halted) and the current 12/24-hour mode.
    ///
    /// Returns [`Ds1307Error::InvalidArgument`] (writing nothing) if any field is out of range.
    pub fn set_time(&mut self, hour: u8, minute: u8, second: u8) -> Result<(), Ds1307Error<I2C::Error>> {
        if !time_valid(hour, minute, second) {
            return Err(Ds1307Error::InvalidArgument);
        }
        let mut cur = [0u8; 3];
        self.inner.read_regs(REG_SECONDS, &mut cur)?;
        let buf = [
            (cur[0] & SECONDS_CH) | bin_to_bcd(second),
            bin_to_bcd(minute),
            encode_hour(hour, cur[2] & HOURS_12 != 0),
        ];
        self.inner.write_regs(REG_SECONDS, &buf)?;
        Ok(())
    }

    /// Write `DAY`, `DATE`, `MONTH` and `YEAR` in one transaction (`weekday` 1=Monday…7=Sunday).
    ///
    /// Returns [`Ds1307Error::InvalidArgument`] (writing nothing) if any field is out of range.
    pub fn set_date(&mut self, year: u16, month: u8, day: u8, weekday: u8) -> Result<(), Ds1307Error<I2C::Error>> {
        if !date_valid(year, month, day, weekday) {
            return Err(Ds1307Error::InvalidArgument);
        }
        self.inner.write_regs(REG_DAY, &date_bytes(year, month, day, weekday))?;
        Ok(())
    }

    /// Switch between 12-hour (`true`) and 24-hour (`false`) mode, re-entering the current hour.
    /// [`get_datetime`](Self::get_datetime) and [`get_time`](Self::get_time) return 0–23 either
    /// way.
    pub fn set_hour_mode(&mut self, hour12: bool) -> Result<(), I2C::Error> {
        let hour = decode_hour(self.read_reg(REG_HOURS)?);
        self.write_reg(REG_HOURS, encode_hour(hour, hour12))
    }

    /// Enable the square wave on `SQW/OUT` (`Some`), or clear `SQWE` (`None`; the pin then
    /// follows `OUT`).
    pub fn set_square_wave(&mut self, frequency: Option<SquareWave>) -> Result<(), I2C::Error> {
        let control = self.read_reg(REG_CONTROL)?;
        let value = match frequency {
            None => control & !CONTROL_SQWE,
            Some(f) => (control & !CONTROL_RS) | CONTROL_SQWE | f as u8,
        };
        self.write_reg(REG_CONTROL, value)
    }

    /// Drive `SQW/OUT` as a static level (`SQWE` = 0, `OUT` = `level`): `true` releases the
    /// open-drain pin (high via the pull-up), `false` pulls it low.
    pub fn set_output(&mut self, level: bool) -> Result<(), I2C::Error> {
        let control = self.read_reg(REG_CONTROL)? & !(CONTROL_SQWE | CONTROL_OUT);
        self.write_reg(REG_CONTROL, control | if level { CONTROL_OUT } else { 0 })
    }

    /// Raw `CONTROL` byte (`OUT` bit 7, `SQWE` bit 4, `RS` bits 1:0).
    pub fn get_control(&mut self) -> Result<u8, I2C::Error> {
        self.read_reg(REG_CONTROL)
    }

    /// Read `buf.len()` bytes of battery-backed SRAM starting at offset `address` (register
    /// `0x08 + address`).
    ///
    /// Returns [`Ds1307Error::InvalidArgument`] if the range is empty or outside the 56-byte RAM
    /// (no wrap past offset 55).
    pub fn read_ram(&mut self, address: u8, buf: &mut [u8]) -> Result<(), Ds1307Error<I2C::Error>> {
        if !ram_range(address, buf.len()) {
            return Err(Ds1307Error::InvalidArgument);
        }
        self.inner.read_regs(REG_RAM + address, buf)?;
        Ok(())
    }

    /// Write `data` to battery-backed SRAM in one transaction starting at offset `address`.
    ///
    /// Returns [`Ds1307Error::InvalidArgument`] (writing nothing) if the range is empty or
    /// outside the 56-byte RAM (no wrap past offset 55).
    pub fn write_ram(&mut self, address: u8, data: &[u8]) -> Result<(), Ds1307Error<I2C::Error>> {
        if !ram_range(address, data.len()) {
            return Err(Ds1307Error::InvalidArgument);
        }
        self.inner.write_regs(REG_RAM + address, data)?;
        Ok(())
    }

    /// Release the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.inner.release()
    }
}

fn ram_range(address: u8, length: usize) -> bool {
    (address as usize) < RAM_SIZE && length >= 1 && length <= RAM_SIZE - address as usize
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as I2cTransaction};

    const ADDR: u8 = 0x68;

    fn init() -> Vec<I2cTransaction> {
        vec![I2cTransaction::write_read(ADDR, vec![REG_SECONDS], vec![0x00])]
    }

    fn rmw(reg: u8, before: u8, after: u8) -> [I2cTransaction; 2] {
        [
            I2cTransaction::write_read(ADDR, vec![reg], vec![before]),
            I2cTransaction::write(ADDR, vec![reg, after]),
        ]
    }

    #[test]
    fn init_reads_only() {
        let mut i2c = I2cMock::new(&init());
        Ds1307Minimal::new(i2c.clone(), ADDR).expect("init");
        i2c.done();
    }

    #[test]
    fn hour_conversion() {
        assert_eq!(decode_hour(0x62), 14);
        assert_eq!(decode_hour(0x52), 0);
        assert_eq!(decode_hour(0x72), 12);
        assert_eq!(decode_hour(0x51), 11);
        assert_eq!(decode_hour(0x23), 23);
        assert_eq!(encode_hour(0, true), 0x52);
        assert_eq!(encode_hour(12, true), 0x72);
        assert_eq!(encode_hour(23, true), 0x71);
        assert_eq!(encode_hour(23, false), 0x23);
    }

    #[test]
    fn datetime_roundtrip() {
        let mut t = init();
        t.extend([
            // CH set in SECONDS is masked off; DAY 7 = Sunday.
            I2cTransaction::write_read(ADDR, vec![REG_SECONDS], vec![0xC5, 0x30, 0x14, 0x07, 0x29, 0x11, 0x26]),
            I2cTransaction::write_read(ADDR, vec![REG_SECONDS], vec![0x05, 0x07, 0x69, 0x03, 0x31, 0x12, 0x99]),
            I2cTransaction::write(ADDR, vec![REG_SECONDS, 0x58, 0x59, 0x23, 0x07, 0x29, 0x11, 0x26]),
        ]);
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Ds1307Minimal::new(i2c.clone(), ADDR).expect("init");
        assert_eq!(rtc.get_datetime().unwrap(),
            DateTime { year: 2026, month: 11, day: 29, weekday: 7, hour: 14, minute: 30, second: 45 });
        assert_eq!(rtc.get_datetime().unwrap(),
            DateTime { year: 2099, month: 12, day: 31, weekday: 3, hour: 21, minute: 7, second: 5 });
        rtc.set_datetime(DateTime { year: 2026, month: 11, day: 29, weekday: 7, hour: 23, minute: 59, second: 58 })
            .expect("set");
        let ok = DateTime { year: 2026, month: 1, day: 1, weekday: 1, hour: 0, minute: 0, second: 0 };
        for bad in [
            DateTime { year: 2100, ..ok }, DateTime { year: 1999, ..ok }, DateTime { weekday: 0, ..ok },
            DateTime { weekday: 8, ..ok }, DateTime { month: 13, ..ok }, DateTime { day: 32, ..ok },
            DateTime { hour: 24, ..ok }, DateTime { minute: 60, ..ok }, DateTime { second: 60, ..ok },
        ] {
            assert_eq!(rtc.set_datetime(bad), Err(Ds1307Error::InvalidArgument));
        }
        i2c.done();
    }

    #[test]
    fn halt_start_and_partial_access() {
        let mut t = init();
        t.push(I2cTransaction::write_read(ADDR, vec![REG_SECONDS], vec![0x42]));
        t.extend(rmw(REG_SECONDS, 0x42, 0xC2));
        t.push(I2cTransaction::write_read(ADDR, vec![REG_SECONDS], vec![0xC2]));
        t.extend(rmw(REG_SECONDS, 0xC2, 0x42));
        t.extend([
            I2cTransaction::write_read(ADDR, vec![REG_SECONDS], vec![0x05, 0x07, 0x69]),
            I2cTransaction::write_read(ADDR, vec![REG_DAY], vec![0x03, 0x31, 0x12, 0x99]),
            // set_time keeps CH and 12-hour mode.
            I2cTransaction::write_read(ADDR, vec![REG_SECONDS], vec![0x80, 0x00, 0x40]),
            I2cTransaction::write(ADDR, vec![REG_SECONDS, 0xB0, 0x45, 0x61]),
            I2cTransaction::write(ADDR, vec![REG_DAY, 0x04, 0x29, 0x02, 0x24]),
        ]);
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Ds1307Full::new(i2c.clone(), ADDR).expect("init");
        assert!(rtc.is_running().unwrap());
        rtc.halt().unwrap();
        assert!(!rtc.valid().unwrap());
        rtc.start().unwrap();
        assert_eq!(rtc.get_time().unwrap(), (21, 7, 5));
        assert_eq!(rtc.get_date().unwrap(), (2099, 12, 31, 3));
        rtc.set_time(13, 45, 30).unwrap();
        rtc.set_date(2024, 2, 29, 4).unwrap();
        assert_eq!(rtc.set_time(24, 0, 0), Err(Ds1307Error::InvalidArgument));
        assert_eq!(rtc.set_date(2026, 0, 1, 1), Err(Ds1307Error::InvalidArgument));
        i2c.done();
    }

    #[test]
    fn hour_mode_and_control() {
        let mut t = init();
        t.extend(rmw(REG_HOURS, 0x23, 0x71));
        t.extend(rmw(REG_HOURS, 0x71, 0x23));
        t.extend(rmw(REG_CONTROL, 0x83, 0x90));
        t.extend(rmw(REG_CONTROL, 0x90, 0x93));
        t.extend(rmw(REG_CONTROL, 0x93, 0x83));
        t.extend(rmw(REG_CONTROL, 0x93, 0x03));
        t.extend(rmw(REG_CONTROL, 0x03, 0x83));
        t.push(I2cTransaction::write_read(ADDR, vec![REG_CONTROL], vec![0x83]));
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Ds1307Full::new(i2c.clone(), ADDR).expect("init");
        rtc.set_hour_mode(true).unwrap();
        rtc.set_hour_mode(false).unwrap();
        rtc.set_square_wave(Some(SquareWave::Hz1)).unwrap();
        rtc.set_square_wave(Some(SquareWave::Hz32768)).unwrap();
        rtc.set_square_wave(None).unwrap();
        rtc.set_output(false).unwrap();
        rtc.set_output(true).unwrap();
        assert_eq!(rtc.get_control().unwrap(), 0x83);
        i2c.done();
    }

    #[test]
    fn ram_access() {
        let mut t = init();
        t.extend([
            I2cTransaction::write(ADDR, vec![REG_RAM, 0x48, 0x69]),
            I2cTransaction::write_read(ADDR, vec![REG_RAM], vec![0x48, 0x69]),
            I2cTransaction::write(ADDR, vec![0x3F, 0xA5]),
        ]);
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Ds1307Full::new(i2c.clone(), ADDR).expect("init");
        rtc.write_ram(0, b"Hi").unwrap();
        let mut buf = [0u8; 2];
        rtc.read_ram(0, &mut buf).unwrap();
        assert_eq!(&buf, b"Hi");
        rtc.write_ram(55, &[0xA5]).unwrap();
        assert_eq!(rtc.read_ram(56, &mut buf[..1]), Err(Ds1307Error::InvalidArgument));
        assert_eq!(rtc.read_ram(50, &mut [0u8; 7]), Err(Ds1307Error::InvalidArgument));
        assert_eq!(rtc.write_ram(55, b"ab"), Err(Ds1307Error::InvalidArgument));
        assert_eq!(rtc.write_ram(0, &[]), Err(Ds1307Error::InvalidArgument));
        i2c.done();
    }
}
