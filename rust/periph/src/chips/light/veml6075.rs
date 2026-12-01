//! VEML6075 — UVA and UVB light sensor (Vishay Semiconductors).
//!
//! Measures ultraviolet light in two bands — UVA (peak 365 nm) and UVB (peak
//! 330 nm) — as 16-bit counts, plus two compensation channels (UVcomp1 for
//! the visible, UVcomp2 for the infrared response) used to subtract the
//! visible/IR contribution from the UV index. Integration time 50–800 ms, a
//! high-dynamic setting, active-force (one-shot) mode and shutdown. There is
//! no interrupt output. The I²C address is fixed at 0x10.
//!
//! Every command code selects a 16-bit register transferred low byte first.
//! Only the low byte of UV_CONF (0x00) holds settings; bit 7 and the high
//! byte are reserved and always written as 0.
//!
//! UV index (Vishay application note 84339):
//!
//! ```text
//! uva_comp = uva - a * uvcomp1 - b * uvcomp2
//! uvb_comp = uvb - c * uvcomp1 - d * uvcomp2
//! uv_index = (uva_comp * uva_response + uvb_comp * uvb_response) / 2
//! ```
//!
//! The default coefficients (a = 2.22, b = 1.33, c = 2.95, d = 1.74,
//! uva_response = 0.001461, uvb_response = 0.002591) apply to the open-air
//! sensor at 100 ms and the normal dynamic setting; the responses are scaled
//! by `100 / integration time`. The high-dynamic setting is not compensated.

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

use crate::connection::register;

/// 7-bit I²C address (fixed).
pub const VEML6075_I2C_ADDRESS: u8 = 0x10;
/// Value of the ID register under [`VEML6075_DEVICE_ID_MASK`].
pub const VEML6075_DEVICE_ID: u16 = 0x0026;
/// Mask applied to the ID register before comparing it with [`VEML6075_DEVICE_ID`].
pub const VEML6075_DEVICE_ID_MASK: u16 = 0x0FFF;

const REG_UV_CONF: u8 = 0x00;
const REG_UVA_DATA: u8 = 0x07;
const REG_UVB_DATA: u8 = 0x09;
const REG_UVCOMP1_DATA: u8 = 0x0A;
const REG_UVCOMP2_DATA: u8 = 0x0B;
const REG_ID: u8 = 0x0C;

// UV_CONF (0x00, low byte); bit 7 and the high byte are reserved.
const UV_IT_MASK: u16 = 0x0070;
const HD: u16 = 0x0008;
const UV_TRIG: u16 = 0x0004;
const UV_AF: u16 = 0x0002;
const SD: u16 = 0x0001;
const CONF_MASK: u16 = 0x007F;

// Minimal default: 100 ms integration, normal dynamic, continuous, powered on.
const DEFAULT_UV_CONF: u16 = 0x0010;

const UV_IT_MS: [u16; 5] = [50, 100, 200, 400, 800];

const RESPONSE_IT_MS: f32 = 100.0;
// Datasheet responsivity at 50 ms in counts per µW/cm².
const UVA_RESPONSIVITY: f32 = 0.93;
const UVB_RESPONSIVITY: f32 = 2.1;
const RESPONSIVITY_IT_MS: f32 = 50.0;
// 1 µW/cm² = 0.01 W/m².
const UW_CM2_TO_W_M2: f32 = 0.01;

/// Errors of the VEML6075 driver.
#[derive(Debug)]
pub enum Veml6075Error<E> {
    /// Bus error.
    I2c(E),
    /// The ID register did not read 0x0026 (mask 0x0FFF) during `init` (the value read).
    DeviceId(u16),
    /// An argument was out of range.
    InvalidArgument,
    /// UV_IT holds a reserved code (the code read).
    ReservedIntegrationTime(u8),
}

impl<E> From<E> for Veml6075Error<E> {
    fn from(e: E) -> Self {
        Veml6075Error::I2c(e)
    }
}

/// Result of [`Veml6075Minimal::read`].
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Veml6075Reading {
    /// Raw UVA counts (0–65535).
    pub uva: u16,
    /// Raw UVB counts (0–65535).
    pub uvb: u16,
    /// Compensated, dimensionless UV index.
    pub uv_index: f32,
}

/// The four raw data channels in counts.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Veml6075Channels {
    /// UVA_DATA (peak 365 nm).
    pub uva: u16,
    /// UVB_DATA (peak 330 nm).
    pub uvb: u16,
    /// UVCOMP1_DATA, visible response.
    pub uvcomp1: u16,
    /// UVCOMP2_DATA, infrared response.
    pub uvcomp2: u16,
}

