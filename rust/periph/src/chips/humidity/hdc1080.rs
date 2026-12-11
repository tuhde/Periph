//! HDC1080 — low-power digital humidity and temperature sensor (Texas Instruments).
//!
//! Fixed I²C address `0x40` (no address pins, no data-ready pin). Registers are 16 bit, MSB first, addressed through a
//! persistent pointer. A measurement is triggered by writing pointer `0x00` (temperature, or
//! temperature then humidity in sequence mode) or `0x01` (humidity) and read in a *separate*
//! transaction: the read header is NACKed until the result is ready, so the driver polls it
//! (50 attempts 1 ms apart). Construction does no bus access; `init()` writes the configuration
//! `0x1000` (14-bit, sequence mode, heater off).
//!
//! The HDC1080 shares the HDC1008 register map and measurement sequence, so this module reuses the
//! HDC1008 driver ([`HDC10xxMinimal`] / [`HDC10xxFull`]) and adds the ID registers.

use embedded_hal::i2c::I2c;

pub use super::hdc1008::Error;
use super::hdc1008::{HDC10xxFull, HDC10xxMinimal, CHIP_HDC1080};

const REG_MANUFACTURER_ID: u8 = 0xFE;
const REG_DEVICE_ID: u8 = 0xFF;

/// HDC1080 minimal driver — one sequence measurement (temperature then humidity) per `read()`.
pub type HDC1080Minimal<I2C> = HDC10xxMinimal<I2C, CHIP_HDC1080>;

/// HDC1080 full driver — single values, resolution, heater, battery flag, serial ID and the ID registers.
///
/// Owns a [`HDC1080Minimal`] and delegates `init` and `read`; the shared methods are documented on
/// [`HDC10xxFull`].
pub type HDC1080Full<I2C> = HDC10xxFull<I2C, CHIP_HDC1080>;

impl<I2C: I2c> HDC1080Full<I2C> {
    fn read_word(&mut self, reg: u8) -> Result<u16, Error<I2C::Error>> {
        let mut d = [0u8; 2];
        self.inner.i2c.write(self.inner.addr, &[reg])?;
        self.inner.i2c.read(self.inner.addr, &mut d)?;
        Ok(u16::from_be_bytes(d))
    }

    /// Read the manufacturer ID register `0xFE` (`0x5449` = Texas Instruments).
    pub fn manufacturer_id(&mut self) -> Result<u16, Error<I2C::Error>> {
        self.read_word(REG_MANUFACTURER_ID)
    }

    /// Read the device ID register `0xFF` (`0x1050` for the HDC1080).
    pub fn device_id(&mut self) -> Result<u16, Error<I2C::Error>> {
        self.read_word(REG_DEVICE_ID)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal::i2c::ErrorKind;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as I2cTransaction};

    const ADDR: u8 = 0x40;

    fn w(bytes: &[u8]) -> I2cTransaction {
        I2cTransaction::write(ADDR, bytes.to_vec())
    }

    fn r(bytes: &[u8]) -> I2cTransaction {
        I2cTransaction::read(ADDR, bytes.to_vec())
    }

    fn nack(n: usize) -> I2cTransaction {
        I2cTransaction::read(ADDR, vec![0; n]).with_error(ErrorKind::Other)
    }

    fn close(a: f32, b: f32, tol: f32) -> bool {
        (a - b).abs() <= tol
    }

    #[test]
    fn init_writes_default_config() {
        let t = vec![w(&[0x02, 0x10, 0x00])];
        let mut s = HDC1080Minimal::new(I2cMock::new(&t), ADDR);
        s.init().unwrap();
        s.i2c.done();
    }

    #[test]
    fn read_sequence() {
        let t = vec![w(&[0x00]), r(&[0x66, 0x66, 0x80, 0x00])];
        let mut s = HDC1080Minimal::new(I2cMock::new(&t), ADDR);
        let (temp, rh) = s.read(&mut NoopDelay).unwrap();
        assert!(close(temp, 0x6666 as f32 / 65536.0 * 165.0 - 40.0, 1e-3));
        assert!(close(rh, 50.0, 1e-3));
        s.i2c.done();
    }

    #[test]
    fn read_polls_while_nacked() {
        let t = vec![w(&[0x00]), nack(4), nack(4), nack(4), r(&[0x66, 0x66, 0x80, 0x00])];
        let mut s = HDC1080Minimal::new(I2cMock::new(&t), ADDR);
        assert!(close(s.read(&mut NoopDelay).unwrap().1, 50.0, 1e-3));
        s.i2c.done();
    }

