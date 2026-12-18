//! FXAS21002C — three-axis MEMS gyroscope (NXP).
//!
//! 16-bit angular rate on X, Y, Z (big-endian, MSB at the lower address) with
//! four full scales (±250 / ±500 / ±1000 / ±2000 dps, doubled by `FS_DOUBLE`),
//! output data rates from 12.5 to 800 Hz, a programmable low-pass and
//! high-pass filter, a 32-sample FIFO, a rate-threshold interrupt with
//! debounce counter and an 8-bit temperature sensor. The address is `0x20`
//! (SA0 = GND) or `0x21` (SA0 = VDDIO). Every register access auto-increments
//! the register address, so the 6-byte burst at `0x01` reads all three axes.
//!
//! The chip has three power modes — Standby (register access only), Ready and
//! Active. Most configuration registers may only change in Standby or Ready;
//! the Full driver drops to Standby, writes, and restores the previous mode.
//!
//! ## Constants
//!
//! Interrupt sources: [`SOURCE_DATA_READY`], [`SOURCE_RATE_THRESHOLD`],
//! [`SOURCE_FIFO`]. Modes: [`MODE_STANDBY`], [`MODE_READY`], [`MODE_ACTIVE`].
//! FIFO modes: [`FIFO_OFF`], [`FIFO_CIRCULAR`], [`FIFO_STOP`]. Axes: [`AXIS_X`],
//! [`AXIS_Y`], [`AXIS_Z`].

use crate::error::ChipError;
use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;
use heapless::Vec;

use crate::connection::connection::Connection;
use crate::connection::register::to_signed;

/// I²C address for `SA0` = GND (default).
pub const I2C_ADDRESS: u8 = 0x20;

/// New sample ready (`SRC_DRDY`).
pub const SOURCE_DATA_READY: u8 = 0x01;
/// Rate-threshold event (`SRC_RT`).
pub const SOURCE_RATE_THRESHOLD: u8 = 0x02;
/// FIFO watermark or overflow (`SRC_FIFO`).
pub const SOURCE_FIFO: u8 = 0x04;

/// Power mode: Standby (register access only).
pub const MODE_STANDBY: u8 = 0;
/// Power mode: Ready (drive circuits running, no measurement).
pub const MODE_READY: u8 = 1;
/// Power mode: Active (measuring).
pub const MODE_ACTIVE: u8 = 2;

/// FIFO mode: disabled.
pub const FIFO_OFF: u8 = 0;
/// FIFO mode: circular buffer.
pub const FIFO_CIRCULAR: u8 = 1;
/// FIFO mode: stop when full.
pub const FIFO_STOP: u8 = 2;

/// Rate-threshold axis mask: X.
pub const AXIS_X: u8 = 0x01;
/// Rate-threshold axis mask: Y.
pub const AXIS_Y: u8 = 0x02;
/// Rate-threshold axis mask: Z.
pub const AXIS_Z: u8 = 0x04;

const REG_OUT_X_MSB: u8 = 0x01;
const REG_DR_STATUS: u8 = 0x07;
const REG_F_STATUS: u8 = 0x08;
const REG_F_SETUP: u8 = 0x09;
const REG_INT_SRC_FLAG: u8 = 0x0B;
const REG_WHO_AM_I: u8 = 0x0C;
const REG_CTRL_REG0: u8 = 0x0D;
const REG_RT_CFG: u8 = 0x0E;
const REG_RT_SRC: u8 = 0x0F;
const REG_RT_THS: u8 = 0x10;
const REG_RT_COUNT: u8 = 0x11;
const REG_TEMP: u8 = 0x12;
const REG_CTRL_REG1: u8 = 0x13;
const REG_CTRL_REG2: u8 = 0x14;
const REG_CTRL_REG3: u8 = 0x15;

const WHO_AM_I_VALUE: u8 = 0xD7;
const CTRL_REG0_DEFAULT: u8 = 0x03; // FS = 11 (±250 dps), BW = 00, HPF off
const CTRL_REG1_DEFAULT: u8 = 0x0C; // DR = 011 (100 Hz), Standby
const MODE_MASK: u8 = 0x03;
const ACTIVE: u8 = 0x02;
const READY: u8 = 0x01;

const DPS_TO_RAD: f32 = core::f32::consts::PI / 180.0;

/// Base sensitivity in mdps/LSB for the full scale `fs` (dps), doubled when `double`.
fn sensitivity_mdps(fs: u16, double: bool) -> f32 {
    let base = match fs {
        250 => 7.8125,
        500 => 15.625,
        1000 => 31.25,
        _ => 62.5,
    };
    if double { base * 2.0 } else { base }
}

fn fs_code(fs: u16) -> Option<u8> {
    match fs {
        250 => Some(3),
        500 => Some(2),
        1000 => Some(1),
        2000 => Some(0),
        _ => None,
    }
}

