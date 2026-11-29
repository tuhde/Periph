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

/// Interrupt source: STATUS.AINT, channel 0 outside AILT/AIHT for the persistence count.
pub const TSL2591_SOURCE_ALS: u8 = 0x10;
/// Interrupt source: STATUS.NPINTR, channel 0 outside NPAILT/NPAIHT after one integration.
pub const TSL2591_SOURCE_NO_PERSIST: u8 = 0x20;

/// Default lower channel-0 limit of [`Tsl2591Full::auto_gain`].
pub const TSL2591_AUTO_GAIN_MIN_COUNT: u16 = 100;
/// Default upper channel-0 limit of [`Tsl2591Full::auto_gain`].
pub const TSL2591_AUTO_GAIN_MAX_COUNT: u16 = 30000;

const CMD: u8 = 0xA0;
const CMD_FORCE_INT: u8 = 0xE4;
const CMD_CLEAR_ALS: u8 = 0xE6;
const CMD_CLEAR_BOTH: u8 = 0xE7;
const CMD_CLEAR_NP: u8 = 0xEA;

const REG_ENABLE: u8 = 0x00;
const REG_CONFIG: u8 = 0x01;
const REG_AILTL: u8 = 0x04;
const REG_NPAILTL: u8 = 0x08;
const REG_PERSIST: u8 = 0x0C;
const REG_ID: u8 = 0x12;
const REG_STATUS: u8 = 0x13;
const REG_C0DATAL: u8 = 0x14;

const ENABLE_PON: u8 = 0x01;
const ENABLE_AEN: u8 = 0x02;
const ENABLE_AIEN: u8 = 0x10;
const ENABLE_SAI: u8 = 0x40;
const ENABLE_NPIEN: u8 = 0x80;

const CONFIG_SRESET: u8 = 0x80;

const STATUS_AVALID: u8 = 0x01;

// Nominal gain factors of the ams formula, indexed by AGAIN (gain >> 4). Read from a
// static table: the Xtensa LLVM backend cannot lower a select between float constants.
static GAIN_FACTOR: [f32; 4] = [1.0, 25.0, 428.0, 9876.0];
// Glass attenuation × device factor of the ams DN40 formula.
const LUX_DF: f32 = 408.0;

// PERSIST.APERS code -> consecutive out-of-range cycles.
const PERSIST_CYCLES: [u8; 16] = [0, 1, 2, 3, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60];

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

/// Decoded STATUS register.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Tsl2591Status {
    /// AVALID: an integration completed since the ALS was enabled.
    pub avalid: bool,
    /// AINT: ALS (persist) interrupt pending.
    pub aint: bool,
    /// NPINTR: no-persist interrupt pending.
    pub npintr: bool,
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

/// TSL2591 full interface — extends Minimal with raw counts, gain and
/// integration time, auto-gain, power control, the persist and no-persist
/// threshold windows, persistence, sleep-after-interrupt, special-function
/// interrupt commands, status and reset.
pub struct Tsl2591Full<I2C, D> {
    inner: Tsl2591Minimal<I2C, D>,
}

