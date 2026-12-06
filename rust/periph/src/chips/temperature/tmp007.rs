//! TMP007 — contactless infrared thermopile temperature sensor (Texas Instruments).
//!
//! Measures the thermopile voltage and its own die temperature and computes
//! the object temperature on chip with factory calibration coefficients.
//! Object and die temperature are 14-bit values with 0.03125 °C/LSB (range
//! ±256 °C), the conversion rate/averaging is selectable (0.26–4 s per
//! result) and four temperature limits drive the open-drain, active-low
//! `ALERT` pin. Eight addresses (`0x40`–`0x47`) via `ADR1`/`ADR0`.
//!
//! All registers are 16-bit big-endian words behind a 1-byte pointer — see
//! `specs/temperature/tmp007.md`.
//!
//! ## Interrupts
//!
//! Rust exposes only [`Tmp007Full::poll_interrupt`] plus the `STATUS_MASK`
//! helpers (no callback subscription — polling is always caller-managed in
//! this crate's `no_std` Rust drivers). Wire it into an ISR on the `ALERT`
//! pin (falling edge) or a polling loop.

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

use crate::connection::register;

const REG_SENSOR_VOLTAGE: u8 = 0x00;
const REG_TDIE: u8 = 0x01;
const REG_CONFIG: u8 = 0x02;
const REG_TOBJ: u8 = 0x03;
const REG_STATUS: u8 = 0x04;
const REG_STATUS_MASK: u8 = 0x05;
const REG_TOBJ_HIGH: u8 = 0x06;
const REG_TOBJ_LOW: u8 = 0x07;
const REG_TDIE_HIGH: u8 = 0x08;
const REG_TDIE_LOW: u8 = 0x09;
const REG_DEVICE_ID: u8 = 0x1F;

const DEVICE_ID: u16 = 0x0078;
const TEMP_LSB: f32 = 0.03125;
const VOLTAGE_LSB: f32 = 156.25e-9;
const LIMIT_LSB: f32 = 0.5;

const CONFIG_RST: u16 = 0x8000;
const CONFIG_MOD: u16 = 0x1000;
const CONFIG_CR_SHIFT: u16 = 9;
const CONFIG_CR_MASK: u16 = 0x0E00;
const CONFIG_TC: u16 = 0x0040;
const CONFIG_COMP: u16 = 0x0020;

const STATUS_CRTF: u16 = 0x4000;
const STATUS_ALRTEN: u16 = 0x8000;
const SOURCE_MASK: u16 = 0x7F00;

/// Seconds per result for `CR` = 0..7.
const CONVERSION_TIMES: [f32; 8] = [0.26, 0.51, 1.01, 2.01, 4.01, 1.0, 4.0, 4.0];

/// Default 7-bit I²C address (`ADR1` = `ADR0` = GND). Valid range `0x40`–`0x47`.
pub const TMP007_I2C_ADDRESS: u8 = 0x40;
/// Interrupt source: conversion ready (`CRTF`).
pub const TMP007_SOURCE_CONVERSION_READY: u16 = 0x4000;
/// Interrupt source: object temperature above the high limit (`OHF`).
pub const TMP007_SOURCE_OBJECT_HIGH: u16 = 0x2000;
/// Interrupt source: object temperature below the low limit (`OLF`, interrupt mode only).
pub const TMP007_SOURCE_OBJECT_LOW: u16 = 0x1000;
/// Interrupt source: die temperature above the high limit (`LHF`).
pub const TMP007_SOURCE_DIE_HIGH: u16 = 0x0800;
/// Interrupt source: die temperature below the low limit (`LLF`, interrupt mode only).
pub const TMP007_SOURCE_DIE_LOW: u16 = 0x0400;
/// Interrupt source: data invalid (`nDVF`).
pub const TMP007_SOURCE_DATA_INVALID: u16 = 0x0200;
/// Interrupt source: memory corrupt (`MCRPT`).
pub const TMP007_SOURCE_MEMORY_CORRUPT: u16 = 0x0100;