fn odr_code(odr: f32) -> Option<u8> {
    const TABLE: [f32; 7] = [800.0, 400.0, 200.0, 100.0, 50.0, 25.0, 12.5];
    TABLE.iter().position(|&v| (v - odr).abs() < 0.01).map(|i| i as u8)
}

/// Interrupt enable bit and INT1-routing bit in `CTRL_REG2` for one source.
fn source_bits(source: u8) -> Option<(u8, u8)> {
    match source {
        SOURCE_DATA_READY => Some((0x04, 0x08)),
        SOURCE_RATE_THRESHOLD => Some((0x10, 0x20)),
        SOURCE_FIFO => Some((0x40, 0x80)),
        _ => None,
    }
}

/// FXAS21002C minimal driver — angular rate on X, Y, Z.
///
/// Default configuration: ±250 dps (7.8125 mdps/LSB), 100 Hz ODR, LPF code
/// 0 (32 Hz), HPF off, FIFO off, no interrupts, Active mode after the 70 ms
/// start-up wait (1/ODR + 60 ms).
pub struct FXAS21002CMinimal<I2C, D> {
    conn: Connection<I2C>,
    delay: D,
    addr: u8,
    full_scale: u16,
    double: bool,
    odr: f32,
}

impl<I2C: I2c, D: DelayNs> FXAS21002CMinimal<I2C, D> {
    /// Create a new `FXAS21002CMinimal` and run the initialization sequence.
    ///
    /// # Arguments
    /// * `conn` — [`Connection`] bound to the chip's I²C bus.
    /// * `addr` — 7-bit I²C address, `0x20` or `0x21` ([`I2C_ADDRESS`] = `0x20`).
    /// * `delay` — delay source for the Standby → Active transition.
    ///
    /// # Panics
    /// Panics if `WHO_AM_I` is not 0xD7 — wrong chip, wrong address or a
    /// wiring problem.
    pub fn new(conn: Connection<I2C>, addr: u8, delay: D) -> Result<Self, ChipError<I2C::Error>> {
        let mut chip = Self { conn, delay, addr, full_scale: 250, double: false, odr: 100.0 };
        chip.init()?;
        Ok(chip)
    }

    /// Run the datasheet initialization sequence (also used to resume after a
    /// software reset).
    ///
    /// # Errors
    /// [`ChipError::BadChipId`] if `WHO_AM_I` is not 0xD7.
    pub fn init(&mut self) -> Result<(), ChipError<I2C::Error>> {
        let who = self.read_reg(REG_WHO_AM_I)?;
        if who != WHO_AM_I_VALUE {
            return Err(ChipError::BadChipId { expected: (WHO_AM_I_VALUE) as u32, found: (who) as u32 });
        }
        self.full_scale = 250;
        self.double = false;
        self.odr = 100.0;
        // CTRL_REG0/1 may only change in Standby: write the defaults there, then go Active.
        self.write_reg(REG_CTRL_REG0, CTRL_REG0_DEFAULT)?;
        self.write_reg(REG_CTRL_REG1, CTRL_REG1_DEFAULT)?;
        self.write_reg(REG_CTRL_REG1, CTRL_REG1_DEFAULT | ACTIVE)?;
        self.delay.delay_ms(70);
        Ok(())
    }

    /// Read the angular rate in rad/s (one burst read of `0x01`–`0x06`).
    ///
    /// Returns `(x, y, z)` in rad/s.
    pub fn gyro(&mut self) -> Result<(f32, f32, f32), I2C::Error> {
        let (x, y, z) = self.read_counts()?;
        let scale = sensitivity_mdps(self.full_scale, self.double) * 1e-3 * DPS_TO_RAD;
        Ok((x as f32 * scale, y as f32 * scale, z as f32 * scale))
    }

    // --- Internal helpers (shared with FXAS21002CFull) -----------------------

    /// Read one register.
    pub(crate) fn read_reg(&mut self, reg: u8) -> Result<u8, I2C::Error> {
        let mut buf = [0u8; 1];
        self.conn.read(self.addr, reg, &mut buf)?;
        Ok(buf[0])
    }

    /// Write one register.
    pub(crate) fn write_reg(&mut self, reg: u8, value: u8) -> Result<(), I2C::Error> {
        self.conn.write(self.addr, reg, &[value])
    }

    /// Read-modify-write: clear `mask`, OR in `value`.
    pub(crate) fn modify(&mut self, reg: u8, mask: u8, value: u8) -> Result<(), I2C::Error> {
        let cur = self.read_reg(reg)?;
        self.write_reg(reg, (cur & !mask) | (value & mask))
    }

    /// Read the three raw signed counts (big-endian burst at `0x01`).
    pub(crate) fn read_counts(&mut self) -> Result<(i16, i16, i16), I2C::Error> {
        let mut buf = [0u8; 6];
        self.conn.read(self.addr, REG_OUT_X_MSB, &mut buf)?;
        let v = |i: usize| to_signed(((buf[i] as u32) << 8) | buf[i + 1] as u32, 16) as i16;
        Ok((v(0), v(2), v(4)))
    }

