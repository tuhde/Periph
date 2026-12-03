//! SPS30 — laser particulate matter sensor (Sensirion), I²C driver.
//!
//! The SPS30 speaks a pointer protocol on I²C (fixed address [`ADDRESS`] `0x69`, SEL tied to
//! GND before power-up): a 16-bit pointer address is written MSB first ("set pointer"),
//! optionally followed by data words each with a CRC-8 (polynomial `0x31`, init `0xFF`); a read
//! returns 16-bit words, each followed by a CRC-8. The pointer itself carries no CRC. There is
//! no register file, so the driver uses plain `write` / `read` transfers.
//!
//! In measurement mode the module delivers one sample per second: mass concentrations PM1.0,
//! PM2.5, PM4.0, PM10 (µg/m³), cumulative number concentrations PM0.5 … PM10 (1/cm³) and the
//! typical particle size (µm), each a big-endian IEEE-754 float.

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

/// Fixed 7-bit I²C address.
pub const ADDRESS: u8 = 0x69;

const PTR_START_MEASUREMENT: u16 = 0x0010;
const PTR_STOP_MEASUREMENT: u16 = 0x0104;
const PTR_READ_DATA_READY: u16 = 0x0202;
const PTR_READ_MEASURED_VALUES: u16 = 0x0300;
const PTR_AUTO_CLEANING_INTERVAL: u16 = 0x8004;
const PTR_START_FAN_CLEANING: u16 = 0x5607;
const PTR_ARTICLE_CODE: u16 = 0xD025;
const PTR_SERIAL_NUMBER: u16 = 0xD033;
const PTR_RESET: u16 = 0xD304;

const MEASUREMENT_MODE: u16 = 0x0300; // data bytes 0x03 (mode), 0x00 (dummy)
const COMMAND_MS: u32 = 20;
const RESET_MS: u32 = 100;
const FAN_CLEANING_MS: u32 = 10_000;
const POLL_MS: u32 = 100;
const POLL_COUNT: usize = 40; // 1 s sampling interval + 3 s margin
const STRING_WORDS: usize = 16; // 32 characters, 2 per word + CRC
const VALUE_WORDS: usize = 20; // 10 floats
const MAX_WORDS: usize = 4;

/// Driver error.
#[derive(Debug, PartialEq, Eq)]
pub enum Error<E> {
    /// I²C transfer failed.
    Bus(E),
    /// CRC-8 of a response word wrong.
    Crc,
    /// No new sample within 4 s (is the measurement started?).
    Timeout,
    /// Argument out of range.
    InvalidArgument,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

/// Mass concentrations in µg/m³ ([`Sps30Minimal::read`]).
#[derive(Debug, PartialEq, Clone, Copy, Default)]
pub struct Mass {
    /// PM1.0 in µg/m³.
    pub pm1_0: f32,
    /// PM2.5 in µg/m³.
    pub pm2_5: f32,
    /// PM4.0 in µg/m³.
    pub pm4_0: f32,
    /// PM10 in µg/m³.
    pub pm10: f32,
}

/// Cumulative number concentrations in 1/cm³ (particles from 0.3 µm up to the bin size).
#[derive(Debug, PartialEq, Clone, Copy, Default)]
pub struct NumberConcentration {
    /// 0.3–0.5 µm, 1/cm³.
    pub nc0_5: f32,
    /// 0.3–1.0 µm, 1/cm³.
    pub nc1_0: f32,
    /// 0.3–2.5 µm, 1/cm³.
    pub nc2_5: f32,
    /// 0.3–4.0 µm, 1/cm³.
    pub nc4_0: f32,
    /// 0.3–10 µm, 1/cm³.
    pub nc10: f32,
}

/// All ten measured values ([`Sps30Full::read_all`]).
#[derive(Debug, PartialEq, Clone, Copy, Default)]
pub struct Measurement {
    /// Mass concentrations in µg/m³.
    pub mass: Mass,
    /// Number concentrations in 1/cm³.
    pub number: NumberConcentration,
    /// Typical particle size in µm.
    pub typical_size_um: f32,
}

/// Device information string (article code or serial number), up to 32 ASCII characters.
#[derive(Debug, PartialEq, Eq, Clone, Copy, Default)]
pub struct DeviceString {
    bytes: [u8; 32],
    len: usize,
}

impl DeviceString {
    /// The string (non-ASCII bytes make it empty).
    pub fn as_str(&self) -> &str {
        core::str::from_utf8(&self.bytes[..self.len]).unwrap_or("")
    }

