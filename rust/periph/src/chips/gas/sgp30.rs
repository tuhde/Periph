//! SGP30 — MOx gas sensor (Sensirion), TVOC and CO₂eq.
//!
//! The SGP30 speaks a command protocol on I²C (fixed address [`ADDRESS`] `0x58`): a 16-bit
//! command is written MSB first, optionally followed by parameter words each with a CRC-8
//! (polynomial `0x31`, init `0xFF`); the response is read in a separate transaction after the
//! measurement duration as 16-bit words, each followed by a CRC-8. There is no register file,
//! so the driver uses plain `write` / `read` transfers.
//!
//! The SGP30 is a **1.8 V device** (VDD and VDDH 1.62–1.98 V). The on-chip air-quality
//! algorithm needs [`Sgp30Minimal::read`] once per second; the caller owns that cadence. The
//! first 15 s after `Init_air_quality` return 400 ppm / 0 ppb.
//!
//! The driver owns the bus, so [`Sgp30Full::soft_reset`] writes the general-call reset to
//! address `0x00` itself; it resets every device on the bus that supports the general call.

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

/// Fixed 7-bit I²C address.
pub const ADDRESS: u8 = 0x58;
/// General-call address used by [`Sgp30Full::soft_reset`].
pub const GENERAL_CALL_ADDRESS: u8 = 0x00;

const CMD_INIT_AIR_QUALITY: u16 = 0x2003;
const CMD_MEASURE_AIR_QUALITY: u16 = 0x2008;
const CMD_GET_BASELINE: u16 = 0x2015;
const CMD_SET_BASELINE: u16 = 0x201E;
const CMD_SET_HUMIDITY: u16 = 0x2061;
const CMD_MEASURE_TEST: u16 = 0x2032;
const CMD_GET_FEATURE_SET: u16 = 0x202F;
const CMD_MEASURE_RAW: u16 = 0x2050;
const CMD_GET_SERIAL_ID: u16 = 0x3682;
const GENERAL_CALL_RESET: u8 = 0x06;
const SELF_TEST_PASSED: u16 = 0xD400;

const INIT_MS: u32 = 10;
const MEASURE_MS: u32 = 12;
const RAW_MS: u32 = 25;
const BASELINE_MS: u32 = 10;
const HUMIDITY_MS: u32 = 10;
const TEST_MS: u32 = 220;
const FEATURE_MS: u32 = 10;
const SERIAL_MS: u32 = 1;
const RESET_MS: u32 = 1;
const CMD_MS: u32 = 10;
const MAX_WORDS: usize = 4;

/// Driver error.
#[derive(Debug, PartialEq, Eq)]
pub enum Error<E> {
    /// I²C transfer failed.
    Bus(E),
    /// CRC-8 of a response word wrong.
    Crc,
    /// Argument out of range.
    InvalidArgument,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

/// One air-quality measurement ([`Sgp30Minimal::read`]).
#[derive(Debug, PartialEq, Eq, Clone, Copy, Default)]
pub struct Measurement {
    /// CO₂ equivalent, ppm (400–60000).
    pub co2eq_ppm: u16,
    /// Total VOC, ppb (0–60000).
    pub tvoc_ppb: u16,
}

/// Sensirion CRC-8 (polynomial `0x31`, init `0xFF`; `crc8(&[0xBE, 0xEF]) == 0x92`).
pub fn crc8(data: &[u8]) -> u8 {
    let mut crc = 0xFFu8;
    for &b in data {
        crc ^= b;
        for _ in 0..8 {
            crc = if crc & 0x80 != 0 { (crc << 1) ^ 0x31 } else { crc << 1 };
        }
    }
    crc
}

/// Absolute humidity in g/m³ from relative humidity (%RH) and temperature (°C):
/// `216.7 × (RH/100 × 6.112 × exp(17.62 T / (243.12 + T))) / (273.15 + T)`.
pub fn absolute_humidity(humidity_rh: f32, temperature_c: f32) -> f32 {
    let t = temperature_c;
    216.7 * (humidity_rh / 100.0 * 6.112 * libm::expf(17.62 * t / (243.12 + t))) / (273.15 + t)
}

/// SGP30 minimal driver — start the air-quality algorithm and read CO₂eq and TVOC.
///
/// Chip defaults (not rewritten): humidity compensation with the on-chip default 11.57 g/m³,
/// no baseline restore.
pub struct Sgp30Minimal<I2C, D> {
    i2c: I2C,
    delay: D,
    addr: u8,
}

impl<I2C: I2c, D: DelayNs> Sgp30Minimal<I2C, D> {
    /// Create a new `Sgp30Minimal`; the constructor does no bus access.
    ///
    /// # Arguments
    /// * `i2c`   — Configured I²C bus implementing [`embedded_hal::i2c::I2c`] (≤ 400 kHz).
    /// * `delay` — Delay provider for the measurement durations.
    /// * `addr`  — 7-bit device address ([`ADDRESS`], `0x58`).
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { i2c, delay, addr }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        (self.i2c, self.delay)
    }