    /// Standby → Active wait: 1/ODR + 60 ms.
    fn active_wait_ms(&self, from_ready: bool) -> u32 {
        (1000.0 / self.odr) as u32 + 1 + if from_ready { 5 } else { 60 }
    }
}

/// FXAS21002C full driver — extends minimal with ODR / full-scale / filter
/// configuration, power modes, temperature, self-test, FIFO, rate-threshold
/// detection and interrupts.
///
/// Implements the Rust analog of "Full never duplicates Minimal" via
/// composition: `inner` owns the Minimal driver, inherited methods are
/// one-line delegates, and Full-only methods follow.
///
/// # Interrupts
/// Only [`FXAS21002CFull::poll_interrupt`] is provided; the caller wires it
/// into an ISR or polling loop (the INT lines are plain GPIOs).
pub struct FXAS21002CFull<I2C, D> {
    inner: FXAS21002CMinimal<I2C, D>,
}

impl<I2C: I2c, D: DelayNs> FXAS21002CFull<I2C, D> {
    /// Create a new `FXAS21002CFull` and run the initialization sequence.
    ///
    /// # Errors
    /// [`ChipError::BadChipId`] if `WHO_AM_I` is not 0xD7.
    pub fn new(conn: Connection<I2C>, addr: u8, delay: D) -> Result<Self, ChipError<I2C::Error>> {
        Ok(Self { inner: FXAS21002CMinimal::new(conn, addr, delay)? })
    }

    /// Re-run the initialization sequence (use after [`FXAS21002CFull::reset`]).
    pub fn init(&mut self) -> Result<(), ChipError<I2C::Error>> {
        self.inner.init()
    }

    /// Read the angular rate in rad/s; see [`FXAS21002CMinimal::gyro`].
    pub fn gyro(&mut self) -> Result<(f32, f32, f32), I2C::Error> {
        self.inner.gyro()
    }

    /// Drop to Standby; returns the previous mode bits for [`Self::restore`].
    fn enter_standby(&mut self) -> Result<u8, I2C::Error> {
        let ctrl1 = self.inner.read_reg(REG_CTRL_REG1)?;
        let prev = ctrl1 & MODE_MASK;
        if prev != 0 {
            self.inner.write_reg(REG_CTRL_REG1, ctrl1 & !MODE_MASK)?;
        }
        Ok(prev)
    }

    /// Return to the mode bits saved by [`Self::enter_standby`].
    fn restore(&mut self, prev: u8) -> Result<(), I2C::Error> {
        if prev == 0 {
            return Ok(());
        }
        let ctrl1 = self.inner.read_reg(REG_CTRL_REG1)?;
        self.inner.write_reg(REG_CTRL_REG1, (ctrl1 & !MODE_MASK) | prev)?;
        let ms = if prev & ACTIVE != 0 { self.inner.active_wait_ms(false) } else { 5 };
        self.inner.delay.delay_ms(ms);
        Ok(())
    }

    /// Configure ODR, full scale, low-pass bandwidth and range doubling.
    ///
    /// Goes to Standby, writes `CTRL_REG0` / `CTRL_REG3` / `DR` and returns
    /// to the previous mode. `odr` ∈ {12.5, 25, 50, 100, 200, 400, 800} Hz,
    /// `full_scale` ∈ {250, 500, 1000, 2000} dps, `bandwidth` 0–2.
    ///
    /// Returns `Ok(false)` without touching the bus if an argument is out of
    /// range.
    pub fn configure(&mut self, odr: f32, full_scale: u16, bandwidth: u8, double_range: bool)
        -> Result<bool, I2C::Error>
    {
        let (Some(dr), Some(fs)) = (odr_code(odr), fs_code(full_scale)) else { return Ok(false) };
        if bandwidth > 2 {
            return Ok(false);
        }
        let prev = self.enter_standby()?;
        self.inner.modify(REG_CTRL_REG0, 0xC3, (bandwidth << 6) | fs)?;
        self.inner.modify(REG_CTRL_REG3, 0x01, double_range as u8)?;
        self.inner.modify(REG_CTRL_REG1, 0x1C, dr << 2)?;
        self.inner.full_scale = full_scale;
        self.inner.double = double_range;
        self.inner.odr = odr;
        self.restore(prev)?;
        Ok(true)
    }

