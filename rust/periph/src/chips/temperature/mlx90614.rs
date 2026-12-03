//! MLX90614 — infra-red thermometer (Melexis).
//!
//! Factory-calibrated IR thermopile and signal-conditioning ASSP in a TO-39
//! can. Measures the object temperature (−70…+380 °C) and the ambient (die)
//! temperature (−40…+125 °C) with 0.02 °C resolution over an
//! SMBus-compatible interface (10–100 kHz). Emissivity, FIR/IIR filters,
//! gain, the slave address and the PWM temperature range live in EEPROM.
//!
//! Every transfer is an SMBus word with a PEC (CRC-8, polynomial `0x07`):
//! read = `[SA+W][cmd][Sr][SA+R][LSB][MSB][PEC]`, write =
//! `[SA+W][cmd][LSB][MSB][PEC]` — see `specs/temperature/mlx90614.md`. The
//! driver computes and verifies the PEC itself.
//!
//! EEPROM writes and [`Mlx90614Full::wake`] need a delay provider; the wake
//! pin (an output wired to SDA) is passed to `wake` at call time.

use embedded_hal::delay::DelayNs;
use embedded_hal::digital::OutputPin;
use embedded_hal::i2c::I2c;

use crate::connection::register;

const CMD_RAM: u8 = 0x00;
const CMD_EEPROM: u8 = 0x20;
const CMD_FLAGS: u8 = 0xF0;
const CMD_SLEEP: u8 = 0xFF;

const RAM_RAW_IR1: u8 = 0x04;
const RAM_RAW_IR2: u8 = 0x05;
const RAM_TA: u8 = 0x06;
const RAM_TOBJ1: u8 = 0x07;
const RAM_TOBJ2: u8 = 0x08;

const EE_TOMAX: u8 = 0x00;
const EE_TOMIN: u8 = 0x01;
const EE_EMISSIVITY: u8 = 0x04;
const EE_CONFIG1: u8 = 0x05;
const EE_ADDRESS: u8 = 0x0E;
const EE_ID: u8 = 0x1C;

const CONFIG_DUAL: u16 = 0x0040;
const EEPROM_WAIT_MS: u32 = 10;
const WAKE_LOW_MS: u32 = 40;
const WAKE_VALID_MS: u32 = 250;

/// Factory-default 7-bit slave address.
pub const MLX90614_I2C_ADDRESS: u8 = 0x5A;
/// Flags bit 7: EEPROM write/erase in progress.
pub const MLX90614_FLAG_EEBUSY: u16 = 0x80;
/// Flags bit 5: EEPROM double error.
pub const MLX90614_FLAG_EE_DEAD: u16 = 0x20;
/// Flags bit 4: POR initialization complete.
pub const MLX90614_FLAG_INIT: u16 = 0x10;

/// Errors from the MLX90614 driver.
#[derive(Debug)]
pub enum Mlx90614Error<E> {
    /// The underlying I²C bus returned an error.
    Bus(E),
    /// The PEC of a read did not match.
    Pec,
    /// Bit 15 (error flag) of a temperature word was set.
    ErrorFlag,
    /// `read_object2_temperature` on a single-zone part.
    SingleZone,
    /// An argument was out of range.
    InvalidArgument,
    /// The EEPROM cell is factory calibration or the device ID.
    Protected,
    /// The read-back after an EEPROM erase or write did not match.
    EepromVerify,
    /// The wake pin could not be driven.
    Pin,
}

impl<E> From<E> for Mlx90614Error<E> {
    fn from(e: E) -> Self {
        Mlx90614Error::Bus(e)
    }
}

/// SMBus PEC: CRC-8, polynomial x^8 + x^2 + x + 1, init 0.
pub fn crc8(data: &[u8]) -> u8 {
    let mut crc = 0u8;
    for &b in data {
        crc ^= b;
        for _ in 0..8 {
            crc = if crc & 0x80 != 0 { (crc << 1) ^ 0x07 } else { crc << 1 };
        }
    }
    crc
}

fn to_celsius(word: u16) -> f32 {
    (word as f64 * 0.02 - 273.15) as f32
}

/// MLX90614 — minimal interface: read the object temperature of IR zone 1.
pub struct Mlx90614Minimal<I2C> {
    i2c: I2C,
    addr: u8,
}

