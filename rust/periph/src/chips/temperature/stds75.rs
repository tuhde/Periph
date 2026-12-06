//! STDS75 — digital temperature sensor and thermal watchdog (STMicroelectronics).
//!
//! Selectable 9–12-bit resolution (0.5 °C down to 0.0625 °C, default 9 bit),
//! ±2 °C accuracy (−25…+100 °C), continuous conversion (150 ms at 9 bit up to
//! 1200 ms at 12 bit). The result is compared with the over-temperature limit
//! `TOS` (default 80 °C) and the hysteresis `THYS` (default 75 °C) to drive
//! the open-drain `OS/INT` output. Eight addresses (`0x48`–`0x4F`) via
//! `A2`/`A1`/`A0`. LM75/DS75-compatible.
//!
//! Registers are addressed through a 1-byte pointer; `TEMP`, `THYS` and
//! `TOS` are 16-bit big-endian, `CONF` is one byte — see
//! `specs/temperature/stds75.md`.
//!
//! ## Interrupts
//!
//! Rust exposes only [`Stds75Full::poll_interrupt`] (no callback
//! subscription — polling is always caller-managed in this crate's `no_std`
//! Rust drivers). Wire it into an ISR on the `OS` pin or a polling loop.

use embedded_hal::i2c::I2c;

use crate::connection::register;

const REG_TEMP: u8 = 0x00;
const REG_CONF: u8 = 0x01;
const REG_THYS: u8 = 0x02;
const REG_TOS: u8 = 0x03;

// CONF (0x01) bits.
const CONF_SHUTDOWN: u8 = 0x01;
const CONF_M: u8 = 0x02;
const CONF_POL: u8 = 0x04;
const CONF_FT_SHIFT: u8 = 3;
const CONF_FT_MASK: u8 = 0x18;
const CONF_RC_SHIFT: u8 = 5;
const CONF_RC_MASK: u8 = 0x60;
const CONF_WRITABLE: u8 = 0x7F; // bit 7 reserved, kept 0

const TEMP_LSB: f32 = 1.0 / 256.0;
const LIMIT_LSB: f32 = 0.0625;
const LIMIT_MIN: f32 = -55.0;
const LIMIT_MAX: f32 = 125.0;
const FAULT_TOLERANCES: [u8; 4] = [1, 2, 4, 6];
/// Conversion time (datasheet maximum, seconds) per resolution of 9..12 bit.
const CONVERSION_TIMES: [f32; 4] = [0.15, 0.3, 0.6, 1.2];

/// Default 7-bit I²C address (`A2` = `A1` = `A0` = GND). Valid range `0x48`–`0x4F`.
pub const STDS75_I2C_ADDRESS: u8 = 0x48;

/// Errors from the STDS75 driver's checked operations.
#[derive(Debug)]
pub enum Stds75Error<E> {
    /// The underlying I²C bus returned an error.
    Bus(E),
    /// A fault-tolerance count other than 1, 2, 4 or 6, or a resolution outside 9–12 bit.
    InvalidArgument,
}

impl<E> From<E> for Stds75Error<E> {
    fn from(e: E) -> Self {
        Stds75Error::Bus(e)
    }
}

fn signed(value: u16, bits: u32) -> i16 {
    let sign = 1u16 << (bits - 1);
    ((value ^ sign) as i32 - sign as i32) as i16
}

/// `TOS`/`THYS` word for a temperature: rounded to 0.0625 °C, clamped to
/// −55…+125 °C, 12 bits in bits 15:4.
fn encode_limit(celsius: f32) -> u16 {
    let c = celsius.clamp(LIMIT_MIN, LIMIT_MAX);
    let steps = c / LIMIT_LSB;
    let counts = if steps >= 0.0 { (steps + 0.5) as i32 } else { -((-steps + 0.5) as i32) };
    ((counts & 0xFFF) << 4) as u16
}

/// STDS75 — minimal interface: read the temperature.
pub struct Stds75Minimal<I2C> {
    i2c: I2C,
    addr: u8,
}