/// Errors from the TMP007 driver's checked operations.
#[derive(Debug)]
pub enum Tmp007Error<E> {
    /// The underlying I²C bus returned an error.
    Bus(E),
    /// `DEVICE_ID` did not read `0x0078`.
    WrongDevice,
    /// The object temperature is flagged invalid (`nDV`).
    DataInvalid,
    /// An argument outside the supported set (rate, interrupt source).
    InvalidArgument,
}

impl<E> From<E> for Tmp007Error<E> {
    fn from(e: E) -> Self {
        Tmp007Error::Bus(e)
    }
}

/// Calibration coefficients of the on-chip math engine.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Tmp007Coefficients {
    /// Sensitivity coefficient `S0`.
    pub s0: f32,
    /// `A1` coefficient.
    pub a1: f32,
    /// `A2` coefficient.
    pub a2: f32,
    /// `B0` coefficient.
    pub b0: f32,
    /// `B1` coefficient.
    pub b1: f32,
    /// `B2` coefficient.
    pub b2: f32,
    /// `C2` coefficient.
    pub c2: f32,
    /// Transient correction coefficient `TC0`.
    pub tc0: f32,
    /// Transient correction coefficient `TC1`.
    pub tc1: f32,
}

/// Index of one calibration coefficient for [`Tmp007Full::set_coefficient`].
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Tmp007Coefficient {
    /// `S0` (`0x0A`).
    S0,
    /// `A1` (`0x0B`).
    A1,
    /// `A2` (`0x0C`).
    A2,
    /// `B0` (`0x0D`).
    B0,
    /// `B1` (`0x0E`).
    B1,
    /// `B2` (`0x0F`).
    B2,
    /// `C2` (`0x10`, 12 bit in bits 15:4).
    C2,
    /// `TC0` (`0x11`).
    Tc0,
    /// `TC1` (`0x12`).
    Tc1,
}

// (register, LSB, signed, shift, bits) in `Tmp007Coefficient` order.
const COEFFICIENTS: [(u8, f32, bool, u32, u32); 9] = [
    (0x0A, 4.5475e-18, false, 0, 16),
    (0x0B, 3.815e-06, true, 0, 16),
    (0x0C, 5.96e-08, true, 0, 16),
    (0x0D, 1.5625e-07, true, 0, 16),
    (0x0E, 6.1035e-10, true, 0, 16),
    (0x0F, 9.5367e-12, true, 0, 16),
    (0x10, 4.768e-02, true, 4, 12),
    (0x11, 5e-06, true, 0, 16),
    (0x12, 3.125e-02, true, 0, 16),
];

fn signed(value: u16, bits: u32) -> i16 {
    let sign = 1u16 << (bits - 1);
    ((value ^ sign) as i32 - sign as i32) as i16
}

/// Limit word for a temperature: rounded to 0.5 °C, clamped to −256…+255.5 °C,
/// 10 bits in bits 15:6.
fn encode_limit(celsius: f32) -> u16 {
    let c = celsius.clamp(-256.0, 255.5);
    let steps = c / LIMIT_LSB;
    let counts = if steps >= 0.0 { (steps + 0.5) as i32 } else { -((-steps + 0.5) as i32) };
    ((counts & 0x3FF) << 6) as u16
}

/// TMP007 — minimal interface: object and die temperature.
pub struct Tmp007Minimal<I2C, D> {
    i2c: I2C,
    addr: u8,
    delay: D,
    ready: bool,
}

impl<I2C: I2c, D: DelayNs> Tmp007Minimal<I2C, D> {
    /// Construct the driver and check the device ID (`0x0078`); the power-on
    /// configuration is kept. `addr` is `0x40`–`0x47`; `delay` times the wait
    /// for the first conversion.
    pub fn new(i2c: I2C, addr: u8, delay: D) -> Result<Self, Tmp007Error<I2C::Error>> {
        let mut s = Self { i2c, addr, delay, ready: false };
        if s.read_word(REG_DEVICE_ID)? != DEVICE_ID {
            return Err(Tmp007Error::WrongDevice);
        }
        Ok(s)
    }

