//! BQ32000 — real-time clock with trickle charger and backup switchover (Texas Instruments).
//!
//! Fixed I²C address `0x68` (shared with the DS3231, PCF8523 and others — there is no identity
//! register). Calendar clock (seconds..year, BCD, 24-hour only) for a 32.768 kHz crystal with an
//! oscillator-fail flag (`OF`), a `STOP` bit, a century bit, a programmable calibration of
//! −126…+63 ppm, an automatic `VCC`/`VBACK` backup switchover and a trickle charger for
//! supercaps. The open-drain `IRQ` pin is a configurable output (a logic level, or a 512 Hz /
//! 1 Hz calibration test signal) — the chip has no alarms or timers.
//!
//! [`Bq32000Minimal::new`] reads the seven clock registers once to confirm the chip answers and
//! writes nothing. `weekday` is `0`=Sunday … `6`=Saturday (the chip stores 1–7). Registers
//! `0x00`–`0x09` cannot be accessed while the chip runs from `VBACK`; such reads return the bus
//! error. See `specs/rtc/bq32000.md` for the register map.

use embedded_hal::i2c::I2c;

use crate::connection::register;

const REG_SECONDS: u8 = 0x00;
const REG_MINUTES: u8 = 0x01;
const REG_CENT_HOURS: u8 = 0x02;
const REG_CAL_CFG1: u8 = 0x07;
const REG_TCH2: u8 = 0x08;
const REG_CFG2: u8 = 0x09;
const REG_SF_KEY1: u8 = 0x20;
const REG_SF_KEY2: u8 = 0x21;
const REG_SFR: u8 = 0x22;

const SF_KEY1: u8 = 0x5E;
const SF_KEY2: u8 = 0xC7;

const SECONDS_STOP: u8 = 0x80;
const MINUTES_OF: u8 = 0x80;
const HOURS_CENT_EN: u8 = 0x80;
const HOURS_CENT: u8 = 0x40;

const CFG1_OUT: u8 = 0x80;
const CFG1_FT: u8 = 0x40;
const CFG1_S: u8 = 0x20;
const CFG1_CAL: u8 = 0x1F;

const TCH2_SWITCH: u8 = 0x20;
const CFG2_TCFE: u8 = 0x40;
const CFG2_MASK: u8 = 0x4F; // TCFE | TCHE[3:0]
const TCHE_ACTIVE: u8 = 0x05;
const TCHE_INACTIVE: u8 = 0x0A;

const SFR_FTF: u8 = 0x01;

const PPM_PER_STEP_SLOW: f32 = 1e6 / 491_520.0;
const PPM_PER_STEP_FAST: f32 = 1e6 / 245_760.0;
// Signed ppm per CAL step for S = 0 (index 0, slows the RTC) and S = 1 (index 1, speeds it up).
// Table lookup from a static: the Xtensa LLVM backend cannot lower a select between two float
// constants (it emits an unsupported constant-pool access).
static PPM_PER_STEP: [f32; 2] = [PPM_PER_STEP_SLOW, -PPM_PER_STEP_FAST];

/// Fixed 7-bit I²C address.
pub const I2C_ADDRESS: u8 = 0x68;
/// Lowest accepted [`Bq32000Full::set_calibration`] value in ppm (reachable −126.1 plus rounding margin).
pub const CALIBRATION_MIN_PPM: f32 = -126.5;
/// Highest accepted [`Bq32000Full::set_calibration`] value in ppm (reachable +63.1 plus rounding margin).
pub const CALIBRATION_MAX_PPM: f32 = 63.5;

/// Error returned by the argument-checking BQ32000 methods.
#[derive(Debug, PartialEq, Eq)]
pub enum Bq32000Error<E> {
    /// The underlying I²C transfer failed.
    Bus(E),
    /// An argument was out of range (year, weekday, ppm, frequency or register address).
    InvalidArgument,
}

impl<E> From<E> for Bq32000Error<E> {
    fn from(e: E) -> Self {
        Bq32000Error::Bus(e)
    }
}

/// Calendar clock reading/target: BCD-decoded, 24-hour, Sunday=0 weekday.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub struct DateTime {
    /// Full year, `2000`-`2099` (century bit not used).
    pub year: u16,
    /// Month, `1`-`12`.
    pub month: u8,
    /// Day of month, `1`-`31`.
    pub day: u8,
    /// Day of week, `0`=Sunday … `6`=Saturday.
    pub weekday: u8,
    /// Hour, `0`-`23`.
    pub hour: u8,
    /// Minute, `0`-`59`.
    pub minute: u8,
    /// Second, `0`-`59`.
    pub second: u8,
}