impl<I2C: I2c> Stds75Minimal<I2C> {
    /// Construct the driver. Makes no bus access — the power-on default
    /// (9-bit, continuous conversion, comparator mode, active low, fault
    /// tolerance 1, `TOS` 80 °C, `THYS` 75 °C) already serves the primary use case. `addr` is
    /// `0x48`–`0x4F`.
    pub fn new(i2c: I2C, addr: u8) -> Self {
        Self { i2c, addr }
    }

    fn read_word(&mut self, reg: u8) -> Result<u16, I2C::Error> {
        let mut buf = [0u8; 2];
        register::read_register(&mut self.i2c, self.addr, reg.into(), 1, &mut buf)?;
        Ok(((buf[0] as u16) << 8) | buf[1] as u16)
    }

    fn write_word(&mut self, reg: u8, value: u16) -> Result<(), I2C::Error> {
        register::write_register(&mut self.i2c, self.addr, reg.into(), 1, &[(value >> 8) as u8, value as u8])
    }

    fn read_raw(&mut self) -> Result<i16, I2C::Error> {
        Ok(signed(self.read_word(REG_TEMP)?, 16))
    }

    /// Read the temperature in °C (two's-complement `TEMP` word / 256; the LSB
    /// follows the resolution, 0.5 °C at the default 9 bit).
    pub fn read_temperature(&mut self) -> Result<f32, I2C::Error> {
        Ok(self.read_raw()? as f32 * TEMP_LSB)
    }

    /// Consume the driver and return the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.i2c
    }
}

/// STDS75 — full interface: extends [`Stds75Minimal`] with the raw value, the
/// `CONF` register, the resolution, the `TOS`/`THYS` limits, fault tolerance,
/// polarity, thermostat mode, shutdown/wake and the alert model of
/// [`Self::poll_interrupt`].
///
/// Every configuration change is a read-modify-write on a shadow copy of
/// `CONF`, so unrelated bits are preserved.
pub struct Stds75Full<I2C> {
    inner: Stds75Minimal<I2C>,
    conf: u8,
    alert_active: bool,
}

impl<I2C: I2c> Stds75Full<I2C> {
    /// Construct the driver and read `CONF` once to initialise the shadow copy.
    pub fn new(i2c: I2C, addr: u8) -> Result<Self, I2C::Error> {
        let mut s = Self { inner: Stds75Minimal::new(i2c, addr), conf: 0, alert_active: false };
        s.read_config()?;
        Ok(s)
    }

    /// Read the temperature in °C. Delegates to [`Stds75Minimal::read_temperature`].
    pub fn read_temperature(&mut self) -> Result<f32, I2C::Error> {
        self.inner.read_temperature()
    }

    /// Read the raw signed 16-bit register value (`raw / 256` °C).
    pub fn read_raw(&mut self) -> Result<i16, I2C::Error> {
        self.inner.read_raw()
    }

    /// Read the `CONF` register (reset value `0x00`) and refresh the shadow copy.
    pub fn read_config(&mut self) -> Result<u8, I2C::Error> {
        let mut buf = [0u8; 1];
        register::read_register(&mut self.inner.i2c, self.inner.addr, REG_CONF.into(), 1, &mut buf)?;
        self.conf = buf[0] & CONF_WRITABLE;
        Ok(buf[0])
    }

    /// Write the `CONF` register; the reserved bit 7 is forced to 0.
    pub fn write_config(&mut self, value: u8) -> Result<(), I2C::Error> {
        let value = value & CONF_WRITABLE;
        register::write_register(&mut self.inner.i2c, self.inner.addr, REG_CONF.into(), 1, &[value])?;
        self.conf = value;
        Ok(())
    }

    fn update_conf(&mut self, clear: u8, set: u8) -> Result<(), I2C::Error> {
        self.write_config((self.conf & !clear) | set)
    }

    fn get_limit(&mut self, reg: u8) -> Result<f32, I2C::Error> {
        Ok(signed(self.inner.read_word(reg)? >> 4, 12) as f32 * LIMIT_LSB)
    }