    fn read_word(&mut self, reg: u8) -> Result<u16, I2C::Error> {
        let mut buf = [0u8; 2];
        register::read_register(&mut self.i2c, self.addr, reg.into(), 1, &mut buf)?;
        Ok(((buf[0] as u16) << 8) | buf[1] as u16)
    }

    fn write_word(&mut self, reg: u8, value: u16) -> Result<(), I2C::Error> {
        register::write_register(&mut self.i2c, self.addr, reg.into(), 1, &[(value >> 8) as u8, value as u8])
    }

    // After power-up, reset or a CONFIG write the first result appears after
    // one conversion time; STATUS[CRTF] flags it. Gives up after 4.5 s.
    fn wait_ready(&mut self) -> Result<(), I2C::Error> {
        if self.ready {
            return Ok(());
        }
        for _ in 0..450 {
            if self.read_word(REG_STATUS)? & STATUS_CRTF != 0 {
                break;
            }
            self.delay.delay_ms(10);
        }
        self.ready = true;
        Ok(())
    }

    /// Read the object temperature in °C (0.03125 °C resolution); waits for
    /// the first conversion on the first call. Fails with
    /// [`Tmp007Error::DataInvalid`] when the chip flags the result invalid.
    pub fn object_temperature(&mut self) -> Result<f32, Tmp007Error<I2C::Error>> {
        self.wait_ready()?;
        let word = self.read_word(REG_TOBJ)?;
        if word & 0x0001 != 0 {
            return Err(Tmp007Error::DataInvalid);
        }
        Ok((signed(word, 16) >> 2) as f32 * TEMP_LSB)
    }

    /// Read the die (sensor package) temperature in °C (0.03125 °C resolution).
    pub fn die_temperature(&mut self) -> Result<f32, I2C::Error> {
        self.wait_ready()?;
        Ok((signed(self.read_word(REG_TDIE)?, 16) >> 2) as f32 * TEMP_LSB)
    }

    /// Consume the driver and return the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.i2c
    }
}

/// TMP007 — full interface: extends [`Tmp007Minimal`] with the conversion
/// rate, transient correction, power-down and reset, raw counts, thermopile
/// voltage, status flags, the four temperature limits, the alert mode, the
/// (volatile) calibration coefficients and the `STATUS_MASK` interrupt
/// helpers.
///
/// Every configuration change is a read-modify-write on the chip's `CONFIG`
/// or `STATUS_MASK` register. The nonvolatile memory store command is
/// deliberately not supported.
pub struct Tmp007Full<I2C, D> {
    inner: Tmp007Minimal<I2C, D>,
}

impl<I2C: I2c, D: DelayNs> Tmp007Full<I2C, D> {
    /// Construct the driver and check the device ID (`0x0078`).
    pub fn new(i2c: I2C, addr: u8, delay: D) -> Result<Self, Tmp007Error<I2C::Error>> {
        Ok(Self { inner: Tmp007Minimal::new(i2c, addr, delay)? })
    }

    /// Read the object temperature in °C. Delegates to [`Tmp007Minimal::object_temperature`].
    pub fn object_temperature(&mut self) -> Result<f32, Tmp007Error<I2C::Error>> {
        self.inner.object_temperature()
    }

    /// Read the die temperature in °C. Delegates to [`Tmp007Minimal::die_temperature`].
    pub fn die_temperature(&mut self) -> Result<f32, I2C::Error> {
        self.inner.die_temperature()
    }

    fn update_config(&mut self, clear: u16, set: u16) -> Result<(), I2C::Error> {
        let value = (self.inner.read_word(REG_CONFIG)? & !(clear | CONFIG_RST)) | set;
        self.inner.write_word(REG_CONFIG, value)?;
        self.inner.ready = false; // a CONFIG write restarts the conversion
        Ok(())
    }