    fn command(&mut self, command: u16, words: &[u16]) -> Result<(), Error<I2C::Error>> {
        if words.len() > MAX_WORDS {
            return Err(Error::InvalidArgument);
        }
        let mut buf = [0u8; 2 + 3 * MAX_WORDS];
        buf[..2].copy_from_slice(&command.to_be_bytes());
        for (i, w) in words.iter().enumerate() {
            let b = w.to_be_bytes();
            buf[2 + 3 * i] = b[0];
            buf[3 + 3 * i] = b[1];
            buf[4 + 3 * i] = crc8(&b);
        }
        self.i2c.write(self.addr, &buf[..2 + 3 * words.len()])?;
        Ok(())
    }

    fn read_words(&mut self, command: u16, words: &mut [u16], delay_ms: u32) -> Result<(), Error<I2C::Error>> {
        let n = words.len();
        if n > 3 {
            return Err(Error::InvalidArgument);
        }
        self.command(command, &[])?;
        self.delay.delay_ms(delay_ms);
        let mut buf = [0u8; 9];
        self.i2c.read(self.addr, &mut buf[..3 * n])?;
        for i in 0..n {
            if crc8(&buf[3 * i..3 * i + 2]) != buf[3 * i + 2] {
                return Err(Error::Crc);
            }
        }
        for (i, w) in words.iter_mut().enumerate() {
            *w = u16::from_be_bytes([buf[3 * i], buf[3 * i + 1]]);
        }
        Ok(())
    }

    fn init_air_quality(&mut self) -> Result<(), Error<I2C::Error>> {
        self.command(CMD_INIT_AIR_QUALITY, &[])?;
        self.delay.delay_ms(INIT_MS);
        Ok(())
    }

    /// Read the serial ID (presence check) and send `Init_air_quality` (10 ms).
    pub fn init(&mut self) -> Result<(), Error<I2C::Error>> {
        let mut w = [0u16; 3];
        self.read_words(CMD_GET_SERIAL_ID, &mut w, SERIAL_MS)?;
        self.init_air_quality()
    }

    /// Measure the air quality (`Measure_air_quality`, `0x2008`, 12 ms) and read CO₂eq and
    /// TVOC with both CRCs checked. Call once per second.
    pub fn read(&mut self) -> Result<Measurement, Error<I2C::Error>> {
        let mut w = [0u16; 2];
        self.read_words(CMD_MEASURE_AIR_QUALITY, &mut w, MEASURE_MS)?;
        Ok(Measurement { co2eq_ppm: w[0], tvoc_ppb: w[1] })
    }
}

/// SGP30 full driver — extends [`Sgp30Minimal`] with single values, the raw H₂/ethanol
/// signals, baseline read-out and restore, absolute-humidity compensation (direct or from
/// relative humidity and temperature), the self-test, feature set, serial ID, the general-call
/// soft reset and raw command access.
pub struct Sgp30Full<I2C, D> {
    inner: Sgp30Minimal<I2C, D>,
}