    /// Set the power mode ([`MODE_STANDBY`], [`MODE_READY`] or [`MODE_ACTIVE`]).
    ///
    /// Waits the datasheet transition time when entering Active (1/ODR + 60 ms
    /// from Standby, 1/ODR + 5 ms from Ready). Returns `Ok(false)` for an
    /// invalid mode.
    pub fn set_mode(&mut self, mode: u8) -> Result<bool, I2C::Error> {
        let bits = match mode {
            MODE_STANDBY => 0,
            MODE_READY => READY,
            MODE_ACTIVE => ACTIVE,
            _ => return Ok(false),
        };
        let ctrl1 = self.inner.read_reg(REG_CTRL_REG1)?;
        let was = ctrl1 & MODE_MASK;
        self.inner.write_reg(REG_CTRL_REG1, (ctrl1 & !MODE_MASK) | bits)?;
        if bits & ACTIVE != 0 {
            let from_ready = was & READY != 0 && was & ACTIVE == 0;
            let ms = self.inner.active_wait_ms(from_ready);
            self.inner.delay.delay_ms(ms);
        } else if bits != 0 {
            self.inner.delay.delay_ms(5);
        }
        Ok(true)
    }

    /// Software reset (`CTRL_REG1.RST`) and re-apply the Minimal defaults.
    ///
    /// The device does not acknowledge the `RST` write, so the bus error is
    /// ignored; the boot is awaited by polling `WHO_AM_I`. The chip is left in
    /// Standby with the defaults written; call
    /// [`FXAS21002CFull::set_mode`]`(`[`MODE_ACTIVE`]`)` to resume measurement.
    pub fn reset(&mut self) -> Result<(), I2C::Error> {
        let _ = self.inner.write_reg(REG_CTRL_REG1, 0x40);
        for _ in 0..20 {
            self.inner.delay.delay_ms(5);
            if matches!(self.inner.read_reg(REG_WHO_AM_I), Ok(WHO_AM_I_VALUE)) {
                break;
            }
        }
        self.inner.full_scale = 250;
        self.inner.double = false;
        self.inner.odr = 100.0;
        self.inner.write_reg(REG_CTRL_REG0, CTRL_REG0_DEFAULT)?;
        self.inner.write_reg(REG_CTRL_REG1, CTRL_REG1_DEFAULT)
    }

    /// Read the device ID register (0xD7).
    pub fn who_am_i(&mut self) -> Result<u8, I2C::Error> {
        self.inner.read_reg(REG_WHO_AM_I)
    }

    /// Read the raw signed 16-bit counts `(x, y, z)`.
    pub fn gyro_raw(&mut self) -> Result<(i16, i16, i16), I2C::Error> {
        self.inner.read_counts()
    }

    /// Read the angular rate in degrees per second.
    pub fn gyro_dps(&mut self) -> Result<(f32, f32, f32), I2C::Error> {
        let (x, y, z) = self.inner.read_counts()?;
        let s = sensitivity_mdps(self.inner.full_scale, self.inner.double) * 1e-3;
        Ok((x as f32 * s, y as f32 * s, z as f32 * s))
    }

    /// Read the die temperature in °C (`TEMP`, 1 °C/LSB, valid only in Active mode).
    pub fn temperature(&mut self) -> Result<i8, I2C::Error> {
        Ok(self.inner.read_reg(REG_TEMP)? as i8)
    }

    /// `true` when `DR_STATUS[ZYXDR]` reports a new sample on all axes.
    pub fn data_ready(&mut self) -> Result<bool, I2C::Error> {
        Ok(self.inner.read_reg(REG_DR_STATUS)? & 0x08 != 0)
    }

    /// Read `DR_STATUS` (data-ready and overwrite flags).
    pub fn read_status(&mut self) -> Result<u8, I2C::Error> {
        self.inner.read_reg(REG_DR_STATUS)
    }

    /// Run the built-in self-test.
    ///
    /// Measures at ±2000 dps with `ST` = 0 and `ST` = 1 and returns the
    /// per-axis difference `(dx, dy, dz)` in counts. The datasheet expects an
    /// absolute delta of 7000–25000 counts; the device must be stationary.
    /// The previous configuration and mode are restored.
    pub fn self_test(&mut self) -> Result<(i32, i32, i32), I2C::Error> {
        let was_mode = self.enter_standby()?;
        let reg0 = self.inner.read_reg(REG_CTRL_REG0)?;
        let reg3 = self.inner.read_reg(REG_CTRL_REG3)?;
        let base = self.inner.read_reg(REG_CTRL_REG1)? & !MODE_MASK & !0x20;
        self.inner.write_reg(REG_CTRL_REG0, reg0 & 0xFC)?;
        self.inner.write_reg(REG_CTRL_REG3, reg3 & 0xFE)?;
        let mut samples = [(0i16, 0i16, 0i16); 2];
        for (i, st) in [0x00u8, 0x20].iter().enumerate() {
            self.inner.write_reg(REG_CTRL_REG1, base | st)?;
            self.inner.write_reg(REG_CTRL_REG1, base | st | ACTIVE)?;
            let ms = self.inner.active_wait_ms(false);
            self.inner.delay.delay_ms(ms);
            samples[i] = self.inner.read_counts()?;
            self.inner.write_reg(REG_CTRL_REG1, base | st)?;
        }
        self.inner.write_reg(REG_CTRL_REG1, base)?;
        self.inner.write_reg(REG_CTRL_REG0, reg0)?;
        self.inner.write_reg(REG_CTRL_REG3, reg3)?;
        self.restore(was_mode)?;
        Ok((
            samples[1].0 as i32 - samples[0].0 as i32,
            samples[1].1 as i32 - samples[0].1 as i32,
            samples[1].2 as i32 - samples[0].2 as i32,
        ))
    }

