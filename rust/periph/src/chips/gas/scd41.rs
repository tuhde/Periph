//! SCD41 — photoacoustic CO₂, temperature and humidity sensor (Sensirion).
//!
//! The SCD41 speaks a command protocol on I²C (fixed address [`ADDRESS`] `0x62`): a 16-bit
//! command is written MSB first, optionally followed by a 16-bit argument and its CRC-8; a
//! response is read in a separate transaction after the command execution time as 16-bit
//! words, each followed by a CRC-8 (polynomial `0x31`, init `0xFF`). There is no register file,
//! so the driver uses plain `write` / `read` transfers. Keep the bus at 100 kHz or below.
//!
//! Without a clock in `embedded-hal`, [`Scd41Minimal::read`] polls the data-ready status every
//! 100 ms up to 60 times (6 s; 350 times = 35 s in low-power periodic mode).
//!
//! Settings commands are only accepted in idle mode; [`Scd41Full`] stops (500 ms, the pending
//! sample is lost) and restarts a running measurement around every idle-only command. Settings
//! live in RAM until [`Scd41Full::persist_settings`] stores them in the EEPROM.
//!
//! Unlike the SCD40, the SCD41 also supports on-demand single-shot measurements
//! ([`Scd41Full::measure_single_shot`], 5 s; [`Scd41Full::measure_single_shot_rht_only`], 50 ms).

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

/// Fixed 7-bit I²C address.
pub const ADDRESS: u8 = 0x62;

const CMD_START_PERIODIC: u16 = 0x21B1;
const CMD_READ_MEASUREMENT: u16 = 0xEC05;
const CMD_STOP_PERIODIC: u16 = 0x3F86;
const CMD_SET_TEMPERATURE_OFFSET: u16 = 0x241D;
const CMD_GET_TEMPERATURE_OFFSET: u16 = 0x2318;
const CMD_SET_ALTITUDE: u16 = 0x2427;
const CMD_GET_ALTITUDE: u16 = 0x2322;
const CMD_SET_AMBIENT_PRESSURE: u16 = 0xE000;
const CMD_FORCED_RECALIBRATION: u16 = 0x362F;
const CMD_SET_ASC: u16 = 0x2416;
const CMD_GET_ASC: u16 = 0x2313;
const CMD_START_LOW_POWER_PERIODIC: u16 = 0x21AC;
const CMD_DATA_READY: u16 = 0xE4B8;
const CMD_PERSIST_SETTINGS: u16 = 0x3615;
const CMD_SERIAL_NUMBER: u16 = 0x3682;
const CMD_SELF_TEST: u16 = 0x3639;
const CMD_FACTORY_RESET: u16 = 0x3632;
const CMD_REINIT: u16 = 0x3646;
const CMD_MEASURE_SINGLE_SHOT: u16 = 0x219D;
const CMD_MEASURE_SINGLE_SHOT_RHT_ONLY: u16 = 0x2196;

const CMD_MS: u32 = 1;
const STOP_MS: u32 = 500;
const FRC_MS: u32 = 400;
const PERSIST_MS: u32 = 800;
const SELF_TEST_MS: u32 = 10_000;
const FACTORY_RESET_MS: u32 = 1200;
const REINIT_MS: u32 = 20;
const SINGLE_SHOT_MS: u32 = 5000;
const SINGLE_SHOT_RHT_MS: u32 = 50;
const POLL_MS: u32 = 100;
const TIMEOUT_MS: u32 = 6000;
const TIMEOUT_LOW_POWER_MS: u32 = 35_000;

