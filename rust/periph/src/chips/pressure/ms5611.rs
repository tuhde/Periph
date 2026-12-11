//! MS5611 — barometric pressure sensor (TE Connectivity), 10–1200 mbar, 24-bit ADC.
//!
//! Communicates over I²C at `0x77` (`CSB` = GND) or `0x76` (`CSB` = VDD). The chip is command
//! driven (no register pointer): single-byte commands reset it, start a conversion, read the
//! factory PROM (six calibration coefficients plus a CRC-4) and read the 24-bit ADC result. The
//! driver reads the PROM once in `init()`, waits the full conversion time and applies the integer
//! compensation with the second-order low-temperature correction. Pressure is reported in pascals
//! (1 Pa = 0.01 mbar, the chip's native unit). Construction does no bus access.

//!
//! The MS5611 shares the command set, PROM layout and CRC-4 of the MS5607; only the compensation
//! constants differ, so this module instantiates the generic [`Ms56xxMinimal`] / [`Ms56xxFull`] of
//! [`ms5607`](super::ms5607) with the MS5611 selector.

pub use super::ms5607::{crc4, Conversion, Error};
use super::ms5607::{Ms56xxFull, Ms56xxMinimal, CHIP_MS5611};

/// MS5611 minimal driver — temperature and pressure at OSR 4096 (see [`Ms56xxMinimal`]).
pub type MS5611Minimal<I2C> = Ms56xxMinimal<I2C, CHIP_MS5611>;
/// MS5611 full driver (see [`Ms56xxFull`]).
pub type MS5611Full<I2C> = Ms56xxFull<I2C, CHIP_MS5611>;

