//! VEML7700 — high-accuracy ambient light sensor (Vishay Semiconductors).
//!
//! Measures illuminance with a 16-bit ALS channel (0 lx to about 140 000 lx,
//! down to 0.0042 lx per count) plus a 16-bit WHITE channel. Gain ×1/8 … ×2,
//! integration time 25–800 ms, power-saving modes, and a persistence-filtered
//! high/low threshold window whose flags are polled from ALS_INT (there is no
//! interrupt pin). The I²C address is fixed at 0x10.
//!
//! Every command code selects a 16-bit register transferred low byte first.
//! The chip powers up shut down; `init` clears ALS_SD.
//!
//! Conversion (linear, datasheet 84286):
//!
//! ```text
//! resolution = 0.0042 * (800 / it_ms) * (2 / gain)    // lx per count
//! lux        = raw * resolution
//! ```
//!
//! The application note's non-linear correction above about 1000 lx is not
//! applied.

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

use crate::connection::register;

/// 7-bit I²C address (fixed).
pub const VEML7700_I2C_ADDRESS: u8 = 0x10;
/// Low byte of the ID register (device ID).
pub const VEML7700_DEVICE_ID: u8 = 0x81;
/// ALS_INT bit 15: low threshold exceeded.
pub const VEML7700_FLAG_LOW: u16 = 0x8000;
/// ALS_INT bit 14: high threshold exceeded.
pub const VEML7700_FLAG_HIGH: u16 = 0x4000;
/// Lower count limit of [`Veml7700Full::auto_range`].
pub const VEML7700_AUTO_LOW: u16 = 1000;
/// Upper count limit of [`Veml7700Full::auto_range`].
pub const VEML7700_AUTO_HIGH: u16 = 30000;

const REG_ALS_CONF_0: u8 = 0x00;
const REG_ALS_WH: u8 = 0x01;
const REG_ALS_WL: u8 = 0x02;
const REG_POWER_SAVING: u8 = 0x03;
const REG_ALS: u8 = 0x04;
const REG_WHITE: u8 = 0x05;
const REG_ALS_INT: u8 = 0x06;
const REG_ID: u8 = 0x07;

// ALS_CONF_0 fields; bits 15:13, 10 and 3:2 are reserved and written as 0.
const GAIN_SHIFT: u16 = 11;
const GAIN_MASK: u16 = 0x1800;
const IT_SHIFT: u16 = 6;
const IT_MASK: u16 = 0x03C0;
const PERS_SHIFT: u16 = 4;
const PERS_MASK: u16 = 0x0030;
const INT_EN: u16 = 0x0002;
const SD: u16 = 0x0001;

// Gain by ALS_GAIN code.
const GAINS: [f32; 4] = [1.0, 2.0, 0.125, 0.25];
// Integration time (ms) and its ALS_IT code.
const ITS: [(u16, u16); 6] = [(25, 0b1100), (50, 0b1000), (100, 0b0000), (200, 0b0001), (400, 0b0010), (800, 0b0011)];
const PERSISTENCE: [u8; 4] = [1, 2, 4, 8];
// Auto-range ladder, least to most sensitive: (gain, integration time ms).
const AUTO_LADDER: [(f32, u16); 9] =
    [(0.125, 25), (0.25, 25), (1.0, 25), (2.0, 25), (2.0, 50), (2.0, 100), (2.0, 200), (2.0, 400), (2.0, 800)];

/// Errors of the VEML7700 driver.
#[derive(Debug)]
pub enum Veml7700Error<E> {
    /// Bus error.
    I2c(E),
    /// The low byte of the ID register did not read 0x81 during `init` (the full ID read).
    DeviceId(u16),
    /// An argument was out of range.
    InvalidArgument,
}

impl<E> From<E> for Veml7700Error<E> {
    fn from(e: E) -> Self {
        Veml7700Error::I2c(e)
    }
}

/// Resolution in lx per ALS count for a gain (0.125, 0.25, 1, 2) and an
/// integration time in ms (25–800); 0.0042 at ×2 / 800 ms.
pub fn veml7700_resolution(gain: f32, it_ms: u16) -> f32 {
    0.0042 * (800.0 / f32::from(it_ms)) * (2.0 / gain)
}

// One integration time plus a 10 % margin for the internal oscillator.
fn integration_wait_ms(it_ms: u16) -> u32 {
    u32::from(it_ms) + u32::from(it_ms) / 10
}