/// Calibration test signal on `IRQ`.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum CalibrationOutput {
    /// Test signal off; `IRQ` returns to the `OUT` level.
    Off,
    /// 512 Hz (excludes the ppm adjustment).
    Hz512,
    /// 1 Hz (includes the ppm adjustment; `SFR.FTF` = 1).
    Hz1,
}

fn bcd_to_bin(b: u8) -> u8 {
    (b >> 4) * 10 + (b & 0x0F)
}

fn bin_to_bcd(v: u8) -> u8 {
    ((v / 10) << 4) | (v % 10)
}

/// Convert a `CAL_CFG1` value into the calibration adjustment in ppm (positive slows the RTC).
/// Only `S` and `CAL` are used.
pub fn calibration_to_ppm(cal_cfg1: u8) -> f32 {
    (cal_cfg1 & CFG1_CAL) as f32 * PPM_PER_STEP[((cal_cfg1 & CFG1_S) != 0) as usize]
}

/// `S` and `CAL` bits (`S << 5 | CAL`) for the nearest achievable adjustment, or `None` if
/// `ppm` is outside [`CALIBRATION_MIN_PPM`]…[`CALIBRATION_MAX_PPM`].
pub fn ppm_to_calibration(ppm: f32) -> Option<u8> {
    if !(CALIBRATION_MIN_PPM..=CALIBRATION_MAX_PPM).contains(&ppm) {
        return None;
    }
    if ppm >= 0.0 {
        let cal = (ppm / PPM_PER_STEP_SLOW + 0.5) as u8;
        return Some(cal.min(31));
    }
    let cal = ((-ppm / PPM_PER_STEP_FAST + 0.5) as u8).min(31);
    Some(if cal == 0 { 0 } else { CFG1_S | cal })
}

/// BQ32000 minimal driver — read and set the calendar clock, no configuration required beyond
/// the connection.
pub struct Bq32000Minimal<I2C> {
    i2c: I2C,
    addr: u8,
}

impl<I2C: I2c> Bq32000Minimal<I2C> {
    /// Create a new `Bq32000Minimal`: read the seven clock registers once to confirm the device
    /// answers (no identity register, no writes).
    ///
    /// # Arguments
    /// * `i2c` — Configured I²C bus implementing [`embedded_hal::i2c::I2c`].
    /// * `addr` — 7-bit I²C address (fixed [`I2C_ADDRESS`]).
    pub fn new(mut i2c: I2C, addr: u8) -> Result<Self, I2C::Error> {
        let mut buf = [0u8; 7];
        register::read_register(&mut i2c, addr, REG_SECONDS.into(), 1, &mut buf)?;
        Ok(Self { i2c, addr })
    }

    fn read_reg(&mut self, reg: u8) -> Result<u8, I2C::Error> {
        let mut buf = [0u8; 1];
        register::read_register(&mut self.i2c, self.addr, reg.into(), 1, &mut buf)?;
        Ok(buf[0])
    }

    fn write_reg(&mut self, reg: u8, value: u8) -> Result<(), I2C::Error> {
        register::write_register(&mut self.i2c, self.addr, reg.into(), 1, &[value])
    }

    fn update(&mut self, reg: u8, clear_mask: u8, set_bits: u8) -> Result<(), I2C::Error> {
        let value = self.read_reg(reg)?;
        self.write_reg(reg, (value & !clear_mask) | set_bits)
    }

    /// Read the current calendar clock (one 7-byte burst from `0x00`). The registers are
    /// returned as read; check [`Bq32000Full::oscillator_failed`] to know whether the time is
    /// valid.
    pub fn get_datetime(&mut self) -> Result<DateTime, I2C::Error> {
        let mut buf = [0u8; 7];
        register::read_register(&mut self.i2c, self.addr, REG_SECONDS.into(), 1, &mut buf)?;
        Ok(DateTime {
            second: bcd_to_bin(buf[0] & 0x7F),
            minute: bcd_to_bin(buf[1] & 0x7F),
            hour: bcd_to_bin(buf[2] & 0x3F),
            weekday: ((buf[3] & 0x07) + 6) % 7,
            day: bcd_to_bin(buf[4] & 0x3F),
            month: bcd_to_bin(buf[5] & 0x1F),
            year: 2000 + bcd_to_bin(buf[6]) as u16,
        })
    }