    /// Enable or disable the high-pass filter and select its cutoff code
    /// (`SEL`, 0–3; 0 = highest cutoff). Returns `Ok(false)` for `cutoff > 3`.
    pub fn set_high_pass(&mut self, enable: bool, cutoff: u8) -> Result<bool, I2C::Error> {
        if cutoff > 3 {
            return Ok(false);
        }
        let prev = self.enter_standby()?;
        self.inner.modify(REG_CTRL_REG0, 0x1C, (cutoff << 3) | if enable { 0x04 } else { 0 })?;
        self.restore(prev)?;
        Ok(true)
    }

    /// Configure the 32-sample FIFO: `mode` is [`FIFO_OFF`], [`FIFO_CIRCULAR`]
    /// or [`FIFO_STOP`], `watermark` 0–32 (0 = no watermark flag). Returns
    /// `Ok(false)` for invalid arguments.
    pub fn set_fifo(&mut self, mode: u8, watermark: u8) -> Result<bool, I2C::Error> {
        if mode > FIFO_STOP || watermark > 32 {
            return Ok(false);
        }
        let prev = self.enter_standby()?;
        // Stop mode may only be left via the disabled state.
        self.inner.write_reg(REG_F_SETUP, 0x00)?;
        if mode != FIFO_OFF {
            self.inner.write_reg(REG_F_SETUP, (mode << 6) | (watermark & 0x3F))?;
        }
        self.restore(prev)?;
        Ok(true)
    }

    /// Number of samples in the FIFO (`F_STATUS[F_CNT]`, 0–32).
    pub fn fifo_count(&mut self) -> Result<u8, I2C::Error> {
        Ok(self.inner.read_reg(REG_F_STATUS)? & 0x3F)
    }

    /// Drain the FIFO, one 6-byte burst per sample, returning rad/s samples
    /// oldest first.
    pub fn read_fifo(&mut self) -> Result<Vec<(f32, f32, f32), 32>, I2C::Error> {
        let n = self.fifo_count()?;
        let mut out = Vec::new();
        for _ in 0..n {
            let s = self.inner.gyro()?;
            let _ = out.push(s);
        }
        Ok(out)
    }

    /// Choose where the register auto-increment wraps after `OUT_Z_LSB`:
    /// `true` → `OUT_X_MSB` (0x01), `false` → `STATUS`.
    pub fn set_wrap_to_one(&mut self, enable: bool) -> Result<(), I2C::Error> {
        let prev = self.enter_standby()?;
        self.inner.modify(REG_CTRL_REG3, 0x08, if enable { 0x08 } else { 0 })?;
        self.restore(prev)
    }

    /// Configure rate-threshold detection.
    ///
    /// `THS` = round(threshold / (256 × sensitivity)) − 1, clamped 0–127.
    /// `axes` is an OR of [`AXIS_X`], [`AXIS_Y`], [`AXIS_Z`]; `count` is the
    /// debounce count in ODR periods; `latch` latches events until
    /// [`FXAS21002CFull::read_rate_threshold`]; `clear_on_below` resets the
    /// debounce counter when the rate falls below the threshold instead of
    /// decrementing it. Returns `Ok(false)` if `axes` has bits other than X/Y/Z.
    pub fn set_rate_threshold(&mut self, threshold_dps: f32, axes: u8, count: u8, latch: bool,
                              clear_on_below: bool) -> Result<bool, I2C::Error> {
        if axes & !0x07 != 0 {
            return Ok(false);
        }
        let sens = sensitivity_mdps(self.inner.full_scale, self.inner.double) * 1e-3;
        let abs = if threshold_dps < 0.0 { -threshold_dps } else { threshold_dps };
        let ths = (libm::roundf(abs / (256.0 * sens)) as i32 - 1).clamp(0, 127) as u8;
        let prev = self.enter_standby()?;
        self.inner.write_reg(REG_RT_CFG, axes | if latch { 0x08 } else { 0 })?;
        self.inner.write_reg(REG_RT_THS, if clear_on_below { 0x80 } else { 0 } | ths)?;
        self.inner.write_reg(REG_RT_COUNT, count)?;
        self.restore(prev)?;
        Ok(true)
    }

    /// Read `RT_SRC`; this clears latched events.
    pub fn read_rate_threshold(&mut self) -> Result<u8, I2C::Error> {
        self.inner.read_reg(REG_RT_SRC)
    }

    /// Configure the INT1/INT2 polarity and driver (`IPOL`, `PP_OD`).
    pub fn set_interrupt_pin(&mut self, active_high: bool, open_drain: bool) -> Result<(), I2C::Error> {
        self.inner.modify(REG_CTRL_REG2, 0x03,
            if active_high { 0x02 } else { 0 } | if open_drain { 0x01 } else { 0 })
    }

