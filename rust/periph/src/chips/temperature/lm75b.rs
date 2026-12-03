//! LM75B — digital temperature sensor and thermal watchdog (NXP).
//!
//! Band-gap sensor with an 11-bit delta-sigma ADC: 0.125 °C resolution,
//! ±2 °C accuracy (−25…+100 °C), one conversion every 100 ms. The result is
//! compared with the overtemperature threshold `Tos` (default 80 °C) and the
//! hysteresis `Thyst` (default 75 °C) to drive the open-drain `OS` output.
//! Eight addresses (`0x48`–`0x4F`) via `A2`/`A1`/`A0`. Register-compatible
//! with the LM75.
//!
//! Registers are addressed through a 1-byte pointer; `Temp`, `Thyst` and
//! `Tos` are 16-bit big-endian, `Conf` is one byte — see
//! `specs/temperature/lm75b.md`.
//!
//! ## Interrupts
//!
//! Rust exposes only [`Lm75bFull::poll_interrupt`] (no callback
//! subscription — polling is always caller-managed in this crate's `no_std`
//! Rust drivers). Wire it into an ISR on the `OS` pin or a polling loop.

use embedded_hal::i2c::I2c;

use crate::connection::register;

const REG_TEMP: u8 = 0x00;
const REG_CONF: u8 = 0x01;
const REG_THYST: u8 = 0x02;
const REG_TOS: u8 = 0x03;

// Conf (0x01) bits.
const CONF_SHUTDOWN: u8 = 0x01;
const CONF_OS_COMP_INT: u8 = 0x02;
const CONF_OS_POL: u8 = 0x04;
const CONF_OS_F_QUE_SHIFT: u8 = 3;
const CONF_OS_F_QUE_MASK: u8 = 0x18;
const CONF_WRITABLE: u8 = 0x1F; // bits 7:5 reserved, kept 0

const TEMP_LSB: f32 = 0.125;
const LIMIT_LSB: f32 = 0.5;
const LIMIT_MIN: f32 = -55.0;
const LIMIT_MAX: f32 = 125.0;
const FAULT_QUEUES: [u8; 4] = [1, 2, 4, 6];

/// Default 7-bit I²C address (`A2` = `A1` = `A0` = GND). Valid range `0x48`–`0x4F`.
pub const LM75B_I2C_ADDRESS: u8 = 0x48;

/// Errors from the LM75B driver's checked operations.
#[derive(Debug)]
pub enum Lm75bError<E> {
    /// The underlying I²C bus returned an error.
    Bus(E),
    /// A fault-queue count other than 1, 2, 4 or 6.
    InvalidArgument,
}

impl<E> From<E> for Lm75bError<E> {
    fn from(e: E) -> Self {
        Lm75bError::Bus(e)
    }
}

fn signed(value: u16, bits: u32) -> i16 {
    let sign = 1u16 << (bits - 1);
    ((value ^ sign) as i32 - sign as i32) as i16
}

/// `Tos`/`Thyst` word for a temperature: rounded to 0.5 °C, clamped to
/// −55…+125 °C, 9 bits in bits 15:7.
fn encode_limit(celsius: f32) -> u16 {
    let c = celsius.clamp(LIMIT_MIN, LIMIT_MAX);
    let steps = c / LIMIT_LSB;
    let counts = if steps >= 0.0 { (steps + 0.5) as i32 } else { -((-steps + 0.5) as i32) };
    ((counts & 0x1FF) << 7) as u16
}

/// LM75B — minimal interface: read the temperature.
pub struct Lm75bMinimal<I2C> {
    i2c: I2C,
    addr: u8,
}

impl<I2C: I2c> Lm75bMinimal<I2C> {
    /// Construct the driver. Makes no bus access — the power-on default
    /// (normal mode, comparator `OS` active low, fault queue 1, `Tos` 80 °C,
    /// `Thyst` 75 °C) already serves the primary use case. `addr` is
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
        Ok(signed(self.read_word(REG_TEMP)? >> 5, 11))
    }

    /// Read the temperature in °C (11-bit two's complement, 0.125 °C per LSB).
    pub fn read_temperature(&mut self) -> Result<f32, I2C::Error> {
        Ok(self.read_raw()? as f32 * TEMP_LSB)
    }

    /// Consume the driver and return the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.i2c
    }
}

/// LM75B — full interface: extends [`Lm75bMinimal`] with the raw count, the
/// `Conf` register, the `Tos`/`Thyst` thresholds, fault queue, `OS` polarity
/// and mode, shutdown/wake and the `OS` model of [`Self::poll_interrupt`].
///
/// Every configuration change is a read-modify-write on a shadow copy of
/// `Conf`, so unrelated bits are preserved.
pub struct Lm75bFull<I2C> {
    inner: Lm75bMinimal<I2C>,
    conf: u8,
    os_active: bool,
}