impl<I2C: I2c, D: DelayNs> Tsl2591Full<I2C, D> {
    /// Create the driver; no bus traffic until [`init`](Self::init).
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { inner: Tsl2591Minimal::new(i2c, delay, addr) }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }

    /// Run the initialization sequence (see [`Tsl2591Minimal::init`]).
    pub fn init(&mut self) -> Result<(), Tsl2591Error<I2C::Error>> {
        self.inner.init()
    }

    /// Read the illuminance in lux (see [`Tsl2591Minimal::read`]).
    pub fn read(&mut self) -> Result<f32, Tsl2591Error<I2C::Error>> {
        self.inner.read()
    }

    /// Read the illuminance in lux; same as [`read`](Self::read).
    pub fn read_lux(&mut self) -> Result<f32, Tsl2591Error<I2C::Error>> {
        self.inner.read()
    }

    /// Read both ADC channels in one block read (waits for AVALID): `(ch0, ch1)`
    /// — channel 0 (visible + IR) and channel 1 (IR) counts.
    pub fn read_raw(&mut self) -> Result<(u16, u16), Tsl2591Error<I2C::Error>> {
        self.inner.read_channels()
    }

    fn write_enable(&mut self) -> Result<(), I2C::Error> {
        let value = self.inner.enable;
        self.inner.write_byte(REG_ENABLE, value)
    }

    fn write_config(&mut self) -> Result<(), I2C::Error> {
        let config = self.inner.gain | self.inner.atime;
        self.inner.write_byte(REG_CONFIG, config)?;
        if self.inner.enable & ENABLE_AEN != 0 {
            // Restart the integration so AVALID only reports data taken with the new setting.
            let paused = self.inner.enable & !ENABLE_AEN;
            self.inner.write_byte(REG_ENABLE, paused)?;
            self.write_enable()?;
        }
        Ok(())
    }

    fn command(&mut self, cmd: u8) -> Result<(), I2C::Error> {
        let addr = self.inner.addr;
        self.inner.i2c.write(addr, &[cmd])
    }

    /// Set the ADC gain ([`TSL2591_GAIN_LOW`] … [`TSL2591_GAIN_MAX`]); while the
    /// ALS is enabled the integration restarts.
    pub fn set_gain(&mut self, gain: u8) -> Result<(), Tsl2591Error<I2C::Error>> {
        if !valid_gain(gain) {
            return Err(Tsl2591Error::InvalidArgument);
        }
        self.inner.gain = gain;
        Ok(self.write_config()?)
    }

    /// Current ADC gain ([`TSL2591_GAIN_LOW`] … [`TSL2591_GAIN_MAX`]).
    pub fn get_gain(&self) -> u8 {
        self.inner.gain
    }

    /// Set the integration time ([`TSL2591_ATIME_100MS`] … [`TSL2591_ATIME_600MS`],
    /// 0–5); while the ALS is enabled the integration restarts.
    pub fn set_integration_time(&mut self, atime: u8) -> Result<(), Tsl2591Error<I2C::Error>> {
        if atime > TSL2591_ATIME_600MS {
            return Err(Tsl2591Error::InvalidArgument);
        }
        self.inner.atime = atime;
        Ok(self.write_config()?)
    }

    /// Current integration time setting (0–5).
    pub fn get_integration_time(&self) -> u8 {
        self.inner.atime
    }

    /// Current integration time in s, `(ATIME + 1) × 0.1`.
    pub fn integration_time(&self) -> f32 {
        (self.inner.atime as f32 + 1.0) * 0.1
    }

    /// Raise or lower the gain until channel 0 lies within the limits: one gain
    /// up while channel 0 is below `min_count`, one gain down while it is above
    /// `max_count` or a channel saturates, waiting for a fresh integration after
    /// every change; stops at the end of the gain range. The integration time is
    /// not changed. Returns the selected gain. Typical limits:
    /// [`TSL2591_AUTO_GAIN_MIN_COUNT`], [`TSL2591_AUTO_GAIN_MAX_COUNT`].
    pub fn auto_gain(&mut self, min_count: u16, max_count: u16) -> Result<u8, Tsl2591Error<I2C::Error>> {
        let mut index = self.inner.gain >> 4;
        for _ in 0..8 {
            let (ch0, ch1) = self.inner.read_channels()?;
            let limit = saturation_count(self.inner.atime);
            if (ch0 > max_count || ch0 >= limit || ch1 >= limit) && index > 0 {
                index -= 1;
            } else if ch0 < min_count && index < 3 {
                index += 1;
            } else {
                break;
            }
            self.set_gain(index << 4)?;
        }
        Ok(self.inner.gain)
    }

    /// Power up and enable the ALS (ENABLE.PON | AEN); keeps the interrupt enables.
    pub fn enable(&mut self) -> Result<(), I2C::Error> {
        self.inner.enable |= ENABLE_PON | ENABLE_AEN;
        self.write_enable()
    }

    /// Power down (ENABLE.PON = AEN = 0); keeps the interrupt enables.
    pub fn disable(&mut self) -> Result<(), I2C::Error> {
        self.inner.enable &= !(ENABLE_PON | ENABLE_AEN);
        self.write_enable()
    }

    /// STATUS.AVALID: an integration completed since the ALS was enabled.
    pub fn data_valid(&mut self) -> Result<bool, I2C::Error> {
        Ok(self.inner.read_byte(REG_STATUS)? & STATUS_AVALID != 0)
    }

    /// Set a channel-0 interrupt window (one 4-byte auto-increment write):
    /// `AILT`/`AIHT` (persist filter) or, with `no_persist`, `NPAILT`/`NPAIHT`.
    pub fn set_thresholds(&mut self, low: u16, high: u16, no_persist: bool) -> Result<(), I2C::Error> {
        let reg = if no_persist { REG_NPAILTL } else { REG_AILTL };
        let l = low.to_le_bytes();
        let h = high.to_le_bytes();
        let addr = self.inner.addr;
        register::write_register(&mut self.inner.i2c, addr, (CMD | reg).into(), 1, &[l[0], l[1], h[0], h[1]])
    }

    /// Set the persist filter (PERSIST.APERS): 0–60 consecutive out-of-range
    /// cycles, rounded to the nearest valid value (0, 1, 2, 3, 5, 10, 15, …, 60;
    /// ties go down). Returns [`Tsl2591Error::InvalidArgument`] above 60.
    pub fn set_persistence(&mut self, cycles: u8) -> Result<(), Tsl2591Error<I2C::Error>> {
        if cycles > 60 {
            return Err(Tsl2591Error::InvalidArgument);
        }
        let mut best = 0usize;
        for (code, &value) in PERSIST_CYCLES.iter().enumerate() {
            if (value as i16 - cycles as i16).abs() < (PERSIST_CYCLES[best] as i16 - cycles as i16).abs() {
                best = code;
            }
        }
        Ok(self.inner.write_byte(REG_PERSIST, best as u8)?)
    }

    /// Set ENABLE.SAI: power down at the end of the ALS cycle that raised an interrupt.
    pub fn set_sleep_after_interrupt(&mut self, enabled: bool) -> Result<(), I2C::Error> {
        if enabled {
            self.inner.enable |= ENABLE_SAI;
        } else {
            self.inner.enable &= !ENABLE_SAI;
        }
        self.write_enable()
    }

    /// Force AINT and NPINTR (special function 0xE4).
    pub fn force_interrupt(&mut self) -> Result<(), I2C::Error> {
        self.command(CMD_FORCE_INT)
    }

    /// Clear interrupts with a special function: 0xE6 (ALS), 0xEA (`no_persist`)
    /// or 0xE7 (`both`, overrides `no_persist`).
    pub fn clear_interrupt(&mut self, no_persist: bool, both: bool) -> Result<(), I2C::Error> {
        let cmd = if both { CMD_CLEAR_BOTH } else if no_persist { CMD_CLEAR_NP } else { CMD_CLEAR_ALS };
        self.command(cmd)
    }

    /// Read and decode STATUS.
    pub fn status(&mut self) -> Result<Tsl2591Status, I2C::Error> {
        let v = self.inner.read_byte(REG_STATUS)?;
        Ok(Tsl2591Status {
            avalid: v & STATUS_AVALID != 0,
            aint: v & TSL2591_SOURCE_ALS != 0,
            npintr: v & TSL2591_SOURCE_NO_PERSIST != 0,
        })
    }

    /// Read the ID register (0x50).
    pub fn device_id(&mut self) -> Result<u8, I2C::Error> {
        self.inner.read_byte(REG_ID)
    }

    /// Reset the chip (CONFIG.SRESET; a missing acknowledge is ignored) and
    /// re-apply the Minimal defaults: medium gain, 100 ms, ALS enabled,
    /// interrupts off; waits for AVALID.
    pub fn reset(&mut self) -> Result<(), Tsl2591Error<I2C::Error>> {
        let _ = self.inner.write_byte(REG_CONFIG, CONFIG_SRESET);
        self.inner.delay.delay_ms(10);
        self.inner.apply_defaults()
    }

    /// Compute lux from raw counts (no bus access); see [`calculate_lux`].
    pub fn lux_from_raw(&self, ch0: u16, ch1: u16, gain: u8, atime: u8) -> Option<f32> {
        calculate_lux(ch0, ch1, gain, atime)
    }

    /// Enable interrupt sources on INT: [`TSL2591_SOURCE_ALS`] (ENABLE.AIEN),
    /// [`TSL2591_SOURCE_NO_PERSIST`] (ENABLE.NPIEN) or both or-ed.
    pub fn enable_interrupt(&mut self, source: u8) -> Result<(), I2C::Error> {
        if source & TSL2591_SOURCE_ALS != 0 {
            self.inner.enable |= ENABLE_AIEN;
        }
        if source & TSL2591_SOURCE_NO_PERSIST != 0 {
            self.inner.enable |= ENABLE_NPIEN;
        }
        self.write_enable()
    }

    /// Disable interrupt sources ([`TSL2591_SOURCE_ALS`], [`TSL2591_SOURCE_NO_PERSIST`] or both).
    pub fn disable_interrupt(&mut self, source: u8) -> Result<(), I2C::Error> {
        if source & TSL2591_SOURCE_ALS != 0 {
            self.inner.enable &= !ENABLE_AIEN;
        }
        if source & TSL2591_SOURCE_NO_PERSIST != 0 {
            self.inner.enable &= !ENABLE_NPIEN;
        }
        self.write_enable()
    }

    /// Read STATUS and clear the reported interrupts with the matching special
    /// function; returns the pending sources (0 if none).
    pub fn poll_interrupt(&mut self) -> Result<u8, I2C::Error> {
        let sources = self.inner.read_byte(REG_STATUS)? & (TSL2591_SOURCE_ALS | TSL2591_SOURCE_NO_PERSIST);
        match sources {
            0x30 => self.clear_interrupt(false, true)?,
            0x20 => self.clear_interrupt(true, false)?,
            0x10 => self.clear_interrupt(false, false)?,
            _ => {}
        }
        Ok(sources)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as T};

    const ADDR: u8 = TSL2591_I2C_ADDRESS;

    fn w(cmd: u8, data: &[u8]) -> T {
        let mut v = vec![cmd];
        v.extend_from_slice(data);
        T::write(ADDR, v)
    }

    fn r(cmd: u8, data: &[u8]) -> T {
        T::write_read(ADDR, vec![cmd], data.to_vec())
    }

    fn valid() -> T {
        r(0xB3, &[0x01])
    }

    fn counts(ch0: u16, ch1: u16) -> Vec<T> {
        let a = ch0.to_le_bytes();
        let b = ch1.to_le_bytes();
        vec![valid(), r(0xB4, &[a[0], a[1], b[0], b[1]])]
    }

    fn init_t() -> Vec<T> {
        vec![r(0xB2, &[0x50]), w(0xA1, &[0x10]), w(0xA0, &[0x03]), valid()]
    }

    fn full(extra: Vec<T>) -> (I2cMock, Tsl2591Full<I2cMock, NoopDelay>) {
        let mut t = init_t();
        t.extend(extra);
        let i2c = I2cMock::new(&t);
        let mut chip = Tsl2591Full::new(i2c.clone(), NoopDelay::new(), ADDR);
        chip.init().unwrap();
        (i2c, chip)
    }

    fn reference(ch0: f32, ch1: f32, again: f32, ms: f32) -> f32 {
        (ch0 - ch1) * (1.0 - ch1 / ch0) / (ms * again / 408.0)
    }

    fn near(a: f32, b: f32) -> bool {
        (a - b).abs() <= 1e-4 * b.abs().max(1.0)
    }

    #[test]
    fn init_sequence() {
        let (mut i2c, chip) = full(vec![]);
        assert!(chip.get_gain() == TSL2591_GAIN_MEDIUM && chip.get_integration_time() == 0);
        i2c.done();
    }

    #[test]
    fn init_rejects_bad_id() {
        let mut i2c = I2cMock::new(&[r(0xB2, &[0x00])]);
        let mut chip = Tsl2591Minimal::new(i2c.clone(), NoopDelay::new(), ADDR);
        assert!(matches!(chip.init(), Err(Tsl2591Error::DeviceId(0))));
        i2c.done();
    }

    #[test]
    fn init_times_out() {
        let mut t = vec![r(0xB2, &[0x50]), w(0xA1, &[0x10]), w(0xA0, &[0x03])];
        for _ in 0..(120 / 5 + 1) {
            t.push(r(0xB3, &[0x00]));
        }
        let mut i2c = I2cMock::new(&t);
        let mut chip = Tsl2591Minimal::new(i2c.clone(), NoopDelay::new(), ADDR);
        assert!(matches!(chip.init(), Err(Tsl2591Error::Timeout)));
        i2c.done();
    }

    #[test]
    fn lux_formula_and_saturation() {
        let mut t = counts(1000, 200);
        t.extend(counts(1000, 200));
        t.extend(counts(1000, 200));
        t.extend(counts(0, 0));
        t.extend(counts(36863, 100));
        t.extend(counts(1000, 36863));
        let (mut i2c, mut chip) = full(t);
        let lx = chip.read().unwrap();
        assert!(near(lx, reference(1000.0, 200.0, 25.0, 100.0)) && (lx - 104.448).abs() < 0.01);
        assert!(near(chip.read_lux().unwrap(), lx));
        assert_eq!(chip.read_raw().unwrap(), (1000, 200));
        assert_eq!(chip.read().unwrap(), 0.0);
        assert!(matches!(chip.read(), Err(Tsl2591Error::Saturated { ch0: 36863, ch1: 100 })));
        assert!(matches!(chip.read(), Err(Tsl2591Error::Saturated { .. })));
        i2c.done();
        for (g, f) in [(0x00u8, 1.0f32), (0x10, 25.0), (0x20, 428.0), (0x30, 9876.0)] {
            for a in 0..6u8 {
                let v = calculate_lux(5000, 1200, g, a).unwrap();
                assert!(near(v, reference(5000.0, 1200.0, f, (a as f32 + 1.0) * 100.0)));
            }
        }
        assert!(calculate_lux(1, 0, 0x40, 0).is_none() && calculate_lux(1, 0, 0x15, 0).is_none());
        assert!(calculate_lux(1, 0, 0, 6).is_none());
        assert_eq!(saturation_count(0), 36863);
        assert_eq!(saturation_count(1), 65535);
        assert_eq!(saturation_count(5), 65535);
    }

    #[test]
    fn gain_integration_restart() {
        let mut t = vec![
            w(0xA1, &[0x20]), w(0xA0, &[0x01]), w(0xA0, &[0x03]),
            w(0xA1, &[0x22]), w(0xA0, &[0x01]), w(0xA0, &[0x03]),
        ];
        t.extend(counts(40000, 100));
        t.push(w(0xA0, &[0x00]));
        t.push(w(0xA1, &[0x02]));
        let (mut i2c, mut chip) = full(t);
        chip.set_gain(TSL2591_GAIN_HIGH).unwrap();
        assert_eq!(chip.get_gain(), TSL2591_GAIN_HIGH);
        chip.set_integration_time(TSL2591_ATIME_300MS).unwrap();
        assert_eq!(chip.get_integration_time(), 2);
        assert!(near(chip.integration_time(), 0.3));
        assert!(chip.read().unwrap() > 0.0);
        assert!(matches!(chip.set_gain(0x15), Err(Tsl2591Error::InvalidArgument)));
        assert!(matches!(chip.set_integration_time(6), Err(Tsl2591Error::InvalidArgument)));
        chip.disable().unwrap();
        chip.set_gain(TSL2591_GAIN_LOW).unwrap();
        i2c.done();
    }

    fn restart(gain: u8) -> Vec<T> {
        vec![w(0xA1, &[gain]), w(0xA0, &[0x01]), w(0xA0, &[0x03])]
    }

    #[test]
    fn auto_gain_steps() {
        // Dim: medium 12 counts -> high 214 counts.
        let mut t = counts(12, 2);
        t.extend(restart(0x20));
        t.extend(counts(214, 42));
        let (mut i2c, mut chip) = full(t);
        assert_eq!(chip.auto_gain(100, 30000).unwrap(), TSL2591_GAIN_HIGH);
        i2c.done();
        // Bright: medium 50000 -> low 2000.
        let mut t = counts(50000, 10000);
        t.extend(restart(0x00));
        t.extend(counts(2000, 400));
        let (mut i2c, mut chip) = full(t);
        assert_eq!(chip.auto_gain(100, 30000).unwrap(), TSL2591_GAIN_LOW);
        i2c.done();
        // Saturated at low: stays low.
        let mut t = counts(36863, 36863);
        t.extend(restart(0x00));
        t.extend(counts(36863, 36863));
        let (mut i2c, mut chip) = full(t);
        assert_eq!(chip.auto_gain(100, 30000).unwrap(), TSL2591_GAIN_LOW);
        i2c.done();
        // In range: no change.
        let (mut i2c, mut chip) = full(counts(2500, 500));
        assert_eq!(chip.auto_gain(TSL2591_AUTO_GAIN_MIN_COUNT, TSL2591_AUTO_GAIN_MAX_COUNT).unwrap(), TSL2591_GAIN_MEDIUM);
        i2c.done();
    }

    #[test]
    fn power_status_thresholds_persistence() {
        let (mut i2c, mut chip) = full(vec![
            w(0xA0, &[0x00]), w(0xA0, &[0x03]),
            r(0xB3, &[0x01]), r(0xB3, &[0x00]), r(0xB3, &[0x31]), r(0xB3, &[0x10]), r(0xB2, &[0x50]),
            w(0xA4, &[0x34, 0x12, 0xCD, 0xAB]), w(0xA8, &[100, 0, 200, 0]),
            w(0xAC, &[0x03]), w(0xAC, &[0x0F]), w(0xAC, &[0x03]), w(0xAC, &[0x05]),
            w(0xA0, &[0x43]), w(0xA0, &[0x03]),
        ]);
        chip.disable().unwrap();
        chip.enable().unwrap();
        assert!(chip.data_valid().unwrap());
        assert!(!chip.data_valid().unwrap());
        assert_eq!(chip.status().unwrap(), Tsl2591Status { avalid: true, aint: true, npintr: true });
        assert_eq!(chip.status().unwrap(), Tsl2591Status { avalid: false, aint: true, npintr: false });
        assert_eq!(chip.device_id().unwrap(), 0x50);
        chip.set_thresholds(0x1234, 0xABCD, false).unwrap();
        chip.set_thresholds(100, 200, true).unwrap();
        chip.set_persistence(3).unwrap();
        chip.set_persistence(60).unwrap();
        chip.set_persistence(4).unwrap();
        chip.set_persistence(12).unwrap();
        assert!(matches!(chip.set_persistence(61), Err(Tsl2591Error::InvalidArgument)));
        chip.set_sleep_after_interrupt(true).unwrap();
        chip.set_sleep_after_interrupt(false).unwrap();
        i2c.done();
    }

    #[test]
    fn interrupts() {
        let (mut i2c, mut chip) = full(vec![
            w(0xA0, &[0x13]), w(0xA0, &[0x93]), w(0xA0, &[0x90]), w(0xA0, &[0x93]), w(0xA0, &[0x03]),
            T::write(ADDR, vec![0xE4]), T::write(ADDR, vec![0xE6]), T::write(ADDR, vec![0xEA]), T::write(ADDR, vec![0xE7]),
            r(0xB3, &[0x01]),
            r(0xB3, &[0x11]), T::write(ADDR, vec![0xE6]),
            r(0xB3, &[0x21]), T::write(ADDR, vec![0xEA]),
            r(0xB3, &[0x31]), T::write(ADDR, vec![0xE7]),
        ]);
        chip.enable_interrupt(TSL2591_SOURCE_ALS).unwrap();
        chip.enable_interrupt(TSL2591_SOURCE_NO_PERSIST).unwrap();
        chip.disable().unwrap();
        chip.enable().unwrap();
        chip.disable_interrupt(TSL2591_SOURCE_ALS | TSL2591_SOURCE_NO_PERSIST).unwrap();
        chip.force_interrupt().unwrap();
        chip.clear_interrupt(false, false).unwrap();
        chip.clear_interrupt(true, false).unwrap();
        chip.clear_interrupt(false, true).unwrap();
        assert_eq!(chip.poll_interrupt().unwrap(), 0);
        assert_eq!(chip.poll_interrupt().unwrap(), 0x10);
        assert_eq!(chip.poll_interrupt().unwrap(), 0x20);
        assert_eq!(chip.poll_interrupt().unwrap(), 0x30);
        assert!(near(chip.lux_from_raw(1000, 200, TSL2591_GAIN_MEDIUM, 0).unwrap(), 104.448));
        i2c.done();
    }

    #[test]
    fn reset_reapplies_defaults() {
        let mut t = restart(0x30);
        t.push(w(0xA0, &[0x13]));
        t.push(w(0xA1, &[0x80]));
        t.extend(vec![w(0xA1, &[0x10]), w(0xA0, &[0x03]), valid()]);
        let (mut i2c, mut chip) = full(t);
        chip.set_gain(TSL2591_GAIN_MAX).unwrap();
        chip.enable_interrupt(TSL2591_SOURCE_ALS).unwrap();
        chip.reset().unwrap();
        assert!(chip.get_gain() == TSL2591_GAIN_MEDIUM && chip.get_integration_time() == 0);
        i2c.done();
    }
}