    /// The raw characters without the terminating zero.
    pub fn as_bytes(&self) -> &[u8] {
        &self.bytes[..self.len]
    }
}

/// Sensirion CRC-8 (polynomial `0x31`, init `0xFF`; `crc8(&[0xBE, 0xEF]) == 0x92`).
pub fn crc8(data: &[u8]) -> u8 {
    let mut crc: u8 = 0xFF;
    for &b in data {
        crc ^= b;
        for _ in 0..8 {
            crc = if crc & 0x80 != 0 { (crc << 1) ^ 0x31 } else { crc << 1 };
        }
    }
    crc
}

/// SPS30 minimal driver — read the four mass concentrations with one call.
///
/// [`Sps30Minimal::init`] reads the article code (presence check) and starts the measurement
/// (the fan starts; first valid values after < 8 s). The auto-cleaning interval is left at the
/// stored value (default 7 days, not rewritten).
pub struct Sps30Minimal<I2C, D> {
    i2c: I2C,
    delay: D,
    addr: u8,
}

impl<I2C: I2c, D: DelayNs> Sps30Minimal<I2C, D> {
    /// Create a new `Sps30Minimal`; the constructor does no bus access.
    ///
    /// # Arguments
    /// * `i2c`   — Configured I²C bus implementing [`embedded_hal::i2c::I2c`] (≤ 100 kHz).
    /// * `delay` — Delay provider for the command and polling waits.
    /// * `addr`  — 7-bit device address ([`ADDRESS`], `0x69`).
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { i2c, delay, addr }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        (self.i2c, self.delay)
    }

    fn write_pointer(&mut self, pointer: u16, words: &[u16]) -> Result<(), Error<I2C::Error>> {
        if words.len() > MAX_WORDS {
            return Err(Error::InvalidArgument);
        }
        let mut buf = [0u8; 2 + 3 * MAX_WORDS];
        buf[..2].copy_from_slice(&pointer.to_be_bytes());
        for (i, w) in words.iter().enumerate() {
            let b = w.to_be_bytes();
            buf[2 + 3 * i] = b[0];
            buf[3 + 3 * i] = b[1];
            buf[4 + 3 * i] = crc8(&b);
        }
        self.i2c.write(self.addr, &buf[..2 + 3 * words.len()])?;
        Ok(())
    }

    fn command(&mut self, pointer: u16, words: &[u16]) -> Result<(), Error<I2C::Error>> {
        self.write_pointer(pointer, words)?;
        self.delay.delay_ms(COMMAND_MS);
        Ok(())
    }

    /// Set the pointer and read `out.len() / 2` CRC-checked words into `out`.
    fn read_bytes(&mut self, pointer: u16, out: &mut [u8]) -> Result<(), Error<I2C::Error>> {
        let n = out.len() / 2;
        if n > VALUE_WORDS {
            return Err(Error::InvalidArgument);
        }
        self.write_pointer(pointer, &[])?;
        let mut buf = [0u8; 3 * VALUE_WORDS];
        self.i2c.read(self.addr, &mut buf[..3 * n])?;
        for i in 0..n {
            if crc8(&buf[3 * i..3 * i + 2]) != buf[3 * i + 2] {
                return Err(Error::Crc);
            }
        }
        for i in 0..n {
            out[2 * i] = buf[3 * i];
            out[2 * i + 1] = buf[3 * i + 1];
        }
        Ok(())
    }