    /// Set the over-temperature limit `TOS` (reset 80 °C), rounded
    /// to 0.0625 °C and clamped to −55…+125 °C.
    pub fn set_tos(&mut self, celsius: f32) -> Result<(), I2C::Error> {
        self.inner.write_word(REG_TOS, encode_limit(celsius))
    }

    /// Read the over-temperature limit `TOS` in °C.
    pub fn get_tos(&mut self) -> Result<f32, I2C::Error> {
        self.get_limit(REG_TOS)
    }

    /// Set the hysteresis limit `THYS` (reset 75 °C); same coding as
    /// [`Self::set_tos`].
    pub fn set_thys(&mut self, celsius: f32) -> Result<(), I2C::Error> {
        self.inner.write_word(REG_THYS, encode_limit(celsius))
    }

    /// Read the hysteresis limit `THYS` in °C.
    pub fn get_thys(&mut self) -> Result<f32, I2C::Error> {
        self.get_limit(REG_THYS)
    }

    /// Set the temperature resolution (`RC1:RC0`): 9, 10, 11 or 12 bit (LSB
    /// 0.5 / 0.25 / 0.125 / 0.0625 °C). The conversion time follows the
    /// setting; see [`Self::conversion_time`].
    pub fn set_resolution(&mut self, bits: u8) -> Result<(), Stds75Error<I2C::Error>> {
        if !(9..=12).contains(&bits) {
            return Err(Stds75Error::InvalidArgument);
        }
        self.update_conf(CONF_RC_MASK, (bits - 9) << CONF_RC_SHIFT)?;
        Ok(())
    }

    /// Read the configured resolution in bits (9–12); reads `CONF`.
    pub fn get_resolution(&mut self) -> Result<u8, I2C::Error> {
        Ok(9 + ((self.read_config()? & CONF_RC_MASK) >> CONF_RC_SHIFT))
    }

    /// Conversion time in seconds for the configured resolution (datasheet
    /// maximum: 0.15 / 0.3 / 0.6 / 1.2 s for 9 / 10 / 11 / 12 bit), from the
    /// `CONF` shadow; no bus access.
    pub fn conversion_time(&self) -> f32 {
        CONVERSION_TIMES[((self.conf & CONF_RC_MASK) >> CONF_RC_SHIFT) as usize]
    }

    /// Set the number of consecutive faults (1, 2, 4 or 6 conversions) that
    /// activate `OS/INT` (`FT1:FT0`).
    pub fn set_fault_tolerance(&mut self, count: u8) -> Result<(), Stds75Error<I2C::Error>> {
        let code = FAULT_TOLERANCES.iter().position(|&c| c == count).ok_or(Stds75Error::InvalidArgument)? as u8;
        self.update_conf(CONF_FT_MASK, code << CONF_FT_SHIFT)?;
        Ok(())
    }

    /// Set the `OS/INT` polarity (`POL`): `true` = active high, `false` = active low (default).
    pub fn set_polarity(&mut self, active_high: bool) -> Result<(), I2C::Error> {
        self.update_conf(CONF_POL, if active_high { CONF_POL } else { 0 })
    }

    /// Select the thermostat mode (`M`): `true` = interrupt, `false` = comparator (default).
    pub fn set_thermostat_mode(&mut self, interrupt: bool) -> Result<(), I2C::Error> {
        self.update_conf(CONF_M, if interrupt { CONF_M } else { 0 })
    }

    /// Enter shutdown mode (`SD` = 1); also clears an interrupt-mode alert.
    pub fn shutdown(&mut self) -> Result<(), I2C::Error> {
        self.update_conf(0, CONF_SHUTDOWN)
    }

    /// Return to continuous conversion (`SD` = 0); the first result is available after one conversion time.
    pub fn wake(&mut self) -> Result<(), I2C::Error> {
        self.update_conf(CONF_SHUTDOWN, 0)
    }

    /// `true` if the device is in shutdown mode (reads `CONF` bit 0).
    pub fn is_shutdown(&mut self) -> Result<bool, I2C::Error> {
        Ok(self.read_config()? & CONF_SHUTDOWN != 0)
    }