    #[test]
    fn timeout_when_never_ready() {
        let mut t = vec![w(&[0x00])];
        for _ in 0..50 {
            t.push(nack(4));
        }
        let mut s = HDC1080Minimal::new(I2cMock::new(&t), ADDR);
        assert_eq!(s.read(&mut NoopDelay), Err(Error::Timeout));
        s.i2c.done();
    }

    #[test]
    fn single_measurements_switch_mode() {
        let t = vec![
            w(&[0x02, 0x00, 0x00]),
            w(&[0x00]),
            r(&[0x80, 0x00]),
            w(&[0x01]),
            r(&[0x80, 0x00]),
        ];
        let mut s = HDC1080Full::new(I2cMock::new(&t), ADDR);
        assert!(close(s.read_temperature(&mut NoopDelay).unwrap(), 42.5, 1e-3));
        assert!(close(s.read_humidity(&mut NoopDelay).unwrap(), 50.0, 1e-3));
        s.inner.i2c.done();
    }

    #[test]
    fn read_raw_words() {
        let t = vec![w(&[0x00]), r(&[0x12, 0x34, 0x56, 0x78])];
        let mut s = HDC1080Full::new(I2cMock::new(&t), ADDR);
        assert_eq!(s.read_raw(&mut NoopDelay).unwrap(), (0x1234, 0x5678));
        s.inner.i2c.done();
    }

    #[test]
    fn resolution_and_conversion_time() {
        let t = vec![w(&[0x02, 0x16, 0x00]), w(&[0x02, 0x10, 0x00])];
        let mut s = HDC1080Full::new(I2cMock::new(&t), ADDR);
        s.set_resolution(11, 8).unwrap();
        assert!(close(s.conversion_time(), 0.00365 + 0.0025, 1e-6));
        s.set_resolution(14, 14).unwrap();
        assert!(close(s.conversion_time(), 0.01285, 1e-6));
        assert_eq!(s.set_resolution(8, 14), Err(Error::InvalidArgument));
        assert_eq!(s.set_resolution(14, 12), Err(Error::InvalidArgument));
        s.inner.i2c.done();
    }

    #[test]
    fn heater_battery_config() {
        let t = vec![
            w(&[0x02, 0x30, 0x00]),
            w(&[0x02]), r(&[0x30, 0x00]),
            w(&[0x02]), r(&[0x18, 0x00]),
            w(&[0x02]), r(&[0x10, 0x00]),
        ];
        let mut s = HDC1080Full::new(I2cMock::new(&t), ADDR);
        s.set_heater(true).unwrap();
        assert!(s.is_heater_on().unwrap());
        assert!(s.battery_low().unwrap());
        assert_eq!(s.read_config().unwrap(), 0x1000);
        s.inner.i2c.done();
    }

    #[test]
    fn software_reset_rewrites_config() {
        let t = vec![w(&[0x02, 0x30, 0x00]), w(&[0x02, 0x80, 0x00]), w(&[0x02, 0x30, 0x00])];
        let mut s = HDC1080Full::new(I2cMock::new(&t), ADDR);
        s.set_heater(true).unwrap();
        s.software_reset(&mut NoopDelay).unwrap();
        s.inner.i2c.done();
    }

    #[test]
    fn serial_id_combines_words() {
        let t = vec![w(&[0xFB]), r(&[0x00, 0x12]), w(&[0xFC]), r(&[0x34, 0x56]), w(&[0xFD]), r(&[0x80, 0x00])];
        let mut s = HDC1080Full::new(I2cMock::new(&t), ADDR);
        assert_eq!(s.serial_id().unwrap(), (0x12u64 << 24) | (0x3456u64 << 8) | 0x100);
        s.inner.i2c.done();
    }

    #[test]
    fn manufacturer_and_device_id() {
        let t = vec![w(&[0xFE]), r(&[0x54, 0x49]), w(&[0xFF]), r(&[0x10, 0x50])];
        let mut s = HDC1080Full::new(I2cMock::new(&t), ADDR);
        assert_eq!(s.manufacturer_id().unwrap(), 0x5449);
        assert_eq!(s.device_id().unwrap(), 0x1050);
        s.inner.i2c.done();
    }

    #[test]
    fn minimal_class_read() {
        let t = vec![w(&[0x00]), r(&[0x66, 0x66, 0x80, 0x00])];
        let mut s = HDC1080Minimal::new(I2cMock::new(&t), ADDR);
        assert!(s.read(&mut NoopDelay).is_ok());
        s.i2c.done();
    }
}