    /// Enable one interrupt source (a single `SOURCE_*` constant) and route it
    /// to INT1 (`pin` = 1) or INT2 (`pin` = 2). Returns `Ok(false)` for an
    /// invalid source or pin.
    pub fn enable_interrupt(&mut self, source: u8, pin: u8) -> Result<bool, I2C::Error> {
        let Some((en, cfg)) = source_bits(source) else { return Ok(false) };
        if pin != 1 && pin != 2 {
            return Ok(false);
        }
        self.inner.modify(REG_CTRL_REG2, en | cfg, en | if pin == 1 { cfg } else { 0 })?;
        Ok(true)
    }

    /// Disable one interrupt source. Returns `Ok(false)` for an invalid source.
    pub fn disable_interrupt(&mut self, source: u8) -> Result<bool, I2C::Error> {
        let Some((en, _)) = source_bits(source) else { return Ok(false) };
        self.inner.modify(REG_CTRL_REG2, en, 0)?;
        Ok(true)
    }

    /// Read `INT_SRC_FLAG` and return a mask of the `SOURCE_*` constants.
    ///
    /// Data-ready clears by reading the output registers; a latched rate
    /// threshold by [`FXAS21002CFull::read_rate_threshold`].
    pub fn poll_interrupt(&mut self) -> Result<u8, I2C::Error> {
        Ok(self.inner.read_reg(REG_INT_SRC_FLAG)? & 0x07)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal::i2c::ErrorKind;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as T};

    const ADDR: u8 = I2C_ADDRESS;

    fn rd(reg: u8, v: u8) -> T { T::write_read(ADDR, vec![reg], vec![v]) }
    fn rdn(reg: u8, v: &[u8]) -> T { T::write_read(ADDR, vec![reg], v.to_vec()) }
    fn wr(reg: u8, v: u8) -> T { T::write(ADDR, vec![reg, v]) }
    fn modify(reg: u8, cur: u8, new: u8) -> Vec2 { vec![rd(reg, cur), wr(reg, new)] }
    type Vec2 = std::vec::Vec<T>;

    /// `enter_standby()` while Active (`CTRL_REG1` = `c1`).
    fn standby(c1: u8) -> Vec2 { vec![rd(REG_CTRL_REG1, c1), wr(REG_CTRL_REG1, c1 & !MODE_MASK)] }
    /// `restore(ACTIVE)` with the register currently `c1` (mode bits clear).
    fn restore_active(c1: u8) -> Vec2 { vec![rd(REG_CTRL_REG1, c1), wr(REG_CTRL_REG1, c1 | ACTIVE)] }

    fn init_seq() -> Vec2 {
        vec![
            rd(REG_WHO_AM_I, 0xD7),
            wr(REG_CTRL_REG0, 0x03),
            wr(REG_CTRL_REG1, 0x0C),
            wr(REG_CTRL_REG1, 0x0E),
        ]
    }

    fn new_full(extra: Vec2) -> FXAS21002CFull<I2cMock, NoopDelay> {
        let mut t = init_seq();
        t.extend(extra);
        FXAS21002CFull::new(Connection::new(I2cMock::new(&t)), ADDR, NoopDelay::new()).expect("new")
    }

    fn done(chip: FXAS21002CFull<I2cMock, NoopDelay>) {
        chip.inner.conn.release().done();
    }

    fn concat(parts: std::vec::Vec<Vec2>) -> Vec2 { parts.into_iter().flatten().collect() }
    fn close(a: f32, b: f32) -> bool { (a - b).abs() < 1e-5 }

    #[test]
    fn init_sequence() {
        done(new_full(vec![]));
    }

    #[test]
    fn init_rejects_wrong_who_am_i() {
        let t = vec![rd(REG_WHO_AM_I, 0xD4)];
        let mut i2c = I2cMock::new(&t);
        assert!(matches!(FXAS21002CMinimal::new(Connection::new(i2c.clone()), ADDR, NoopDelay::new()), Err(ChipError::BadChipId { .. })));
        i2c.done();
    }

    #[test]
    fn gyro_big_endian() {
        // X = 256, Y = 0, Z = -256
        let mut chip = new_full(vec![rdn(REG_OUT_X_MSB, &[0x01, 0x00, 0x00, 0x00, 0xFF, 0x00])]);
        let (x, y, z) = chip.gyro().unwrap();
        let exp = 256.0 * 7.8125e-3 * DPS_TO_RAD;
        assert!(close(x, exp) && y == 0.0 && close(z, -exp));
        done(chip);
    }