impl<I2C: I2c, D: DelayNs> Sgp30Full<I2C, D> {
    /// Create the driver; same arguments as [`Sgp30Minimal::new`].
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { inner: Sgp30Minimal::new(i2c, delay, addr) }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }

    /// Read the serial ID and send `Init_air_quality`. See [`Sgp30Minimal::init`].
    pub fn init(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.init()
    }

    /// One air-quality measurement. See [`Sgp30Minimal::read`].
    pub fn read(&mut self) -> Result<Measurement, Error<I2C::Error>> {
        self.inner.read()
    }

    /// Measure and return the CO₂ equivalent in ppm (one air-quality measurement).
    pub fn read_co2eq(&mut self) -> Result<u16, Error<I2C::Error>> {
        Ok(self.inner.read()?.co2eq_ppm)
    }

    /// Measure and return the total VOC in ppb (one air-quality measurement).
    pub fn read_tvoc(&mut self) -> Result<u16, Error<I2C::Error>> {
        Ok(self.inner.read()?.tvoc_ppb)
    }

    /// Read the raw signals (`Measure_raw_signals`, `0x2050`, 25 ms) as `(h2, ethanol)` ticks;
    /// `ln(c / c_ref) = (s_ref - s_out) / 512`.
    pub fn read_raw(&mut self) -> Result<(u16, u16), Error<I2C::Error>> {
        let mut w = [0u16; 2];
        self.inner.read_words(CMD_MEASURE_RAW, &mut w, RAW_MS)?;
        Ok((w[0], w[1]))
    }

    /// Read the algorithm baseline (`Get_baseline`, `0x2015`, 10 ms) as `(co2eq, tvoc)`. Store
    /// it in non-volatile memory and restore it with [`Self::set_baseline`] after
    /// [`Self::init_air_quality`].
    pub fn get_baseline(&mut self) -> Result<(u16, u16), Error<I2C::Error>> {
        let mut w = [0u16; 2];
        self.inner.read_words(CMD_GET_BASELINE, &mut w, BASELINE_MS)?;
        Ok((w[0], w[1]))
    }

    /// Restore the algorithm baseline (`Set_baseline`, `0x201E`, 10 ms); only valid after
    /// `Init_air_quality`. The chip takes (TVOC, CO₂eq); the driver hides the swap.
    pub fn set_baseline(&mut self, co2eq: u16, tvoc: u16) -> Result<(), Error<I2C::Error>> {
        self.inner.command(CMD_SET_BASELINE, &[tvoc, co2eq])?;
        self.inner.delay.delay_ms(BASELINE_MS);
        Ok(())
    }

    /// Set the absolute humidity in g/m³ for compensation (`Set_humidity`, `0x2061`), sent as
    /// `round(g/m³ × 256)` (8.8 fixed point); `0` turns the compensation off. Valid 0 or
    /// 1/256–255.996, otherwise [`Error::InvalidArgument`].
    pub fn set_humidity(&mut self, absolute_humidity_g_m3: f32) -> Result<(), Error<I2C::Error>> {
        if !(absolute_humidity_g_m3 >= 0.0) {
            return Err(Error::InvalidArgument);
        }
        let scaled = libm::floorf(absolute_humidity_g_m3 * 256.0 + 0.5);
        if scaled > 65535.0 {
            return Err(Error::InvalidArgument);
        }
        self.inner.command(CMD_SET_HUMIDITY, &[scaled as u16])?;
        self.inner.delay.delay_ms(HUMIDITY_MS);
        Ok(())
    }

    /// Convert relative humidity (%RH) and temperature (°C) to absolute humidity, set it and
    /// return the value sent in g/m³. See [`absolute_humidity`].
    pub fn set_humidity_from_rh(&mut self, humidity_rh: f32, temperature_c: f32) -> Result<f32, Error<I2C::Error>> {
        let ah = absolute_humidity(humidity_rh, temperature_c);
        self.set_humidity(ah)?;
        Ok(ah)
    }

    /// Send `Init_air_quality` (`0x2003`, 10 ms); restarts the 15 s initialisation phase.
    pub fn init_air_quality(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.init_air_quality()
    }

    /// Run the on-chip self-test (`Measure_test`, `0x2032`, 220 ms); `true` when the result is
    /// `0xD400`. Production test — it disturbs the running algorithm, so call
    /// [`Self::init_air_quality`] afterwards.
    pub fn self_test(&mut self) -> Result<bool, Error<I2C::Error>> {
        let mut w = [0u16; 1];
        self.inner.read_words(CMD_MEASURE_TEST, &mut w, TEST_MS)?;
        Ok(w[0] == SELF_TEST_PASSED)
    }

    /// Read the feature-set version (`0x202F`, 10 ms), e.g. `0x0020`.
    pub fn feature_set(&mut self) -> Result<u16, Error<I2C::Error>> {
        let mut w = [0u16; 1];
        self.inner.read_words(CMD_GET_FEATURE_SET, &mut w, FEATURE_MS)?;
        Ok(w[0])
    }

    /// Read the 48-bit serial ID (`0x3682`, 0.5 ms): `word0 << 32 | word1 << 16 | word2`.
    pub fn serial_id(&mut self) -> Result<u64, Error<I2C::Error>> {
        let mut w = [0u16; 3];
        self.inner.read_words(CMD_GET_SERIAL_ID, &mut w, SERIAL_MS)?;
        Ok(((w[0] as u64) << 32) | ((w[1] as u64) << 16) | w[2] as u64)
    }

    /// Send the general-call soft reset (`0x06` to address `0x00`), wait 1 ms and re-run
    /// [`Self::init_air_quality`]. Resets every device on the bus that supports the general
    /// call — use a dedicated bus.
    pub fn soft_reset(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.i2c.write(GENERAL_CALL_ADDRESS, &[GENERAL_CALL_RESET])?;
        self.inner.delay.delay_ms(RESET_MS);
        self.inner.init_air_quality()
    }

    /// Raw read: write a 16-bit command, wait 10 ms and read one CRC-checked word.
    pub fn read_word(&mut self, command: u16) -> Result<u16, Error<I2C::Error>> {
        let mut w = [0u16; 1];
        self.inner.read_words(command, &mut w, CMD_MS)?;
        Ok(w[0])
    }

    /// Raw write: a 16-bit command followed by parameter bytes (MSB-first words without CRCs,
    /// even length, at most 8 bytes); the driver appends a CRC to every word and waits 10 ms.
    pub fn write_command(&mut self, command: u16, data: &[u8]) -> Result<(), Error<I2C::Error>> {
        if data.len() % 2 != 0 || data.len() > 2 * MAX_WORDS {
            return Err(Error::InvalidArgument);
        }
        let mut w = [0u16; MAX_WORDS];
        for (i, pair) in data.chunks(2).enumerate() {
            w[i] = u16::from_be_bytes([pair[0], pair[1]]);
        }
        self.inner.command(command, &w[..data.len() / 2])?;
        self.inner.delay.delay_ms(CMD_MS);
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal::i2c::ErrorKind;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as T};
    use std::vec;
    use std::vec::Vec as StdVec;

    const A: u8 = ADDRESS;

    fn words(ws: &[u16]) -> StdVec<u8> {
        ws.iter()
            .flat_map(|w| {
                let b = w.to_be_bytes();
                [b[0], b[1], crc8(&b)]
            })
            .collect()
    }

    fn cmd(c: u16, args: &[u16]) -> T {
        let mut v = c.to_be_bytes().to_vec();
        v.extend(words(args));
        T::write(A, v)
    }

    fn rd(c: u16, ws: &[u16]) -> [T; 2] {
        [cmd(c, &[]), T::read(A, words(ws))]
    }

    fn seq(parts: &[&[T]]) -> StdVec<T> {
        parts.iter().flat_map(|p| p.iter().cloned()).collect()
    }

    fn init_t() -> StdVec<T> {
        seq(&[&rd(CMD_GET_SERIAL_ID, &[0x0000, 0x0123, 0x4567]), &[cmd(CMD_INIT_AIR_QUALITY, &[])]])
    }

    #[test]
    fn crc_matches_datasheet() {
        assert_eq!(crc8(&[0xBE, 0xEF]), 0x92);
    }

    #[test]
    fn minimal_init_and_read() {
        let t = seq(&[&init_t(), &rd(CMD_MEASURE_AIR_QUALITY, &[400, 0]), &rd(CMD_MEASURE_AIR_QUALITY, &[812, 1234])]);
        let mut m = Sgp30Minimal::new(I2cMock::new(&t), NoopDelay, A);
        m.init().unwrap();
        assert_eq!(m.read().unwrap(), Measurement { co2eq_ppm: 400, tvoc_ppb: 0 });
        assert_eq!(m.read().unwrap(), Measurement { co2eq_ppm: 812, tvoc_ppb: 1234 });
        m.release().0.done();
    }

    #[test]
    fn crc_error_and_bus_error() {
        let mut bad = words(&[812, 1234]);
        bad[5] ^= 0xFF;
        let t = [
            cmd(CMD_MEASURE_AIR_QUALITY, &[]),
            T::read(A, bad),
            cmd(CMD_MEASURE_AIR_QUALITY, &[]),
            T::read(A, vec![0; 6]).with_error(ErrorKind::Other),
        ];
        let mut m = Sgp30Minimal::new(I2cMock::new(&t), NoopDelay, A);
        assert_eq!(m.read(), Err(Error::Crc));
        assert_eq!(m.read(), Err(Error::Bus(ErrorKind::Other)));
        m.release().0.done();
    }

    #[test]
    fn single_values_and_raw() {
        let t = seq(&[
            &rd(CMD_MEASURE_AIR_QUALITY, &[60000, 5]),
            &rd(CMD_MEASURE_AIR_QUALITY, &[400, 60000]),
            &rd(CMD_MEASURE_RAW, &[13600, 18200]),
        ]);
        let mut f = Sgp30Full::new(I2cMock::new(&t), NoopDelay, A);
        assert_eq!(f.read_co2eq().unwrap(), 60000);
        assert_eq!(f.read_tvoc().unwrap(), 60000);
        assert_eq!(f.read_raw().unwrap(), (13600, 18200));
        f.release().0.done();
    }

    #[test]
    fn baseline_swaps_order() {
        let t = seq(&[&rd(CMD_GET_BASELINE, &[0x8A3C, 0x91B2]), &[cmd(CMD_SET_BASELINE, &[0x91B2, 0x8A3C])]]);
        let mut f = Sgp30Full::new(I2cMock::new(&t), NoopDelay, A);
        let (co2eq, tvoc) = f.get_baseline().unwrap();
        assert_eq!((co2eq, tvoc), (0x8A3C, 0x91B2));
        f.set_baseline(co2eq, tvoc).unwrap();
        f.release().0.done();
    }

    #[test]
    fn humidity_fixed_point() {
        let ah = absolute_humidity(50.0, 25.0);
        assert!((ah - 11.5).abs() < 0.1);
        let t = [
            cmd(CMD_SET_HUMIDITY, &[0x0F80]),
            cmd(CMD_SET_HUMIDITY, &[0x0000]),
            cmd(CMD_SET_HUMIDITY, &[0x0B92]),
            cmd(CMD_SET_HUMIDITY, &[0xFFFF]),
            cmd(CMD_SET_HUMIDITY, &[libm::floorf(ah * 256.0 + 0.5) as u16]),
        ];
        let mut f = Sgp30Full::new(I2cMock::new(&t), NoopDelay, A);
        f.set_humidity(15.5).unwrap();
        f.set_humidity(0.0).unwrap();
        f.set_humidity(11.57).unwrap();
        f.set_humidity(255.996).unwrap();
        assert_eq!(f.set_humidity(256.0), Err(Error::InvalidArgument));
        assert_eq!(f.set_humidity(-1.0), Err(Error::InvalidArgument));
        assert!((f.set_humidity_from_rh(50.0, 25.0).unwrap() - ah).abs() < 1e-6);
        f.release().0.done();
    }

    #[test]
    fn diagnostics() {
        let t = seq(&[
            &[cmd(CMD_INIT_AIR_QUALITY, &[])],
            &rd(CMD_MEASURE_TEST, &[0xD400]),
            &rd(CMD_MEASURE_TEST, &[0x0000]),
            &rd(CMD_GET_FEATURE_SET, &[0x0020]),
            &rd(CMD_GET_SERIAL_ID, &[0x0000, 0x0123, 0x4567]),
            &rd(CMD_GET_SERIAL_ID, &[0xFFFF, 0xFFFF, 0xFFFF]),
            &[T::write(GENERAL_CALL_ADDRESS, vec![0x06]), cmd(CMD_INIT_AIR_QUALITY, &[])],
        ]);
        let mut f = Sgp30Full::new(I2cMock::new(&t), NoopDelay, A);
        f.init_air_quality().unwrap();
        assert!(f.self_test().unwrap());
        assert!(!f.self_test().unwrap());
        assert_eq!(f.feature_set().unwrap(), 0x0020);
        assert_eq!(f.serial_id().unwrap(), 0x0000_0123_4567);
        assert_eq!(f.serial_id().unwrap(), 0xFFFF_FFFF_FFFF);
        f.soft_reset().unwrap();
        f.release().0.done();
    }

    #[test]
    fn raw_access() {
        let t = seq(&[
            &rd(0x202F, &[0xBEEF]),
            &[T::write(A, vec![0x20, 0x61, 0xBE, 0xEF, 0x92]), T::write(A, vec![0x20, 0x03])],
        ]);
        let mut f = Sgp30Full::new(I2cMock::new(&t), NoopDelay, A);
        assert_eq!(f.read_word(0x202F).unwrap(), 0xBEEF);
        f.write_command(0x2061, &[0xBE, 0xEF]).unwrap();
        f.write_command(0x2003, &[]).unwrap();
        assert_eq!(f.write_command(0x2061, &[0x01]), Err(Error::InvalidArgument));
        f.release().0.done();
    }
}