    fn read_string(&mut self, pointer: u16) -> Result<DeviceString, Error<I2C::Error>> {
        let mut s = DeviceString::default();
        let mut raw = [0u8; 2 * STRING_WORDS];
        self.read_bytes(pointer, &mut raw)?;
        let len = raw.iter().position(|&b| b == 0).unwrap_or(raw.len());
        s.bytes = raw;
        s.len = len;
        Ok(s)
    }

    fn is_ready(&mut self) -> Result<bool, Error<I2C::Error>> {
        let mut b = [0u8; 2];
        self.read_bytes(PTR_READ_DATA_READY, &mut b)?;
        Ok(b[1] == 0x01)
    }

    fn read_values(&mut self) -> Result<Measurement, Error<I2C::Error>> {
        let mut ready = false;
        for _ in 0..POLL_COUNT {
            if self.is_ready()? {
                ready = true;
                break;
            }
            self.delay.delay_ms(POLL_MS);
        }
        if !ready {
            return Err(Error::Timeout);
        }
        let mut raw = [0u8; 2 * VALUE_WORDS];
        self.read_bytes(PTR_READ_MEASURED_VALUES, &mut raw)?;
        let f = |i: usize| f32::from_be_bytes([raw[4 * i], raw[4 * i + 1], raw[4 * i + 2], raw[4 * i + 3]]);
        Ok(Measurement {
            mass: Mass { pm1_0: f(0), pm2_5: f(1), pm4_0: f(2), pm10: f(3) },
            number: NumberConcentration { nc0_5: f(4), nc1_0: f(5), nc2_5: f(6), nc4_0: f(7), nc10: f(8) },
            typical_size_um: f(9),
        })
    }

    fn start_measurement(&mut self) -> Result<(), Error<I2C::Error>> {
        self.command(PTR_START_MEASUREMENT, &[MEASUREMENT_MODE])
    }

    /// Read the article code (presence check) and start the measurement (`0x0010`, 20 ms).
    pub fn init(&mut self) -> Result<(), Error<I2C::Error>> {
        self.read_string(PTR_ARTICLE_CODE)?;
        self.start_measurement()
    }

    /// Wait for the next sample and return the mass concentrations in µg/m³.
    ///
    /// Polls the data-ready flag (`0x0202`) every 100 ms for up to 4 s (the 1 s sampling
    /// interval plus 3 s), then reads `0x0300` (60 bytes, 20 CRCs).
    pub fn read(&mut self) -> Result<Mass, Error<I2C::Error>> {
        Ok(self.read_values()?.mass)
    }
}

/// SPS30 full driver — extends [`Sps30Minimal`] with all ten measured values, the data-ready
/// flag, start/stop, the auto-cleaning interval, manual fan cleaning, article code, serial
/// number, reset and raw pointer access.
pub struct Sps30Full<I2C, D> {
    inner: Sps30Minimal<I2C, D>,
}