/// UV-index coefficients (see the module documentation).
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Veml6075Coefficients {
    /// UVcomp1 weight in the UVA compensation (default 2.22).
    pub a: f32,
    /// UVcomp2 weight in the UVA compensation (default 1.33).
    pub b: f32,
    /// UVcomp1 weight in the UVB compensation (default 2.95).
    pub c: f32,
    /// UVcomp2 weight in the UVB compensation (default 1.74).
    pub d: f32,
    /// UV index per compensated UVA count at 100 ms (default 0.001461).
    pub uva_response: f32,
    /// UV index per compensated UVB count at 100 ms (default 0.002591).
    pub uvb_response: f32,
}

impl Default for Veml6075Coefficients {
    /// The open-air coefficients of application note 84339.
    fn default() -> Self {
        Self { a: 2.22, b: 1.33, c: 2.95, d: 1.74, uva_response: 0.001461, uvb_response: 0.002591 }
    }
}

// One integration time plus a 10 % margin for the internal oscillator.
fn measurement_wait_ms(it_ms: u16) -> u32 {
    u32::from(it_ms) + u32::from(it_ms) / 10
}

/// VEML6075 UVA/UVB sensor — minimal interface.
///
/// Verifies the device ID, configures 100 ms integration time, normal
/// dynamic setting and continuous mode, powers the sensor on and waits for
/// the first measurement.
pub struct Veml6075Minimal<I2C, D> {
    i2c: I2C,
    delay: D,
    addr: u8,
    it_ms: u16,
    coef: Veml6075Coefficients,
}

impl<I2C: I2c, D: DelayNs> Veml6075Minimal<I2C, D> {
    /// Create the driver; no bus traffic until [`init`](Self::init).
    ///
    /// * `delay` — Delay provider for the measurement waits.
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { i2c, delay, addr, it_ms: 100, coef: Veml6075Coefficients::default() }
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

    fn read_channels(&mut self) -> Result<Veml6075Channels, I2C::Error> {
        Ok(Veml6075Channels {
            uva: self.read_word(REG_UVA_DATA)?,
            uvb: self.read_word(REG_UVB_DATA)?,
            uvcomp1: self.read_word(REG_UVCOMP1_DATA)?,
            uvcomp2: self.read_word(REG_UVCOMP2_DATA)?,
        })
    }

    fn uv_index(&self, ch: &Veml6075Channels) -> f32 {
        let c = &self.coef;
        let scale = RESPONSE_IT_MS / f32::from(self.it_ms);
        let uva_comp = f32::from(ch.uva) - c.a * f32::from(ch.uvcomp1) - c.b * f32::from(ch.uvcomp2);
        let uvb_comp = f32::from(ch.uvb) - c.c * f32::from(ch.uvcomp1) - c.d * f32::from(ch.uvcomp2);
        (uva_comp * c.uva_response * scale + uvb_comp * c.uvb_response * scale) / 2.0
    }

    /// Check ID & 0x0FFF = 0x0026, write UV_CONF ← 0x0010 (100 ms, normal
    /// dynamic, continuous, powered on) and wait 110 ms for the first result.
    ///
    /// Returns [`Veml6075Error::DeviceId`] for another ID.
    pub fn init(&mut self) -> Result<(), Veml6075Error<I2C::Error>> {
        let id = self.read_word(REG_ID)?;
        if id & VEML6075_DEVICE_ID_MASK != VEML6075_DEVICE_ID {
            return Err(Veml6075Error::DeviceId(id));
        }
        self.it_ms = 100;
        self.write_word(REG_UV_CONF, DEFAULT_UV_CONF)?;
        self.delay.delay_ms(measurement_wait_ms(self.it_ms));
        Ok(())
    }

    /// Read UVA, UVB and the compensated UV index.
    pub fn read(&mut self) -> Result<Veml6075Reading, I2C::Error> {
        let ch = self.read_channels()?;
        Ok(Veml6075Reading { uva: ch.uva, uvb: ch.uvb, uv_index: self.uv_index(&ch) })
    }
}

/// VEML6075 full interface — extends Minimal with the single channels, the
/// compensation channels, irradiance, integration time, the high-dynamic
/// setting, shutdown, active-force mode and trigger, the UV-index
/// coefficients and the device ID.
///
/// UV_CONF fields are changed by read-modify-write; the reserved bits and
/// UV_TRIG are written as 0.
pub struct Veml6075Full<I2C, D> {
    inner: Veml6075Minimal<I2C, D>,
}

