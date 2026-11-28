//! SCD30 — NDIR CO₂, temperature and humidity sensor module (Sensirion).
//!
//! The SCD30 speaks a command protocol on I²C (fixed address [`ADDRESS`] `0x61`): a 16-bit
//! command is written MSB first, optionally followed by a 16-bit argument and its CRC-8; a
//! response is read in a separate transaction at least 3 ms later as 16-bit words, each followed
//! by a CRC-8 (polynomial `0x31`, init `0xFF`). There is no register file, so the driver uses
//! plain `write` / `read` transfers.
//!
//! The module stretches SCL for up to about 150 ms; the I²C master must support clock
//! stretching (otherwise lower the bus to 50 kHz or use a bit-banged bus). Keep the bus at
//! 100 kHz or below.
//!
//! Without a clock in `embedded-hal`, [`Scd30Minimal::read`] polls the data-ready status every
//! 100 ms up to `(interval + 1 s) / 100 ms` times. Settings written by the setters (interval,
//! ASC, FRC, temperature offset, altitude) are stored in the module's non-volatile memory and
//! never rewritten by [`Scd30Minimal::init`].

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

/// Fixed 7-bit I²C address.
pub const ADDRESS: u8 = 0x61;

const CMD_START: u16 = 0x0010;
const CMD_STOP: u16 = 0x0104;
const CMD_INTERVAL: u16 = 0x4600;
const CMD_DATA_READY: u16 = 0x0202;
const CMD_READ_MEASUREMENT: u16 = 0x0300;
const CMD_ASC: u16 = 0x5306;
const CMD_FRC: u16 = 0x5204;
const CMD_TEMPERATURE_OFFSET: u16 = 0x5403;
const CMD_ALTITUDE: u16 = 0x5102;
const CMD_FIRMWARE: u16 = 0xD100;
const CMD_SOFT_RESET: u16 = 0xD304;

const READ_DELAY_MS: u32 = 3;
const POLL_MS: u32 = 100;
const MARGIN_MS: u32 = 1000;
const RESET_MS: u32 = 2000;

/// Driver error.
#[derive(Debug, PartialEq, Eq)]
pub enum Error<E> {
    /// I²C transfer failed.
    Bus(E),
    /// CRC-8 of a response word wrong.
    Crc,
    /// No new measurement within the interval plus 1 s.
    Timeout,
    /// Argument out of range.
    InvalidArgument,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

/// One measurement ([`Scd30Minimal::read`]).
#[derive(Debug, PartialEq, Clone, Copy, Default)]
pub struct Measurement {
    /// CO₂ concentration, ppm.
    pub co2_ppm: f32,
    /// Temperature, °C (temperature offset applied).
    pub temperature_c: f32,
    /// Relative humidity, %RH.
    pub humidity_rh: f32,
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

/// SCD30 minimal driver — start the continuous measurement and read CO₂, temperature and
/// humidity.
pub struct Scd30Minimal<I2C, D> {
    i2c: I2C,
    delay: D,
    addr: u8,
    interval: u16,
    pressure_pa: u32,
    running: bool,
}

impl<I2C: I2c, D: DelayNs> Scd30Minimal<I2C, D> {
    /// Create a new `Scd30Minimal`; the constructor does no bus access.
    ///
    /// # Arguments
    /// * `i2c`   — Configured I²C bus implementing [`embedded_hal::i2c::I2c`] (≤ 100 kHz,
    ///   clock stretching supported).
    /// * `delay` — Delay provider for the 3 ms response delay, polling and the reset time.
    /// * `addr`  — 7-bit device address ([`ADDRESS`], `0x61`).
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { i2c, delay, addr, interval: 2, pressure_pa: 0, running: false }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        (self.i2c, self.delay)
    }

    fn command(&mut self, command: u16) -> Result<(), Error<I2C::Error>> {
        self.i2c.write(self.addr, &command.to_be_bytes())?;
        Ok(())
    }

    fn command_arg(&mut self, command: u16, argument: u16) -> Result<(), Error<I2C::Error>> {
        let c = command.to_be_bytes();
        let a = argument.to_be_bytes();
        self.i2c.write(self.addr, &[c[0], c[1], a[0], a[1], crc8(&a)])?;
        Ok(())
    }

