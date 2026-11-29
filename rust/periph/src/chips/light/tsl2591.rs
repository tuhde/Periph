//! TSL2591 — very-high-sensitivity light-to-digital converter (ams OSRAM).
//!
//! Channel 0 responds to visible and infrared light, channel 1 to infrared;
//! the two 16-bit integrating ADC counts are combined with the ams DN40
//! formula into lux (dynamic range about 600 000 000 : 1). Gain is selectable
//! in four steps (low 1×, medium ≈ 25×, high ≈ 428×, maximum ≈ 9876×) and the
//! integration time in six steps (100–600 ms). A persistence-filtered and a
//! no-persist threshold window on channel 0 drive the open-drain INT pin. The
//! I²C address is fixed at 0x29.
//!
//! Every register access starts with the command byte `0xA0 | register`; both
//! channels are read in one 4-byte block read (`0xB4`) so the pair belongs to
//! one integration. Special functions (set / clear interrupt) are single
//! command bytes.
//!
//! Interrupt delivery is left to the application (an INT pin edge or a timer):
//! [`Tsl2591Full::poll_interrupt`] reads and clears the pending sources.

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

use crate::connection::register;

/// 7-bit I²C address (fixed).
pub const TSL2591_I2C_ADDRESS: u8 = 0x29;
/// Value of the ID register.
pub const TSL2591_DEVICE_ID: u8 = 0x50;

/// Low gain (1×), CONFIG.AGAIN = 00.
pub const TSL2591_GAIN_LOW: u8 = 0x00;
/// Medium gain (≈ 25×), CONFIG.AGAIN = 01.
pub const TSL2591_GAIN_MEDIUM: u8 = 0x10;
/// High gain (≈ 428×), CONFIG.AGAIN = 10.
pub const TSL2591_GAIN_HIGH: u8 = 0x20;
/// Maximum gain (≈ 9876×), CONFIG.AGAIN = 11.
pub const TSL2591_GAIN_MAX: u8 = 0x30;

/// 100 ms integration (full scale 36863).
pub const TSL2591_ATIME_100MS: u8 = 0;
/// 200 ms integration.
pub const TSL2591_ATIME_200MS: u8 = 1;
/// 300 ms integration.
pub const TSL2591_ATIME_300MS: u8 = 2;
/// 400 ms integration.
pub const TSL2591_ATIME_400MS: u8 = 3;
/// 500 ms integration.
pub const TSL2591_ATIME_500MS: u8 = 4;
/// 600 ms integration.
pub const TSL2591_ATIME_600MS: u8 = 5;

const CMD: u8 = 0xA0;

const REG_ENABLE: u8 = 0x00;
const REG_CONFIG: u8 = 0x01;
const REG_ID: u8 = 0x12;
const REG_STATUS: u8 = 0x13;
const REG_C0DATAL: u8 = 0x14;

const ENABLE_PON: u8 = 0x01;
const ENABLE_AEN: u8 = 0x02;

const STATUS_AVALID: u8 = 0x01;

// Nominal gain factors of the ams formula, indexed by AGAIN (gain >> 4). Read from a
// static table: the Xtensa LLVM backend cannot lower a select between float constants.
static GAIN_FACTOR: [f32; 4] = [1.0, 25.0, 428.0, 9876.0];
// Glass attenuation × device factor of the ams DN40 formula.
const LUX_DF: f32 = 408.0;

// AVALID poll step; the timeout is one integration time + 10 % + 10 ms.
const POLL_MS: u32 = 5;

/// Errors of the TSL2591 driver.
#[derive(Debug)]
pub enum Tsl2591Error<E> {
    /// Bus error.
    I2c(E),
    /// The ID register did not read 0x50 during `init` (the value read).
    DeviceId(u8),
    /// STATUS.AVALID did not come up within one integration time.
    Timeout,
    /// A channel count is at or above the full-scale count of the integration time.
    Saturated {
        /// Channel 0 count.
        ch0: u16,
        /// Channel 1 count.
        ch1: u16,
    },
    /// An argument was out of range.
    InvalidArgument,
}

impl<E> From<E> for Tsl2591Error<E> {
    fn from(e: E) -> Self {
        Tsl2591Error::I2c(e)
    }
}

fn valid_gain(gain: u8) -> bool {
    gain & 0x0F == 0 && gain <= TSL2591_GAIN_MAX
}

/// Full-scale ADC count of an integration time: 36863 for 100 ms, 65535 for
/// 200 ms and longer.
pub fn saturation_count(atime: u8) -> u16 {
    if atime == TSL2591_ATIME_100MS { 36863 } else { 65535 }
}

