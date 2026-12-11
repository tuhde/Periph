//! AD5251 — Dual 64-position I²C digital potentiometer with EEMEM (Analog Devices).
//!
//! Two independent 3-terminal potentiometers (A, W, B) usable as voltage
//! dividers or 2-terminal rheostats. End-to-end resistance `RAB` is 50 kΩ. Each wiper (RDAC) can be stored in nonvolatile
//! memory (EEMEM) and is restored at power-on; until a value is stored the
//! wipers power up at midscale (`32`). The 7-bit I²C address is
//! `0x2C`–`0x2F` (pins AD1, AD0).
//!
//! The chip has no register map: the instruction byte works as a one-byte
//! register pointer (`0x01` RDAC1 = channel 0, `0x03` RDAC3 = channel 1) and
//! is used as the "register" of [`register::write_register`](crate::connection::register::write_register) /
//! [`register::read_register`](crate::connection::register::read_register). Quick commands are single-byte writes. A write
//! to EEMEM (store, user EEMEM write, reset) starts a ≈ 26 ms cycle during
//! which the chip does not acknowledge; those methods take a [`DelayNs`](embedded_hal::delay::DelayNs) and
//! poll with the NOP quick command until the chip answers (timeout 100 ms).
//!
//! Resistances follow `R_WB = D/64 · RAB + RW` and
//! `R_WA = (64 − D)/64 · RAB + RW` — see `specs/adc_dac/ad5251.md`.
//!
//! The AD5251 is the 64-position version of the AD5252 (same instruction set, quick commands and
//! EEMEM), so this module reuses the AD5252 driver with `N` = 64.

use super::ad5252::{AD5252Error, AD525xFull, AD525xMinimal};

/// Default 7-bit I²C address (AD1 = AD0 = GND); `0x2C`–`0x2F` are possible.
pub const AD5251_I2C_ADDRESS: u8 = 0x2C;

/// Errors from the AD5251 drivers.
pub type AD5251Error<E> = AD5252Error<E>;

/// AD5251 — minimal interface: set and read back the wiper position or the
/// wiper-to-B resistance of either channel.
pub type AD5251Minimal<I2C> = AD525xMinimal<I2C, 64>;

/// AD5251 — full interface: extends [`AD5251Minimal`] with ratio and W–A
/// helpers, quick commands (±1 step, ±6 dB), EEMEM store/restore/reset, user
/// EEMEM and the factory RAB tolerance. Channel arguments of the quick
/// commands are `Option<u8>`: `None` addresses both channels.
pub type AD5251Full<I2C> = AD525xFull<I2C, 64>;