impl<I2C: I2c> Lm75bFull<I2C> {
    /// Construct the driver and read `Conf` once to initialise the shadow copy.
    pub fn new(i2c: I2C, addr: u8) -> Result<Self, I2C::Error> {
        let mut s = Self { inner: Lm75bMinimal::new(i2c, addr), conf: 0, os_active: false };
        s.read_config()?;
        Ok(s)
    }

    /// Read the temperature in °C. Delegates to [`Lm75bMinimal::read_temperature`].
    pub fn read_temperature(&mut self) -> Result<f32, I2C::Error> {
        self.inner.read_temperature()
    }

    /// Read the raw signed 11-bit count (`count * 0.125` °C).
    pub fn read_raw(&mut self) -> Result<i16, I2C::Error> {
        self.inner.read_raw()
    }

    /// Read the `Conf` register (reset value `0x00`) and refresh the shadow copy.
    pub fn read_config(&mut self) -> Result<u8, I2C::Error> {
        let mut buf = [0u8; 1];
        register::read_register(&mut self.inner.i2c, self.inner.addr, REG_CONF.into(), 1, &mut buf)?;
        self.conf = buf[0] & CONF_WRITABLE;
        Ok(buf[0])
    }

    /// Write the `Conf` register; the reserved bits 7:5 are forced to 0.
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
        Ok(signed(self.inner.read_word(reg)? >> 7, 9) as f32 * LIMIT_LSB)
    }

    /// Set the overtemperature shutdown threshold `Tos` (reset 80 °C), rounded
    /// to 0.5 °C and clamped to −55…+125 °C.
    pub fn set_tos(&mut self, celsius: f32) -> Result<(), I2C::Error> {
        self.inner.write_word(REG_TOS, encode_limit(celsius))
    }

    /// Read the overtemperature shutdown threshold `Tos` in °C.
    pub fn get_tos(&mut self) -> Result<f32, I2C::Error> {
        self.get_limit(REG_TOS)
    }

    /// Set the hysteresis threshold `Thyst` (reset 75 °C); same coding as
    /// [`Self::set_tos`].
    pub fn set_thyst(&mut self, celsius: f32) -> Result<(), I2C::Error> {
        self.inner.write_word(REG_THYST, encode_limit(celsius))
    }

    /// Read the hysteresis threshold `Thyst` in °C.
    pub fn get_thyst(&mut self) -> Result<f32, I2C::Error> {
        self.get_limit(REG_THYST)
    }

    /// Set the number of consecutive faults (1, 2, 4 or 6 conversions of
    /// 100 ms) that activate `OS` (`OS_F_QUE`).
    pub fn set_fault_queue(&mut self, count: u8) -> Result<(), Lm75bError<I2C::Error>> {
        let code = FAULT_QUEUES.iter().position(|&c| c == count).ok_or(Lm75bError::InvalidArgument)? as u8;
        self.update_conf(CONF_OS_F_QUE_MASK, code << CONF_OS_F_QUE_SHIFT)?;
        Ok(())
    }

    /// Set the `OS` polarity (`OS_POL`): `true` = active high, `false` = active low (default).
    pub fn set_os_polarity(&mut self, active_high: bool) -> Result<(), I2C::Error> {
        self.update_conf(CONF_OS_POL, if active_high { CONF_OS_POL } else { 0 })
    }

    /// Select the `OS` mode (`OS_COMP_INT`): `true` = interrupt, `false` = comparator (default).
    pub fn set_os_mode(&mut self, interrupt: bool) -> Result<(), I2C::Error> {
        self.update_conf(CONF_OS_COMP_INT, if interrupt { CONF_OS_COMP_INT } else { 0 })
    }

    /// Enter shutdown mode (`SHUTDOWN` = 1); also resets an interrupt-mode `OS` output.
    pub fn shutdown(&mut self) -> Result<(), I2C::Error> {
        self.update_conf(0, CONF_SHUTDOWN)
    }

    /// Return to normal mode (`SHUTDOWN` = 0); the next result is ready after ≤ 100 ms.
    pub fn wake(&mut self) -> Result<(), I2C::Error> {
        self.update_conf(CONF_SHUTDOWN, 0)
    }

    /// `true` if the device is in shutdown mode (reads `Conf` bit 0).
    pub fn is_shutdown(&mut self) -> Result<bool, I2C::Error> {
        Ok(self.read_config()? & CONF_SHUTDOWN != 0)
    }

    /// Read `Temp` (which also resets an interrupt-mode `OS` output), then
    /// `Tos` and `Thyst`, and update the driver's `OS` model: active when the
    /// temperature exceeds `Tos`, inactive again once it falls to or below
    /// `Thyst` (the fault queue is not modelled). Returns the modelled state.
    pub fn poll_interrupt(&mut self) -> Result<bool, I2C::Error> {
        let t = self.read_temperature()?;
        if t > self.get_tos()? {
            self.os_active = true;
        } else if t <= self.get_thyst()? {
            self.os_active = false;
        }
        Ok(self.os_active)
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
            (0x7D00, 125.0), (0x1900, 25.0), (0x0020, 0.125), (0x0000, 0.0), (0xFFE0, -0.125),
            (0xE700, -25.0), (0xC900, -55.0), (0x649 << 5, -54.875), (0x191F, 25.0),
        ];
        let t: Vec<_> = cases.iter().map(|&(w, _)| rd(REG_TEMP, w)).collect();
        let mut i2c = I2cMock::new(&t);
        let mut s = Lm75bMinimal::new(i2c.clone(), ADDR);
        for &(_, c) in cases.iter() {
            assert_eq!(s.read_temperature().unwrap(), c);
        }
        i2c.done();
    }

    #[test]
    fn minimal_construction_makes_no_bus_access() {
        let mut i2c = I2cMock::new(&[]);
        let _ = Lm75bMinimal::new(i2c.clone(), ADDR);
        i2c.done();
    }

    #[test]
    fn full_init_reads_conf_and_raw() {
        let t = [rd_conf(0xFA), rd(REG_TEMP, 0x1900), rd(REG_TEMP, 0xC900), rd_conf(0xFA)];
        let mut i2c = I2cMock::new(&t);
        let mut s = Lm75bFull::new(i2c.clone(), ADDR).unwrap();
        assert_eq!(s.read_raw().unwrap(), 200);
        assert_eq!(s.read_raw().unwrap(), -440);
        assert_eq!(s.read_config().unwrap(), 0xFA);
        i2c.done();
    }

    #[test]
    fn conf_read_modify_write_from_shadow() {
        let t = [
            rd_conf(0x00),
            wr_conf(0x18), wr_conf(0x10), wr_conf(0x08), wr_conf(0x00),   // fault queue 6, 4, 2, 1
            wr_conf(0x04),                                                // OS active high
            wr_conf(0x06),                                                // interrupt mode
            wr_conf(0x07),                                                // shutdown
            rd_conf(0x07),                                                // is_shutdown
            wr_conf(0x06),                                                // wake
            wr_conf(0x1F),                                                // write_config(0xFF) masked
            rd_conf(0x01), wr_conf(0x03),                                 // shadow refreshed by read
        ];
        let mut i2c = I2cMock::new(&t);
        let mut s = Lm75bFull::new(i2c.clone(), ADDR).unwrap();
        for c in [6, 4, 2, 1] {
            s.set_fault_queue(c).unwrap_or_else(|_| panic!());
        }
        s.set_os_polarity(true).unwrap();
        s.set_os_mode(true).unwrap();
        s.shutdown().unwrap();
        assert!(s.is_shutdown().unwrap());
        s.wake().unwrap();
        s.write_config(0xFF).unwrap();
        s.read_config().unwrap();
        s.set_os_mode(true).unwrap();
        i2c.done();
    }

    #[test]
    fn invalid_fault_queue_makes_no_bus_access() {
        let mut i2c = I2cMock::new(&[rd_conf(0x00)]);
        let mut s = Lm75bFull::new(i2c.clone(), ADDR).unwrap();
        assert!(matches!(s.set_fault_queue(3), Err(Lm75bError::InvalidArgument)));
        i2c.done();
    }

    #[test]
    fn limits_encoding_and_decoding() {
        let t = [
            rd_conf(0x00),
            wr(REG_TOS, 0x5000), wr(REG_THYST, 0x4B00),
            wr(REG_TOS, 61 << 7), wr(REG_TOS, 62 << 7),                    // 30.3 → 30.5, 30.8 → 31
            wr(REG_THYST, 0xE700), wr(REG_THYST, ((-21i32 & 0x1FF) << 7) as u16),
            wr(REG_TOS, 0x7D00), wr(REG_TOS, 0xC900),                      // clamped
            rd(REG_TOS, 0x5000), rd(REG_THYST, 0xE700), rd(REG_THYST, 0xF580), rd(REG_TOS, 0x507F),
        ];
        let mut i2c = I2cMock::new(&t);
        let mut s = Lm75bFull::new(i2c.clone(), ADDR).unwrap();
        s.set_tos(80.0).unwrap();
        s.set_thyst(75.0).unwrap();
        s.set_tos(30.3).unwrap();
        s.set_tos(30.8).unwrap();
        s.set_thyst(-25.0).unwrap();
        s.set_thyst(-10.5).unwrap();
        s.set_tos(500.0).unwrap();
        s.set_tos(-500.0).unwrap();
        assert_eq!(s.get_tos().unwrap(), 80.0);
        assert_eq!(s.get_thyst().unwrap(), -25.0);
        assert_eq!(s.get_thyst().unwrap(), -10.5);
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
                t.push(rd(REG_THYST, 28 << 8));
            }
        }
        let mut i2c = I2cMock::new(&t);
        let mut s = Lm75bFull::new(i2c.clone(), ADDR).unwrap();
        for &(_, want) in temps.iter() {
            assert_eq!(s.poll_interrupt().unwrap(), want);
        }
        i2c.done();
    }
}