impl<I2C: I2c> Mlx90614Minimal<I2C> {
    /// Construct the driver for slave address `addr` (normally
    /// [`MLX90614_I2C_ADDRESS`]). Makes no bus access; the factory EEPROM
    /// settings are used as they are. Keep the bus at 100 kHz or less.
    pub fn new(i2c: I2C, addr: u8) -> Self {
        Self { i2c, addr: addr & 0x7F }
    }

    fn read_word(&mut self, command: u8) -> Result<u16, Mlx90614Error<I2C::Error>> {
        let mut b = [0u8; 3];
        register::read_register(&mut self.i2c, self.addr, command.into(), 1, &mut b)?;
        let sa_w = self.addr << 1;
        if crc8(&[sa_w, command, sa_w | 1, b[0], b[1]]) != b[2]
            && !(command == CMD_FLAGS && crc8(&[sa_w | 1, command, b[0], b[1]]) == b[2])
        {
            return Err(Mlx90614Error::Pec);
        }
        Ok(b[0] as u16 | (b[1] as u16) << 8)
    }

    fn write_word(&mut self, command: u8, value: u16) -> Result<(), Mlx90614Error<I2C::Error>> {
        let (lsb, msb) = (value as u8, (value >> 8) as u8);
        let pec = crc8(&[self.addr << 1, command, lsb, msb]);
        register::write_register(&mut self.i2c, self.addr, command.into(), 1, &[lsb, msb, pec])?;
        Ok(())
    }

    fn read_temperature(&mut self, ram: u8) -> Result<f32, Mlx90614Error<I2C::Error>> {
        let w = self.read_word(CMD_RAM | ram)?;
        if w & 0x8000 != 0 {
            return Err(Mlx90614Error::ErrorFlag);
        }
        Ok(to_celsius(w))
    }

    /// Read the object temperature of IR zone 1 (`TOBJ1`) in °C. Fails with
    /// [`Mlx90614Error::Pec`] on a PEC mismatch and
    /// [`Mlx90614Error::ErrorFlag`] when bit 15 is set.
    pub fn read_object_temperature(&mut self) -> Result<f32, Mlx90614Error<I2C::Error>> {
        self.read_temperature(RAM_TOBJ1)
    }

    /// Consume the driver and return the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.i2c
    }
}

/// MLX90614 — full interface: extends [`Mlx90614Minimal`] with ambient and
/// second-zone temperatures, raw IR data, RAM/EEPROM access, emissivity,
/// filters, gain, slave address, PWM range, flags, device ID, sleep and wake.
/// EEPROM changes take effect after the next power cycle.
pub struct Mlx90614Full<I2C> {
    inner: Mlx90614Minimal<I2C>,
}

impl<I2C: I2c> Mlx90614Full<I2C> {
    /// Construct the driver for slave address `addr`. Makes no bus access.
    pub fn new(i2c: I2C, addr: u8) -> Self {
        Self { inner: Mlx90614Minimal::new(i2c, addr) }
    }