    fn read_words(&mut self, command: u16, words: &mut [u16]) -> Result<(), Error<I2C::Error>> {
        let mut buf = [0u8; 18];
        let n = words.len();
        if n > 6 {
            return Err(Error::InvalidArgument);
        }
        self.command(command)?;
        self.delay.delay_ms(READ_DELAY_MS);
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

    fn read_word(&mut self, command: u16) -> Result<u16, Error<I2C::Error>> {
        let mut w = [0u16; 1];
        self.read_words(command, &mut w)?;
        Ok(w[0])
    }

    fn start_measurement(&mut self, pressure_pa: u32) -> Result<(), Error<I2C::Error>> {
        let mbar = if pressure_pa == 0 { 0 } else { ((pressure_pa + 50) / 100) as u16 };
        self.command_arg(CMD_START, mbar)?;
        self.pressure_pa = pressure_pa;
        self.running = true;
        Ok(())
    }

    fn data_ready(&mut self) -> Result<bool, Error<I2C::Error>> {
        Ok(self.read_word(CMD_DATA_READY)? == 1)
    }

    fn read_measurement(&mut self) -> Result<Measurement, Error<I2C::Error>> {
        let mut w = [0u16; 6];
        self.read_words(CMD_READ_MEASUREMENT, &mut w)?;
        let f = |hi: u16, lo: u16| f32::from_bits(((hi as u32) << 16) | lo as u32);
        Ok(Measurement {
            co2_ppm: f(w[0], w[1]),
            temperature_c: f(w[2], w[3]),
            humidity_rh: f(w[4], w[5]),
        })
    }

    /// Read the firmware version (presence check) and the stored interval, then start the
    /// continuous measurement without pressure compensation.
    pub fn init(&mut self) -> Result<(), Error<I2C::Error>> {
        self.read_word(CMD_FIRMWARE)?;
        let interval = self.read_word(CMD_INTERVAL)?;
        self.interval = if (2..=1800).contains(&interval) { interval } else { 2 };
        self.start_measurement(0)
    }

    /// Wait for the next sample and read CO₂, temperature and humidity.
    ///
    /// Polls the data-ready status every 100 ms for up to the measurement interval plus 1 s,
    /// reads the 18-byte measurement and verifies all six CRCs.
    pub fn read(&mut self) -> Result<Measurement, Error<I2C::Error>> {
        let polls = (self.interval as u32 * 1000 + MARGIN_MS) / POLL_MS;
        let mut n = 0;
        while !self.data_ready()? {
            if n >= polls {
                return Err(Error::Timeout);
            }
            self.delay.delay_ms(POLL_MS);
            n += 1;
        }
        self.read_measurement()
    }
}

/// SCD30 full driver — extends [`Scd30Minimal`] with single values, the data-ready status,
/// start/stop with ambient-pressure compensation, the measurement interval, automatic
/// self-calibration, forced recalibration, the temperature offset, altitude compensation, the
/// firmware version, soft reset and raw command access.
pub struct Scd30Full<I2C, D> {
    inner: Scd30Minimal<I2C, D>,
}

impl<I2C: I2c, D: DelayNs> Scd30Full<I2C, D> {
    /// Create the driver; same arguments as [`Scd30Minimal::new`].
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { inner: Scd30Minimal::new(i2c, delay, addr) }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }

    /// Read firmware version and interval, start measuring. See [`Scd30Minimal::init`].
    pub fn init(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.init()
    }

    /// Next sample. See [`Scd30Minimal::read`].
    pub fn read(&mut self) -> Result<Measurement, Error<I2C::Error>> {
        self.inner.read()
    }

    /// Wait for a fresh sample and return the CO₂ concentration in ppm.
    pub fn read_co2(&mut self) -> Result<f32, Error<I2C::Error>> {
        Ok(self.inner.read()?.co2_ppm)
    }

    /// Wait for a fresh sample and return the temperature in °C.
    pub fn read_temperature(&mut self) -> Result<f32, Error<I2C::Error>> {
        Ok(self.inner.read()?.temperature_c)
    }

    /// Wait for a fresh sample and return the relative humidity in %RH.
    pub fn read_humidity(&mut self) -> Result<f32, Error<I2C::Error>> {
        Ok(self.inner.read()?.humidity_rh)
    }

    /// `true` when a new measurement can be read (`0x0202`).
    pub fn data_ready(&mut self) -> Result<bool, Error<I2C::Error>> {
        self.inner.data_ready()
    }

    /// Read the current measurement without waiting (`0x0300`); call after
    /// [`Scd30Full::data_ready`].
    pub fn read_measurement(&mut self) -> Result<Measurement, Error<I2C::Error>> {
        self.inner.read_measurement()
    }