    /// Set the conversion rate / averaging (`CR`, 0..7) and restart the
    /// conversion: 0 = 1 average 0.26 s, 1 = 2 averages 0.51 s, 2 = 4 averages
    /// 1.01 s (default), 3 = 8 averages 2.01 s, 4 = 16 averages 4.01 s,
    /// 5 = 1 average per 1 s, 6 = 2 averages per 4 s, 7 = 4 averages per 4 s.
    pub fn set_conversion_rate(&mut self, rate: u8) -> Result<(), Tmp007Error<I2C::Error>> {
        if rate > 7 {
            return Err(Tmp007Error::InvalidArgument);
        }
        self.update_config(CONFIG_CR_MASK, (rate as u16) << CONFIG_CR_SHIFT)?;
        Ok(())
    }

    /// Seconds per result for the configured conversion rate (reads `CONFIG`):
    /// 0.26 / 0.51 / 1.01 / 2.01 / 4.01 / 1.0 / 4.0 / 4.0.
    pub fn conversion_time(&mut self) -> Result<f32, I2C::Error> {
        let cr = (self.inner.read_word(REG_CONFIG)? & CONFIG_CR_MASK) >> CONFIG_CR_SHIFT;
        Ok(CONVERSION_TIMES[cr as usize])
    }

    /// Enable or disable the transient correction and output filter (`TC`).
    pub fn set_transient_correction(&mut self, enable: bool) -> Result<(), I2C::Error> {
        self.update_config(CONFIG_TC, if enable { CONFIG_TC } else { 0 })
    }

    /// Enter power-down (`MOD` = 0); the registers keep their values.
    pub fn power_down(&mut self) -> Result<(), I2C::Error> {
        self.update_config(CONFIG_MOD, 0)
    }

    /// Resume conversions (`MOD` = 1); the first result follows after one conversion time.
    pub fn power_up(&mut self) -> Result<(), I2C::Error> {
        self.update_config(0, CONFIG_MOD)
    }

    /// Software reset (`RST`): restores the power-on registers, waits 50 ms and
    /// re-checks the device ID.
    pub fn reset(&mut self) -> Result<(), Tmp007Error<I2C::Error>> {
        self.inner.write_word(REG_CONFIG, CONFIG_RST)?;
        self.inner.delay.delay_ms(50);
        self.inner.ready = false;
        if self.inner.read_word(REG_DEVICE_ID)? != DEVICE_ID {
            return Err(Tmp007Error::WrongDevice);
        }
        Ok(())
    }

    /// Read the thermopile voltage in V (156.25 nV/LSB, ±5.12 mV).
    pub fn sensor_voltage(&mut self) -> Result<f32, I2C::Error> {
        Ok(signed(self.inner.read_word(REG_SENSOR_VOLTAGE)?, 16) as f32 * VOLTAGE_LSB)
    }

    /// Read the raw object temperature count (signed 14 bit, 0.03125 °C/LSB).
    pub fn object_temperature_raw(&mut self) -> Result<i16, I2C::Error> {
        Ok(signed(self.inner.read_word(REG_TOBJ)?, 16) >> 2)
    }

    /// Read the raw die temperature count (signed 14 bit, 0.03125 °C/LSB).
    pub fn die_temperature_raw(&mut self) -> Result<i16, I2C::Error> {
        Ok(signed(self.inner.read_word(REG_TDIE)?, 16) >> 2)
    }

    /// `true` if a conversion finished (`CRTF`); reading `STATUS` clears it.
    pub fn data_ready(&mut self) -> Result<bool, I2C::Error> {
        Ok(self.inner.read_word(REG_STATUS)? & STATUS_CRTF != 0)
    }

    /// `true` if the object temperature is valid (`TOBJ` bit 0, `nDV` = 0).
    pub fn data_valid(&mut self) -> Result<bool, I2C::Error> {
        Ok(self.inner.read_word(REG_TOBJ)? & 0x0001 == 0)
    }

    /// Read the `STATUS` register (clears latched interrupt-mode flags).
    pub fn read_status(&mut self) -> Result<u16, I2C::Error> {
        self.inner.read_word(REG_STATUS)
    }

    fn get_limit(&mut self, reg: u8) -> Result<f32, I2C::Error> {
        Ok((signed(self.inner.read_word(reg)?, 16) >> 6) as f32 * LIMIT_LSB)
    }