/// VEML7700 ambient light sensor — minimal interface.
///
/// Checks the device ID, powers the sensor on with gain ×1, 100 ms
/// integration time, persistence 1, threshold flags off and power saving
/// off, then waits two integration times for the first valid result.
pub struct Veml7700Minimal<I2C, D> {
    i2c: I2C,
    delay: D,
    addr: u8,
    gain: f32,
    it_ms: u16,
    conf: u16,
}

impl<I2C: I2c, D: DelayNs> Veml7700Minimal<I2C, D> {
    /// Create the driver; no bus traffic until [`init`](Self::init).
    ///
    /// * `delay` — Delay provider for the integration waits.
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { i2c, delay, addr, gain: 1.0, it_ms: 100, conf: 0 }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        (self.i2c, self.delay)
    }

    fn read_word(&mut self, cmd: u8) -> Result<u16, I2C::Error> {
        let mut buf = [0u8; 2];
        register::read_register(&mut self.i2c, self.addr, cmd.into(), 1, &mut buf)?;
        Ok(u16::from_le_bytes(buf))
    }

    fn write_word(&mut self, cmd: u8, value: u16) -> Result<(), I2C::Error> {
        register::write_register(&mut self.i2c, self.addr, cmd.into(), 1, &value.to_le_bytes())
    }

    fn resolution(&self) -> f32 {
        veml7700_resolution(self.gain, self.it_ms)
    }

    /// Check the ID (low byte 0x81), write ALS_CONF_0 ← 0x0000 (gain ×1,
    /// 100 ms, persistence 1, flags off, powered on) and POWER_SAVING ← 0,
    /// then wait two integration times (220 ms).
    ///
    /// Returns [`Veml7700Error::DeviceId`] for another ID.
    pub fn init(&mut self) -> Result<(), Veml7700Error<I2C::Error>> {
        let id = self.read_word(REG_ID)?;
        if id & 0x00FF != u16::from(VEML7700_DEVICE_ID) {
            return Err(Veml7700Error::DeviceId(id));
        }
        self.gain = 1.0;
        self.it_ms = 100;
        self.conf = 0;
        self.write_word(REG_ALS_CONF_0, self.conf)?;
        self.write_word(REG_POWER_SAVING, 0)?;
        self.delay.delay_ms(2 * integration_wait_ms(self.it_ms));
        Ok(())
    }

    /// Read the illuminance in lux (ALS count × resolution, linear; 0.0672 lx
    /// per count at the defaults, full scale about 4400 lx).
    pub fn read_lux(&mut self) -> Result<f32, I2C::Error> {
        let raw = self.read_word(REG_ALS)?;
        Ok(f32::from(raw) * self.resolution())
    }
}

/// VEML7700 full interface — extends Minimal with the raw and WHITE
/// channels, gain, integration time, persistence, the threshold window and
/// its flags, power saving, shutdown/wake, the device ID and auto-ranging.
///
/// Configuration writes go through a shadow of ALS_CONF_0 so unrelated
/// fields are preserved.
pub struct Veml7700Full<I2C, D> {
    inner: Veml7700Minimal<I2C, D>,
}