    /// Write the calendar clock in one 7-byte transaction starting at `0x00`, with `STOP` = 0,
    /// `OF` = 0 (clears the oscillator-fail flag) and `CENT_EN` = `CENT` = 0.
    ///
    /// Returns [`Bq32000Error::InvalidArgument`] (writing nothing) if `dt.year` is outside
    /// 2000–2099 or `dt.weekday` is above 6.
    pub fn set_datetime(&mut self, dt: DateTime) -> Result<(), Bq32000Error<I2C::Error>> {
        if !(2000..=2099).contains(&dt.year) || dt.weekday > 6 {
            return Err(Bq32000Error::InvalidArgument);
        }
        let buf = [
            bin_to_bcd(dt.second) & 0x7F,
            bin_to_bcd(dt.minute) & 0x7F,
            bin_to_bcd(dt.hour) & 0x3F,
            dt.weekday + 1,
            bin_to_bcd(dt.day) & 0x3F,
            bin_to_bcd(dt.month) & 0x1F,
            bin_to_bcd((dt.year - 2000) as u8),
        ];
        register::write_register(&mut self.i2c, self.addr, REG_SECONDS.into(), 1, &buf)?;
        Ok(())
    }

    /// Release the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.i2c
    }
}

/// BQ32000 full driver — extends minimal with the oscillator-fail flag, oscillator stop/start,
/// the century bits, ppm calibration, the `IRQ` level and calibration test signal, the trickle
/// charger and raw register access.
///
/// `IRQ` is an open-drain output, not an interrupt; its pull-up must go to `VCC`.
pub struct Bq32000Full<I2C> {
    inner: Bq32000Minimal<I2C>,
}

impl<I2C: I2c> Bq32000Full<I2C> {
    /// Create a new `Bq32000Full`. See [`Bq32000Minimal::new`].
    pub fn new(i2c: I2C, addr: u8) -> Result<Self, I2C::Error> {
        Ok(Self { inner: Bq32000Minimal::new(i2c, addr)? })
    }

    /// Read the current calendar clock. Delegates to [`Bq32000Minimal::get_datetime`].
    pub fn get_datetime(&mut self) -> Result<DateTime, I2C::Error> {
        self.inner.get_datetime()
    }

    /// Set the calendar clock. Delegates to [`Bq32000Minimal::set_datetime`].
    pub fn set_datetime(&mut self, dt: DateTime) -> Result<(), Bq32000Error<I2C::Error>> {
        self.inner.set_datetime(dt)
    }

    /// Read the oscillator-fail flag (`MINUTES.OF`): `true` after the first power-up or an
    /// oscillator interruption — the time is invalid until it is set or the flag is cleared.
    pub fn oscillator_failed(&mut self) -> Result<bool, I2C::Error> {
        Ok(self.inner.read_reg(REG_MINUTES)? & MINUTES_OF != 0)
    }

    /// Clear `OF` (read-modify-write of `MINUTES`, keeping the minutes value).
    pub fn clear_oscillator_fail(&mut self) -> Result<(), I2C::Error> {
        self.inner.update(REG_MINUTES, MINUTES_OF, 0)
    }

    /// Stop the oscillator (`SECONDS.STOP` = 1); the clock no longer advances.
    pub fn stop_oscillator(&mut self) -> Result<(), I2C::Error> {
        self.inner.update(REG_SECONDS, 0, SECONDS_STOP)
    }

    /// Start the oscillator (`SECONDS.STOP` = 0). After the very first power application call
    /// [`stop_oscillator`](Self::stop_oscillator) then this once to make sure it runs.
    pub fn start_oscillator(&mut self) -> Result<(), I2C::Error> {
        self.inner.update(REG_SECONDS, SECONDS_STOP, 0)
    }

    /// Write the century bits of `CENT_HOURS`, keeping the hours.
    ///
    /// # Arguments
    /// * `enable` — `true` enables century tracking (`CENT` toggles on 99 → 00).
    /// * `century` — century bit, `0` or `1` (meaning is user-defined).
    pub fn set_century(&mut self, enable: bool, century: u8) -> Result<(), I2C::Error> {
        let mut bits = 0;
        if enable {
            bits |= HOURS_CENT_EN;
        }
        if century != 0 {
            bits |= HOURS_CENT;
        }
        self.inner.update(REG_CENT_HOURS, HOURS_CENT_EN | HOURS_CENT, bits)
    }