    /// Set the object temperature limits in °C (rounded to 0.5 °C, clamped to −256…+255.5 °C).
    pub fn set_object_limits(&mut self, low: f32, high: f32) -> Result<(), I2C::Error> {
        self.inner.write_word(REG_TOBJ_LOW, encode_limit(low))?;
        self.inner.write_word(REG_TOBJ_HIGH, encode_limit(high))
    }

    /// Read the object temperature limits as `(low, high)` in °C.
    pub fn get_object_limits(&mut self) -> Result<(f32, f32), I2C::Error> {
        Ok((self.get_limit(REG_TOBJ_LOW)?, self.get_limit(REG_TOBJ_HIGH)?))
    }

    /// Set the die temperature limits in °C (rounded to 0.5 °C, clamped to −256…+255.5 °C).
    pub fn set_die_limits(&mut self, low: f32, high: f32) -> Result<(), I2C::Error> {
        self.inner.write_word(REG_TDIE_LOW, encode_limit(low))?;
        self.inner.write_word(REG_TDIE_HIGH, encode_limit(high))
    }

    /// Read the die temperature limits as `(low, high)` in °C.
    pub fn get_die_limits(&mut self) -> Result<(f32, f32), I2C::Error> {
        Ok((self.get_limit(REG_TDIE_LOW)?, self.get_limit(REG_TDIE_HIGH)?))
    }

    /// Select the alert mode (`INT/COMP`): `true` = comparator, `false` = interrupt (latched flags).
    pub fn set_alert_mode(&mut self, comparator: bool) -> Result<(), I2C::Error> {
        self.update_config(CONFIG_COMP, if comparator { CONFIG_COMP } else { 0 })
    }

    /// Read the device ID register (`0x0078`).
    pub fn device_id(&mut self) -> Result<u16, I2C::Error> {
        self.inner.read_word(REG_DEVICE_ID)
    }

    /// Read the calibration coefficients.
    pub fn get_coefficients(&mut self) -> Result<Tmp007Coefficients, I2C::Error> {
        let mut v = [0f32; 9];
        for (i, &(reg, lsb, is_signed, shift, bits)) in COEFFICIENTS.iter().enumerate() {
            let word = self.inner.read_word(reg)? >> shift;
            let counts = if is_signed { signed(word, bits) as i32 } else { word as i32 };
            v[i] = counts as f32 * lsb;
        }
        Ok(Tmp007Coefficients {
            s0: v[0], a1: v[1], a2: v[2], b0: v[3], b1: v[4], b2: v[5], c2: v[6], tc0: v[7], tc1: v[8],
        })
    }

    /// Write one calibration coefficient to its volatile register (lost at
    /// reset; the nonvolatile store command is deliberately not supported).
    pub fn set_coefficient(&mut self, which: Tmp007Coefficient, value: f32) -> Result<(), I2C::Error> {
        let (reg, lsb, is_signed, shift, bits) = COEFFICIENTS[which as usize];
        let steps = value / lsb;
        let counts = if steps >= 0.0 { (steps + 0.5) as i64 } else { -((-steps + 0.5) as i64) };
        let (lo, hi) = if is_signed {
            (-(1i64 << (bits - 1)), (1i64 << (bits - 1)) - 1)
        } else {
            (0, (1i64 << bits) - 1)
        };
        let counts = counts.clamp(lo, hi);
        let word = (((counts as u32) & ((1u32 << bits) - 1)) << shift) as u16;
        self.inner.write_word(reg, word)
    }

    /// Write all nine calibration coefficients to the volatile registers.
    pub fn set_coefficients(&mut self, c: &Tmp007Coefficients) -> Result<(), I2C::Error> {
        self.set_coefficient(Tmp007Coefficient::S0, c.s0)?;
        self.set_coefficient(Tmp007Coefficient::A1, c.a1)?;
        self.set_coefficient(Tmp007Coefficient::A2, c.a2)?;
        self.set_coefficient(Tmp007Coefficient::B0, c.b0)?;
        self.set_coefficient(Tmp007Coefficient::B1, c.b1)?;
        self.set_coefficient(Tmp007Coefficient::B2, c.b2)?;
        self.set_coefficient(Tmp007Coefficient::C2, c.c2)?;
        self.set_coefficient(Tmp007Coefficient::Tc0, c.tc0)?;
        self.set_coefficient(Tmp007Coefficient::Tc1, c.tc1)
    }