/// Driver error.
#[derive(Debug, PartialEq, Eq)]
pub enum Error<E> {
    /// I²C transfer failed.
    Bus(E),
    /// CRC-8 of a response word wrong.
    Crc,
    /// No new measurement within the timeout.
    Timeout,
    /// Argument out of range.
    InvalidArgument,
    /// Forced recalibration failed (the chip answered `0xFFFF`).
    RecalibrationFailed,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

/// One measurement ([`Scd41Minimal::read`]).
#[derive(Debug, PartialEq, Clone, Copy, Default)]
pub struct Measurement {
    /// CO₂ concentration, ppm.
    pub co2_ppm: f32,
    /// Temperature, °C (temperature offset applied).
    pub temperature_c: f32,
    /// Relative humidity, %RH.
    pub humidity_rh: f32,
}

/// Measurement mode the driver has started.
#[derive(Debug, PartialEq, Eq, Clone, Copy)]
enum Mode {
    Idle,
    Periodic,
    LowPower,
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

/// SCD41 minimal driver — start the periodic measurement and read CO₂, temperature and
/// humidity.
///
/// Chip defaults (not rewritten): standard periodic measurement every 5 s, temperature offset
/// 4 °C, altitude 0 m, automatic self-calibration on.
pub struct Scd41Minimal<I2C, D> {
    i2c: I2C,
    delay: D,
    addr: u8,
    mode: Mode,
}

impl<I2C: I2c, D: DelayNs> Scd41Minimal<I2C, D> {
    /// Create a new `Scd41Minimal`; the constructor does no bus access.
    ///
    /// # Arguments
    /// * `i2c`   — Configured I²C bus implementing [`embedded_hal::i2c::I2c`] (≤ 100 kHz).
    /// * `delay` — Delay provider for the command execution times and the polling.
    /// * `addr`  — 7-bit device address ([`ADDRESS`], `0x62`).
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { i2c, delay, addr, mode: Mode::Idle }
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