    /// Read the century bits as `(enabled, century_bit)`.
    pub fn get_century(&mut self) -> Result<(bool, u8), I2C::Error> {
        let reg = self.inner.read_reg(REG_CENT_HOURS)?;
        Ok((reg & HOURS_CENT_EN != 0, (reg & HOURS_CENT != 0) as u8))
    }

    /// Set the calibration to the nearest achievable adjustment; `OUT` and `FT` are kept.
    /// Positive values slow the RTC (`S` = 0, ≈ 2.03 ppm per step, up to +63.1), negative
    /// values speed it up (`S` = 1, ≈ 4.07 ppm per step, down to −126.1).
    ///
    /// Returns [`Bq32000Error::InvalidArgument`] (writing nothing) outside
    /// [`CALIBRATION_MIN_PPM`]…[`CALIBRATION_MAX_PPM`].
    pub fn set_calibration(&mut self, ppm: f32) -> Result<(), Bq32000Error<I2C::Error>> {
        let bits = ppm_to_calibration(ppm).ok_or(Bq32000Error::InvalidArgument)?;
        self.inner.update(REG_CAL_CFG1, CFG1_S | CFG1_CAL, bits)?;
        Ok(())
    }

    /// Read the current calibration adjustment in ppm (positive slows the RTC).
    pub fn get_calibration(&mut self) -> Result<f32, I2C::Error> {
        Ok(calibration_to_ppm(self.inner.read_reg(REG_CAL_CFG1)?))
    }

    /// Drive `IRQ` as a static level (`FT` = 0, `OUT` = `level`): `true` releases the
    /// open-drain output (high via the pull-up), `false` pulls it low.
    pub fn set_irq(&mut self, level: bool) -> Result<(), I2C::Error> {
        let out = if level { CFG1_OUT } else { 0 };
        self.inner.update(REG_CAL_CFG1, CFG1_FT | CFG1_OUT, out)
    }

    /// Output the calibration test signal on `IRQ`, or turn it off. `SFR.FTF` is written
    /// through the special-function key sequence (`0x5E` to `0x20`, `0xC7` to `0x21`).
    pub fn set_calibration_output(&mut self, output: CalibrationOutput) -> Result<(), I2C::Error> {
        let ftf = match output {
            CalibrationOutput::Off => return self.inner.update(REG_CAL_CFG1, CFG1_FT, 0),
            CalibrationOutput::Hz512 => 0,
            CalibrationOutput::Hz1 => SFR_FTF,
        };
        self.inner.write_reg(REG_SF_KEY1, SF_KEY1)?;
        self.inner.write_reg(REG_SF_KEY2, SF_KEY2)?;
        self.inner.write_reg(REG_SFR, ftf)?;
        self.inner.update(REG_CAL_CFG1, 0, CFG1_FT)
    }

    /// Enable the trickle charger (`TCHE` = 0x5, `TCH2` = 1, `TCFE` = `fet_bypass`). Only for a
    /// supercap or a suitable rechargeable cell — never a primary coin cell. Reserved bits of
    /// `TCH2` and `CFG2` are preserved.
    pub fn enable_trickle_charge(&mut self, fet_bypass: bool) -> Result<(), I2C::Error> {
        let tcfe = if fet_bypass { CFG2_TCFE } else { 0 };
        self.inner.update(REG_CFG2, CFG2_MASK, TCHE_ACTIVE | tcfe)?;
        self.inner.update(REG_TCH2, 0, TCH2_SWITCH)
    }

    /// Disable the trickle charger (`TCHE` = 0xA, `TCH2` = 0, `TCFE` = 0).
    pub fn disable_trickle_charge(&mut self) -> Result<(), I2C::Error> {
        self.inner.update(REG_CFG2, CFG2_MASK, TCHE_INACTIVE)?;
        self.inner.update(REG_TCH2, TCH2_SWITCH, 0)
    }