    /// Read `TEMP` (which also clears an interrupt-mode alert), then
    /// `TOS` and `THYS`, and update the driver's alert model: active when the
    /// temperature exceeds `TOS`, inactive again once it falls to or below
    /// `THYS` (the fault tolerance is not modelled). Returns the modelled state.
    pub fn poll_interrupt(&mut self) -> Result<bool, I2C::Error> {
        let t = self.read_temperature()?;
        if t > self.get_tos()? {
            self.alert_active = true;
        } else if t <= self.get_thys()? {
            self.alert_active = false;
        }
        Ok(self.alert_active)
    }

    /// Consume the driver and return the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.inner.release()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as I2cTransaction};

    const ADDR: u8 = 0x48;

    fn rd(reg: u8, value: u16) -> I2cTransaction {
        I2cTransaction::write_read(ADDR, vec![reg], vec![(value >> 8) as u8, value as u8])
    }

    fn wr(reg: u8, value: u16) -> I2cTransaction {
        I2cTransaction::write(ADDR, vec![reg, (value >> 8) as u8, value as u8])
    }

    fn rd_conf(value: u8) -> I2cTransaction {
        I2cTransaction::write_read(ADDR, vec![REG_CONF], vec![value])
    }

    fn wr_conf(value: u8) -> I2cTransaction {
        I2cTransaction::write(ADDR, vec![REG_CONF, value])
    }

    #[test]
    fn minimal_temperature_decoding() {
        let cases: [(u16, f32); 9] = [
            (0x7D00, 125.0), (0x1900, 25.0), (0x0A20, 10.125), (0x0080, 0.5), (0x0010, 0.0625),
            (0x0000, 0.0), (0xFF80, -0.5), (0xE700, -25.0), (0xC900, -55.0),
        ];
        let t: Vec<_> = cases.iter().map(|&(w, _)| rd(REG_TEMP, w)).collect();
        let mut i2c = I2cMock::new(&t);
        let mut s = Stds75Minimal::new(i2c.clone(), ADDR);
        for &(_, c) in cases.iter() {
            assert_eq!(s.read_temperature().unwrap(), c);
        }
        i2c.done();
    }

    #[test]
    fn minimal_construction_makes_no_bus_access() {
        let mut i2c = I2cMock::new(&[]);
        let _ = Stds75Minimal::new(i2c.clone(), ADDR);
        i2c.done();
    }

    #[test]
    fn full_init_reads_conf_and_raw() {
        let t = [rd_conf(0xFA), rd(REG_TEMP, 0x1900), rd(REG_TEMP, 0xC900), rd_conf(0xFA)];
        let mut i2c = I2cMock::new(&t);
        let mut s = Stds75Full::new(i2c.clone(), ADDR).unwrap();
        assert_eq!(s.read_raw().unwrap(), 0x1900);
        assert_eq!(s.read_raw().unwrap(), -0x3700);
        assert_eq!(s.read_config().unwrap(), 0xFA);
        i2c.done();
    }

    #[test]
    fn conf_read_modify_write_from_shadow() {
        let t = [
            rd_conf(0x00),
            wr_conf(0x18), wr_conf(0x10), wr_conf(0x08), wr_conf(0x00),   // fault tolerance 6, 4, 2, 1
            wr_conf(0x04),                                                // OS active high
            wr_conf(0x06),                                                // interrupt mode
            wr_conf(0x07),                                                // shutdown
            rd_conf(0x07),                                                // is_shutdown
            wr_conf(0x06),                                                // wake
            wr_conf(0x7F),                                                // write_config(0xFF) masked
            rd_conf(0x01), wr_conf(0x03),                                 // shadow refreshed by read
        ];
        let mut i2c = I2cMock::new(&t);
        let mut s = Stds75Full::new(i2c.clone(), ADDR).unwrap();
        for c in [6, 4, 2, 1] {
            s.set_fault_tolerance(c).unwrap_or_else(|_| panic!());
        }
        s.set_polarity(true).unwrap();
        s.set_thermostat_mode(true).unwrap();
        s.shutdown().unwrap();
        assert!(s.is_shutdown().unwrap());
        s.wake().unwrap();
        s.write_config(0xFF).unwrap();
        s.read_config().unwrap();
        s.set_thermostat_mode(true).unwrap();
        i2c.done();
    }