    fn read_response(&mut self, words: &mut [u16]) -> Result<(), Error<I2C::Error>> {
        let mut buf = [0u8; 9];
        let n = words.len();
        if n > 3 {
            return Err(Error::InvalidArgument);
        }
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

    fn read_words(&mut self, command: u16, words: &mut [u16], delay_ms: u32) -> Result<(), Error<I2C::Error>> {
        self.command(command)?;
        self.delay.delay_ms(delay_ms);
        self.read_response(words)
    }

    fn read_word(&mut self, command: u16, delay_ms: u32) -> Result<u16, Error<I2C::Error>> {
        let mut w = [0u16; 1];
        self.read_words(command, &mut w, delay_ms)?;
        Ok(w[0])
    }

    fn start(&mut self, mode: Mode) -> Result<(), Error<I2C::Error>> {
        self.command(if mode == Mode::LowPower { CMD_START_LOW_POWER_PERIODIC } else { CMD_START_PERIODIC })?;
        self.mode = mode;
        Ok(())
    }

    fn stop(&mut self) -> Result<(), Error<I2C::Error>> {
        self.command(CMD_STOP_PERIODIC)?;
        self.delay.delay_ms(STOP_MS);
        self.mode = Mode::Idle;
        Ok(())
    }

    fn data_ready(&mut self) -> Result<bool, Error<I2C::Error>> {
        Ok(self.read_word(CMD_DATA_READY, CMD_MS)? & 0x07FF != 0)
    }

    fn read_measurement(&mut self) -> Result<Measurement, Error<I2C::Error>> {
        let mut w = [0u16; 3];
        self.read_words(CMD_READ_MEASUREMENT, &mut w, CMD_MS)?;
        Ok(Measurement {
            co2_ppm: w[0] as f32,
            temperature_c: -45.0 + 175.0 * w[1] as f32 / 65536.0,
            humidity_rh: 100.0 * w[2] as f32 / 65536.0,
        })
    }

    /// Stop a running measurement (500 ms), read the serial number (presence check) and start
    /// the standard periodic measurement (a sample every 5 s).
    pub fn init(&mut self) -> Result<(), Error<I2C::Error>> {
        self.mode = Mode::Idle;
        self.command(CMD_STOP_PERIODIC)?;
        self.delay.delay_ms(STOP_MS);
        let mut w = [0u16; 3];
        self.read_words(CMD_SERIAL_NUMBER, &mut w, CMD_MS)?;
        self.start(Mode::Periodic)
    }

    /// Wait for the next sample and read CO₂, temperature and humidity.
    ///
    /// Polls the data-ready status every 100 ms for up to 6 s (35 s in low-power periodic
    /// mode), reads the 9-byte measurement and verifies all three CRCs.
    pub fn read(&mut self) -> Result<Measurement, Error<I2C::Error>> {
        let timeout = if self.mode == Mode::LowPower { TIMEOUT_LOW_POWER_MS } else { TIMEOUT_MS };
        let polls = timeout / POLL_MS;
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

/// SCD41 full driver — extends [`Scd41Minimal`] with single values, the data-ready status,
/// standard and low-power periodic modes, temperature offset, altitude and ambient pressure
/// compensation, automatic self-calibration, forced recalibration, EEPROM persistence, serial
/// number, self test, factory reset, reinit and raw command access.
///
/// Idle-only commands (every setter and getter except [`Scd41Full::set_ambient_pressure`],
/// plus FRC, persist, serial number, self test, factory reset and reinit) stop a running
/// measurement first (500 ms, the pending sample is lost) and restart it in the same mode
/// afterwards.
pub struct Scd41Full<I2C, D> {
    inner: Scd41Minimal<I2C, D>,
}

impl<I2C: I2c, D: DelayNs> Scd41Full<I2C, D> {
    /// Create the driver; same arguments as [`Scd41Minimal::new`].
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { inner: Scd41Minimal::new(i2c, delay, addr) }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }

    /// Stop, read the serial number, start periodic. See [`Scd41Minimal::init`].
    pub fn init(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.init()
    }

    /// Next sample. See [`Scd41Minimal::read`].
    pub fn read(&mut self) -> Result<Measurement, Error<I2C::Error>> {
        self.inner.read()
    }

    /// Run `f` in idle mode: stop a running measurement first, restart it in the same mode
    /// afterwards (also when `f` failed).
    fn idle<T>(
        &mut self,
        f: impl FnOnce(&mut Scd41Minimal<I2C, D>) -> Result<T, Error<I2C::Error>>,
    ) -> Result<T, Error<I2C::Error>> {
        let mode = self.inner.mode;
        if mode != Mode::Idle {
            self.inner.stop()?;
        }
        let result = f(&mut self.inner);
        if mode != Mode::Idle {
            let restarted = self.inner.start(mode);
            let value = result?;
            restarted?;
            return Ok(value);
        }
        result
    }

    fn write_idle(&mut self, command: u16, value: Option<u16>, delay_ms: u32) -> Result<(), Error<I2C::Error>> {
        self.idle(|m| {
            match value {
                Some(v) => m.command_arg(command, v)?,
                None => m.command(command)?,
            }
            m.delay.delay_ms(delay_ms);
            Ok(())
        })
    }

    fn read_idle(&mut self, command: u16, delay_ms: u32) -> Result<u16, Error<I2C::Error>> {
        self.idle(|m| m.read_word(command, delay_ms))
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

    /// `true` when a new measurement can be read (`0xE4B8`, 11 low bits not all 0).
    pub fn data_ready(&mut self) -> Result<bool, Error<I2C::Error>> {
        self.inner.data_ready()
    }

    /// Read the measurement without waiting (`0xEC05`); call after [`Scd41Full::data_ready`].
    /// Each sample can be read only once.
    pub fn read_measurement(&mut self) -> Result<Measurement, Error<I2C::Error>> {
        self.inner.read_measurement()
    }

    /// Start the standard periodic measurement (`0x21B1`, a sample every 5 s); a running
    /// measurement is stopped first (500 ms).
    pub fn start_periodic(&mut self) -> Result<(), Error<I2C::Error>> {
        if self.inner.mode != Mode::Idle {
            self.inner.stop()?;
        }
        self.inner.start(Mode::Periodic)
    }

    /// Start the low-power periodic measurement (`0x21AC`, about every 30 s); a running
    /// measurement is stopped first (500 ms).
    pub fn start_low_power_periodic(&mut self) -> Result<(), Error<I2C::Error>> {
        if self.inner.mode != Mode::Idle {
            self.inner.stop()?;
        }
        self.inner.start(Mode::LowPower)
    }

    /// Stop the periodic measurement (`0x3F86`) and wait 500 ms.
    pub fn stop_periodic(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.stop()
    }

    /// Single-shot CO₂, temperature and humidity measurement (`0x219D`, idle only). A running
    /// periodic measurement is stopped first (500 ms) and restarted afterwards. Waits 5 s, then
    /// reads the measurement. Discard the first two single-shot readings after a power-up.
    pub fn measure_single_shot(&mut self) -> Result<Measurement, Error<I2C::Error>> {
        self.idle(|m| {
            m.command(CMD_MEASURE_SINGLE_SHOT)?;
            m.delay.delay_ms(SINGLE_SHOT_MS);
            m.read_measurement()
        })
    }

    /// Single-shot temperature and humidity measurement (`0x2196`, idle only). A running
    /// periodic measurement is stopped first (500 ms) and restarted afterwards. Waits 50 ms,
    /// then reads the measurement and returns `(temperature_c, humidity_rh)` (the CO₂ word is 0
    /// and is dropped).
    pub fn measure_single_shot_rht_only(&mut self) -> Result<(f32, f32), Error<I2C::Error>> {
        let m = self.idle(|m| {
            m.command(CMD_MEASURE_SINGLE_SHOT_RHT_ONLY)?;
            m.delay.delay_ms(SINGLE_SHOT_RHT_MS);
            m.read_measurement()
        })?;
        Ok((m.temperature_c, m.humidity_rh))
    }

    /// Set the temperature offset in K (`0x241D`, idle only); only temperature and humidity are
    /// affected. Sent as `round(kelvin × 65536 / 175)`; the chip default is 4 K.
    pub fn set_temperature_offset(&mut self, kelvin: f32) -> Result<(), Error<I2C::Error>> {
        if !(kelvin >= 0.0) {
            return Err(Error::InvalidArgument);
        }
        let value = (kelvin * 65536.0 / 175.0 + 0.5) as u32;
        if value > 0xFFFF {
            return Err(Error::InvalidArgument);
        }
        self.write_idle(CMD_SET_TEMPERATURE_OFFSET, Some(value as u16), CMD_MS)
    }

    /// Read the temperature offset in K (`0x2318`, idle only).
    pub fn get_temperature_offset(&mut self) -> Result<f32, Error<I2C::Error>> {
        Ok(175.0 * self.read_idle(CMD_GET_TEMPERATURE_OFFSET, CMD_MS)? as f32 / 65536.0)
    }

    /// Set the sensor altitude in m above sea level (`0x2427`, idle only).
    pub fn set_altitude(&mut self, metres: u16) -> Result<(), Error<I2C::Error>> {
        self.write_idle(CMD_SET_ALTITUDE, Some(metres), CMD_MS)
    }

    /// Read the sensor altitude in m (`0x2322`, idle only).
    pub fn get_altitude(&mut self) -> Result<u16, Error<I2C::Error>> {
        self.read_idle(CMD_GET_ALTITUDE, CMD_MS)
    }

    /// Set the ambient pressure in Pa (`0xE000`, allowed during measurement); overrides the
    /// altitude compensation until the next power cycle or [`Scd41Full::reinit`]. Sent as
    /// `round(pressure_pa / 100)` hPa, so 0–6 553 549 Pa is accepted.
    pub fn set_ambient_pressure(&mut self, pressure_pa: u32) -> Result<(), Error<I2C::Error>> {
        if pressure_pa > 6_553_549 {
            return Err(Error::InvalidArgument);
        }
        self.inner.command_arg(CMD_SET_AMBIENT_PRESSURE, ((pressure_pa + 50) / 100) as u16)?;
        self.inner.delay.delay_ms(CMD_MS);
        Ok(())
    }

    /// Enable or disable automatic self-calibration (`0x2416`, idle only); ASC is on by default
    /// and needs fresh air at least once a week.
    pub fn set_auto_calibration(&mut self, enabled: bool) -> Result<(), Error<I2C::Error>> {
        self.write_idle(CMD_SET_ASC, Some(enabled as u16), CMD_MS)
    }

    /// `true` when automatic self-calibration is enabled (`0x2313`, idle only).
    pub fn get_auto_calibration(&mut self) -> Result<bool, Error<I2C::Error>> {
        Ok(self.read_idle(CMD_GET_ASC, CMD_MS)? != 0)
    }

    /// Perform a forced recalibration to `ppm` (`0x362F`, idle only, 400 ms) after > 3 minutes
    /// in the target mode at a homogeneous, known concentration. Returns the FRC correction in
    /// ppm (response word − `0x8000`); [`Error::RecalibrationFailed`] when the chip answers
    /// `0xFFFF`.
    pub fn force_recalibration(&mut self, ppm: u16) -> Result<i32, Error<I2C::Error>> {
        let word = self.idle(|m| {
            m.command_arg(CMD_FORCED_RECALIBRATION, ppm)?;
            m.delay.delay_ms(FRC_MS);
            let mut w = [0u16; 1];
            m.read_response(&mut w)?;
            Ok(w[0])
        })?;
        if word == 0xFFFF {
            return Err(Error::RecalibrationFailed);
        }
        Ok(word as i32 - 0x8000)
    }

    /// Store offset, altitude and ASC in the EEPROM (`0x3615`, idle only, 800 ms); the EEPROM
    /// endures at least 2000 write cycles.
    pub fn persist_settings(&mut self) -> Result<(), Error<I2C::Error>> {
        self.write_idle(CMD_PERSIST_SETTINGS, None, PERSIST_MS)
    }

    /// Read the 48-bit serial number `word0 << 32 | word1 << 16 | word2` (`0x3682`, idle only).
    pub fn serial_number(&mut self) -> Result<u64, Error<I2C::Error>> {
        let w = self.idle(|m| {
            let mut w = [0u16; 3];
            m.read_words(CMD_SERIAL_NUMBER, &mut w, CMD_MS)?;
            Ok(w)
        })?;
        Ok(((w[0] as u64) << 32) | ((w[1] as u64) << 16) | w[2] as u64)
    }

    /// Run the self test (`0x3639`, idle only, blocks 10 s); `true` when no malfunction was
    /// detected.
    pub fn self_test(&mut self) -> Result<bool, Error<I2C::Error>> {
        Ok(self.read_idle(CMD_SELF_TEST, SELF_TEST_MS)? == 0)
    }

    /// Reset the EEPROM settings and the FRC/ASC history (`0x3632`, idle only, 1.2 s).
    pub fn factory_reset(&mut self) -> Result<(), Error<I2C::Error>> {
        self.write_idle(CMD_FACTORY_RESET, None, FACTORY_RESET_MS)
    }

    /// Reload the settings from the EEPROM (`0x3646`, idle only, 20 ms).
    pub fn reinit(&mut self) -> Result<(), Error<I2C::Error>> {
        self.write_idle(CMD_REINIT, None, REINIT_MS)
    }

    /// Raw read: write a 16-bit command, wait 1 ms and read one CRC-checked word. No idle
    /// handling.
    pub fn read_word(&mut self, command: u16) -> Result<u16, Error<I2C::Error>> {
        self.inner.read_word(command, CMD_MS)
    }

    /// Raw write: a 16-bit command with a 16-bit argument and its CRC. No idle handling.
    pub fn write_word(&mut self, command: u16, value: u16) -> Result<(), Error<I2C::Error>> {
        self.inner.command_arg(command, value)?;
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

    fn rd3(c: u16, a: u16, b: u16, d: u16) -> [T; 2] {
        let mut out = word(a);
        out.extend(word(b));
        out.extend(word(d));
        [cmd(c), T::read(A, out)]
    }

    fn seq(parts: &[&[T]]) -> StdVec<T> {
        parts.iter().flat_map(|p| p.iter().cloned()).collect()
    }

    fn init_t() -> StdVec<T> {
        seq(&[&[cmd(CMD_STOP_PERIODIC)], &rd3(CMD_SERIAL_NUMBER, 0x1234, 0x5678, 0x9ABC), &[cmd(CMD_START_PERIODIC)]])
    }

    fn idle(inner: &[T]) -> StdVec<T> {
        seq(&[&[cmd(CMD_STOP_PERIODIC)], inner, &[cmd(CMD_START_PERIODIC)]])
    }

    fn full(t: &[T]) -> Scd41Full<I2cMock, NoopDelay> {
        let mut f = Scd41Full::new(I2cMock::new(t), NoopDelay, A);
        f.init().unwrap();
        f
    }

    #[test]
    fn crc_matches_datasheet() {
        assert_eq!(crc8(&[0xBE, 0xEF]), 0x92);
        assert_eq!(crc8(&[0x07, 0xE6]), 0x48);
    }

    #[test]
    fn constructor_no_bus_access_and_init_sequence() {
        let t = init_t();
        let mut m = Scd41Minimal::new(I2cMock::new(&t), NoopDelay, A);
        m.init().unwrap();
        m.release().0.done();
    }

    #[test]
    fn read_polls_until_ready_and_converts() {
        let t = seq(&[
            &init_t(),
            &rd(CMD_DATA_READY, 0x0000),
            &rd(CMD_DATA_READY, 0x8000),
            &rd(CMD_DATA_READY, 0x8006),
            &[cmd(CMD_READ_MEASUREMENT), T::read(A, vec![0x01, 0xF4, 0x33, 0x66, 0x67, 0xA2, 0x5E, 0xB9, 0x3C])],
        ]);
        let mut m = Scd41Minimal::new(I2cMock::new(&t), NoopDelay, A);
        m.init().unwrap();
        let r = m.read().unwrap();
        assert_eq!(r.co2_ppm, 500.0);
        assert!((r.temperature_c - 25.0).abs() < 0.01);
        assert!((r.humidity_rh - 37.0).abs() < 0.01);
        m.release().0.done();
    }

    #[test]
    fn read_timeout_after_60_polls() {
        let mut t = init_t();
        for _ in 0..=60 {
            t.extend(rd(CMD_DATA_READY, 0));
        }
        let mut m = Scd41Minimal::new(I2cMock::new(&t), NoopDelay, A);
        m.init().unwrap();
        assert_eq!(m.read(), Err(Error::Timeout));
        m.release().0.done();
    }

    #[test]
    fn crc_error_and_bus_error() {
        let mut bad = word(0x1234);
        bad[2] ^= 1;
        let t = [cmd(CMD_DATA_READY), T::read(A, bad), cmd(CMD_DATA_READY).with_error(ErrorKind::Other)];
        let mut f = Scd41Full::new(I2cMock::new(&t), NoopDelay, A);
        assert_eq!(f.data_ready(), Err(Error::Crc));
        assert_eq!(f.data_ready(), Err(Error::Bus(ErrorKind::Other)));
        f.release().0.done();
    }

    #[test]
    fn single_values_and_measurement() {
        let t = seq(&[
            &rd(CMD_DATA_READY, 1), &rd3(CMD_READ_MEASUREMENT, 812, 0x6667, 0x5EB9),
            &rd(CMD_DATA_READY, 1), &rd3(CMD_READ_MEASUREMENT, 400, 0x0000, 0x5EB9),
            &rd(CMD_DATA_READY, 1), &rd3(CMD_READ_MEASUREMENT, 400, 0x6667, 0x8000),
            &rd(CMD_DATA_READY, 0x07FF), &rd(CMD_DATA_READY, 0xF800),
            &rd3(CMD_READ_MEASUREMENT, 1000, 0x6667, 0x5EB9),
        ]);
        let mut f = Scd41Full::new(I2cMock::new(&t), NoopDelay, A);
        assert_eq!(f.read_co2().unwrap(), 812.0);
        assert_eq!(f.read_temperature().unwrap(), -45.0);
        assert_eq!(f.read_humidity().unwrap(), 50.0);
        assert!(f.data_ready().unwrap());
        assert!(!f.data_ready().unwrap());
        assert_eq!(f.read_measurement().unwrap().co2_ppm, 1000.0);
        f.release().0.done();
    }

    #[test]
    fn setters_stop_and_restart() {
        let t = seq(&[
            &init_t(),
            &idle(&[cmd_arg(CMD_SET_TEMPERATURE_OFFSET, 0x07E6)]),
            &idle(&rd(CMD_GET_TEMPERATURE_OFFSET, 1498)),
            &idle(&[cmd_arg(CMD_SET_ALTITUDE, 520)]),
            &idle(&rd(CMD_GET_ALTITUDE, 520)),
            &idle(&[cmd_arg(CMD_SET_ASC, 0)]),
            &idle(&rd(CMD_GET_ASC, 1)),
        ]);
        let mut f = full(&t);
        f.set_temperature_offset(5.4).unwrap();
        assert!((f.get_temperature_offset().unwrap() - 4.0).abs() < 0.01);
        assert_eq!(f.set_temperature_offset(-0.5), Err(Error::InvalidArgument));
        assert_eq!(f.set_temperature_offset(175.0), Err(Error::InvalidArgument));
        assert_eq!(f.set_temperature_offset(f32::NAN), Err(Error::InvalidArgument));
        f.set_altitude(520).unwrap();
        assert_eq!(f.get_altitude().unwrap(), 520);
        f.set_auto_calibration(false).unwrap();
        assert!(f.get_auto_calibration().unwrap());
        f.release().0.done();
    }

    #[test]
    fn ambient_pressure_without_stop() {
        let t = seq(&[
            &init_t(),
            &[cmd_arg(CMD_SET_AMBIENT_PRESSURE, 1013), cmd_arg(CMD_SET_AMBIENT_PRESSURE, 1014)],
        ]);
        let mut f = full(&t);
        f.set_ambient_pressure(101_325).unwrap();
        f.set_ambient_pressure(101_350).unwrap();
        assert_eq!(f.set_ambient_pressure(6_553_550), Err(Error::InvalidArgument));
        f.release().0.done();
    }

    #[test]
    fn forced_recalibration() {
        let t = seq(&[
            &init_t(),
            &idle(&[cmd_arg(CMD_FORCED_RECALIBRATION, 420), T::read(A, word(0x8000 - 20))]),
            &idle(&[cmd_arg(CMD_FORCED_RECALIBRATION, 420), T::read(A, word(0xFFFF))]),
        ]);
        let mut f = full(&t);
        assert_eq!(f.force_recalibration(420).unwrap(), -20);
        assert_eq!(f.force_recalibration(420), Err(Error::RecalibrationFailed));
        f.release().0.done();
    }

    #[test]
    fn maintenance_commands() {
        let t = seq(&[
            &init_t(),
            &idle(&rd3(CMD_SERIAL_NUMBER, 0x1234, 0x5678, 0x9ABC)),
            &idle(&rd(CMD_SELF_TEST, 0)),
            &idle(&rd(CMD_SELF_TEST, 1)),
            &idle(&[cmd(CMD_PERSIST_SETTINGS)]),
            &idle(&[cmd(CMD_FACTORY_RESET)]),
            &idle(&[cmd(CMD_REINIT)]),
        ]);
        let mut f = full(&t);
        assert_eq!(f.serial_number().unwrap(), 0x1234_5678_9ABC);
        assert!(f.self_test().unwrap());
        assert!(!f.self_test().unwrap());
        f.persist_settings().unwrap();
        f.factory_reset().unwrap();
        f.reinit().unwrap();
        f.release().0.done();
    }

    #[test]
    fn modes_and_idle_handling() {
        let t = seq(&[
            &init_t(),
            &[cmd(CMD_STOP_PERIODIC), cmd(CMD_START_LOW_POWER_PERIODIC)],
            &[cmd(CMD_STOP_PERIODIC), cmd_arg(CMD_SET_ALTITUDE, 0), cmd(CMD_START_LOW_POWER_PERIODIC)],
            &[cmd(CMD_STOP_PERIODIC), cmd_arg(CMD_SET_ALTITUDE, 100), cmd(CMD_START_PERIODIC)],
        ]);
        let mut f = full(&t);
        f.start_low_power_periodic().unwrap();
        f.set_altitude(0).unwrap();
        f.stop_periodic().unwrap();
        f.set_altitude(100).unwrap();
        f.start_periodic().unwrap();
        f.release().0.done();
    }

    #[test]
    fn single_shot_measurements() {
        let mut bad = word(1);
        bad.extend(word(2));
        bad.extend(word(3));
        bad[2] ^= 1;
        let t = seq(&[
            &init_t(),
            &idle(&seq(&[&[cmd(CMD_MEASURE_SINGLE_SHOT)], &rd3(CMD_READ_MEASUREMENT, 650, 0x6667, 0x5EB9)])),
            &idle(&seq(&[&[cmd(CMD_MEASURE_SINGLE_SHOT_RHT_ONLY)], &rd3(CMD_READ_MEASUREMENT, 0, 0x6667, 0x8000)])),
            &[cmd(CMD_STOP_PERIODIC), cmd(CMD_MEASURE_SINGLE_SHOT)],
            &rd3(CMD_READ_MEASUREMENT, 700, 0x6667, 0x5EB9),
            &[cmd(CMD_MEASURE_SINGLE_SHOT), cmd(CMD_READ_MEASUREMENT), T::read(A, bad)],
        ]);
        let mut f = full(&t);
        let m = f.measure_single_shot().unwrap();
        assert_eq!(m.co2_ppm, 650.0);
        assert!((m.temperature_c - 25.0).abs() < 0.01);
        assert!((m.humidity_rh - 37.0).abs() < 0.01);
        let (t_c, rh) = f.measure_single_shot_rht_only().unwrap();
        assert!((t_c - 25.0).abs() < 0.01);
        assert_eq!(rh, 50.0);
        f.stop_periodic().unwrap();
        assert_eq!(f.measure_single_shot().unwrap().co2_ppm, 700.0);
        assert_eq!(f.measure_single_shot(), Err(Error::Crc));
        f.release().0.done();
    }

    #[test]
    fn raw_access() {
        let t = seq(&[&rd(0x1234, 0xBEEF), &[T::write(A, vec![0x24, 0x27, 0xBE, 0xEF, 0x92])]]);
        let mut f = Scd41Full::new(I2cMock::new(&t), NoopDelay, A);
        assert_eq!(f.read_word(0x1234).unwrap(), 0xBEEF);
        f.write_word(0x2427, 0xBEEF).unwrap();
        f.release().0.done();
    }
}