impl<I2C: I2c, D: DelayNs> Veml7700Full<I2C, D> {
    /// Create the driver; no bus traffic until [`init`](Self::init).
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { inner: Veml7700Minimal::new(i2c, delay, addr) }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }

    /// Run the initialization sequence (see [`Veml7700Minimal::init`]).
    pub fn init(&mut self) -> Result<(), Veml7700Error<I2C::Error>> {
        self.inner.init()
    }

    /// Read the illuminance in lux (see [`Veml7700Minimal::read_lux`]).
    pub fn read_lux(&mut self) -> Result<f32, I2C::Error> {
        self.inner.read_lux()
    }

    fn update_conf(&mut self, mask: u16, value: u16) -> Result<(), I2C::Error> {
        self.inner.conf = (self.inner.conf & !mask) | (value & mask);
        let conf = self.inner.conf;
        self.inner.write_word(REG_ALS_CONF_0, conf)
    }

    fn apply(&mut self, gain: f32, it_ms: u16) -> Result<(), Veml7700Error<I2C::Error>> {
        let gain_code = GAINS.iter().position(|&g| g == gain).ok_or(Veml7700Error::InvalidArgument)? as u16;
        let it_code = ITS.iter().find(|&&(t, _)| t == it_ms).ok_or(Veml7700Error::InvalidArgument)?.1;
        self.update_conf(GAIN_MASK | IT_MASK, (gain_code << GAIN_SHIFT) | (it_code << IT_SHIFT))?;
        self.inner.gain = gain;
        self.inner.it_ms = it_ms;
        self.inner.delay.delay_ms(2 * integration_wait_ms(it_ms));
        Ok(())
    }

    /// Read the raw ALS count (0–65535).
    pub fn read_raw(&mut self) -> Result<u16, I2C::Error> {
        self.inner.read_word(REG_ALS)
    }

    /// Read the WHITE channel count (0–65535; no lux conversion is specified).
    pub fn read_white(&mut self) -> Result<u16, I2C::Error> {
        self.inner.read_word(REG_WHITE)
    }

    /// Resolution in lx per ALS count for the current gain and integration time.
    pub fn resolution(&self) -> f32 {
        self.inner.resolution()
    }

    /// Set ALS_GAIN (0.125, 0.25, 1 or 2) and wait two integration times.
    ///
    /// Returns [`Veml7700Error::InvalidArgument`] for another value.
    pub fn set_gain(&mut self, gain: f32) -> Result<(), Veml7700Error<I2C::Error>> {
        let it_ms = self.inner.it_ms;
        self.apply(gain, it_ms)
    }

    /// Current ALS gain (0.125, 0.25, 1 or 2).
    pub fn get_gain(&self) -> f32 {
        self.inner.gain
    }

    /// Set ALS_IT (25, 50, 100, 200, 400 or 800 ms) and wait two integration times.
    ///
    /// Returns [`Veml7700Error::InvalidArgument`] for another value.
    pub fn set_integration_time(&mut self, ms: u16) -> Result<(), Veml7700Error<I2C::Error>> {
        let gain = self.inner.gain;
        self.apply(gain, ms)
    }

    /// Current integration time in ms (25–800).
    pub fn get_integration_time(&self) -> u16 {
        self.inner.it_ms
    }

    /// Set how many consecutive crossings (1, 2, 4 or 8) set a threshold flag (ALS_PERS).
    ///
    /// Returns [`Veml7700Error::InvalidArgument`] for another value.
    pub fn set_persistence(&mut self, count: u8) -> Result<(), Veml7700Error<I2C::Error>> {
        let code = PERSISTENCE.iter().position(|&c| c == count).ok_or(Veml7700Error::InvalidArgument)? as u16;
        self.update_conf(PERS_MASK, code << PERS_SHIFT)?;
        Ok(())
    }

    /// Set the threshold window (ALS_WL / ALS_WH) in raw counts.
    pub fn set_thresholds(&mut self, low: u16, high: u16) -> Result<(), I2C::Error> {
        self.inner.write_word(REG_ALS_WL, low)?;
        self.inner.write_word(REG_ALS_WH, high)
    }

    /// Read the threshold window as `(low, high)` raw counts.
    pub fn get_thresholds(&mut self) -> Result<(u16, u16), I2C::Error> {
        Ok((self.inner.read_word(REG_ALS_WL)?, self.inner.read_word(REG_ALS_WH)?))
    }

    /// Enable or disable the threshold flags (ALS_INT_EN).
    pub fn enable_threshold_flags(&mut self, enable: bool) -> Result<(), I2C::Error> {
        self.update_conf(INT_EN, if enable { INT_EN } else { 0 })
    }

    /// Read ALS_INT: [`VEML7700_FLAG_LOW`] (0x8000) and/or [`VEML7700_FLAG_HIGH`] (0x4000).
    pub fn read_interrupt_flags(&mut self) -> Result<u16, I2C::Error> {
        Ok(self.inner.read_word(REG_ALS_INT)? & (VEML7700_FLAG_LOW | VEML7700_FLAG_HIGH))
    }

    /// Configure power saving (POWER_SAVING): mode 1–4 lengthens the refresh
    /// time (600–4100 ms at 100 ms integration time).
    ///
    /// Returns [`Veml7700Error::InvalidArgument`] for a mode outside 1–4.
    pub fn set_power_saving(&mut self, mode: u8, enable: bool) -> Result<(), Veml7700Error<I2C::Error>> {
        if !(1..=4).contains(&mode) {
            return Err(Veml7700Error::InvalidArgument);
        }
        self.inner.write_word(REG_POWER_SAVING, (u16::from(mode - 1) << 1) | u16::from(enable))?;
        Ok(())
    }

    /// Shut down (ALS_SD = 1, 0.5 µA); the last data stays readable.
    pub fn shutdown(&mut self) -> Result<(), I2C::Error> {
        self.update_conf(SD, SD)
    }

    /// Power on (ALS_SD = 0) and wait one integration time.
    pub fn wake(&mut self) -> Result<(), I2C::Error> {
        self.update_conf(SD, 0)?;
        let wait = integration_wait_ms(self.inner.it_ms);
        self.inner.delay.delay_ms(wait);
        Ok(())
    }

    /// Read the ID register (0xC481 for the 0x10 part).
    pub fn read_id(&mut self) -> Result<u16, I2C::Error> {
        self.inner.read_word(REG_ID)
    }

    /// Pick a gain/integration time that keeps the count in 1000–30000 and
    /// return the illuminance in lux for the final setting.
    ///
    /// Reads at the current setting; if the count is outside the window, steps
    /// along the ladder ×1/8 @ 25 ms, ×1/4 @ 25 ms, ×1 @ 25 ms, ×2 @ 25 … 800 ms
    /// (waiting two integration times per step) until the count fits or the
    /// end of the ladder is reached.
    pub fn auto_range(&mut self) -> Result<f32, Veml7700Error<I2C::Error>> {
        let mut raw = self.read_raw()?;
        for _ in 0..AUTO_LADDER.len() {
            let sensitivity = self.inner.gain * f32::from(self.inner.it_ms);
            let step = if raw < VEML7700_AUTO_LOW {
                AUTO_LADDER.iter().find(|&&(g, t)| g * f32::from(t) > sensitivity)
            } else if raw > VEML7700_AUTO_HIGH {
                AUTO_LADDER.iter().rev().find(|&&(g, t)| g * f32::from(t) < sensitivity)
            } else {
                None
            };
            let Some(&(gain, it_ms)) = step else { break };
            self.apply(gain, it_ms)?;
            raw = self.read_raw()?;
        }
        Ok(f32::from(raw) * self.resolution())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as T};

    const ADDR: u8 = VEML7700_I2C_ADDRESS;

    fn w(cmd: u8, value: u16) -> T {
        let b = value.to_le_bytes();
        T::write(ADDR, vec![cmd, b[0], b[1]])
    }

    fn r(cmd: u8, value: u16) -> T {
        T::write_read(ADDR, vec![cmd], value.to_le_bytes().to_vec())
    }

    fn init_seq() -> Vec<T> {
        vec![r(0x07, 0xC481), w(0x00, 0x0000), w(0x03, 0x0000)]
    }

    fn full(extra: Vec<T>) -> (I2cMock, Veml7700Full<I2cMock, NoopDelay>) {
        let mut t = init_seq();
        t.extend(extra);
        let i2c = I2cMock::new(&t);
        let mut chip = Veml7700Full::new(i2c.clone(), NoopDelay::new(), ADDR);
        chip.init().unwrap();
        (i2c, chip)
    }

    fn near(a: f32, b: f32) -> bool {
        (a - b).abs() <= 1e-4 * b.abs().max(1.0)
    }

    #[test]
    fn init_sequence_and_lux() {
        let mut t = init_seq();
        t.push(r(0x04, 1000));
        let mut i2c = I2cMock::new(&t);
        let mut chip = Veml7700Minimal::new(i2c.clone(), NoopDelay::new(), ADDR);
        chip.init().unwrap();
        assert!(near(chip.read_lux().unwrap(), 67.2));
        i2c.done();
    }

    #[test]
    fn init_accepts_0x90_option_and_rejects_bad_id() {
        let mut t = init_seq();
        t[0] = r(0x07, 0xD481);
        let mut i2c = I2cMock::new(&t);
        Veml7700Minimal::new(i2c.clone(), NoopDelay::new(), ADDR).init().unwrap();
        i2c.done();
        let mut i2c = I2cMock::new(&[r(0x07, 0x0026)]);
        let mut chip = Veml7700Minimal::new(i2c.clone(), NoopDelay::new(), ADDR);
        assert!(matches!(chip.init(), Err(Veml7700Error::DeviceId(0x0026))));
        i2c.done();
    }

    #[test]
    fn resolution_table() {
        assert!(near(veml7700_resolution(2.0, 800), 0.0042));
        assert!(near(veml7700_resolution(2.0, 100), 0.0336));
        assert!(near(veml7700_resolution(1.0, 100), 0.0672));
        assert!(near(veml7700_resolution(0.125, 25), 2.1504));
    }

    #[test]
    fn channels_and_id() {
        let (mut i2c, mut chip) = full(vec![r(0x04, 0xABCD), r(0x05, 0x1357), r(0x07, 0xC481)]);
        assert_eq!(chip.read_raw().unwrap(), 0xABCD);
        assert_eq!(chip.read_white().unwrap(), 0x1357);
        assert_eq!(chip.read_id().unwrap(), 0xC481);
        i2c.done();
    }

    #[test]
    fn gain_and_integration_time_keep_other_fields() {
        let (mut i2c, mut chip) = full(vec![
            w(0x00, 0x0030),
            w(0x00, 0x0032),
            w(0x00, 0x0832),
            w(0x00, 0x1032),
            w(0x00, 0x1332),
            w(0x00, 0x0B32),
            w(0x00, 0x08F2),
            r(0x04, 1000),
        ]);
        chip.set_persistence(8).unwrap();
        chip.enable_threshold_flags(true).unwrap();
        chip.set_gain(2.0).unwrap();
        chip.set_gain(0.125).unwrap();
        chip.set_integration_time(25).unwrap();
        assert_eq!(chip.get_integration_time(), 25);
        assert!(matches!(chip.set_gain(4.0), Err(Veml7700Error::InvalidArgument)));
        assert!(matches!(chip.set_integration_time(150), Err(Veml7700Error::InvalidArgument)));
        assert_eq!(chip.get_gain(), 0.125);
        chip.set_gain(2.0).unwrap();
        chip.set_integration_time(800).unwrap();
        assert!(near(chip.resolution(), 0.0042));
        assert!(near(chip.read_lux().unwrap(), 4.2));
        i2c.done();
    }

    #[test]
    fn persistence_flags_power() {
        let (mut i2c, mut chip) = full(vec![
            w(0x00, 0x0020),
            w(0x00, 0x0022),
            w(0x00, 0x0023),
            w(0x00, 0x0022),
            w(0x03, 0x0007),
            w(0x03, 0x0004),
            w(0x02, 0x0102),
            w(0x01, 0xFEDC),
            r(0x02, 0x0102),
            r(0x01, 0xFEDC),
            r(0x06, 0xFFFF),
        ]);
        chip.set_persistence(4).unwrap();
        assert!(matches!(chip.set_persistence(3), Err(Veml7700Error::InvalidArgument)));
        chip.enable_threshold_flags(true).unwrap();
        chip.shutdown().unwrap();
        chip.wake().unwrap();
        chip.set_power_saving(4, true).unwrap();
        chip.set_power_saving(3, false).unwrap();
        assert!(matches!(chip.set_power_saving(0, true), Err(Veml7700Error::InvalidArgument)));
        assert!(matches!(chip.set_power_saving(5, true), Err(Veml7700Error::InvalidArgument)));
        chip.set_thresholds(0x0102, 0xFEDC).unwrap();
        assert_eq!(chip.get_thresholds().unwrap(), (0x0102, 0xFEDC));
        assert_eq!(chip.read_interrupt_flags().unwrap(), 0xC000);
        i2c.done();
    }

    #[test]
    fn auto_range_in_window_keeps_setting() {
        let (mut i2c, mut chip) = full(vec![r(0x04, 5000)]);
        assert!(near(chip.auto_range().unwrap(), 5000.0 * 0.0672));
        assert_eq!((chip.get_gain(), chip.get_integration_time()), (1.0, 100));
        i2c.done();
    }

    #[test]
    fn auto_range_dark_steps_up() {
        // 10 lx: ×1/100 ms → 148; ×2/100 → 297; ×2/200 → 595; ×2/400 → 1190.
        let (mut i2c, mut chip) = full(vec![
            r(0x04, 148),
            w(0x00, 0x0800),
            r(0x04, 297),
            w(0x00, 0x0840),
            r(0x04, 595),
            w(0x00, 0x0880),
            r(0x04, 1190),
        ]);
        let lux = chip.auto_range().unwrap();
        assert_eq!((chip.get_gain(), chip.get_integration_time()), (2.0, 400));
        assert!(near(lux, 1190.0 * 0.0084));
        i2c.done();
    }

    #[test]
    fn auto_range_bright_steps_down_to_limit() {
        // Saturated at every step down to ×1/8 @ 25 ms.
        let mut t = vec![r(0x04, 65535)];
        for conf in [0x0B00u16, 0x0300, 0x1B00, 0x1300] {
            t.push(w(0x00, conf));
            t.push(r(0x04, 65535));
        }
        let (mut i2c, mut chip) = full(t);
        chip.auto_range().unwrap();
        assert_eq!((chip.get_gain(), chip.get_integration_time()), (0.125, 25));
        i2c.done();
    }
}