    /// Enable interrupt sources (`TMP007_SOURCE_*`, bit-or) in `STATUS_MASK` and the `ALERT` pin (`ALRTEN`).
    pub fn enable_interrupt(&mut self, source: u16) -> Result<(), Tmp007Error<I2C::Error>> {
        if source == 0 || source & !SOURCE_MASK != 0 {
            return Err(Tmp007Error::InvalidArgument);
        }
        let mask = self.inner.read_word(REG_STATUS_MASK)?;
        self.inner.write_word(REG_STATUS_MASK, mask | STATUS_ALRTEN | source)?;
        Ok(())
    }

    /// Disable interrupt sources (`TMP007_SOURCE_*`, bit-or) in `STATUS_MASK`.
    pub fn disable_interrupt(&mut self, source: u16) -> Result<(), Tmp007Error<I2C::Error>> {
        if source == 0 || source & !SOURCE_MASK != 0 {
            return Err(Tmp007Error::InvalidArgument);
        }
        let mask = self.inner.read_word(REG_STATUS_MASK)?;
        self.inner.write_word(REG_STATUS_MASK, mask & !source)?;
        Ok(())
    }

    /// Read `STATUS` (clears latched interrupt-mode flags); test the result against `TMP007_SOURCE_*`.
    pub fn poll_interrupt(&mut self) -> Result<u16, I2C::Error> {
        self.inner.read_word(REG_STATUS)
    }

    /// Consume the driver and return the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.inner.release()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as I2cTransaction};

    const ADDR: u8 = 0x40;

    fn rd(reg: u8, value: u16) -> I2cTransaction {
        I2cTransaction::write_read(ADDR, vec![reg], vec![(value >> 8) as u8, value as u8])
    }

    fn wr(reg: u8, value: u16) -> I2cTransaction {
        I2cTransaction::write(ADDR, vec![reg, (value >> 8) as u8, value as u8])
    }

    fn id() -> I2cTransaction {
        rd(REG_DEVICE_ID, DEVICE_ID)
    }

    fn ready() -> I2cTransaction {
        rd(REG_STATUS, 0x4000)
    }

    #[test]
    fn minimal_checks_device_id_and_decodes_temperatures() {
        let cases: [(u16, f32); 5] =
            [(0x0C80, 25.0), (0x3200, 100.0), (0xE000, -64.0), (0xFFFC, -0.03125), (0x0004, 0.03125)];
        let mut t = vec![id(), ready()];
        for &(w, _) in cases.iter() {
            t.push(rd(REG_TOBJ, w));
        }
        t.push(rd(REG_TDIE, 0x0C80));
        t.push(rd(REG_TDIE, 0xF300));
        let mut i2c = I2cMock::new(&t);
        let mut s = Tmp007Minimal::new(i2c.clone(), ADDR, NoopDelay).unwrap();
        for &(_, c) in cases.iter() {
            assert_eq!(s.object_temperature().unwrap(), c);
        }
        assert_eq!(s.die_temperature().unwrap(), 25.0);
        assert_eq!(s.die_temperature().unwrap(), -26.0);
        i2c.done();
    }

    #[test]
    fn minimal_rejects_wrong_device_and_invalid_data() {
        let mut i2c = I2cMock::new(&[rd(REG_DEVICE_ID, 0x0000)]);
        assert!(matches!(Tmp007Minimal::new(i2c.clone(), ADDR, NoopDelay), Err(Tmp007Error::WrongDevice)));
        i2c.done();

        let mut i2c = I2cMock::new(&[id(), ready(), rd(REG_TOBJ, 0x3201)]);
        let mut s = Tmp007Minimal::new(i2c.clone(), ADDR, NoopDelay).unwrap();
        assert!(matches!(s.object_temperature(), Err(Tmp007Error::DataInvalid)));
        i2c.done();
    }