    /// Read one register `0x00`–`0x09`; [`Bq32000Error::InvalidArgument`] for other addresses.
    pub fn read_register(&mut self, reg: u8) -> Result<u8, Bq32000Error<I2C::Error>> {
        if reg > REG_CFG2 {
            return Err(Bq32000Error::InvalidArgument);
        }
        Ok(self.inner.read_reg(reg)?)
    }

    /// Write one register `0x00`–`0x09`. For `TCH2` (`0x08`) only bit 5 and for `CFG2` (`0x09`)
    /// only bits 6 and 3:0 are taken from `value`; the reserved bits keep their read values.
    pub fn write_register(&mut self, reg: u8, value: u8) -> Result<(), Bq32000Error<I2C::Error>> {
        match reg {
            REG_TCH2 => self.inner.update(reg, TCH2_SWITCH, value & TCH2_SWITCH)?,
            REG_CFG2 => self.inner.update(reg, CFG2_MASK, value & CFG2_MASK)?,
            r if r < REG_TCH2 => self.inner.write_reg(reg, value)?,
            _ => return Err(Bq32000Error::InvalidArgument),
        }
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
        vec![I2cTransaction::write_read(ADDR, vec![REG_SECONDS], vec![0; 7])]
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
        Bq32000Minimal::new(i2c.clone(), ADDR).expect("init");
        i2c.done();
    }

    #[test]
    fn datetime_roundtrip() {
        let mut t = init();
        t.extend([
            // STOP, OF, CENT_EN, CENT set in the registers are masked off; DAY 7 = Saturday.
            I2cTransaction::write_read(ADDR, vec![REG_SECONDS], vec![0xC5, 0xB0, 0xD4, 0x07, 0x28, 0x11, 0x26]),
            I2cTransaction::write(ADDR, vec![REG_SECONDS, 0x58, 0x59, 0x23, 0x07, 0x28, 0x11, 0x26]),
            I2cTransaction::write(ADDR, vec![REG_SECONDS, 0x00, 0x00, 0x00, 0x01, 0x02, 0x01, 0x00]),
        ]);
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Bq32000Minimal::new(i2c.clone(), ADDR).expect("init");
        let dt = rtc.get_datetime().expect("get");
        assert_eq!(dt, DateTime { year: 2026, month: 11, day: 28, weekday: 6, hour: 14, minute: 30, second: 45 });
        rtc.set_datetime(DateTime { year: 2026, month: 11, day: 28, weekday: 6, hour: 23, minute: 59, second: 58 })
            .expect("set");
        rtc.set_datetime(DateTime { year: 2000, month: 1, day: 2, weekday: 0, hour: 0, minute: 0, second: 0 })
            .expect("set sunday");
        let bad = DateTime { year: 2100, month: 1, day: 1, weekday: 5, hour: 0, minute: 0, second: 0 };
        assert_eq!(rtc.set_datetime(bad), Err(Bq32000Error::InvalidArgument));
        assert_eq!(rtc.set_datetime(DateTime { year: 2026, weekday: 7, ..bad }), Err(Bq32000Error::InvalidArgument));
        i2c.done();
    }

    #[test]
    fn oscillator_and_century_bits() {
        let mut t = init();
        t.push(I2cTransaction::write_read(ADDR, vec![REG_MINUTES], vec![0xB7]));
        t.extend(rmw(REG_MINUTES, 0xB7, 0x37));
        t.extend(rmw(REG_SECONDS, 0x42, 0xC2));
        t.extend(rmw(REG_SECONDS, 0xC2, 0x42));
        t.extend(rmw(REG_CENT_HOURS, 0x23, 0xE3));
        t.push(I2cTransaction::write_read(ADDR, vec![REG_CENT_HOURS], vec![0xE3]));
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Bq32000Full::new(i2c.clone(), ADDR).expect("init");
        assert!(rtc.oscillator_failed().unwrap());
        rtc.clear_oscillator_fail().unwrap();
        rtc.stop_oscillator().unwrap();
        rtc.start_oscillator().unwrap();
        rtc.set_century(true, 1).unwrap();
        assert_eq!(rtc.get_century().unwrap(), (true, 1));
        i2c.done();
    }