    /// Start the continuous measurement (`0x0010`).
    ///
    /// # Arguments
    /// * `pressure_pa` — Ambient pressure in Pa (70 000–140 000) for pressure compensation, or
    ///   0 to disable it; sent as mbar rounded to the nearest 100 Pa.
    pub fn start(&mut self, pressure_pa: u32) -> Result<(), Error<I2C::Error>> {
        if pressure_pa != 0 && !(70_000..=140_000).contains(&pressure_pa) {
            return Err(Error::InvalidArgument);
        }
        self.inner.start_measurement(pressure_pa)
    }

    /// Stop the continuous measurement (`0x0104`).
    pub fn stop(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.command(CMD_STOP)?;
        self.inner.running = false;
        Ok(())
    }

    /// Set the measurement interval, 2–1800 s (`0x4600`, stored in non-volatile memory).
    pub fn set_interval(&mut self, seconds: u16) -> Result<(), Error<I2C::Error>> {
        if !(2..=1800).contains(&seconds) {
            return Err(Error::InvalidArgument);
        }
        self.inner.command_arg(CMD_INTERVAL, seconds)?;
        self.inner.interval = seconds;
        Ok(())
    }

    /// Read the measurement interval in s.
    pub fn get_interval(&mut self) -> Result<u16, Error<I2C::Error>> {
        self.inner.read_word(CMD_INTERVAL)
    }

    /// Enable or disable automatic self-calibration (`0x5306`); ASC needs fresh air weekly.
    pub fn set_auto_calibration(&mut self, enabled: bool) -> Result<(), Error<I2C::Error>> {
        self.inner.command_arg(CMD_ASC, enabled as u16)
    }

    /// `true` when automatic self-calibration is active.
    pub fn get_auto_calibration(&mut self) -> Result<bool, Error<I2C::Error>> {
        Ok(self.inner.read_word(CMD_ASC)? == 1)
    }

    /// Apply a forced recalibration against a reference of 400–2000 ppm (`0x5204`); run the
    /// sensor for at least 2 minutes at the reference first.
    pub fn set_forced_calibration(&mut self, ppm: u16) -> Result<(), Error<I2C::Error>> {
        if !(400..=2000).contains(&ppm) {
            return Err(Error::InvalidArgument);
        }
        self.inner.command_arg(CMD_FRC, ppm)
    }

    /// Read the forced recalibration reference value in ppm (default 400).
    pub fn get_forced_calibration(&mut self) -> Result<u16, Error<I2C::Error>> {
        self.inner.read_word(CMD_FRC)
    }

    /// Set the temperature offset for self-heating, 0–655.35 K rounded to 0.01 K (`0x5403`);
    /// a positive offset lowers the reported temperature.
    pub fn set_temperature_offset(&mut self, kelvin: f32) -> Result<(), Error<I2C::Error>> {
        if !(kelvin >= 0.0) {
            return Err(Error::InvalidArgument);
        }
        let value = (kelvin * 100.0 + 0.5) as u32;
        if value > 0xFFFF {
            return Err(Error::InvalidArgument);
        }
        self.inner.command_arg(CMD_TEMPERATURE_OFFSET, value as u16)
    }

    /// Read the temperature offset in K.
    pub fn get_temperature_offset(&mut self) -> Result<f32, Error<I2C::Error>> {
        Ok(self.inner.read_word(CMD_TEMPERATURE_OFFSET)? as f32 / 100.0)
    }

    /// Set the altitude compensation in m above sea level (`0x5102`); overridden by a non-zero
    /// start pressure.
    pub fn set_altitude(&mut self, metres: u16) -> Result<(), Error<I2C::Error>> {
        self.inner.command_arg(CMD_ALTITUDE, metres)
    }

    /// Read the altitude compensation in m.
    pub fn get_altitude(&mut self) -> Result<u16, Error<I2C::Error>> {
        self.inner.read_word(CMD_ALTITUDE)
    }

    /// Read the firmware version (`0xD100`) as `(major, minor)`.
    pub fn firmware_version(&mut self) -> Result<(u8, u8), Error<I2C::Error>> {
        let w = self.inner.read_word(CMD_FIRMWARE)?;
        Ok(((w >> 8) as u8, w as u8))
    }

    /// Restart the module (`0xD304`), wait 2 s and restart a running measurement with the same
    /// ambient pressure. Stored settings survive.
    pub fn soft_reset(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.command(CMD_SOFT_RESET)?;
        self.inner.delay.delay_ms(RESET_MS);
        if self.inner.running {
            let p = self.inner.pressure_pa;
            self.inner.start_measurement(p)?;
        }
        Ok(())
    }

    /// Raw read: write a 16-bit command, wait 3 ms and read one CRC-checked word.
    pub fn read_word(&mut self, command: u16) -> Result<u16, Error<I2C::Error>> {
        self.inner.read_word(command)
    }