    #[test]
    fn full_raw_voltage_and_flags() {
        let t = [
            id(),
            rd(REG_TOBJ, 0x3200),
            rd(REG_TDIE, 0x1900),
            rd(REG_SENSOR_VOLTAGE, 0x0100),
            rd(REG_SENSOR_VOLTAGE, 0xFF00),
            rd(REG_TOBJ, 0x3200),
            rd(REG_TOBJ, 0x3201),
            rd(REG_STATUS, 0x4000),
            rd(REG_STATUS, 0x0000),
            rd(REG_STATUS, 0xE200),
            rd(REG_DEVICE_ID, DEVICE_ID),
        ];
        let mut i2c = I2cMock::new(&t);
        let mut s = Tmp007Full::new(i2c.clone(), ADDR, NoopDelay).unwrap();
        assert_eq!(s.object_temperature_raw().unwrap(), 0x0C80);
        assert_eq!(s.die_temperature_raw().unwrap(), 0x0640);
        assert!((s.sensor_voltage().unwrap() - 256.0 * 156.25e-9).abs() < 1e-12);
        assert!((s.sensor_voltage().unwrap() + 256.0 * 156.25e-9).abs() < 1e-12);
        assert!(s.data_valid().unwrap());
        assert!(!s.data_valid().unwrap());
        assert!(s.data_ready().unwrap());
        assert!(!s.data_ready().unwrap());
        assert_eq!(s.read_status().unwrap(), 0xE200);
        assert_eq!(s.device_id().unwrap(), 0x0078);
        i2c.done();
    }

    #[test]
    fn config_read_modify_write() {
        let t = [
            id(),
            rd(REG_CONFIG, 0x1140), wr(REG_CONFIG, 0x1140 | (3 << 9)),
            rd(REG_CONFIG, 0x1140 | (3 << 9)),
            rd(REG_CONFIG, 0x1140 | (3 << 9)), wr(REG_CONFIG, 0x1140 | (7 << 9)),
            rd(REG_CONFIG, 0x1140 | (7 << 9)),
            rd(REG_CONFIG, 0x1140), wr(REG_CONFIG, 0x1100),
            rd(REG_CONFIG, 0x1100), wr(REG_CONFIG, 0x1140),
            rd(REG_CONFIG, 0x1140), wr(REG_CONFIG, 0x1160),
            rd(REG_CONFIG, 0x1160), wr(REG_CONFIG, 0x1140),
            rd(REG_CONFIG, 0x1140), wr(REG_CONFIG, 0x0140),
            rd(REG_CONFIG, 0x0140), wr(REG_CONFIG, 0x1140),
        ];
        let mut i2c = I2cMock::new(&t);
        let mut s = Tmp007Full::new(i2c.clone(), ADDR, NoopDelay).unwrap();
        s.set_conversion_rate(3).unwrap();
        assert_eq!(s.conversion_time().unwrap(), 2.01);
        s.set_conversion_rate(7).unwrap();
        assert_eq!(s.conversion_time().unwrap(), 4.0);
        assert!(matches!(s.set_conversion_rate(8), Err(Tmp007Error::InvalidArgument)));
        s.set_transient_correction(false).unwrap();
        s.set_transient_correction(true).unwrap();
        s.set_alert_mode(true).unwrap();
        s.set_alert_mode(false).unwrap();
        s.power_down().unwrap();
        s.power_up().unwrap();
        i2c.done();
    }

    #[test]
    fn reset_writes_rst_and_rechecks_id() {
        let t = [id(), wr(REG_CONFIG, 0x8000), id()];
        let mut i2c = I2cMock::new(&t);
        let mut s = Tmp007Full::new(i2c.clone(), ADDR, NoopDelay).unwrap();
        s.reset().unwrap();
        i2c.done();
    }