    /// Consume the driver and return the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.inner.release()
    }

    /// Read the object temperature of IR zone 1 in °C. Delegates to
    /// [`Mlx90614Minimal::read_object_temperature`].
    pub fn read_object_temperature(&mut self) -> Result<f32, Mlx90614Error<I2C::Error>> {
        self.inner.read_object_temperature()
    }

    /// Read the ambient (die) temperature (`TA`) in °C.
    pub fn read_ambient_temperature(&mut self) -> Result<f32, Mlx90614Error<I2C::Error>> {
        self.inner.read_temperature(RAM_TA)
    }

    /// Read the object temperature of IR zone 2 (`TOBJ2`) in °C. Fails with
    /// [`Mlx90614Error::SingleZone`] on single-zone parts (CONFIG1 bit 6 clear).
    pub fn read_object2_temperature(&mut self) -> Result<f32, Mlx90614Error<I2C::Error>> {
        if self.get_config()? & CONFIG_DUAL == 0 {
            return Err(Mlx90614Error::SingleZone);
        }
        self.inner.read_temperature(RAM_TOBJ2)
    }

    /// Read the raw data of IR channel 1 or 2, sign-magnitude decoded.
    pub fn read_raw_ir(&mut self, channel: u8) -> Result<i32, Mlx90614Error<I2C::Error>> {
        let ram = match channel {
            1 => RAM_RAW_IR1,
            2 => RAM_RAW_IR2,
            _ => return Err(Mlx90614Error::InvalidArgument),
        };
        let w = self.inner.read_word(CMD_RAM | ram)?;
        Ok(if w & 0x8000 != 0 { -((w & 0x7FFF) as i32) } else { w as i32 })
    }

    /// Read one 16-bit RAM word (`address` 0x00–0x1F).
    pub fn read_ram(&mut self, address: u8) -> Result<u16, Mlx90614Error<I2C::Error>> {
        if address > 0x1F {
            return Err(Mlx90614Error::InvalidArgument);
        }
        self.inner.read_word(CMD_RAM | address)
    }

    /// Read one 16-bit EEPROM word (`address` 0x00–0x1F).
    pub fn read_eeprom(&mut self, address: u8) -> Result<u16, Mlx90614Error<I2C::Error>> {
        if address > 0x1F {
            return Err(Mlx90614Error::InvalidArgument);
        }
        self.inner.read_word(CMD_EEPROM | address)
    }

    /// Write one EEPROM word: erase, wait 10 ms, verify, write, wait 10 ms,
    /// verify. Refuses `0x0F`, `0x19` (factory calibration) and `0x1C`–`0x1F`
    /// (device ID) with [`Mlx90614Error::Protected`]. Effective after the next
    /// power cycle.
    pub fn write_eeprom<D: DelayNs>(&mut self, delay: &mut D, address: u8, value: u16) -> Result<(), Mlx90614Error<I2C::Error>> {
        if address > 0x1F || address == 0x0F || address == 0x19 || address >= 0x1C {
            return Err(Mlx90614Error::Protected);
        }
        let command = CMD_EEPROM | address;
        for v in [0x0000, value] {
            self.inner.write_word(command, v)?;
            delay.delay_ms(EEPROM_WAIT_MS);
            if self.inner.read_word(command)? != v {
                return Err(Mlx90614Error::EepromVerify);
            }
        }
        Ok(())
    }

    /// Read the emissivity (EEPROM 0x04 / 65535).
    pub fn get_emissivity(&mut self) -> Result<f32, Mlx90614Error<I2C::Error>> {
        Ok(self.read_eeprom(EE_EMISSIVITY)? as f32 / 65535.0)
    }

    /// Write the emissivity (0.1–1.0) as `round(65535 × ε)`.
    pub fn set_emissivity<D: DelayNs>(&mut self, delay: &mut D, epsilon: f32) -> Result<(), Mlx90614Error<I2C::Error>> {
        if !(0.1..=1.0).contains(&epsilon) {
            return Err(Mlx90614Error::InvalidArgument);
        }
        self.write_eeprom(delay, EE_EMISSIVITY, (65535.0 * epsilon as f64 + 0.5) as u16)
    }

    /// Read CONFIG1 (EEPROM 0x05).
    pub fn get_config(&mut self) -> Result<u16, Mlx90614Error<I2C::Error>> {
        self.read_eeprom(EE_CONFIG1)
    }

    /// Set the FIR length (128, 256, 512 or 1024) and the IIR code (0–7);
    /// only CONFIG1 bits 10:8 and 2:0 change.
    pub fn set_filters<D: DelayNs>(&mut self, delay: &mut D, fir: u16, iir: u8) -> Result<(), Mlx90614Error<I2C::Error>> {
        let code: u16 = match fir {
            128 => 4,
            256 => 5,
            512 => 6,
            1024 => 7,
            _ => return Err(Mlx90614Error::InvalidArgument),
        };
        if iir > 7 {
            return Err(Mlx90614Error::InvalidArgument);
        }
        let cfg = self.get_config()?;
        self.write_eeprom(delay, EE_CONFIG1, (cfg & !0x0707) | (code << 8) | iir as u16)
    }

    /// Set the amplifier gain code (0–7); only CONFIG1 bits 13:11 change.
    pub fn set_gain<D: DelayNs>(&mut self, delay: &mut D, code: u8) -> Result<(), Mlx90614Error<I2C::Error>> {
        if code > 7 {
            return Err(Mlx90614Error::InvalidArgument);
        }
        let cfg = self.get_config()?;
        self.write_eeprom(delay, EE_CONFIG1, (cfg & !0x3800) | (code as u16) << 11)
    }

    /// Read the SMBus slave address (EEPROM 0x0E bits 6:0).
    pub fn get_address(&mut self) -> Result<u8, Mlx90614Error<I2C::Error>> {
        Ok((self.read_eeprom(EE_ADDRESS)? & 0x7F) as u8)
    }

    /// Write a new slave address (0x01–0x7F); the MSB of the word is kept. It
    /// is used after the next power cycle; this driver keeps the current one.
    pub fn set_address<D: DelayNs>(&mut self, delay: &mut D, address: u8) -> Result<(), Mlx90614Error<I2C::Error>> {
        if !(0x01..=0x7F).contains(&address) {
            return Err(Mlx90614Error::InvalidArgument);
        }
        let w = self.read_eeprom(EE_ADDRESS)?;
        self.write_eeprom(delay, EE_ADDRESS, (w & 0xFF00) | address as u16)
    }

    /// Read the object temperature range `(to_min_c, to_max_c)` in °C.
    pub fn get_range(&mut self) -> Result<(f32, f32), Mlx90614Error<I2C::Error>> {
        let lo = self.read_eeprom(EE_TOMIN)?;
        let hi = self.read_eeprom(EE_TOMAX)?;
        Ok(((lo as f64 / 100.0 - 273.15) as f32, (hi as f64 / 100.0 - 273.15) as f32))
    }

    /// Write the object temperature range as `100 × (T + 273.15)`.
    pub fn set_range<D: DelayNs>(&mut self, delay: &mut D, to_min_c: f32, to_max_c: f32) -> Result<(), Mlx90614Error<I2C::Error>> {
        let lo = (to_min_c as f64 + 273.15) * 100.0;
        let hi = (to_max_c as f64 + 273.15) * 100.0;
        if !(lo >= -0.5 && lo <= hi && hi < 65535.5) {
            return Err(Mlx90614Error::InvalidArgument);
        }
        self.write_eeprom(delay, EE_TOMIN, (lo + 0.5) as u16)?;
        self.write_eeprom(delay, EE_TOMAX, (hi + 0.5) as u16)
    }

    /// Read the flags word (command 0xF0): [`MLX90614_FLAG_EEBUSY`],
    /// [`MLX90614_FLAG_EE_DEAD`], [`MLX90614_FLAG_INIT`].
    pub fn read_flags(&mut self) -> Result<u16, Mlx90614Error<I2C::Error>> {
        self.inner.read_word(CMD_FLAGS)
    }

    /// Read the 64-bit device ID from EEPROM 0x1C–0x1F (ID_0 lowest).
    pub fn read_id(&mut self) -> Result<u64, Mlx90614Error<I2C::Error>> {
        let mut id = 0u64;
        for i in 0..4u8 {
            id |= (self.read_eeprom(EE_ID + i)? as u64) << (16 * i as u32);
        }
        Ok(id)
    }

    /// Enter sleep mode (command 0xFF + PEC, about 2.5 µA). Only
    /// [`Self::wake`] or a power cycle brings the chip back.
    pub fn sleep(&mut self) -> Result<(), Mlx90614Error<I2C::Error>> {
        let addr = self.inner.addr;
        self.inner.i2c.write(addr, &[CMD_SLEEP, crc8(&[addr << 1, CMD_SLEEP])])?;
        Ok(())
    }

    /// Leave sleep mode: pull SDA low for 40 ms through `wake_pin` (an output
    /// wired to SDA), release it and wait 250 ms for valid data.
    pub fn wake<P: OutputPin, D: DelayNs>(&mut self, wake_pin: &mut P, delay: &mut D) -> Result<(), Mlx90614Error<I2C::Error>> {
        wake_pin.set_low().map_err(|_| Mlx90614Error::Pin)?;
        delay.delay_ms(WAKE_LOW_MS);
        wake_pin.set_high().map_err(|_| Mlx90614Error::Pin)?;
        delay.delay_ms(WAKE_VALID_MS);
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::digital::{Mock as PinMock, State, Transaction as PinT};
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as I2cT};

    const ADDR: u8 = 0x5A;

    fn rd_at(addr: u8, cmd: u8, w: u16) -> I2cT {
        let pec = crc8(&[addr << 1, cmd, (addr << 1) | 1, w as u8, (w >> 8) as u8]);
        I2cT::write_read(addr, vec![cmd], vec![w as u8, (w >> 8) as u8, pec])
    }

    fn rd(cmd: u8, w: u16) -> I2cT {
        rd_at(ADDR, cmd, w)
    }

    fn wr(cmd: u8, w: u16) -> I2cT {
        I2cT::write(ADDR, vec![cmd, w as u8, (w >> 8) as u8, crc8(&[ADDR << 1, cmd, w as u8, (w >> 8) as u8])])
    }

    /// Erase + verify + write + verify for one EEPROM cell.
    fn ee_write(cell: u8, w: u16) -> Vec<I2cT> {
        let cmd = 0x20 | cell;
        vec![wr(cmd, 0), rd(cmd, 0), wr(cmd, w), rd(cmd, w)]
    }

    #[test]
    fn pec_datasheet_examples() {
        assert_eq!(crc8(&[0xB4, 0x07, 0xB5, 0xD2, 0x3A]), 0x30);
        assert_eq!(crc8(&[0xB4, 0x22, 0x07, 0xC8]), 0x48);
        assert_eq!(crc8(&[0xB4, 0xFF]), 0xE8);
        // Datasheet write example: EEPROM 0x02, data 0xC807.
        assert_eq!(wr(0x22, 0xC807), I2cT::write(ADDR, vec![0x22, 0x07, 0xC8, 0x48]));
    }

    #[test]
    fn minimal_object_temperature_and_errors() {
        let mut i2c = I2cMock::new(&[
            rd(0x07, 0x3AD2),
            rd(0x07, 0x27AD),
            rd(0x07, 0x7FFF),
            rd(0x07, 0x8000),
            I2cT::write_read(ADDR, vec![0x07], vec![0xD2, 0x3A, 0x31]),
        ]);
        let mut s = Mlx90614Minimal::new(i2c.clone(), ADDR);
        assert!((s.read_object_temperature().unwrap() - (0x3AD2 as f32 * 0.02 - 273.15)).abs() < 1e-3);
        assert!((s.read_object_temperature().unwrap() + 70.01).abs() < 0.005);
        assert!((s.read_object_temperature().unwrap() - 382.19).abs() < 0.005);
        assert!(matches!(s.read_object_temperature(), Err(Mlx90614Error::ErrorFlag)));
        assert!(matches!(s.read_object_temperature(), Err(Mlx90614Error::Pec)));
        i2c.done();
    }

    #[test]
    fn construction_makes_no_bus_access() {
        let mut i2c = I2cMock::new(&[]);
        let _ = Mlx90614Minimal::new(i2c.clone(), ADDR);
        let _ = Mlx90614Full::new(i2c.clone(), ADDR);
        i2c.done();
    }

    #[test]
    fn custom_address_pec() {
        let mut i2c = I2cMock::new(&[rd_at(0x5B, 0x07, 0x3AD2)]);
        let mut s = Mlx90614Minimal::new(i2c.clone(), 0x5B);
        assert!(s.read_object_temperature().is_ok());
        i2c.done();
    }

    #[test]
    fn full_reads() {
        let mut i2c = I2cMock::new(&[
            rd(0x06, 0x3AD2),
            rd(0x25, 0x9FB4),
            rd(0x25, 0x9FF4),
            rd(0x08, 0x3B00),
            rd(0x04, 0x0010),
            rd(0x05, 0x8020),
            rd(0x06, 0x3AD2),
            rd(0x25, 0x9FB4),
            rd(0xF0, 0x0010),
            rd(0x3C, 0x1111),
            rd(0x3D, 0x2222),
            rd(0x3E, 0x3333),
            rd(0x3F, 0x4444),
            rd(0x2E, 0xBE5A),
            rd(0x21, 27315),
            rd(0x20, 32315),
            rd(0x24, 0xFFFF),
        ]);
        let mut s = Mlx90614Full::new(i2c.clone(), ADDR);
        assert!((s.read_ambient_temperature().unwrap() - (0x3AD2 as f32 * 0.02 - 273.15)).abs() < 1e-3);
        assert!(matches!(s.read_object2_temperature(), Err(Mlx90614Error::SingleZone)));
        assert!((s.read_object2_temperature().unwrap() - (0x3B00 as f32 * 0.02 - 273.15)).abs() < 1e-3);
        assert_eq!(s.read_raw_ir(1).unwrap(), 16);
        assert_eq!(s.read_raw_ir(2).unwrap(), -32);
        assert!(matches!(s.read_raw_ir(0), Err(Mlx90614Error::InvalidArgument)));
        assert_eq!(s.read_ram(0x06).unwrap(), 0x3AD2);
        assert_eq!(s.get_config().unwrap(), 0x9FB4);
        assert!(matches!(s.read_ram(0x20), Err(Mlx90614Error::InvalidArgument)));
        assert!(matches!(s.read_eeprom(0x20), Err(Mlx90614Error::InvalidArgument)));
        assert_eq!(s.read_flags().unwrap(), 0x0010);
        assert_eq!(s.read_id().unwrap(), 0x4444_3333_2222_1111);
        assert_eq!(s.get_address().unwrap(), 0x5A);
        let (lo, hi) = s.get_range().unwrap();
        assert!(lo.abs() < 1e-3 && (hi - 50.0).abs() < 1e-3);
        assert_eq!(s.get_emissivity().unwrap(), 1.0);
        i2c.done();
    }

    #[test]
    fn eeprom_write_sequence_and_protection() {
        let mut t = ee_write(0x02, 0xC807);
        // Read-back mismatch after the erase.
        t.push(wr(0x22, 0));
        t.push(rd(0x22, 0x0001));
        let mut i2c = I2cMock::new(&t);
        let mut s = Mlx90614Full::new(i2c.clone(), ADDR);
        let mut d = NoopDelay::new();
        s.write_eeprom(&mut d, 0x02, 0xC807).unwrap();
        assert!(matches!(s.write_eeprom(&mut d, 0x02, 1), Err(Mlx90614Error::EepromVerify)));
        for cell in [0x0F, 0x19, 0x1C, 0x1D, 0x1E, 0x1F, 0x20] {
            assert!(matches!(s.write_eeprom(&mut d, cell, 0), Err(Mlx90614Error::Protected)));
        }
        i2c.done();
    }

    #[test]
    fn settings_masks() {
        let filtered = (0x9FB4 & !0x0707) | 0x0401;
        let mut t = Vec::new();
        t.extend(ee_write(0x04, 62258)); // round(65535 × 0.95)
        t.push(rd(0x25, 0x9FB4));
        t.extend(ee_write(0x05, filtered));
        t.push(rd(0x25, filtered));
        t.extend(ee_write(0x05, (filtered & !0x3800) | 3 << 11));
        t.push(rd(0x2E, 0xBE5A));
        t.extend(ee_write(0x0E, 0xBE5B));
        t.extend(ee_write(0x01, 27315));
        t.extend(ee_write(0x00, 32315));
        let mut i2c = I2cMock::new(&t);
        let mut s = Mlx90614Full::new(i2c.clone(), ADDR);
        let mut d = NoopDelay::new();
        s.set_emissivity(&mut d, 0.95).unwrap();
        s.set_filters(&mut d, 128, 1).unwrap();
        s.set_gain(&mut d, 3).unwrap();
        s.set_address(&mut d, 0x5B).unwrap();
        s.set_range(&mut d, 0.0, 50.0).unwrap();
        assert!(matches!(s.set_emissivity(&mut d, 0.05), Err(Mlx90614Error::InvalidArgument)));
        assert!(matches!(s.set_emissivity(&mut d, 1.01), Err(Mlx90614Error::InvalidArgument)));
        assert!(matches!(s.set_filters(&mut d, 64, 0), Err(Mlx90614Error::InvalidArgument)));
        assert!(matches!(s.set_filters(&mut d, 128, 8), Err(Mlx90614Error::InvalidArgument)));
        assert!(matches!(s.set_gain(&mut d, 8), Err(Mlx90614Error::InvalidArgument)));
        assert!(matches!(s.set_address(&mut d, 0x80), Err(Mlx90614Error::InvalidArgument)));
        assert!(matches!(s.set_address(&mut d, 0), Err(Mlx90614Error::InvalidArgument)));
        assert!(matches!(s.set_range(&mut d, 50.0, 0.0), Err(Mlx90614Error::InvalidArgument)));
        i2c.done();
    }

    #[test]
    fn sleep_and_wake() {
        let mut i2c = I2cMock::new(&[I2cT::write(ADDR, vec![0xFF, 0xE8])]);
        let mut pin = PinMock::new(&[PinT::set(State::Low), PinT::set(State::High)]);
        let mut s = Mlx90614Full::new(i2c.clone(), ADDR);
        s.sleep().unwrap();
        s.wake(&mut pin, &mut NoopDelay::new()).unwrap();
        i2c.done();
        pin.done();
    }
}