impl<I2C: I2c, D: DelayNs> Sps30Full<I2C, D> {
    /// Create the driver; same arguments as [`Sps30Minimal::new`].
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { inner: Sps30Minimal::new(i2c, delay, addr) }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }

    /// Read the article code and start the measurement. See [`Sps30Minimal::init`].
    pub fn init(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.init()
    }

    /// Wait for the next sample and return the mass concentrations. See [`Sps30Minimal::read`].
    pub fn read(&mut self) -> Result<Mass, Error<I2C::Error>> {
        self.inner.read()
    }

    /// Wait for the next sample and return all ten values.
    pub fn read_all(&mut self) -> Result<Measurement, Error<I2C::Error>> {
        self.inner.read_values()
    }

    /// Wait for the next sample and return the five number-concentration bins in 1/cm³.
    pub fn read_number_concentration(&mut self) -> Result<NumberConcentration, Error<I2C::Error>> {
        Ok(self.inner.read_values()?.number)
    }

    /// Read the data-ready flag (`0x0202`); `true` if a new measurement is ready.
    pub fn data_ready(&mut self) -> Result<bool, Error<I2C::Error>> {
        self.inner.is_ready()
    }

    /// Start the measurement (`0x0010`, argument `0x03 0x00`); the fan starts.
    pub fn start(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.start_measurement()
    }

    /// Stop the measurement (`0x0104`); the module returns to Idle mode.
    pub fn stop(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.command(PTR_STOP_MEASUREMENT, &[])
    }

    /// Write the auto-cleaning interval in seconds (`0x8004`; 0 disables auto cleaning).
    ///
    /// The value is stored permanently in non-volatile memory — call rarely. A read returns the
    /// old value until the next start or reset.
    pub fn set_cleaning_interval(&mut self, seconds: u32) -> Result<(), Error<I2C::Error>> {
        self.inner.command(PTR_AUTO_CLEANING_INTERVAL, &[(seconds >> 16) as u16, seconds as u16])
    }

    /// Read the auto-cleaning interval in seconds (`0x8004`; 0 = disabled, default 604800).
    pub fn get_cleaning_interval(&mut self) -> Result<u32, Error<I2C::Error>> {
        let mut b = [0u8; 4];
        self.inner.read_bytes(PTR_AUTO_CLEANING_INTERVAL, &mut b)?;
        Ok(u32::from_be_bytes(b))
    }

    /// Start a manual fan cleaning (`0x5607`) and wait 10 s.
    ///
    /// Only valid in measurement mode; the values are not updated while the fan runs at maximum
    /// speed.
    pub fn start_fan_cleaning(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.write_pointer(PTR_START_FAN_CLEANING, &[])?;
        self.inner.delay.delay_ms(FAN_CLEANING_MS);
        Ok(())
    }

    /// Read the article code (`0xD025`), up to 32 ASCII characters.
    pub fn article_code(&mut self) -> Result<DeviceString, Error<I2C::Error>> {
        self.inner.read_string(PTR_ARTICLE_CODE)
    }

    /// Read the serial number (`0xD033`), up to 32 ASCII characters.
    pub fn serial_number(&mut self) -> Result<DeviceString, Error<I2C::Error>> {
        self.inner.read_string(PTR_SERIAL_NUMBER)
    }

    /// Software reset (`0xD304`); waits 100 ms and leaves the module in Idle mode.
    pub fn reset(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.write_pointer(PTR_RESET, &[])?;
        self.inner.delay.delay_ms(RESET_MS);
        Ok(())
    }

    /// Raw read: set a 16-bit pointer and read one CRC-checked word (its two data bytes).
    pub fn read_word(&mut self, pointer: u16) -> Result<[u8; 2], Error<I2C::Error>> {
        let mut b = [0u8; 2];
        self.inner.read_bytes(pointer, &mut b)?;
        Ok(b)
    }

    /// Raw write: a 16-bit pointer followed by data words (MSB first, without CRCs; an even
    /// number of bytes, at most 8), each with its CRC appended by the driver; waits 20 ms.
    pub fn write_command(&mut self, pointer: u16, data: &[u8]) -> Result<(), Error<I2C::Error>> {
        if data.len() % 2 != 0 || data.len() > 2 * MAX_WORDS {
            return Err(Error::InvalidArgument);
        }
        let mut w = [0u16; MAX_WORDS];
        for (i, pair) in data.chunks(2).enumerate() {
            w[i] = u16::from_be_bytes([pair[0], pair[1]]);
        }
        self.inner.command(pointer, &w[..data.len() / 2])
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

    /// Delay that records every wait.
    #[derive(Default)]
    struct RecDelay(StdVec<u32>);
    impl DelayNs for RecDelay {
        fn delay_ns(&mut self, ns: u32) {
            self.0.push(ns / 1_000_000);
        }
        fn delay_ms(&mut self, ms: u32) {
            self.0.push(ms);
        }
    }

    fn words(data: &[u8]) -> StdVec<u8> {
        data.chunks(2).flat_map(|p| [p[0], p[1], crc8(p)]).collect()
    }

    fn ptr(p: u16, data: &[u8]) -> T {
        let mut v = p.to_be_bytes().to_vec();
        v.extend(words(data));
        T::write(A, v)
    }

    fn rd(p: u16, data: &[u8]) -> [T; 2] {
        [ptr(p, &[]), T::read(A, words(data))]
    }

    fn string(s: &str) -> StdVec<u8> {
        let mut b = vec![0u8; 32];
        b[..s.len()].copy_from_slice(s.as_bytes());
        b
    }

    fn measured() -> StdVec<u8> {
        [1.5f32, 2.25, 3.0, 4.75, 10.0, 12.5, 13.0, 13.5, 14.0, 0.5]
            .iter()
            .flat_map(|v| v.to_be_bytes())
            .collect()
    }

    fn seq(parts: &[&[T]]) -> StdVec<T> {
        parts.iter().flat_map(|p| p.iter().cloned()).collect()
    }

    const START: [u8; 5] = [0x00, 0x10, 0x03, 0x00, 0xAC];

    #[test]
    fn crc_matches_datasheet() {
        assert_eq!(crc8(&[0xBE, 0xEF]), 0x92);
        assert_eq!(crc8(&[0x03, 0x00]), 0xAC);
        assert_eq!(crc8(&[0x00, 0x00]), 0x81);
    }

    #[test]
    fn minimal_init_and_read() {
        let t = seq(&[
            &rd(PTR_ARTICLE_CODE, &string("00080000")),
            &[T::write(A, START.to_vec())],
            &rd(PTR_READ_DATA_READY, &[0, 0]),
            &rd(PTR_READ_DATA_READY, &[0, 1]),
            &rd(PTR_READ_MEASURED_VALUES, &measured()),
        ]);
        let mut m = Sps30Minimal::new(I2cMock::new(&t), RecDelay::default(), A);
        m.init().unwrap();
        assert_eq!(m.read().unwrap(), Mass { pm1_0: 1.5, pm2_5: 2.25, pm4_0: 3.0, pm10: 4.75 });
        let (mut i2c, d) = m.release();
        i2c.done();
        assert_eq!(d.0, vec![20, 100]);
    }

    #[test]
    fn timeout_crc_and_bus_errors() {
        let mut t = StdVec::new();
        for _ in 0..POLL_COUNT {
            t.extend(rd(PTR_READ_DATA_READY, &[0, 0]));
        }
        let mut bad = words(&measured());
        bad[58] ^= 0x01;
        t.extend(rd(PTR_READ_DATA_READY, &[0, 1]));
        t.push(ptr(PTR_READ_MEASURED_VALUES, &[]));
        t.push(T::read(A, bad));
        t.push(ptr(PTR_READ_DATA_READY, &[]));
        t.push(T::read(A, vec![0; 3]).with_error(ErrorKind::Other));
        let mut m = Sps30Minimal::new(I2cMock::new(&t), RecDelay::default(), A);
        assert_eq!(m.read(), Err(Error::Timeout));
        assert_eq!(m.read(), Err(Error::Crc));
        assert_eq!(m.read(), Err(Error::Bus(ErrorKind::Other)));
        let (mut i2c, d) = m.release();
        i2c.done();
        assert_eq!(d.0.iter().sum::<u32>(), 4000);
    }

    #[test]
    fn init_crc_error_does_not_start() {
        let mut bad = words(&string("00080000"));
        bad[2] ^= 0xFF;
        let t = [ptr(PTR_ARTICLE_CODE, &[]), T::read(A, bad)];
        let mut m = Sps30Minimal::new(I2cMock::new(&t), NoopDelay, A);
        assert_eq!(m.init(), Err(Error::Crc));
        m.release().0.done();
    }

    #[test]
    fn full_values() {
        let t = seq(&[
            &rd(PTR_READ_DATA_READY, &[0, 1]),
            &rd(PTR_READ_MEASURED_VALUES, &measured()),
            &rd(PTR_READ_DATA_READY, &[0, 1]),
            &rd(PTR_READ_MEASURED_VALUES, &measured()),
            &rd(PTR_READ_DATA_READY, &[0, 1]),
            &rd(PTR_READ_DATA_READY, &[1, 0]),
        ]);
        let mut s = Sps30Full::new(I2cMock::new(&t), NoopDelay, A);
        let all = s.read_all().unwrap();
        assert_eq!(all.mass, Mass { pm1_0: 1.5, pm2_5: 2.25, pm4_0: 3.0, pm10: 4.75 });
        assert_eq!(all.typical_size_um, 0.5);
        let n = s.read_number_concentration().unwrap();
        assert_eq!(n, NumberConcentration { nc0_5: 10.0, nc1_0: 12.5, nc2_5: 13.0, nc4_0: 13.5, nc10: 14.0 });
        assert!(s.data_ready().unwrap());
        assert!(!s.data_ready().unwrap());
        s.release().0.done();
    }

    #[test]
    fn commands_and_cleaning() {
        let t = seq(&[
            &[ptr(PTR_STOP_MEASUREMENT, &[]), T::write(A, START.to_vec())],
            &[ptr(PTR_AUTO_CLEANING_INTERVAL, &[0x00, 0x05, 0x46, 0x00])],
            &[ptr(PTR_AUTO_CLEANING_INTERVAL, &[0xFF, 0xFF, 0xFF, 0xFF])],
            &rd(PTR_AUTO_CLEANING_INTERVAL, &[0x00, 0x09, 0x3A, 0x80]),
            &[ptr(PTR_START_FAN_CLEANING, &[]), ptr(PTR_RESET, &[])],
        ]);
        let mut s = Sps30Full::new(I2cMock::new(&t), RecDelay::default(), A);
        s.stop().unwrap();
        s.start().unwrap();
        s.set_cleaning_interval(345_600).unwrap();
        s.set_cleaning_interval(u32::MAX).unwrap();
        assert_eq!(s.get_cleaning_interval().unwrap(), 604_800);
        s.start_fan_cleaning().unwrap();
        s.reset().unwrap();
        let (mut i2c, d) = s.release();
        i2c.done();
        assert_eq!(d.0, vec![20, 20, 20, 20, 10_000, 100]);
    }

    #[test]
    fn identity_strings() {
        let t = seq(&[
            &rd(PTR_ARTICLE_CODE, &string("00080000")),
            &rd(PTR_SERIAL_NUMBER, &string("AB12CD34EF56GH78")),
            &rd(PTR_SERIAL_NUMBER, &[b'X'; 32]),
        ]);
        let mut s = Sps30Full::new(I2cMock::new(&t), NoopDelay, A);
        assert_eq!(s.article_code().unwrap().as_str(), "00080000");
        assert_eq!(s.serial_number().unwrap().as_str(), "AB12CD34EF56GH78");
        assert_eq!(s.serial_number().unwrap().as_bytes(), &[b'X'; 32]);
        s.release().0.done();
    }

    #[test]
    fn raw_access() {
        let t = seq(&[
            &rd(PTR_READ_DATA_READY, &[0xBE, 0xEF]),
            &[T::write(A, START.to_vec()), ptr(PTR_STOP_MEASUREMENT, &[])],
        ]);
        let mut s = Sps30Full::new(I2cMock::new(&t), NoopDelay, A);
        assert_eq!(s.read_word(0x0202).unwrap(), [0xBE, 0xEF]);
        s.write_command(0x0010, &[0x03, 0x00]).unwrap();
        s.write_command(0x0104, &[]).unwrap();
        assert_eq!(s.write_command(0x0010, &[0x03]), Err(Error::InvalidArgument));
        s.release().0.done();
    }
}