    /// Raw write: a 16-bit command with a 16-bit argument and its CRC.
    pub fn write_word(&mut self, command: u16, value: u16) -> Result<(), Error<I2C::Error>> {
        self.inner.command_arg(command, value)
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

    fn word(v: u16) -> StdVec<u8> {
        let b = v.to_be_bytes();
        vec![b[0], b[1], crc8(&b)]
    }

    fn cmd(c: u16) -> T {
        T::write(A, c.to_be_bytes().to_vec())
    }

    fn cmd_arg(c: u16, a: u16) -> T {
        let mut v = c.to_be_bytes().to_vec();
        v.extend(word(a));
        T::write(A, v)
    }

    fn rd(c: u16, v: u16) -> [T; 2] {
        [cmd(c), T::read(A, word(v))]
    }

    fn meas(co2: f32, t: f32, rh: f32) -> [T; 2] {
        let mut out = StdVec::new();
        for f in [co2, t, rh] {
            let bits = f.to_bits();
            out.extend(word((bits >> 16) as u16));
            out.extend(word(bits as u16));
        }
        [cmd(CMD_READ_MEASUREMENT), T::read(A, out)]
    }

    fn seq(parts: &[&[T]]) -> StdVec<T> {
        parts.iter().flat_map(|p| p.iter().cloned()).collect()
    }

    fn init_t() -> StdVec<T> {
        seq(&[&rd(CMD_FIRMWARE, 0x0342), &rd(CMD_INTERVAL, 2), &[cmd_arg(CMD_START, 0)]])
    }

    #[test]
    fn crc_matches_interface_description() {
        assert_eq!(crc8(&[0xBE, 0xEF]), 0x92);
        assert_eq!(crc8(&[0x00, 0x00]), 0x81);
    }

    #[test]
    fn constructor_no_bus_access_and_init_sequence() {
        let t = init_t();
        let mut m = Scd30Minimal::new(I2cMock::new(&t), NoopDelay, A);
        m.init().unwrap();
        m.release().0.done();
    }

    #[test]
    fn read_polls_until_ready() {
        let t = seq(&[&init_t(), &rd(CMD_DATA_READY, 0), &rd(CMD_DATA_READY, 1), &meas(812.5, 23.25, 45.5)]);
        let mut m = Scd30Minimal::new(I2cMock::new(&t), NoopDelay, A);
        m.init().unwrap();
        let r = m.read().unwrap();
        assert_eq!(r, Measurement { co2_ppm: 812.5, temperature_c: 23.25, humidity_rh: 45.5 });
        m.release().0.done();
    }

    #[test]
    fn read_timeout() {
        let mut t = init_t();
        for _ in 0..=30 {
            t.extend(rd(CMD_DATA_READY, 0));
        }
        let mut m = Scd30Minimal::new(I2cMock::new(&t), NoopDelay, A);
        m.init().unwrap();
        assert_eq!(m.read(), Err(Error::Timeout));
        m.release().0.done();
    }

    #[test]
    fn bad_interval_falls_back_to_2s() {
        let mut t = seq(&[&rd(CMD_FIRMWARE, 0x0342), &rd(CMD_INTERVAL, 0), &[cmd_arg(CMD_START, 0)]]);
        for _ in 0..=30 {
            t.extend(rd(CMD_DATA_READY, 0));
        }
        let mut m = Scd30Minimal::new(I2cMock::new(&t), NoopDelay, A);
        m.init().unwrap();
        assert_eq!(m.read(), Err(Error::Timeout));
        m.release().0.done();
    }

    #[test]
    fn crc_error_and_bus_error() {
        let mut bad = word(0x1234);
        bad[2] ^= 1;
        let t = [cmd(0x0202), T::read(A, bad), cmd(0x0202).with_error(ErrorKind::Other)];
        let mut f = Scd30Full::new(I2cMock::new(&t), NoopDelay, A);
        assert_eq!(f.data_ready(), Err(Error::Crc));
        assert_eq!(f.data_ready(), Err(Error::Bus(ErrorKind::Other)));
        f.release().0.done();
    }

    #[test]
    fn single_values_and_measurement() {
        let t = seq(&[
            &rd(CMD_DATA_READY, 1), &meas(400.0, 20.0, 50.0),
            &rd(CMD_DATA_READY, 1), &meas(400.0, -5.5, 50.0),
            &rd(CMD_DATA_READY, 1), &meas(400.0, 20.0, 61.25),
            &rd(CMD_DATA_READY, 1), &rd(CMD_DATA_READY, 0),
            &meas(1000.0, 21.0, 40.0),
        ]);
        let mut f = Scd30Full::new(I2cMock::new(&t), NoopDelay, A);
        assert_eq!(f.read_co2().unwrap(), 400.0);
        assert_eq!(f.read_temperature().unwrap(), -5.5);
        assert_eq!(f.read_humidity().unwrap(), 61.25);
        assert!(f.data_ready().unwrap());
        assert!(!f.data_ready().unwrap());
        assert_eq!(f.read_measurement().unwrap().co2_ppm, 1000.0);
        f.release().0.done();
    }

    #[test]
    fn start_stop_pressure() {
        let t = [
            cmd_arg(CMD_START, 1013), cmd_arg(CMD_START, 700), cmd_arg(CMD_START, 701),
            cmd_arg(CMD_START, 0), cmd(CMD_STOP),
        ];
        let mut f = Scd30Full::new(I2cMock::new(&t), NoopDelay, A);
        f.start(101_325).unwrap();
        f.start(70_049).unwrap();
        f.start(70_050).unwrap();
        f.start(0).unwrap();
        assert_eq!(f.start(69_999), Err(Error::InvalidArgument));
        assert_eq!(f.start(140_001), Err(Error::InvalidArgument));
        f.stop().unwrap();
        f.release().0.done();
    }

    #[test]
    fn settings() {
        let t = seq(&[
            &[cmd_arg(CMD_INTERVAL, 5)], &rd(CMD_INTERVAL, 5),
            &[cmd_arg(CMD_ASC, 1), cmd_arg(CMD_ASC, 0)], &rd(CMD_ASC, 1),
            &[cmd_arg(CMD_FRC, 420)], &rd(CMD_FRC, 400),
            &[cmd_arg(CMD_TEMPERATURE_OFFSET, 150), cmd_arg(CMD_TEMPERATURE_OFFSET, 1)],
            &rd(CMD_TEMPERATURE_OFFSET, 275),
            &[cmd_arg(CMD_ALTITUDE, 520)], &rd(CMD_ALTITUDE, 520),
            &rd(CMD_FIRMWARE, 0x0342),
        ]);
        let mut f = Scd30Full::new(I2cMock::new(&t), NoopDelay, A);
        f.set_interval(5).unwrap();
        assert_eq!(f.get_interval().unwrap(), 5);
        assert_eq!(f.set_interval(1), Err(Error::InvalidArgument));
        assert_eq!(f.set_interval(1801), Err(Error::InvalidArgument));
        f.set_auto_calibration(true).unwrap();
        f.set_auto_calibration(false).unwrap();
        assert!(f.get_auto_calibration().unwrap());
        f.set_forced_calibration(420).unwrap();
        assert_eq!(f.get_forced_calibration().unwrap(), 400);
        assert_eq!(f.set_forced_calibration(399), Err(Error::InvalidArgument));
        assert_eq!(f.set_forced_calibration(2001), Err(Error::InvalidArgument));
        f.set_temperature_offset(1.5).unwrap();
        f.set_temperature_offset(0.014).unwrap();
        assert!((f.get_temperature_offset().unwrap() - 2.75).abs() < 1e-6);
        assert_eq!(f.set_temperature_offset(-0.5), Err(Error::InvalidArgument));
        assert_eq!(f.set_temperature_offset(655.36), Err(Error::InvalidArgument));
        assert_eq!(f.set_temperature_offset(f32::NAN), Err(Error::InvalidArgument));
        f.set_altitude(520).unwrap();
        assert_eq!(f.get_altitude().unwrap(), 520);
        assert_eq!(f.firmware_version().unwrap(), (3, 66));
        f.release().0.done();
    }

    #[test]
    fn raw_and_soft_reset() {
        let t = seq(&[
            &rd(0x1234, 0xBEEF),
            &[T::write(A, vec![0x51, 0x02, 0xBE, 0xEF, 0x92])],
            &[cmd_arg(CMD_START, 950), cmd(CMD_SOFT_RESET), cmd_arg(CMD_START, 950)],
            &[cmd(CMD_STOP), cmd(CMD_SOFT_RESET)],
        ]);
        let mut f = Scd30Full::new(I2cMock::new(&t), NoopDelay, A);
        assert_eq!(f.read_word(0x1234).unwrap(), 0xBEEF);
        f.write_word(0x5102, 0xBEEF).unwrap();
        f.start(95_000).unwrap();
        f.soft_reset().unwrap();
        f.stop().unwrap();
        f.soft_reset().unwrap();
        f.release().0.done();
    }
}