    #[test]
    fn limits_encode_and_decode() {
        let t = [
            id(),
            wr(REG_TOBJ_LOW, 40 << 6), wr(REG_TOBJ_HIGH, 80 << 6),
            rd(REG_TOBJ_LOW, 40 << 6), rd(REG_TOBJ_HIGH, 80 << 6),
            wr(REG_TDIE_LOW, (((-20i32) & 0x3FF) << 6) as u16), wr(REG_TDIE_HIGH, 171 << 6),
            rd(REG_TDIE_LOW, (((-20i32) & 0x3FF) << 6) as u16), rd(REG_TDIE_HIGH, 171 << 6),
            wr(REG_TOBJ_LOW, 0x8000), wr(REG_TOBJ_HIGH, 0x7FC0),
            rd(REG_TOBJ_LOW, 0x8000), rd(REG_TOBJ_HIGH, 0x7FC0),
        ];
        let mut i2c = I2cMock::new(&t);
        let mut s = Tmp007Full::new(i2c.clone(), ADDR, NoopDelay).unwrap();
        s.set_object_limits(20.0, 40.0).unwrap();
        assert_eq!(s.get_object_limits().unwrap(), (20.0, 40.0));
        s.set_die_limits(-10.0, 85.5).unwrap();
        assert_eq!(s.get_die_limits().unwrap(), (-10.0, 85.5));
        s.set_object_limits(-300.0, 300.0).unwrap();
        assert_eq!(s.get_object_limits().unwrap(), (-256.0, 255.5));
        i2c.done();
    }

    #[test]
    fn coefficients_decode_and_encode() {
        let t = [
            id(),
            rd(0x0A, 0x260E), rd(0x0B, 0x0106), rd(0x0C, 0xFF9B), rd(0x0D, 0xFF3A), rd(0x0E, 0xFF71),
            rd(0x0F, 0x0553), rd(0x10, 0xFFF0), rd(0x11, 0x0034), rd(0x12, 0x0000),
            wr(0x0B, 262),
            wr(0x10, 0xFFF0),
        ];
        let mut i2c = I2cMock::new(&t);
        let mut s = Tmp007Full::new(i2c.clone(), ADDR, NoopDelay).unwrap();
        let c = s.get_coefficients().unwrap();
        assert!((c.s0 / 4.5475e-18 - 0x260E as f32).abs() < 1.0);
        assert!((c.a2 / 5.96e-08 + 101.0).abs() < 0.01);
        assert!((c.b0 / 1.5625e-07 + 198.0).abs() < 0.01);
        assert!((c.c2 + 4.768e-02).abs() < 1e-6);
        assert!((c.tc0 / 5e-06 - 52.0).abs() < 0.01);
        s.set_coefficient(Tmp007Coefficient::A1, 0.001).unwrap();
        s.set_coefficient(Tmp007Coefficient::C2, -0.0477).unwrap();
        i2c.done();
    }

    #[test]
    fn interrupt_mask_helpers() {
        let t = [
            id(),
            rd(REG_STATUS_MASK, 0x0000), wr(REG_STATUS_MASK, 0xA000),
            rd(REG_STATUS_MASK, 0xA000), wr(REG_STATUS_MASK, 0xB200),
            rd(REG_STATUS_MASK, 0xB200), wr(REG_STATUS_MASK, 0x9200),
            rd(REG_STATUS, 0xA000),
        ];
        let mut i2c = I2cMock::new(&t);
        let mut s = Tmp007Full::new(i2c.clone(), ADDR, NoopDelay).unwrap();
        s.enable_interrupt(TMP007_SOURCE_OBJECT_HIGH).unwrap();
        s.enable_interrupt(TMP007_SOURCE_OBJECT_LOW | TMP007_SOURCE_DATA_INVALID).unwrap();
        s.disable_interrupt(TMP007_SOURCE_OBJECT_HIGH).unwrap();
        assert!(matches!(s.enable_interrupt(0), Err(Tmp007Error::InvalidArgument)));
        assert!(matches!(s.enable_interrupt(0x0001), Err(Tmp007Error::InvalidArgument)));
        assert!(matches!(s.enable_interrupt(0x8000), Err(Tmp007Error::InvalidArgument)));
        assert_eq!(s.poll_interrupt().unwrap(), 0xA000);
        i2c.done();
    }
}