    #[test]
    fn configure_writes_registers_in_standby() {
        // 200 Hz (DR=2), ±500 dps (FS=2), BW=1, FS_DOUBLE
        let t = concat(vec![
            standby(0x0E),
            modify(REG_CTRL_REG0, 0x03, 0x42),
            modify(REG_CTRL_REG3, 0x00, 0x01),
            modify(REG_CTRL_REG1, 0x0C, 0x08),
            restore_active(0x08),
        ]);
        let mut chip = new_full(t);
        assert!(chip.configure(200.0, 500, 1, true).unwrap());
        assert!(!chip.configure(100.5, 250, 0, false).unwrap());
        assert!(!chip.configure(100.0, 300, 0, false).unwrap());
        assert!(!chip.configure(100.0, 250, 3, false).unwrap());
        done(chip);
    }

    #[test]
    fn gyro_raw_and_dps_use_doubled_sensitivity() {
        let t = concat(vec![
            standby(0x0E),
            modify(REG_CTRL_REG0, 0x03, 0x42),
            modify(REG_CTRL_REG3, 0x00, 0x01),
            modify(REG_CTRL_REG1, 0x0C, 0x08),
            restore_active(0x08),
            vec![rdn(REG_OUT_X_MSB, &[0x00, 0x64, 0, 0, 0, 0]),
                 rdn(REG_OUT_X_MSB, &[0x00, 0x64, 0, 0, 0, 0])],
        ]);
        let mut chip = new_full(t);
        chip.configure(200.0, 500, 1, true).unwrap();
        assert_eq!(chip.gyro_raw().unwrap(), (100, 0, 0));
        assert!(close(chip.gyro_dps().unwrap().0, 100.0 * 31.25e-3));
        done(chip);
    }

    #[test]
    fn set_mode_transitions() {
        let t = vec![
            rd(REG_CTRL_REG1, 0x0E), wr(REG_CTRL_REG1, 0x0C),   // -> standby
            rd(REG_CTRL_REG1, 0x0C), wr(REG_CTRL_REG1, 0x0D),   // -> ready
            rd(REG_CTRL_REG1, 0x0D), wr(REG_CTRL_REG1, 0x0E),   // -> active
        ];
        let mut chip = new_full(t);
        assert!(chip.set_mode(MODE_STANDBY).unwrap());
        assert!(chip.set_mode(MODE_READY).unwrap());
        assert!(chip.set_mode(MODE_ACTIVE).unwrap());
        assert!(!chip.set_mode(3).unwrap());
        done(chip);
    }

    #[test]
    fn status_temperature_who_am_i() {
        let t = vec![rd(REG_TEMP, 0xE2), rd(REG_DR_STATUS, 0x08), rd(REG_DR_STATUS, 0x07),
                     rd(REG_DR_STATUS, 0x5A), rd(REG_WHO_AM_I, 0xD7)];
        let mut chip = new_full(t);
        assert_eq!(chip.temperature().unwrap(), -30);
        assert!(chip.data_ready().unwrap());
        assert!(!chip.data_ready().unwrap());
        assert_eq!(chip.read_status().unwrap(), 0x5A);
        assert_eq!(chip.who_am_i().unwrap(), 0xD7);
        done(chip);
    }

    #[test]
    fn reset_tolerates_nack_and_restores_defaults() {
        let t = vec![
            T::write(ADDR, vec![REG_CTRL_REG1, 0x40]).with_error(ErrorKind::Other),
            rd(REG_WHO_AM_I, 0xD7),
            wr(REG_CTRL_REG0, 0x03),
            wr(REG_CTRL_REG1, 0x0C),
        ];
        let mut chip = new_full(t);
        chip.reset().unwrap();
        done(chip);
    }

    #[test]
    fn high_pass() {
        let t = concat(vec![
            standby(0x0E), modify(REG_CTRL_REG0, 0x03, 0x17), restore_active(0x0C),
            standby(0x0E), modify(REG_CTRL_REG0, 0x17, 0x03), restore_active(0x0C),
        ]);
        let mut chip = new_full(t);
        assert!(chip.set_high_pass(true, 2).unwrap());
        assert!(chip.set_high_pass(false, 0).unwrap());
        assert!(!chip.set_high_pass(true, 4).unwrap());
        done(chip);
    }

    #[test]
    fn fifo_setup_count_and_drain() {
        let t = concat(vec![
            standby(0x0E), vec![wr(REG_F_SETUP, 0x00), wr(REG_F_SETUP, 0x4A)], restore_active(0x0C),
            standby(0x0E), vec![wr(REG_F_SETUP, 0x00), wr(REG_F_SETUP, 0xA0)], restore_active(0x0C),
            standby(0x0E), vec![wr(REG_F_SETUP, 0x00)], restore_active(0x0C),
            vec![rd(REG_F_STATUS, 0xC3)],
            vec![rd(REG_F_STATUS, 0x02),
                 rdn(REG_OUT_X_MSB, &[0x00, 0x10, 0x00, 0x20, 0x00, 0x30]),
                 rdn(REG_OUT_X_MSB, &[0x00, 0x11, 0x00, 0x21, 0x00, 0x31])],
        ]);
        let mut chip = new_full(t);
        assert!(chip.set_fifo(FIFO_CIRCULAR, 10).unwrap());
        assert!(chip.set_fifo(FIFO_STOP, 32).unwrap());
        assert!(chip.set_fifo(FIFO_OFF, 0).unwrap());
        assert!(!chip.set_fifo(3, 0).unwrap());
        assert!(!chip.set_fifo(FIFO_CIRCULAR, 33).unwrap());
        assert_eq!(chip.fifo_count().unwrap(), 3);
        let samples = chip.read_fifo().unwrap();
        assert_eq!(samples.len(), 2);
        assert!(close(samples[0].2, 0x30 as f32 * 7.8125e-3 * DPS_TO_RAD));
        done(chip);
    }