    #[test]
    fn resolution_and_conversion_time() {
        let t = [
            rd_conf(0x00),
            wr_conf(0x20), wr_conf(0x40), wr_conf(0x60), wr_conf(0x00),
            rd_conf(0x60),
        ];
        let mut i2c = I2cMock::new(&t);
        let mut s = Stds75Full::new(i2c.clone(), ADDR).unwrap();
        assert_eq!(s.conversion_time(), 0.15);
        s.set_resolution(10).unwrap();
        assert_eq!(s.conversion_time(), 0.3);
        s.set_resolution(11).unwrap();
        assert_eq!(s.conversion_time(), 0.6);
        s.set_resolution(12).unwrap();
        assert_eq!(s.conversion_time(), 1.2);
        s.set_resolution(9).unwrap();
        assert_eq!(s.get_resolution().unwrap(), 12);
        assert!(matches!(s.set_resolution(8), Err(Stds75Error::InvalidArgument)));
        assert!(matches!(s.set_resolution(13), Err(Stds75Error::InvalidArgument)));
        i2c.done();
    }

    #[test]
    fn invalid_fault_tolerance_makes_no_bus_access() {
        let mut i2c = I2cMock::new(&[rd_conf(0x00)]);
        let mut s = Stds75Full::new(i2c.clone(), ADDR).unwrap();
        assert!(matches!(s.set_fault_tolerance(3), Err(Stds75Error::InvalidArgument)));
        i2c.done();
    }

    #[test]
    fn limits_encoding_and_decoding() {
        let t = [
            rd_conf(0x00),
            wr(REG_TOS, 0x5000), wr(REG_THYS, 0x4B00),
            wr(REG_TOS, 0x1E00), wr(REG_TOS, 0x1E10),                      // 30.03 → 30.0, 30.04 → 30.0625
            wr(REG_THYS, 0xE700), wr(REG_THYS, ((-168i32 & 0xFFF) << 4) as u16),
            wr(REG_TOS, 0x7D00), wr(REG_TOS, 0xC900),                      // clamped
            rd(REG_TOS, 0x5000), rd(REG_THYS, 0xE700), rd(REG_THYS, 0xF580), rd(REG_TOS, 0x500F),
        ];
        let mut i2c = I2cMock::new(&t);
        let mut s = Stds75Full::new(i2c.clone(), ADDR).unwrap();
        s.set_tos(80.0).unwrap();
        s.set_thys(75.0).unwrap();
        s.set_tos(30.03).unwrap();
        s.set_tos(30.04).unwrap();
        s.set_thys(-25.0).unwrap();
        s.set_thys(-10.5).unwrap();
        s.set_tos(500.0).unwrap();
        s.set_tos(-500.0).unwrap();
        assert_eq!(s.get_tos().unwrap(), 80.0);
        assert_eq!(s.get_thys().unwrap(), -25.0);
        assert_eq!(s.get_thys().unwrap(), -10.5);
        assert_eq!(s.get_tos().unwrap(), 80.0);
        i2c.done();
    }

    #[test]
    fn poll_interrupt_models_hysteresis() {
        let temps: [(u16, bool); 6] = [(25, false), (30, false), (31, true), (29, true), (28, false), (29, false)];
        let mut t = vec![rd_conf(0x00)];
        for &(c, _) in temps.iter() {
            t.push(rd(REG_TEMP, c << 8));
            t.push(rd(REG_TOS, 30 << 8));
            if c <= 30 {
                t.push(rd(REG_THYS, 28 << 8));
            }
        }
        let mut i2c = I2cMock::new(&t);
        let mut s = Stds75Full::new(i2c.clone(), ADDR).unwrap();
        for &(_, want) in temps.iter() {
            assert_eq!(s.poll_interrupt().unwrap(), want);
        }
        i2c.done();
    }
}