#[cfg(test)]
mod tests {
    use super::*;
    use crate::chips::pressure::ms5607::OSR_VALUES;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as I2cTransaction};

    const ADDR: u8 = 0x77;
    const COEFFS: [u16; 6] = [40127, 36924, 23317, 23282, 33464, 28312];
    const D1_EX: u32 = 9085466;
    const D2_EX: u32 = 8569150;

    fn prom() -> [u16; 8] {
        let mut w = [0x3132, COEFFS[0], COEFFS[1], COEFFS[2], COEFFS[3], COEFFS[4], COEFFS[5], 0x5A3 << 4];
        w[7] |= crc4(&w) as u16;
        w
    }

    fn w(bytes: &[u8]) -> I2cTransaction {
        I2cTransaction::write(ADDR, bytes.to_vec())
    }

    fn r(bytes: &[u8]) -> I2cTransaction {
        I2cTransaction::read(ADDR, bytes.to_vec())
    }

    fn adc(v: u32) -> Vec<u8> {
        vec![(v >> 16) as u8, (v >> 8) as u8, v as u8]
    }

    fn init_transactions() -> Vec<I2cTransaction> {
        let mut t = vec![w(&[0x1E])];
        for (n, word) in prom().iter().enumerate() {
            t.push(w(&[0xA0 + 2 * n as u8]));
            t.push(r(&word.to_be_bytes()));
        }
        t
    }

    fn ready_full(extra: Vec<I2cTransaction>) -> MS5611Full<I2cMock> {
        let mut t = init_transactions();
        t.extend(extra);
        let mut s = MS5611Full::new(I2cMock::new(&t), ADDR);
        s.init(&mut NoopDelay).unwrap();
        s
    }

    fn read_cycle(d1: u32, d2: u32) -> Vec<I2cTransaction> {
        vec![w(&[0x58]), w(&[0x00]), r(&adc(d2)), w(&[0x48]), w(&[0x00]), r(&adc(d1))]
    }

    fn close(a: f32, b: f32, tol: f32) -> bool {
        (a - b).abs() <= tol
    }

    #[test]
    fn crc_roundtrip() {
        let p = prom();
        assert_eq!(crc4(&p), (p[7] & 0xF) as u8);
        assert_eq!(crc4(&[0; 8]), 0);
        let mut bad = p;
        bad[3] ^= 0x0100;
        assert_ne!(crc4(&bad), (bad[7] & 0xF) as u8);
    }

    #[test]
    fn init_sequence_and_prom() {
        let mut s = ready_full(vec![]);
        assert_eq!(s.coefficients(), COEFFS);
        assert!(s.prom_crc_ok());
        assert_eq!(s.serial_code(), 0x5A3);
        s.release().done();
    }

    #[test]
    fn init_rejects_bad_crc() {
        let mut t = vec![w(&[0x1E])];
        let mut p = prom();
        p[3] ^= 0x0100;
        for (n, word) in p.iter().enumerate() {
            t.push(w(&[0xA0 + 2 * n as u8]));
            t.push(r(&word.to_be_bytes()));
        }
        let mut s = MS5611Minimal::new(I2cMock::new(&t), ADDR);
        assert_eq!(s.init(&mut NoopDelay), Err(Error::Crc));
        s.i2c.done();
    }

    #[test]
    fn datasheet_example() {
        let s = ready_full(vec![]);
        let (t, p) = s.compensate(D1_EX, D2_EX, true);
        assert!(close(t, 20.07, 0.001));
        assert!(close(p, 100009.0, 0.5));
        assert_eq!(s.compensate(D1_EX, D2_EX, false), (t, p));
        s.release().done();
    }

    #[test]
    fn second_order_branches() {
        let s = ready_full(vec![]);
        let (t, p) = s.compensate(D1_EX, D2_EX - 300_000, true);
        assert!(close(t, 9.55, 0.001) && close(p, 97972.0, 0.5));
        let (t, p) = s.compensate(D1_EX, D2_EX - 300_000, false);
        assert!(close(t, 9.96, 0.001) && close(p, 98061.0, 0.5));
        let (t, p) = s.compensate(D1_EX, D2_EX - 1_200_000, true);
        assert!(close(t, -27.09, 0.001) && close(p, 90615.0, 0.5));
        let (t, p) = s.compensate(D1_EX, D2_EX - 1_200_000, false);
        assert!(close(t, -20.42, 0.001) && close(p, 92219.0, 0.5));
        s.release().done();
    }

    #[test]
    fn minimal_read_commands() {
        let mut t = init_transactions();
        t.extend(read_cycle(D1_EX, D2_EX));
        let mut s = MS5611Minimal::new(I2cMock::new(&t), ADDR);
        s.init(&mut NoopDelay).unwrap();
        let (tc, p) = s.read(&mut NoopDelay).unwrap();
        assert!(close(tc, 20.07, 0.001) && close(p, 100009.0, 0.5));
        s.i2c.done();
    }

    #[test]
    fn adc_zero_is_not_ready() {
        let mut t = init_transactions();
        t.extend([w(&[0x58]), w(&[0x00]), r(&adc(0))]);
        let mut s = MS5611Minimal::new(I2cMock::new(&t), ADDR);
        s.init(&mut NoopDelay).unwrap();
        assert_eq!(s.read(&mut NoopDelay), Err(Error::NotReady));
        s.i2c.done();
    }

    #[test]
    fn single_values_and_raw() {
        let mut extra = read_cycle(D1_EX, D2_EX);
        extra.extend([w(&[0x58]), w(&[0x00]), r(&adc(D2_EX))]);
        extra.extend(read_cycle(D1_EX, D2_EX));
        let mut s = ready_full(extra);
        assert!(close(s.read_pressure(&mut NoopDelay).unwrap(), 100009.0, 0.5));
        assert!(close(s.read_temperature(&mut NoopDelay).unwrap(), 20.07, 0.001));
        assert_eq!(s.read_raw(&mut NoopDelay).unwrap(), (D1_EX, D2_EX));
        s.release().done();
    }

    #[test]
    fn oversampling_commands() {
        let mut extra = vec![];
        for i in 0..5u8 {
            extra.extend([w(&[0x50 | (i << 1)]), w(&[0x00]), r(&adc(D2_EX)), w(&[0x40 | (i << 1)]), w(&[0x00]), r(&adc(D1_EX))]);
        }
        let mut s = ready_full(extra);
        for osr in OSR_VALUES {
            s.set_oversampling(osr).unwrap();
            assert_eq!(s.get_oversampling(), osr);
            s.read(&mut NoopDelay).unwrap();
        }
        assert_eq!(s.set_oversampling(300), Err(Error::InvalidOsr));
        s.release().done();
    }

    #[test]
    fn conversion_time_table() {
        let s = ready_full(vec![]);
        let times: Vec<f32> = OSR_VALUES.iter().map(|&o| s.conversion_time(Some(o)).unwrap()).collect();
        assert_eq!(times, vec![0.0006, 0.00117, 0.00228, 0.00454, 0.00904]);
        assert_eq!(s.conversion_time(None).unwrap(), 0.00904);
        assert_eq!(s.conversion_time(Some(100)), Err(Error::InvalidOsr));
        s.release().done();
    }

    #[test]
    fn non_blocking_conversion() {
        let extra = vec![w(&[0x58]), w(&[0x42]), w(&[0x00]), r(&adc(D1_EX)), w(&[0x00]), r(&adc(0))];
        let mut s = ready_full(extra);
        s.start_conversion(Conversion::Temperature, None).unwrap();
        s.start_conversion(Conversion::Pressure, Some(512)).unwrap();
        assert_eq!(s.start_conversion(Conversion::Pressure, Some(99)), Err(Error::InvalidOsr));
        assert_eq!(s.read_adc().unwrap(), D1_EX);
        assert_eq!(s.read_adc(), Err(Error::NotReady));
        s.release().done();
    }

    #[test]
    fn reset_and_read_prom() {
        let mut extra = init_transactions();
        for (n, word) in prom().iter().enumerate() {
            extra.push(w(&[0xA0 + 2 * n as u8]));
            extra.push(r(&word.to_be_bytes()));
        }
        let mut s = ready_full(extra);
        s.reset(&mut NoopDelay).unwrap();
        assert_eq!(s.read_prom().unwrap(), prom());
        s.release().done();
    }

    #[test]
    fn altitude_formula() {
        let mut s = ready_full([read_cycle(D1_EX, D2_EX), read_cycle(D1_EX, D2_EX)].concat());
        let expected = 44330.0 * (1.0 - libm::powf(100009.0 / 101325.0, 1.0 / 5.255));
        let h = s.altitude(&mut NoopDelay, 101325.0).unwrap();
        assert!(close(h, expected, 0.01) && h > 0.0);
        assert!(close(s.altitude(&mut NoopDelay, 100009.0).unwrap(), 0.0, 0.01));
        s.release().done();
    }

    #[test]
    fn bus_error_propagates() {
        let t = [w(&[0x1E]).with_error(embedded_hal::i2c::ErrorKind::Other)];
        let mut s = MS5611Minimal::new(I2cMock::new(&t), ADDR);
        assert!(matches!(s.init(&mut NoopDelay), Err(Error::Bus(_))));
        s.i2c.done();
    }
}