    #[test]
    fn calibration_encoding() {
        assert_eq!(ppm_to_calibration(12.2), Some(0x06));
        assert_eq!(ppm_to_calibration(-20.0), Some(0x25));
        assert_eq!(ppm_to_calibration(63.0), Some(0x1F));
        assert_eq!(ppm_to_calibration(-126.0), Some(0x3F));
        assert_eq!(ppm_to_calibration(-1.0), Some(0x00));
        assert_eq!(ppm_to_calibration(64.0), None);
        assert_eq!(ppm_to_calibration(-127.0), None);
        assert!((calibration_to_ppm(0x1E) - 61.035).abs() < 0.001);
        assert!((calibration_to_ppm(0x3F) + 126.139).abs() < 0.001);
        assert_eq!(calibration_to_ppm(0xC0), 0.0);

        let mut t = init();
        t.extend(rmw(REG_CAL_CFG1, 0x80, 0xA5));
        t.push(I2cTransaction::write_read(ADDR, vec![REG_CAL_CFG1], vec![0xA5]));
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Bq32000Full::new(i2c.clone(), ADDR).expect("init");
        rtc.set_calibration(-20.0).unwrap();
        assert!((rtc.get_calibration().unwrap() + 20.345).abs() < 0.001);
        assert_eq!(rtc.set_calibration(100.0), Err(Bq32000Error::InvalidArgument));
        i2c.done();
    }

    #[test]
    fn irq_and_calibration_output() {
        let mut t = init();
        t.extend(rmw(REG_CAL_CFG1, 0xC5, 0x05));
        t.extend(rmw(REG_CAL_CFG1, 0x05, 0x85));
        t.extend([
            I2cTransaction::write(ADDR, vec![REG_SF_KEY1, 0x5E]),
            I2cTransaction::write(ADDR, vec![REG_SF_KEY2, 0xC7]),
            I2cTransaction::write(ADDR, vec![REG_SFR, 0x01]),
        ]);
        t.extend(rmw(REG_CAL_CFG1, 0x85, 0xC5));
        t.extend([
            I2cTransaction::write(ADDR, vec![REG_SF_KEY1, 0x5E]),
            I2cTransaction::write(ADDR, vec![REG_SF_KEY2, 0xC7]),
            I2cTransaction::write(ADDR, vec![REG_SFR, 0x00]),
        ]);
        t.extend(rmw(REG_CAL_CFG1, 0xC5, 0xC5));
        t.extend(rmw(REG_CAL_CFG1, 0xC5, 0x85));
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Bq32000Full::new(i2c.clone(), ADDR).expect("init");
        rtc.set_irq(false).unwrap();
        rtc.set_irq(true).unwrap();
        rtc.set_calibration_output(CalibrationOutput::Hz1).unwrap();
        rtc.set_calibration_output(CalibrationOutput::Hz512).unwrap();
        rtc.set_calibration_output(CalibrationOutput::Off).unwrap();
        i2c.done();
    }

    #[test]
    fn trickle_charger_and_raw_access() {
        let mut t = init();
        t.extend(rmw(REG_CFG2, 0xAA, 0xA5));
        t.extend(rmw(REG_TCH2, 0x90, 0xB0));
        t.extend(rmw(REG_CFG2, 0xA5, 0xE5));
        t.extend(rmw(REG_TCH2, 0xB0, 0xB0));
        t.extend(rmw(REG_CFG2, 0xE5, 0xAA));
        t.extend(rmw(REG_TCH2, 0xB0, 0x90));
        t.extend(rmw(REG_TCH2, 0x90, 0xB0));
        t.extend(rmw(REG_CFG2, 0xAA, 0xA0));
        t.push(I2cTransaction::write(ADDR, vec![REG_CAL_CFG1, 0x5A]));
        t.push(I2cTransaction::write_read(ADDR, vec![REG_CAL_CFG1], vec![0x5A]));
        let mut i2c = I2cMock::new(&t);
        let mut rtc = Bq32000Full::new(i2c.clone(), ADDR).expect("init");
        rtc.enable_trickle_charge(false).unwrap();
        rtc.enable_trickle_charge(true).unwrap();
        rtc.disable_trickle_charge().unwrap();
        rtc.write_register(0x08, 0xFF).unwrap();
        rtc.write_register(0x09, 0x00).unwrap();
        rtc.write_register(0x07, 0x5A).unwrap();
        assert_eq!(rtc.read_register(0x07).unwrap(), 0x5A);
        assert_eq!(rtc.read_register(0x0A), Err(Bq32000Error::InvalidArgument));
        assert_eq!(rtc.write_register(0x22, 1), Err(Bq32000Error::InvalidArgument));
        i2c.done();
    }
}