impl<I2C: I2c, D: DelayNs> Veml6075Full<I2C, D> {
    /// Create the driver; no bus traffic until [`init`](Self::init).
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { inner: Veml6075Minimal::new(i2c, delay, addr) }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }

    /// Run the initialization sequence (see [`Veml6075Minimal::init`]).
    pub fn init(&mut self) -> Result<(), Veml6075Error<I2C::Error>> {
        self.inner.init()
    }

    /// Read UVA, UVB and the UV index (see [`Veml6075Minimal::read`]).
    pub fn read(&mut self) -> Result<Veml6075Reading, I2C::Error> {
        self.inner.read()
    }

    fn update_conf(&mut self, mask: u16, value: u16) -> Result<(), I2C::Error> {
        let conf = self.inner.read_word(REG_UV_CONF)? & CONF_MASK & !UV_TRIG;
        self.inner.write_word(REG_UV_CONF, (conf & !mask) | (value & mask))
    }

    fn irradiance(&self, counts: u16, responsivity: f32) -> f32 {
        let per_uw_cm2 = responsivity * f32::from(self.inner.it_ms) / RESPONSIVITY_IT_MS;
        f32::from(counts) / per_uw_cm2 * UW_CM2_TO_W_M2
    }

    /// Read UVA_DATA: raw UVA counts (0–65535).
    pub fn read_uva(&mut self) -> Result<u16, I2C::Error> {
        self.inner.read_word(REG_UVA_DATA)
    }

    /// Read UVB_DATA: raw UVB counts (0–65535).
    pub fn read_uvb(&mut self) -> Result<u16, I2C::Error> {
        self.inner.read_word(REG_UVB_DATA)
    }

    /// Read the compensation channels: `(uvcomp1, uvcomp2)` counts — visible and infrared response.
    pub fn read_comp(&mut self) -> Result<(u16, u16), I2C::Error> {
        Ok((self.inner.read_word(REG_UVCOMP1_DATA)?, self.inner.read_word(REG_UVCOMP2_DATA)?))
    }

    /// Read the four raw data channels.
    pub fn read_all(&mut self) -> Result<Veml6075Channels, I2C::Error> {
        self.inner.read_channels()
    }

    /// Read the compensated, dimensionless UV index.
    pub fn read_uv_index(&mut self) -> Result<f32, I2C::Error> {
        let ch = self.inner.read_channels()?;
        Ok(self.inner.uv_index(&ch))
    }

    /// Read the UVA irradiance in W/m² from the datasheet responsivity
    /// (0.93 counts per µW/cm² at 50 ms, scaled by the integration time); not compensated.
    pub fn read_uva_irradiance(&mut self) -> Result<f32, I2C::Error> {
        let counts = self.read_uva()?;
        Ok(self.irradiance(counts, UVA_RESPONSIVITY))
    }

    /// Read the UVB irradiance in W/m² from the datasheet responsivity
    /// (2.1 counts per µW/cm² at 50 ms, scaled by the integration time); not compensated.
    pub fn read_uvb_irradiance(&mut self) -> Result<f32, I2C::Error> {
        let counts = self.read_uvb()?;
        Ok(self.irradiance(counts, UVB_RESPONSIVITY))
    }

    /// Set UV_IT to `milliseconds` (50, 100, 200, 400 or 800). Wait one
    /// integration time before the next read.
    ///
    /// Returns [`Veml6075Error::InvalidArgument`] for other values.
    pub fn set_integration_time(&mut self, milliseconds: u16) -> Result<(), Veml6075Error<I2C::Error>> {
        let code = UV_IT_MS.iter().position(|v| *v == milliseconds).ok_or(Veml6075Error::InvalidArgument)?;
        self.update_conf(UV_IT_MASK, (code as u16) << 4)?;
        self.inner.it_ms = milliseconds;
        Ok(())
    }

    /// Read UV_IT: 50, 100, 200, 400 or 800 ms.
    ///
    /// Returns [`Veml6075Error::ReservedIntegrationTime`] for codes 5–7.
    pub fn get_integration_time(&mut self) -> Result<u16, Veml6075Error<I2C::Error>> {
        let code = ((self.inner.read_word(REG_UV_CONF)? & UV_IT_MASK) >> 4) as u8;
        let ms = *UV_IT_MS.get(usize::from(code)).ok_or(Veml6075Error::ReservedIntegrationTime(code))?;
        self.inner.it_ms = ms;
        Ok(ms)
    }

    /// Select the high (`true`) or normal (`false`) dynamic setting (HD).
    pub fn set_high_dynamic(&mut self, on: bool) -> Result<(), I2C::Error> {
        self.update_conf(HD, if on { HD } else { 0 })
    }

    /// Power on (SD = 0); wait one integration time before reading.
    pub fn power_on(&mut self) -> Result<(), I2C::Error> {
        self.update_conf(SD, 0)
    }

    /// Shut down (SD = 1, 0.8 µA); the last results are kept.
    pub fn shutdown(&mut self) -> Result<(), I2C::Error> {
        self.update_conf(SD, SD)
    }

    /// Select active-force mode (`true`, measure only on trigger) or continuous mode (UV_AF).
    pub fn set_active_force(&mut self, on: bool) -> Result<(), I2C::Error> {
        self.update_conf(UV_AF, if on { UV_AF } else { 0 })
    }

    /// Trigger one measurement in active-force mode (UV_TRIG = 1, cleared by
    /// the chip), wait one integration time and read the four channels.
    pub fn trigger(&mut self) -> Result<Veml6075Channels, I2C::Error> {
        self.update_conf(UV_TRIG, UV_TRIG)?;
        let wait = measurement_wait_ms(self.inner.it_ms);
        self.inner.delay.delay_ms(wait);
        self.inner.read_channels()
    }

    /// Override the UV-index coefficients; the responses apply at 100 ms and
    /// are scaled to the current integration time.
    pub fn set_compensation_coefficients(&mut self, a: f32, b: f32, c: f32, d: f32, uva_response: f32, uvb_response: f32) {
        self.inner.coef = Veml6075Coefficients { a, b, c, d, uva_response, uvb_response };
    }

    /// Read the ID word (low byte 0x26; the high byte carries the company
    /// code, slave-address bits and version code).
    pub fn device_id(&mut self) -> Result<u16, I2C::Error> {
        self.inner.read_word(REG_ID)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as T};

    const ADDR: u8 = VEML6075_I2C_ADDRESS;

    fn w(cmd: u8, value: u16) -> T {
        let b = value.to_le_bytes();
        T::write(ADDR, vec![cmd, b[0], b[1]])
    }

    fn r(cmd: u8, value: u16) -> T {
        T::write_read(ADDR, vec![cmd], value.to_le_bytes().to_vec())
    }

    fn data() -> Vec<T> {
        vec![r(0x07, 1000), r(0x09, 800), r(0x0A, 100), r(0x0B, 50)]
    }

    fn full(extra: Vec<T>) -> (I2cMock, Veml6075Full<I2cMock, NoopDelay>) {
        let mut t = vec![r(0x0C, 0x0026), w(0x00, 0x0010)];
        t.extend(extra);
        let i2c = I2cMock::new(&t);
        let mut chip = Veml6075Full::new(i2c.clone(), NoopDelay::new(), ADDR);
        chip.init().unwrap();
        (i2c, chip)
    }

    fn near(a: f32, b: f32) -> bool {
        (a - b).abs() <= 1e-4 * b.abs().max(1.0)
    }

    fn expected() -> f32 {
        let uva_comp = 1000.0 - 2.22 * 100.0 - 1.33 * 50.0;
        let uvb_comp = 800.0 - 2.95 * 100.0 - 1.74 * 50.0;
        (uva_comp * 0.001461 + uvb_comp * 0.002591) / 2.0
    }

    #[test]
    fn init_sequence() {
        let (mut i2c, _chip) = full(vec![]);
        i2c.done();
    }

    #[test]
    fn init_accepts_masked_id() {
        let mut i2c = I2cMock::new(&[r(0x0C, 0x1026), w(0x00, 0x0010)]);
        let mut chip = Veml6075Minimal::new(i2c.clone(), NoopDelay::new(), ADDR);
        chip.init().unwrap();
        i2c.done();
    }

    #[test]
    fn init_rejects_bad_id() {
        let mut i2c = I2cMock::new(&[r(0x0C, 0x0086)]);
        let mut chip = Veml6075Minimal::new(i2c.clone(), NoopDelay::new(), ADDR);
        assert!(matches!(chip.init(), Err(Veml6075Error::DeviceId(0x0086))));
        i2c.done();
    }

    #[test]
    fn read_and_uv_index() {
        let mut t = data();
        t.extend(data());
        t.extend([r(0x07, 0x1234), r(0x09, 800), r(0x0A, 100), r(0x0B, 50)]);
        let (mut i2c, mut chip) = full(t);
        let reading = chip.read().unwrap();
        assert_eq!((reading.uva, reading.uvb), (1000, 800));
        assert!(near(reading.uv_index, expected()));
        assert!(near(chip.read_uv_index().unwrap(), expected()));
        let all = chip.read_all().unwrap();
        assert_eq!(all, Veml6075Channels { uva: 0x1234, uvb: 800, uvcomp1: 100, uvcomp2: 50 });
        i2c.done();
    }

    #[test]
    fn single_channels() {
        let (mut i2c, mut chip) = full(vec![r(0x07, 1000), r(0x09, 800), r(0x0A, 100), r(0x0B, 50), r(0x0C, 0x1026)]);
        assert_eq!(chip.read_uva().unwrap(), 1000);
        assert_eq!(chip.read_uvb().unwrap(), 800);
        assert_eq!(chip.read_comp().unwrap(), (100, 50));
        assert_eq!(chip.device_id().unwrap(), 0x1026);
        i2c.done();
    }

    #[test]
    fn uv_index_scales_with_integration_time_and_coefficients() {
        let mut t = vec![r(0x00, 0x0010), w(0x00, 0x0020)];
        t.extend(data());
        t.extend([r(0x00, 0x0020), w(0x00, 0x0010)]);
        t.extend(data());
        let (mut i2c, mut chip) = full(t);
        chip.set_integration_time(200).unwrap();
        assert!(near(chip.read_uv_index().unwrap(), expected() / 2.0));
        chip.set_integration_time(100).unwrap();
        chip.set_compensation_coefficients(1.0, 2.0, 3.0, 4.0, 0.01, 0.02);
        let custom = ((1000.0 - 100.0 - 100.0) * 0.01 + (800.0 - 300.0 - 200.0) * 0.02) / 2.0;
        assert!(near(chip.read_uv_index().unwrap(), custom));
        i2c.done();
    }

    #[test]
    fn irradiance() {
        let (mut i2c, mut chip) = full(vec![
            r(0x07, 930),
            r(0x09, 2100),
            r(0x00, 0x0010),
            w(0x00, 0x0000),
            r(0x07, 930),
        ]);
        assert!(near(chip.read_uva_irradiance().unwrap(), 930.0 / (0.93 * 2.0) * 0.01));
        assert!(near(chip.read_uvb_irradiance().unwrap(), 2100.0 / (2.1 * 2.0) * 0.01));
        chip.set_integration_time(50).unwrap();
        assert!(near(chip.read_uva_irradiance().unwrap(), 10.0));
        i2c.done();
    }

    #[test]
    fn integration_time_field() {
        let (mut i2c, mut chip) = full(vec![
            r(0x00, 0x000B),
            w(0x00, 0x004B),
            r(0x00, 0x004B),
            r(0x00, 0x0050),
        ]);
        chip.set_integration_time(800).unwrap();
        assert_eq!(chip.get_integration_time().unwrap(), 800);
        assert!(matches!(chip.set_integration_time(150), Err(Veml6075Error::InvalidArgument)));
        assert!(matches!(chip.get_integration_time(), Err(Veml6075Error::ReservedIntegrationTime(5))));
        i2c.done();
    }

    #[test]
    fn conf_bits_keep_neighbours() {
        let (mut i2c, mut chip) = full(vec![
            r(0x00, 0x0033),
            w(0x00, 0x003B),
            r(0x00, 0x003B),
            w(0x00, 0x0033),
            r(0x00, 0x0033),
            w(0x00, 0x0032),
            r(0x00, 0x0032),
            w(0x00, 0x0033),
            r(0x00, 0x0033),
            w(0x00, 0x0031),
            r(0x00, 0x0031),
            w(0x00, 0x0033),
            r(0x00, 0xFF84),
            w(0x00, 0x0008),
        ]);
        chip.set_high_dynamic(true).unwrap();
        chip.set_high_dynamic(false).unwrap();
        chip.power_on().unwrap();
        chip.shutdown().unwrap();
        chip.set_active_force(false).unwrap();
        chip.set_active_force(true).unwrap();
        chip.set_high_dynamic(true).unwrap();
        i2c.done();
    }

    #[test]
    fn trigger_reads_channels() {
        let mut t = vec![r(0x00, 0x0012), w(0x00, 0x0016)];
        t.extend(data());
        let (mut i2c, mut chip) = full(t);
        let ch = chip.trigger().unwrap();
        assert_eq!(ch, Veml6075Channels { uva: 1000, uvb: 800, uvcomp1: 100, uvcomp2: 50 });
        i2c.done();
    }
}