/// Convert raw channel counts into lux with the ams DN40 formula:
/// `cpl = atime_ms × again / 408`, `lux = (ch0 − ch1)(1 − ch1/ch0) / cpl` with
/// the nominal gain factors 1 / 25 / 428 / 9876.
///
/// Returns 0 for `ch0 == 0` and `None` for an invalid `gain` or `atime`.
pub fn calculate_lux(ch0: u16, ch1: u16, gain: u8, atime: u8) -> Option<f32> {
    if !valid_gain(gain) || atime > TSL2591_ATIME_600MS {
        return None;
    }
    if ch0 == 0 {
        return Some(0.0);
    }
    let c0 = ch0 as f32;
    let c1 = ch1 as f32;
    let cpl = ((atime as f32 + 1.0) * 100.0 * GAIN_FACTOR[(gain >> 4) as usize]) / LUX_DF;
    Some(((c0 - c1) * (1.0 - c1 / c0)) / cpl)
}

/// TSL2591 ambient light sensor — minimal interface.
///
/// Verifies the device ID, enables continuous ALS conversion at medium gain
/// (≈ 25×) and 100 ms integration and reads the illuminance in lux.
pub struct Tsl2591Minimal<I2C, D> {
    i2c: I2C,
    delay: D,
    addr: u8,
    gain: u8,
    atime: u8,
    enable: u8,
}

impl<I2C: I2c, D: DelayNs> Tsl2591Minimal<I2C, D> {
    /// Create the driver; no bus traffic until [`init`](Self::init).
    ///
    /// * `delay` — Delay provider for the AVALID polling.
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { i2c, delay, addr, gain: TSL2591_GAIN_MEDIUM, atime: TSL2591_ATIME_100MS, enable: ENABLE_PON | ENABLE_AEN }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        (self.i2c, self.delay)
    }

    fn read_byte(&mut self, reg: u8) -> Result<u8, I2C::Error> {
        let mut buf = [0u8; 1];
        register::read_register(&mut self.i2c, self.addr, (CMD | reg).into(), 1, &mut buf)?;
        Ok(buf[0])
    }

    fn write_byte(&mut self, reg: u8, value: u8) -> Result<(), I2C::Error> {
        register::write_register(&mut self.i2c, self.addr, (CMD | reg).into(), 1, &[value])
    }

    fn apply_defaults(&mut self) -> Result<(), Tsl2591Error<I2C::Error>> {
        self.gain = TSL2591_GAIN_MEDIUM;
        self.atime = TSL2591_ATIME_100MS;
        self.enable = ENABLE_PON | ENABLE_AEN;
        self.write_byte(REG_CONFIG, self.gain | self.atime)?;
        self.write_byte(REG_ENABLE, self.enable)?;
        self.wait_valid()
    }

    fn wait_valid(&mut self) -> Result<(), Tsl2591Error<I2C::Error>> {
        let timeout_ms = (self.atime as u32 + 1) * 110 + 10;
        for _ in 0..timeout_ms / POLL_MS + 1 {
            if self.read_byte(REG_STATUS)? & STATUS_AVALID != 0 {
                return Ok(());
            }
            self.delay.delay_ms(POLL_MS);
        }
        Err(Tsl2591Error::Timeout)
    }

    fn read_channels(&mut self) -> Result<(u16, u16), Tsl2591Error<I2C::Error>> {
        self.wait_valid()?;
        let mut buf = [0u8; 4];
        register::read_register(&mut self.i2c, self.addr, (CMD | REG_C0DATAL).into(), 1, &mut buf)?;
        Ok((u16::from_le_bytes([buf[0], buf[1]]), u16::from_le_bytes([buf[2], buf[3]])))
    }

    fn lux_from(&self, ch0: u16, ch1: u16) -> Result<f32, Tsl2591Error<I2C::Error>> {
        let limit = saturation_count(self.atime);
        if ch0 >= limit || ch1 >= limit {
            return Err(Tsl2591Error::Saturated { ch0, ch1 });
        }
        Ok(calculate_lux(ch0, ch1, self.gain, self.atime).unwrap_or(0.0))
    }

    /// Run the initialization sequence: check ID = 0x50, CONFIG ← 0x10 (medium
    /// gain, 100 ms), ENABLE ← 0x03 (PON | AEN) and wait for STATUS.AVALID.
    ///
    /// Returns [`Tsl2591Error::DeviceId`] for another ID and
    /// [`Tsl2591Error::Timeout`] if AVALID does not come up.
    pub fn init(&mut self) -> Result<(), Tsl2591Error<I2C::Error>> {
        let id = self.read_byte(REG_ID)?;
        if id != TSL2591_DEVICE_ID {
            return Err(Tsl2591Error::DeviceId(id));
        }
        self.apply_defaults()
    }

    /// Read the illuminance in lux: waits for AVALID, block-reads both
    /// channels and applies the ams formula; 0 when channel 0 reads 0.
    ///
    /// Returns [`Tsl2591Error::Saturated`] if a channel is at or above 36863
    /// (100 ms) / 65535 (200 ms and longer).
    pub fn read(&mut self) -> Result<f32, Tsl2591Error<I2C::Error>> {
        let (ch0, ch1) = self.read_channels()?;
        self.lux_from(ch0, ch1)
    }
}