#[cfg(test)]
mod tests {
    use super::*;
    use super::super::ad5252::POLL_ATTEMPTS;
    use embedded_hal::i2c::ErrorKind;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as I2cTransaction};

    const ADDR: u8 = AD5251_I2C_ADDRESS;

    fn q(b: u8) -> I2cTransaction {
        I2cTransaction::write(ADDR, vec![b])
    }

    #[test]
    fn minimal_wiper_and_resistance() {
        let transactions = vec![
            I2cTransaction::write(ADDR, vec![0x01, 40]),
            I2cTransaction::write(ADDR, vec![0x03, 60]),
            I2cTransaction::write(ADDR, vec![0x01, 63]),
            I2cTransaction::write(ADDR, vec![0x01, 0]),
            I2cTransaction::write_read(ADDR, vec![0x01], vec![17]),
            I2cTransaction::write_read(ADDR, vec![0x03], vec![99]),
            // set_resistance(25075 ohm) -> D = 32; clamps
            I2cTransaction::write(ADDR, vec![0x01, 32]),
            I2cTransaction::write(ADDR, vec![0x01, 0]),
            I2cTransaction::write(ADDR, vec![0x03, 63]),
            I2cTransaction::write_read(ADDR, vec![0x01], vec![32]),
            I2cTransaction::write_read(ADDR, vec![0x03], vec![0]),
        ];
        let mut i2c = I2cMock::new(&transactions);
        let mut pot = AD5251Minimal::new(i2c.clone(), ADDR, 50000.0, 75.0);
        pot.set_wiper(0, 40).expect("set 0");
        pot.set_wiper(1, 60).expect("set 1");
        pot.set_wiper(0, 300).expect("clamp hi");
        pot.set_wiper(0, -5).expect("clamp lo");
        assert!(matches!(pot.set_wiper(2, 1), Err(AD5251Error::InvalidChannel)));
        assert_eq!(pot.get_wiper(0).expect("get 0"), 17);
        assert_eq!(pot.get_wiper(1).expect("get 1"), 99);
        pot.set_resistance(0, 25075.0).expect("set R");
        pot.set_resistance(0, 0.0).expect("set R lo");
        pot.set_resistance(1, 1.0e6).expect("set R hi");
        assert!((pot.get_resistance(0).expect("R") - 25075.0).abs() < 0.01);
        assert!((pot.get_resistance(1).expect("R") - 75.0).abs() < 0.01);
        i2c.done();
    }

    #[test]
    fn full_helpers() {
        let transactions = vec![
            I2cTransaction::write(ADDR, vec![0x01, 1, 2]),
            I2cTransaction::write(ADDR, vec![0x01, 16]),
            I2cTransaction::write(ADDR, vec![0x01, 63]),
            I2cTransaction::write(ADDR, vec![0x03, 32]),
            I2cTransaction::write_read(ADDR, vec![0x03], vec![32]),
            I2cTransaction::write_read(ADDR, vec![0x03], vec![32]),
        ];
        let mut i2c = I2cMock::new(&transactions);
        let mut pot = AD5251Full::new(i2c.clone(), ADDR, 50000.0, 75.0);
        pot.set_both(1, 2).expect("both");
        pot.set_ratio(0, 0.25).expect("ratio");
        pot.set_ratio(0, 1.0).expect("ratio clamp");
        pot.set_resistance_wa(1, 25075.0).expect("wa");
        assert_eq!(pot.get_ratio(1).expect("ratio"), 0.5);
        assert!((pot.get_resistance_wa(1).expect("wa") - 25075.0).abs() < 0.01);
        i2c.done();
    }

    #[test]
    fn quick_commands() {
        let transactions = vec![
            q(0xD1), q(0xD3), q(0xD8), q(0xA9), q(0xAB), q(0xB0),
            q(0xC1), q(0xC3), q(0xC8), q(0x99), q(0x9B), q(0xA0),
            q(0x80),
        ];
        let mut i2c = I2cMock::new(&transactions);
        let mut pot = AD5251Full::new(i2c.clone(), ADDR, 50000.0, 75.0);
        pot.increment(Some(0)).unwrap();
        pot.increment(Some(1)).unwrap();
        pot.increment(None).unwrap();
        pot.decrement(Some(0)).unwrap();
        pot.decrement(Some(1)).unwrap();
        pot.decrement(None).unwrap();
        pot.double(Some(0)).unwrap();
        pot.double(Some(1)).unwrap();
        pot.double(None).unwrap();
        pot.halve(Some(0)).unwrap();
        pot.halve(Some(1)).unwrap();
        pot.halve(None).unwrap();
        pot.nop().unwrap();
        assert!(matches!(pot.increment(Some(2)), Err(AD5251Error::InvalidChannel)));
        i2c.done();
    }

    #[test]
    fn store_restore_reset_poll() {
        let transactions = vec![
            // store(1): quick command, then ACK polling
            q(0x93), q(0x80),
            // store(0) with two NACKs before the chip answers
            q(0x91),
            q(0x80).with_error(ErrorKind::Other),
            q(0x80).with_error(ErrorKind::Other),
            q(0x80),
            // store(None)
            q(0x91), q(0x80), q(0x93), q(0x80),
            // restore(0), restore(None)
            q(0x89), q(0x80),
            q(0x89), q(0x8B), q(0x80),
            // reset
            q(0xB8), q(0x80),
        ];
        let mut i2c = I2cMock::new(&transactions);
        let mut pot = AD5251Full::new(i2c.clone(), ADDR, 50000.0, 75.0);
        let mut d = NoopDelay::new();
        pot.store(Some(1), &mut d).unwrap();
        pot.store(Some(0), &mut d).unwrap();
        pot.store(None, &mut d).unwrap();
        pot.restore(Some(0)).unwrap();
        pot.restore(None).unwrap();
        pot.reset(&mut d).unwrap();
        i2c.done();
    }

    #[test]
    fn store_timeout() {
        let mut transactions = vec![q(0x91)];
        for _ in 0..POLL_ATTEMPTS {
            transactions.push(q(0x80).with_error(ErrorKind::Other));
        }
        let mut i2c = I2cMock::new(&transactions);
        let mut pot = AD5251Full::new(i2c.clone(), ADDR, 50000.0, 75.0);
        assert!(matches!(pot.store(Some(0), &mut NoopDelay::new()), Err(AD5251Error::Timeout)));
        i2c.done();
    }

    #[test]
    fn user_eemem_and_tolerance() {
        let transactions = vec![
            I2cTransaction::write_read(ADDR, vec![0x24], vec![0x5A]),
            I2cTransaction::write_read(ADDR, vec![0x2F], vec![0xA5]),
            I2cTransaction::write(ADDR, vec![0x29, 0x42]),
            q(0x80),
            // tolerance: datasheet example 0x1C / 0x0F, and a negative one
            I2cTransaction::write_read(ADDR, vec![0x3A], vec![0x1C, 0x0F]),
            I2cTransaction::write_read(ADDR, vec![0x3E], vec![0x82, 0x80]),
            I2cTransaction::write_read(ADDR, vec![0x3A], vec![0x1C, 0x0F]),
        ];
        let mut i2c = I2cMock::new(&transactions);
        let mut pot = AD5251Full::new(i2c.clone(), ADDR, 50000.0, 75.0);
        assert_eq!(pot.read_eemem(4).unwrap(), 0x5A);
        assert_eq!(pot.read_eemem(15).unwrap(), 0xA5);
        pot.write_eemem(9, 0x42, &mut NoopDelay::new()).unwrap();
        assert!(matches!(pot.read_eemem(3), Err(AD5251Error::InvalidChannel)));
        assert!(matches!(pot.write_eemem(16, 0, &mut NoopDelay::new()), Err(AD5251Error::InvalidChannel)));
        assert!((pot.read_tolerance(0).unwrap() - 28.058_59).abs() < 1e-3);
        assert!((pot.read_tolerance(1).unwrap() + 2.5).abs() < 1e-4);
        assert!((pot.rab_actual(0).unwrap() - 64029.297).abs() < 0.05);
        i2c.done();
    }

    #[test]
    fn set_rab_changes_conversion_only() {
        let transactions = vec![
            I2cTransaction::write_read(ADDR, vec![0x01], vec![32]),
            I2cTransaction::write_read(ADDR, vec![0x01], vec![32]),
        ];
        let mut i2c = I2cMock::new(&transactions);
        let mut pot = AD5251Full::new(i2c.clone(), ADDR, 50000.0, 75.0);
        pot.set_rab(50000.0, Some(100.0));
        assert!((pot.get_resistance(0).expect("R") - 25100.0).abs() < 0.01);
        pot.set_rab(10000.0, None);
        assert!((pot.get_resistance(0).expect("R") - 5100.0).abs() < 0.01);
        i2c.done();
    }
}