    #[test]
    fn wrap_to_one() {
        let t = concat(vec![standby(0x0E), modify(REG_CTRL_REG3, 0x00, 0x08), restore_active(0x0C)]);
        let mut chip = new_full(t);
        chip.set_wrap_to_one(true).unwrap();
        done(chip);
    }

    #[test]
    fn rate_threshold() {
        // ±250 dps: 1 THS step = 2.0 dps; 100 dps -> THS 49; latch + clear_on_below + x,z
        let t = concat(vec![
            standby(0x0E),
            vec![wr(REG_RT_CFG, 0x0D), wr(REG_RT_THS, 0x80 | 49), wr(REG_RT_COUNT, 5)],
            restore_active(0x0C),
            standby(0x0E),
            vec![wr(REG_RT_CFG, 0x07), wr(REG_RT_THS, 127), wr(REG_RT_COUNT, 1)],
            restore_active(0x0C),
            vec![rd(REG_RT_SRC, 0x6A)],
        ]);
        let mut chip = new_full(t);
        assert!(chip.set_rate_threshold(100.0, AXIS_X | AXIS_Z, 5, true, true).unwrap());
        assert!(chip.set_rate_threshold(100000.0, AXIS_X | AXIS_Y | AXIS_Z, 1, false, false).unwrap());
        assert!(!chip.set_rate_threshold(1.0, 0x08, 1, false, false).unwrap());
        assert_eq!(chip.read_rate_threshold().unwrap(), 0x6A);
        done(chip);
    }

    #[test]
    fn interrupts() {
        let t = concat(vec![
            modify(REG_CTRL_REG2, 0x00, 0x03),
            modify(REG_CTRL_REG2, 0x03, 0x0F),
            modify(REG_CTRL_REG2, 0x0F, 0x1F),
            modify(REG_CTRL_REG2, 0x1F, 0xDF),
            modify(REG_CTRL_REG2, 0xDF, 0xDB),
            vec![rd(REG_INT_SRC_FLAG, 0x0F)],
        ]);
        let mut chip = new_full(t);
        chip.set_interrupt_pin(true, true).unwrap();
        assert!(chip.enable_interrupt(SOURCE_DATA_READY, 1).unwrap());
        assert!(chip.enable_interrupt(SOURCE_RATE_THRESHOLD, 2).unwrap());
        assert!(chip.enable_interrupt(SOURCE_FIFO, 1).unwrap());
        assert!(chip.disable_interrupt(SOURCE_DATA_READY).unwrap());
        assert!(!chip.enable_interrupt(SOURCE_FIFO, 3).unwrap());
        assert!(!chip.enable_interrupt(0x03, 1).unwrap());
        assert!(!chip.disable_interrupt(0x08).unwrap());
        assert_eq!(chip.poll_interrupt().unwrap(), 0x07);
        done(chip);
    }

    #[test]
    fn self_test_returns_delta_and_restores() {
        let sample0 = [0x00u8, 0x10, 0x00, 0x20, 0x00, 0x30];
        let sample1 = [0x00u8, 0x50, 0x00, 0x60, 0x00, 0x70];
        let t = concat(vec![
            standby(0x0E),
            vec![rd(REG_CTRL_REG0, 0x03), rd(REG_CTRL_REG3, 0x00), rd(REG_CTRL_REG1, 0x0C),
                 wr(REG_CTRL_REG0, 0x00), wr(REG_CTRL_REG3, 0x00),
                 wr(REG_CTRL_REG1, 0x0C), wr(REG_CTRL_REG1, 0x0E),
                 rdn(REG_OUT_X_MSB, &sample0), wr(REG_CTRL_REG1, 0x0C),
                 wr(REG_CTRL_REG1, 0x2C), wr(REG_CTRL_REG1, 0x2E),
                 rdn(REG_OUT_X_MSB, &sample1), wr(REG_CTRL_REG1, 0x2C),
                 wr(REG_CTRL_REG1, 0x0C), wr(REG_CTRL_REG0, 0x03), wr(REG_CTRL_REG3, 0x00)],
            restore_active(0x0C),
        ]);
        let mut chip = new_full(t);
        assert_eq!(chip.self_test().unwrap(), (0x40, 0x40, 0x40));
        done(chip);
    }
}
