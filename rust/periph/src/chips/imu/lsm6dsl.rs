//! LSM6DSL — 6-axis inertial measurement unit (STMicroelectronics): 3-axis accelerometer
//! (±2 … ±16 g), 3-axis gyroscope (±125 … ±2000 dps) and die-temperature sensor with a 4 kB FIFO,
//! two interrupt pins and an embedded function block (pedometer, tilt, significant motion,
//! wake-up, free fall, tap, 6D/4D orientation, activity / inactivity).
//!
//! Communicates over I²C (up to 400 kHz) at `0x6A` (SA0 = GND) or `0x6B` (SA0 = VDD_IO). The SPI
//! interface of the chip is covered by the C++, Python, Node.js, Go and JVM drivers; this Rust
//! driver is generic over [`embedded_hal::i2c::I2c`] only, like the other IMU drivers. The
//! sensor-hub I²C master, wrist tilt and 3-wire SPI are out of scope.
//!
//! ## Default configuration (Minimal)
//!
//! - Accelerometer ±2 g, gyroscope ±250 dps
//! - Both output data rates 104 Hz, high-performance mode
//! - Block data update and register auto-increment on
//! - FIFO bypass, all interrupt routes off, embedded functions off
//!
//! Rust drivers expose [`Lsm6dslFull::poll_interrupt`] only — the caller wires the INT pin into
//! an ISR or polling loop of their own and calls it when the pin asserts.

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

use crate::connection::register;

const REG_FUNC_CFG_ACCESS: u8 = 0x01;
const REG_FIFO_CTRL1: u8 = 0x06;
const REG_FIFO_CTRL2: u8 = 0x07;
const REG_FIFO_CTRL3: u8 = 0x08;
const REG_FIFO_CTRL4: u8 = 0x09;
const REG_FIFO_CTRL5: u8 = 0x0A;
const REG_DRDY_PULSE: u8 = 0x0B;
const REG_INT1_CTRL: u8 = 0x0D;
const REG_INT2_CTRL: u8 = 0x0E;
const REG_WHO_AM_I: u8 = 0x0F;
const REG_CTRL1_XL: u8 = 0x10;
const REG_CTRL2_G: u8 = 0x11;
const REG_CTRL3_C: u8 = 0x12;
const REG_CTRL4_C: u8 = 0x13;
const REG_CTRL5_C: u8 = 0x14;
const REG_CTRL6_C: u8 = 0x15;
const REG_CTRL7_G: u8 = 0x16;
const REG_CTRL8_XL: u8 = 0x17;
const REG_CTRL10_C: u8 = 0x19;
const REG_WAKE_UP_SRC: u8 = 0x1B;
const REG_STATUS: u8 = 0x1E;
const REG_OUT_TEMP_L: u8 = 0x20;
const REG_OUTX_L_G: u8 = 0x22;
const REG_OUTX_L_XL: u8 = 0x28;
const REG_FIFO_STATUS1: u8 = 0x3A;
const REG_FIFO_STATUS2: u8 = 0x3B;
const REG_FIFO_STATUS3: u8 = 0x3C;
const REG_FIFO_DATA: u8 = 0x3E;
const REG_TIMESTAMP0: u8 = 0x40;
const REG_TIMESTAMP2: u8 = 0x42;
const REG_STEP_COUNTER: u8 = 0x4B;
const REG_FUNC_SRC1: u8 = 0x53;
const REG_TAP_CFG: u8 = 0x58;
const REG_TAP_THS_6D: u8 = 0x59;
const REG_INT_DUR2: u8 = 0x5A;
const REG_WAKE_UP_THS: u8 = 0x5B;
const REG_WAKE_UP_DUR: u8 = 0x5C;
const REG_FREE_FALL: u8 = 0x5D;
const REG_MD1_CFG: u8 = 0x5E;
const REG_MD2_CFG: u8 = 0x5F;
const REG_X_OFS_USR: u8 = 0x73;

const BANKA_PEDO_THS: u8 = 0x0F;
const BANKA_SM_THS: u8 = 0x13;
const BANKA_PEDO_DEB: u8 = 0x14;

const WHO_AM_I_VALUE: u8 = 0x6A;
const FS_XL_CODE: [u8; 4] = [0, 2, 3, 1];
const FF_TABLE: [u16; 8] = [156, 219, 250, 312, 344, 406, 469, 500];

const FUNC_PEDO: u8 = 1;
const FUNC_TILT: u8 = 2;
const FUNC_SIGM: u8 = 4;
const FUNC_FILT: u8 = 8;

const G: f32 = 9.80665;
const DEG_TO_RAD: f32 = core::f32::consts::PI / 180.0;

/// Interrupt source: accelerometer data ready (`STATUS_REG.XLDA`).
pub const SOURCE_DATA_READY_XL: u16 = 0x0001;
/// Interrupt source: gyroscope data ready (`STATUS_REG.GDA`).
pub const SOURCE_DATA_READY_G: u16 = 0x0002;
/// Interrupt source: temperature data ready (`STATUS_REG.TDA`); INT2 only.
pub const SOURCE_DATA_READY_TEMP: u16 = 0x0004;
/// Interrupt source: FIFO threshold (`FIFO_STATUS2.FTH`).
pub const SOURCE_FIFO_THRESHOLD: u16 = 0x0008;
/// Interrupt source: FIFO overrun (`FIFO_STATUS2.OVER_RUN`).
pub const SOURCE_FIFO_OVERRUN: u16 = 0x0010;
/// Interrupt source: FIFO smart-full (`FIFO_STATUS2.FIFO_FULL_SMART`).
pub const SOURCE_FIFO_FULL: u16 = 0x0020;
/// Interrupt source: wake-up event (`WAKE_UP_SRC.WU_IA`).
pub const SOURCE_WAKE_UP: u16 = 0x0040;
/// Interrupt source: free-fall event (`WAKE_UP_SRC.FF_IA`).
pub const SOURCE_FREE_FALL: u16 = 0x0080;
/// Interrupt source: sleep / inactivity change (`WAKE_UP_SRC.SLEEP_STATE_IA`).
pub const SOURCE_SLEEP: u16 = 0x0100;
/// Interrupt source: single tap (`TAP_SRC.SINGLE_TAP`).
pub const SOURCE_SINGLE_TAP: u16 = 0x0200;
/// Interrupt source: double tap (`TAP_SRC.DOUBLE_TAP`).
pub const SOURCE_DOUBLE_TAP: u16 = 0x0400;
/// Interrupt source: orientation change (`D6D_SRC.D6D_IA`).
pub const SOURCE_ORIENTATION: u16 = 0x0800;
/// Interrupt source: tilt event (`FUNC_SRC1.TILT_IA`); INT1 only via MD1 / INT2 via MD2.
pub const SOURCE_TILT: u16 = 0x1000;
/// Interrupt source: pedometer step detected (`FUNC_SRC1.STEP_DETECTED`); INT1 only.
pub const SOURCE_STEP_DETECTED: u16 = 0x2000;
/// Interrupt source: significant motion (`FUNC_SRC1.SIGN_MOTION_IA`); INT1 only.
pub const SOURCE_SIGNIFICANT_MOTION: u16 = 0x4000;
/// Interrupt source: step counter overflow (`FUNC_SRC1.STEP_OVERFLOW`); INT2 only.
pub const SOURCE_STEP_OVERFLOW: u16 = 0x8000;

/// Errors returned by the LSM6DSL drivers.
#[derive(Debug, PartialEq)]
pub enum Lsm6dslError<E> {
    /// The underlying I²C bus failed.
    I2c(E),
    /// `WHO_AM_I` did not read `0x6A` (wrong chip, address or wiring); carries the value read.
    BadWhoAmI(u8),
    /// A software reset or a sample wait did not complete in time.
    Timeout,
    /// An argument is outside the range the chip accepts.
    InvalidArgument,
}

type Res<T, I2C> = Result<T, Lsm6dslError<<I2C as embedded_hal::i2c::ErrorType>::Error>>;

fn le16(b: &[u8], i: usize) -> i16 {
    i16::from_le_bytes([b[i], b[i + 1]])
}

fn round(v: f32) -> i32 {
    if v >= 0.0 { (v + 0.5) as i32 } else { (v - 0.5) as i32 }
}

fn abs_i32(v: i32) -> i32 {
    if v < 0 { -v } else { v }
}

// source -> (INTx_CTRL bit, MDx_CFG bit, allowed pins as bitmask: 1 = INT1, 2 = INT2)
fn route_info(source: u16) -> Option<(u8, u8, u8)> {
    Some(match source {
        0x0001 => (0x01, 0, 3),
        0x0002 => (0x02, 0, 3),
        0x0004 => (0x04, 0, 2),
        0x0008 => (0x08, 0, 3),
        0x0010 => (0x10, 0, 3),
        0x0020 => (0x20, 0, 3),
        0x0040 => (0, 0x20, 3),
        0x0080 => (0, 0x10, 3),
        0x0100 => (0, 0x80, 3),
        0x0200 => (0, 0x40, 3),
        0x0400 => (0, 0x08, 3),
        0x0800 => (0, 0x04, 3),
        0x1000 => (0, 0x02, 3),
        0x2000 => (0x80, 0, 1),
        0x4000 => (0x40, 0, 1),
        0x8000 => (0x40, 0, 2),
        _ => return None,
    })
}

/// LSM6DSL minimal driver — 3-axis acceleration and 3-axis angular rate.
///
/// Performs the initialisation sequence at construction: soft reset, `WHO_AM_I` check, block data
/// update and address auto-increment on, both sensors on.
pub struct Lsm6dslMinimal<I2C> {
    i2c: I2C,
    addr: u8,
    ctrl1: u8,
    ctrl2: u8,
    ctrl3: u8,
    ctrl4: u8,
    ctrl6: u8,
    ctrl7: u8,
    ctrl8: u8,
    ctrl10: u8,
    accel_fs: u8,
    gyro_fs: u8,
}

impl<I2C: I2c> Lsm6dslMinimal<I2C> {
    /// Create a new `Lsm6dslMinimal`, reset the device, verify `WHO_AM_I` and configure defaults.
    ///
    /// # Arguments
    /// * `i2c`   — Configured I²C bus implementing [`embedded_hal::i2c::I2c`].
    /// * `addr`  — 7-bit device address (`0x6A` with SA0 = GND, `0x6B` with SA0 = VDD_IO).
    /// * `delay` — Delay provider for init timing (35 ms turn-on / reset, 80 ms sensor start-up).
    ///
    /// # Errors
    /// [`Lsm6dslError::BadWhoAmI`] if `WHO_AM_I` is not `0x6A`; [`Lsm6dslError::Timeout`] if the
    /// soft reset does not clear.
    pub fn new<D: DelayNs>(i2c: I2C, addr: u8, delay: &mut D) -> Res<Self, I2C> {
        let mut s = Self {
            i2c, addr, ctrl1: 0, ctrl2: 0, ctrl3: 0x04, ctrl4: 0, ctrl6: 0, ctrl7: 0, ctrl8: 0,
            ctrl10: 0, accel_fs: 0, gyro_fs: 1,
        };
        delay.delay_ms(35);
        s.soft_reset(delay)?;
        let who = s.r1(REG_WHO_AM_I)?;
        if who != WHO_AM_I_VALUE {
            return Err(Lsm6dslError::BadWhoAmI(who));
        }
        s.ctrl3 = 0x44; // BDU = 1, IF_INC = 1
        s.w(REG_CTRL3_C, s.ctrl3)?;
        s.ctrl1 = 0x40; // 104 Hz, ±2 g
        s.ctrl2 = 0x40; // 104 Hz, ±250 dps
        s.w(REG_CTRL1_XL, s.ctrl1)?;
        s.w(REG_CTRL2_G, s.ctrl2)?;
        delay.delay_ms(80);
        Ok(s)
    }

    fn soft_reset<D: DelayNs>(&mut self, delay: &mut D) -> Res<(), I2C> {
        self.w(REG_CTRL3_C, 0x01)?; // SW_RESET
        let mut cleared = false;
        for _ in 0..100 {
            if self.r1(REG_CTRL3_C)? & 0x01 == 0 {
                cleared = true;
                break;
            }
            delay.delay_ms(1);
        }
        if !cleared {
            return Err(Lsm6dslError::Timeout);
        }
        delay.delay_ms(35);
        Ok(())
    }

    fn w(&mut self, reg: u8, value: u8) -> Res<(), I2C> {
        register::write_register(&mut self.i2c, self.addr, reg.into(), 1, &[value]).map_err(Lsm6dslError::I2c)
    }

    fn rd(&mut self, reg: u8, buf: &mut [u8]) -> Res<(), I2C> {
        register::read_register(&mut self.i2c, self.addr, reg.into(), 1, buf).map_err(Lsm6dslError::I2c)
    }

    fn r1(&mut self, reg: u8) -> Res<u8, I2C> {
        let mut b = [0u8; 1];
        self.rd(reg, &mut b)?;
        Ok(b[0])
    }

    /// Accelerometer sensitivity in mg/LSB.
    fn accel_sens(&self) -> f32 {
        0.061 * (1u32 << self.accel_fs) as f32
    }

    /// Gyroscope sensitivity in mdps/LSB.
    fn gyro_sens(&self) -> f32 {
        4.375 * (1u32 << self.gyro_fs) as f32
    }

    /// Read 3-axis linear acceleration.
    ///
    /// Returns (x, y, z) in m/s².
    pub fn accel(&mut self) -> Res<(f32, f32, f32), I2C> {
        let mut b = [0u8; 6];
        self.rd(REG_OUTX_L_XL, &mut b)?;
        let k = self.accel_sens() / 1000.0 * G;
        Ok((le16(&b, 0) as f32 * k, le16(&b, 2) as f32 * k, le16(&b, 4) as f32 * k))
    }

    /// Read 3-axis angular rate.
    ///
    /// Returns (x, y, z) in rad/s.
    pub fn gyro(&mut self) -> Res<(f32, f32, f32), I2C> {
        let mut b = [0u8; 6];
        self.rd(REG_OUTX_L_G, &mut b)?;
        let k = self.gyro_sens() / 1000.0 * DEG_TO_RAD;
        Ok((le16(&b, 0) as f32 * k, le16(&b, 2) as f32 * k, le16(&b, 4) as f32 * k))
    }
}

/// LSM6DSL full driver — extends [`Lsm6dslMinimal`] with complete functionality.
///
/// Adds raw and burst reads, temperature, timestamp, full-scale / ODR / filter configuration,
/// accelerometer offsets, the FIFO, the embedded functions (wake-up, free fall, tap, orientation,
/// inactivity, pedometer, tilt, significant motion), self-test and interrupt status. Methods that
/// need to wait take a [`DelayNs`] provider.
pub struct Lsm6dslFull<I2C> {
    inner: Lsm6dslMinimal<I2C>,
    tap_cfg: u8,
    tap_ths: u8,
    wake_ths: u8,
    wake_dur: u8,
    int1: u8,
    int2: u8,
    md1: u8,
    md2: u8,
    fifo_mode_odr: u8,
    func_users: u8,
}

impl<I2C: I2c> Lsm6dslFull<I2C> {
    /// Create a new `Lsm6dslFull`, reset the device and configure defaults.
    ///
    /// Same arguments as [`Lsm6dslMinimal::new`].
    pub fn new<D: DelayNs>(i2c: I2C, addr: u8, delay: &mut D) -> Res<Self, I2C> {
        Ok(Self {
            inner: Lsm6dslMinimal::new(i2c, addr, delay)?,
            tap_cfg: 0, tap_ths: 0, wake_ths: 0, wake_dur: 0,
            int1: 0, int2: 0, md1: 0, md2: 0, fifo_mode_odr: 0, func_users: 0,
        })
    }

    /// Read 3-axis acceleration in m/s². Delegates to the inner [`Lsm6dslMinimal`].
    pub fn accel(&mut self) -> Res<(f32, f32, f32), I2C> {
        self.inner.accel()
    }

    /// Read 3-axis angular rate in rad/s. Delegates to the inner [`Lsm6dslMinimal`].
    pub fn gyro(&mut self) -> Res<(f32, f32, f32), I2C> {
        self.inner.gyro()
    }

    // -- low-level helpers ---------------------------------------------

    fn set_ctrl1(&mut self, v: u8) -> Res<(), I2C> {
        self.inner.ctrl1 = v;
        self.inner.w(REG_CTRL1_XL, v)
    }

    fn set_ctrl2(&mut self, v: u8) -> Res<(), I2C> {
        self.inner.ctrl2 = v;
        self.inner.w(REG_CTRL2_G, v)
    }

    fn set_ctrl3(&mut self, v: u8) -> Res<(), I2C> {
        self.inner.ctrl3 = v | 0x44;
        self.inner.w(REG_CTRL3_C, self.inner.ctrl3)
    }

    fn set_ctrl4(&mut self, v: u8) -> Res<(), I2C> {
        self.inner.ctrl4 = v;
        self.inner.w(REG_CTRL4_C, v)
    }

    fn set_ctrl6(&mut self, v: u8) -> Res<(), I2C> {
        self.inner.ctrl6 = v;
        self.inner.w(REG_CTRL6_C, v)
    }

    fn set_ctrl7(&mut self, v: u8) -> Res<(), I2C> {
        self.inner.ctrl7 = v;
        self.inner.w(REG_CTRL7_G, v)
    }

    fn set_ctrl8(&mut self, v: u8) -> Res<(), I2C> {
        self.inner.ctrl8 = v;
        self.inner.w(REG_CTRL8_XL, v)
    }

    fn set_ctrl10(&mut self, v: u8) -> Res<(), I2C> {
        self.inner.ctrl10 = v;
        self.inner.w(REG_CTRL10_C, v)
    }

    fn set_tap_cfg(&mut self, v: u8) -> Res<(), I2C> {
        self.tap_cfg = v;
        self.inner.w(REG_TAP_CFG, v)
    }

    fn basic_ints(&mut self) -> Res<(), I2C> {
        if self.tap_cfg & 0x80 == 0 {
            self.set_tap_cfg(self.tap_cfg | 0x80)?;
        }
        Ok(())
    }

    /// Track the users of `CTRL10_C.FUNC_EN` and update the bit.
    fn func(&mut self, user: u8, on: bool) -> Res<(), I2C> {
        if on {
            self.func_users |= user;
        } else {
            self.func_users &= !user;
        }
        let v = if self.func_users != 0 { self.inner.ctrl10 | 0x04 } else { self.inner.ctrl10 & !0x04 };
        self.set_ctrl10(v)
    }

    /// Write bank-A registers with both sensors powered down.
    fn bank_a_write<D: DelayNs>(&mut self, writes: &[(u8, u8)], delay: &mut D) -> Res<(), I2C> {
        let (c1, c2) = (self.inner.ctrl1, self.inner.ctrl2);
        self.inner.w(REG_CTRL1_XL, c1 & 0x0F)?;
        self.inner.w(REG_CTRL2_G, c2 & 0x0F)?;
        self.inner.w(REG_FUNC_CFG_ACCESS, 0x80)?;
        for &(reg, val) in writes {
            self.inner.w(reg, val)?;
        }
        self.inner.w(REG_FUNC_CFG_ACCESS, 0x00)?;
        self.inner.w(REG_CTRL1_XL, c1)?;
        self.inner.w(REG_CTRL2_G, c2)?;
        delay.delay_ms(80);
        Ok(())
    }

    fn full_scale_g(&self) -> f32 {
        (2u32 << self.inner.accel_fs) as f32
    }

    // -- raw data and conversions --------------------------------------

    /// Read raw acceleration counts (signed 16-bit, one 6-byte burst).
    pub fn accel_raw(&mut self) -> Res<(i16, i16, i16), I2C> {
        let mut b = [0u8; 6];
        self.inner.rd(REG_OUTX_L_XL, &mut b)?;
        Ok((le16(&b, 0), le16(&b, 2), le16(&b, 4)))
    }

    /// Read raw angular-rate counts (signed 16-bit, one 6-byte burst).
    pub fn gyro_raw(&mut self) -> Res<(i16, i16, i16), I2C> {
        let mut b = [0u8; 6];
        self.inner.rd(REG_OUTX_L_G, &mut b)?;
        Ok((le16(&b, 0), le16(&b, 2), le16(&b, 4)))
    }

    /// Read temperature, angular rate and acceleration in one 14-byte burst.
    ///
    /// Returns `((ax, ay, az) in m/s², (gx, gy, gz) in rad/s, temperature in °C)`.
    pub fn read_all(&mut self) -> Res<((f32, f32, f32), (f32, f32, f32), f32), I2C> {
        let mut b = [0u8; 14];
        self.inner.rd(REG_OUT_TEMP_L, &mut b)?;
        let kg = self.inner.gyro_sens() / 1000.0 * DEG_TO_RAD;
        let ka = self.inner.accel_sens() / 1000.0 * G;
        let gyro = (le16(&b, 2) as f32 * kg, le16(&b, 4) as f32 * kg, le16(&b, 6) as f32 * kg);
        let accel = (le16(&b, 8) as f32 * ka, le16(&b, 10) as f32 * ka, le16(&b, 12) as f32 * ka);
        Ok((accel, gyro, 25.0 + le16(&b, 0) as f32 / 256.0))
    }

    /// Read the die temperature in °C.
    pub fn temperature(&mut self) -> Res<f32, I2C> {
        let mut b = [0u8; 2];
        self.inner.rd(REG_OUT_TEMP_L, &mut b)?;
        Ok(25.0 + le16(&b, 0) as f32 / 256.0)
    }

    /// Read the new-data flags (`STATUS_REG`): `(accelerometer, gyroscope, temperature)`.
    pub fn data_ready(&mut self) -> Res<(bool, bool, bool), I2C> {
        let v = self.inner.r1(REG_STATUS)?;
        Ok((v & 0x01 != 0, v & 0x02 != 0, v & 0x04 != 0))
    }

    // -- configuration -------------------------------------------------

    /// Configure the accelerometer (`CTRL1_XL`, `CTRL6_C.XL_HM_MODE`).
    ///
    /// * `full_scale` — 0 = ±2 g, 1 = ±4 g, 2 = ±8 g, 3 = ±16 g.
    /// * `odr` — output data rate code 0–11 (0 power-down, 1 = 12.5 Hz … 10 = 6.66 kHz,
    ///   11 = 1.6 Hz low power).
    /// * `low_power` — disable high-performance mode.
    pub fn configure_accel(&mut self, full_scale: u8, odr: u8, low_power: bool) -> Res<(), I2C> {
        if full_scale > 3 || odr > 11 {
            return Err(Lsm6dslError::InvalidArgument);
        }
        self.inner.accel_fs = full_scale;
        let c6 = (self.inner.ctrl6 & !0x10) | if low_power || odr == 11 { 0x10 } else { 0 };
        self.set_ctrl6(c6)?;
        let c1 = (odr << 4) | (FS_XL_CODE[full_scale as usize] << 2) | (self.inner.ctrl1 & 0x03);
        self.set_ctrl1(c1)
    }

    /// Configure the gyroscope (`CTRL2_G`, `CTRL7_G.G_HM_MODE`).
    ///
    /// * `full_scale` — 0 = ±125, 1 = ±250, 2 = ±500, 3 = ±1000, 4 = ±2000 dps.
    /// * `odr` — output data rate code 0–10 (0 power-down, 1 = 12.5 Hz … 10 = 6.66 kHz).
    /// * `low_power` — disable high-performance mode.
    pub fn configure_gyro(&mut self, full_scale: u8, odr: u8, low_power: bool) -> Res<(), I2C> {
        if full_scale > 4 || odr > 10 {
            return Err(Lsm6dslError::InvalidArgument);
        }
        self.inner.gyro_fs = full_scale;
        let c7 = (self.inner.ctrl7 & !0x80) | if low_power { 0x80 } else { 0 };
        self.set_ctrl7(c7)?;
        let fs = if full_scale == 0 { 0x02 } else { (full_scale - 1) << 2 };
        self.set_ctrl2((odr << 4) | fs)
    }

    /// Configure the accelerometer filter chain (`CTRL1_XL`, `CTRL8_XL`).
    ///
    /// * `lpf1_odr_div4` — LPF1 bandwidth ODR/4 instead of ODR/2.
    /// * `analog_bw_400hz` — analog bandwidth 400 Hz instead of 1.5 kHz.
    /// * `lpf2` — select LPF2.
    /// * `cutoff` — `HPCF_XL` 0–3 (LPF2 / high-pass cutoff).
    /// * `high_pass` — use the high-pass / slope path.
    /// * `low_noise` — composite filter input ODR/4 (low noise).
    pub fn configure_accel_filters(&mut self, lpf1_odr_div4: bool, analog_bw_400hz: bool, lpf2: bool,
                                   cutoff: u8, high_pass: bool, low_noise: bool) -> Res<(), I2C> {
        if cutoff > 3 {
            return Err(Lsm6dslError::InvalidArgument);
        }
        let c1 = (self.inner.ctrl1 & !0x03) | if lpf1_odr_div4 { 0x02 } else { 0 }
            | if analog_bw_400hz { 0x01 } else { 0 };
        self.set_ctrl1(c1)?;
        let c8 = (self.inner.ctrl8 & 0x11) | if lpf2 { 0x80 } else { 0 } | (cutoff << 5)
            | if low_noise { 0x08 } else { 0 } | if high_pass { 0x04 } else { 0 };
        self.set_ctrl8(c8)?;
        self.func(FUNC_FILT, lpf2 || high_pass)
    }

    /// Configure the gyroscope filters (`CTRL4_C`, `CTRL6_C`, `CTRL7_G`).
    ///
    /// * `lpf1` — enable LPF1.
    /// * `bandwidth` — `FTYPE` 0–3 LPF1 bandwidth selection.
    /// * `high_pass` — enable the high-pass filter (high-performance mode only).
    /// * `hp_cutoff` — `HPM_G` 0–3 = 16 mHz / 65 mHz / 260 mHz / 1.04 Hz.
    pub fn configure_gyro_filters(&mut self, lpf1: bool, bandwidth: u8, high_pass: bool,
                                  hp_cutoff: u8) -> Res<(), I2C> {
        if bandwidth > 3 || hp_cutoff > 3 {
            return Err(Lsm6dslError::InvalidArgument);
        }
        let c4 = (self.inner.ctrl4 & !0x02) | if lpf1 { 0x02 } else { 0 };
        self.set_ctrl4(c4)?;
        let c6 = (self.inner.ctrl6 & !0x03) | bandwidth;
        self.set_ctrl6(c6)?;
        let c7 = (self.inner.ctrl7 & !0x70) | if high_pass { 0x40 } else { 0 } | (hp_cutoff << 4);
        self.set_ctrl7(c7)
    }

    /// Enable or disable gyroscope sleep mode (`CTRL4_C.SLEEP`).
    pub fn set_gyro_sleep(&mut self, enabled: bool) -> Res<(), I2C> {
        let c4 = (self.inner.ctrl4 & !0x40) | if enabled { 0x40 } else { 0 };
        self.set_ctrl4(c4)
    }

    // -- timestamp -----------------------------------------------------

    /// Read the 24-bit timestamp counter (needs [`Lsm6dslFull::enable_timestamp`]).
    pub fn timestamp(&mut self) -> Res<u32, I2C> {
        let mut b = [0u8; 3];
        self.inner.rd(REG_TIMESTAMP0, &mut b)?;
        Ok(b[0] as u32 | (b[1] as u32) << 8 | (b[2] as u32) << 16)
    }

    /// Enable the timestamp counter (`CTRL10_C.TIMER_EN`, `WAKE_UP_DUR.TIMER_HR`).
    ///
    /// `high_resolution` selects 25 µs per LSB instead of 6.4 ms.
    pub fn enable_timestamp(&mut self, enabled: bool, high_resolution: bool) -> Res<(), I2C> {
        self.wake_dur = (self.wake_dur & !0x10) | if high_resolution { 0x10 } else { 0 };
        self.inner.w(REG_WAKE_UP_DUR, self.wake_dur)?;
        let c10 = (self.inner.ctrl10 & !0x20) | if enabled { 0x20 } else { 0 };
        self.set_ctrl10(c10)
    }

    /// Reset the timestamp counter (writes `0xAA` to `TIMESTAMP2_REG`).
    pub fn reset_timestamp(&mut self) -> Res<(), I2C> {
        self.inner.w(REG_TIMESTAMP2, 0xAA)
    }

    // -- offsets -------------------------------------------------------

    /// Set the accelerometer user offsets in m/s² (volatile).
    ///
    /// Picks the fine weight (2⁻¹⁰ g, ±0.124 g) when every value fits, otherwise the coarse
    /// weight (2⁻⁶ g, ±1.98 g). The Z value is negated because the chip subtracts it.
    pub fn set_accel_offset(&mut self, x: f32, y: f32, z: f32) -> Res<(), I2C> {
        let vals = [x, y, z];
        let mut fine = [0i32; 3];
        let mut maxabs = 0;
        for i in 0..3 {
            fine[i] = round(vals[i] / G * 1024.0);
            maxabs = maxabs.max(abs_i32(fine[i]));
        }
        let coarse = maxabs > 127;
        let mut codes = [0i32; 3];
        for i in 0..3 {
            codes[i] = if coarse { round(vals[i] / G * 64.0) } else { fine[i] };
            codes[i] = codes[i].clamp(-127, 127);
        }
        codes[2] = -codes[2];
        let c6 = (self.inner.ctrl6 & !0x08) | if coarse { 0x08 } else { 0 };
        self.set_ctrl6(c6)?;
        for i in 0..3 {
            self.inner.w(REG_X_OFS_USR + i as u8, (codes[i] & 0xFF) as u8)?;
        }
        Ok(())
    }

    // -- FIFO ----------------------------------------------------------

    /// Configure the FIFO (`FIFO_CTRL1` … `FIFO_CTRL5`); the FIFO is put in bypass first, which
    /// empties it.
    ///
    /// * `mode` — 0 bypass, 1 FIFO, 3 continuous-to-FIFO, 4 bypass-to-continuous, 6 continuous.
    /// * `odr` — FIFO ODR code 0–10; must not exceed the sensor ODRs.
    /// * `gyro_decimation` — 0 = not stored, 1 = none, 2–7 = ÷2 ÷3 ÷4 ÷8 ÷16 ÷32.
    /// * `accel_decimation` — same codes for the accelerometer.
    /// * `watermark` — threshold in 16-bit words (0–2047, 0 = off).
    /// * `stop_on_threshold` — limit the FIFO depth to the threshold.
    /// * `temperature` — store temperature as the 4th data set.
    #[allow(clippy::too_many_arguments)]
    pub fn configure_fifo(&mut self, mode: u8, odr: u8, gyro_decimation: u8, accel_decimation: u8,
                          watermark: u16, stop_on_threshold: bool, temperature: bool) -> Res<(), I2C> {
        if !matches!(mode, 0 | 1 | 3 | 4 | 6) || odr > 10 || gyro_decimation > 7 || accel_decimation > 7
            || watermark > 2047 {
            return Err(Lsm6dslError::InvalidArgument);
        }
        self.inner.w(REG_FIFO_CTRL5, 0x00)?;
        self.inner.w(REG_FIFO_CTRL1, (watermark & 0xFF) as u8)?;
        self.inner.w(REG_FIFO_CTRL2, ((watermark >> 8) & 0x07) as u8 | if temperature { 0x08 } else { 0 })?;
        self.inner.w(REG_FIFO_CTRL3, (gyro_decimation << 3) | accel_decimation)?;
        self.inner.w(REG_FIFO_CTRL4, if stop_on_threshold { 0x80 } else { 0 } | if temperature { 0x08 } else { 0 })?;
        self.fifo_mode_odr = if mode == 0 { 0 } else { (odr << 3) | mode };
        self.inner.w(REG_FIFO_CTRL5, self.fifo_mode_odr)
    }

    /// Read `FIFO_STATUS2` (bit 7 watermark, 6 overrun, 5 smart-full, 4 empty).
    pub fn fifo_status(&mut self) -> Res<u8, I2C> {
        self.inner.r1(REG_FIFO_STATUS2)
    }

    /// Read the number of unread FIFO words (`DIFF_FIFO[10:0]`).
    pub fn fifo_count(&mut self) -> Res<u16, I2C> {
        let mut b = [0u8; 2];
        self.inner.rd(REG_FIFO_STATUS1, &mut b)?;
        Ok((((b[1] & 0x07) as u16) << 8) | b[0] as u16)
    }

    /// Read the 10-bit `FIFO_PATTERN`: the index of the word the next read returns.
    pub fn fifo_pattern(&mut self) -> Res<u16, I2C> {
        let mut b = [0u8; 2];
        self.inner.rd(REG_FIFO_STATUS3, &mut b)?;
        Ok((((b[1] & 0x03) as u16) << 8) | b[0] as u16)
    }

    /// Read FIFO words, one word per transaction.
    ///
    /// Fills `buf` with little-endian words (2 bytes each) up to the number of unread words and
    /// returns the number of words read.
    pub fn read_fifo(&mut self, buf: &mut [u8]) -> Res<usize, I2C> {
        let n = (self.fifo_count()? as usize).min(buf.len() / 2);
        for i in 0..n {
            self.inner.rd(REG_FIFO_DATA, &mut buf[2 * i..2 * i + 2])?;
        }
        Ok(n)
    }

    /// Empty the FIFO (bypass, then the configured mode again).
    pub fn reset_fifo(&mut self) -> Res<(), I2C> {
        self.inner.w(REG_FIFO_CTRL5, 0x00)?;
        self.inner.w(REG_FIFO_CTRL5, self.fifo_mode_odr)
    }

    // -- embedded functions --------------------------------------------

    /// Configure wake-up detection (`WAKE_UP_THS`, `WAKE_UP_DUR`, `TAP_CFG`).
    ///
    /// * `threshold_g` — threshold in g (resolution full scale / 64).
    /// * `duration` — wake-up duration in ODR periods (0–3).
    /// * `slope_filter` — slope filter (`true`) or high-pass filter (`false`).
    pub fn configure_wake_up(&mut self, threshold_g: f32, duration: u8, slope_filter: bool) -> Res<(), I2C> {
        let code = round(threshold_g / (self.full_scale_g() / 64.0)).clamp(0, 63) as u8;
        self.wake_ths = (self.wake_ths & 0x80) | code;
        self.inner.w(REG_WAKE_UP_THS, self.wake_ths)?;
        self.wake_dur = (self.wake_dur & !0x60) | ((duration & 3) << 5);
        self.inner.w(REG_WAKE_UP_DUR, self.wake_dur)?;
        let cfg = (self.tap_cfg & !0x10) | if slope_filter { 0 } else { 0x10 } | 0x80;
        self.set_tap_cfg(cfg)
    }

    /// Configure free-fall detection (`FREE_FALL`, `WAKE_UP_DUR.FF_DUR5`).
    ///
    /// * `threshold_mg` — nearest of 156 / 219 / 250 / 312 / 344 / 406 / 469 / 500 mg.
    /// * `duration` — duration in ODR periods (0–63).
    pub fn configure_free_fall(&mut self, threshold_mg: u16, duration: u8) -> Res<(), I2C> {
        let mut best = 0usize;
        for i in 1..8 {
            let d = |t: u16| (t as i32 - threshold_mg as i32).abs();
            if d(FF_TABLE[i]) < d(FF_TABLE[best]) {
                best = i;
            }
        }
        let duration = duration.min(63);
        self.inner.w(REG_FREE_FALL, ((duration & 0x1F) << 3) | best as u8)?;
        self.wake_dur = (self.wake_dur & !0x80) | if duration & 0x20 != 0 { 0x80 } else { 0 };
        self.inner.w(REG_WAKE_UP_DUR, self.wake_dur)?;
        self.basic_ints()
    }

    /// Configure tap detection (`TAP_THS_6D`, `TAP_CFG`, `INT_DUR2`, `WAKE_UP_THS`). Use an
    /// accelerometer ODR of 416 Hz or more for useful tap timing.
    ///
    /// * `threshold_g` — threshold in g (resolution full scale / 32).
    /// * `axes` — axis mask (bit 0 X, 1 Y, 2 Z).
    /// * `shock` — shock duration code 0–3.
    /// * `quiet` — quiet time code 0–3.
    /// * `duration` — double-tap gap code 0–15.
    /// * `double_tap` — enable double-tap besides single-tap.
    pub fn configure_tap(&mut self, threshold_g: f32, axes: u8, shock: u8, quiet: u8, duration: u8,
                         double_tap: bool) -> Res<(), I2C> {
        let code = round(threshold_g / (self.full_scale_g() / 32.0)).clamp(0, 31) as u8;
        self.tap_ths = (self.tap_ths & 0xE0) | code;
        self.inner.w(REG_TAP_THS_6D, self.tap_ths)?;
        let mut cfg = self.tap_cfg & !0x0E;
        cfg |= if axes & 1 != 0 { 0x08 } else { 0 } | if axes & 2 != 0 { 0x04 } else { 0 }
            | if axes & 4 != 0 { 0x02 } else { 0 };
        self.set_tap_cfg(cfg | 0x80)?;
        self.inner.w(REG_INT_DUR2, ((duration & 0x0F) << 4) | ((quiet & 3) << 2) | (shock & 3))?;
        self.wake_ths = (self.wake_ths & 0x3F) | if double_tap { 0x80 } else { 0 };
        self.inner.w(REG_WAKE_UP_THS, self.wake_ths)
    }

    /// Read the tap source register (clears latched flags).
    ///
    /// Returns `(count 0/1/2, axis mask bit 0 X / 1 Y / 2 Z, negative)`.
    pub fn tap_status(&mut self) -> Res<(u8, u8, bool), I2C> {
        let v = self.inner.r1(REG_WAKE_UP_SRC + 1)?;
        let count = if v & 0x10 != 0 { 2 } else if v & 0x20 != 0 { 1 } else { 0 };
        let axes = if v & 0x04 != 0 { 1 } else { 0 } | if v & 0x02 != 0 { 2 } else { 0 }
            | if v & 0x01 != 0 { 4 } else { 0 };
        Ok((count, axes, v & 0x08 != 0))
    }

    /// Configure 4D/6D orientation detection (`TAP_THS_6D`).
    ///
    /// `threshold_deg` — 80, 70, 60 or 50 degrees (nearest is used); `four_d` disables Z.
    pub fn configure_orientation(&mut self, threshold_deg: u8, four_d: bool) -> Res<(), I2C> {
        const TABLE: [i32; 4] = [80, 70, 60, 50];
        let mut code = 0usize;
        for i in 1..4 {
            if (TABLE[i] - threshold_deg as i32).abs() < (TABLE[code] - threshold_deg as i32).abs() {
                code = i;
            }
        }
        self.tap_ths = (self.tap_ths & 0x1F) | ((code as u8) << 5) | if four_d { 0x80 } else { 0 };
        self.inner.w(REG_TAP_THS_6D, self.tap_ths)?;
        self.basic_ints()
    }

    /// Read the raw `D6D_SRC` register (clears latched flags).
    pub fn orientation(&mut self) -> Res<u8, I2C> {
        self.inner.r1(REG_WAKE_UP_SRC + 2)
    }

    /// Configure activity / inactivity (`TAP_CFG.INACT_EN`, `WAKE_UP_DUR.SLEEP_DUR`).
    ///
    /// * `mode` — 0 off, 1 accelerometer to 12.5 Hz, 2 plus gyroscope sleep, 3 plus gyroscope
    ///   power-down.
    /// * `sleep_duration` — inactivity time in units of 512 / ODR (0–15).
    pub fn configure_inactivity(&mut self, mode: u8, sleep_duration: u8) -> Res<(), I2C> {
        if mode > 3 {
            return Err(Lsm6dslError::InvalidArgument);
        }
        self.wake_dur = (self.wake_dur & !0x0F) | (sleep_duration & 0x0F);
        self.inner.w(REG_WAKE_UP_DUR, self.wake_dur)?;
        self.set_tap_cfg((self.tap_cfg & !0x60) | (mode << 5) | 0x80)
    }

    /// Set `TAP_CFG.INTERRUPTS_ENABLE` (wake-up, free fall, tap, 6D, inactivity).
    pub fn enable_basic_interrupts(&mut self, enabled: bool) -> Res<(), I2C> {
        self.set_tap_cfg((self.tap_cfg & !0x80) | if enabled { 0x80 } else { 0 })
    }

    /// Configure the pedometer (bank A; the sensors are powered down meanwhile).
    ///
    /// * `threshold` — minimum peak threshold `ths_min` (0–31).
    /// * `use_4g` — process 4 g data instead of 2 g.
    /// * `debounce_time` — `DEB_TIME` 0–31 (× 80 ms).
    /// * `debounce_steps` — `DEB_STEP` 0–7.
    pub fn configure_pedometer<D: DelayNs>(&mut self, threshold: u8, use_4g: bool, debounce_time: u8,
                                           debounce_steps: u8, delay: &mut D) -> Res<(), I2C> {
        let writes = [
            (BANKA_PEDO_THS, if use_4g { 0x80 } else { 0 } | (threshold & 0x1F)),
            (BANKA_PEDO_DEB, ((debounce_time & 0x1F) << 3) | (debounce_steps & 0x07)),
        ];
        self.bank_a_write(&writes, delay)
    }

    /// Enable the pedometer and step detector (`CTRL10_C.PEDO_EN`, `FUNC_EN`).
    pub fn enable_pedometer(&mut self, enabled: bool) -> Res<(), I2C> {
        let c10 = (self.inner.ctrl10 & !0x10) | if enabled { 0x10 } else { 0 };
        self.set_ctrl10(c10)?;
        self.func(FUNC_PEDO, enabled)
    }

    /// Read the 16-bit step counter.
    pub fn step_count(&mut self) -> Res<u16, I2C> {
        let mut b = [0u8; 2];
        self.inner.rd(REG_STEP_COUNTER, &mut b)?;
        Ok(b[0] as u16 | (b[1] as u16) << 8)
    }

    /// Reset the step counter (pulses `CTRL10_C.PEDO_RST_STEP`).
    pub fn reset_step_count(&mut self) -> Res<(), I2C> {
        self.inner.w(REG_CTRL10_C, self.inner.ctrl10 | 0x02)?;
        self.inner.w(REG_CTRL10_C, self.inner.ctrl10)
    }

    /// Enable tilt detection (`CTRL10_C.TILT_EN`, `FUNC_EN`).
    pub fn enable_tilt(&mut self, enabled: bool) -> Res<(), I2C> {
        let c10 = (self.inner.ctrl10 & !0x08) | if enabled { 0x08 } else { 0 };
        self.set_ctrl10(c10)?;
        self.func(FUNC_TILT, enabled)
    }

    /// Configure the significant-motion threshold (bank A `SM_THS`; the datasheet states no units).
    pub fn configure_significant_motion<D: DelayNs>(&mut self, threshold: u8, delay: &mut D) -> Res<(), I2C> {
        self.bank_a_write(&[(BANKA_SM_THS, threshold)], delay)
    }

    /// Enable significant-motion detection (`CTRL10_C.SIGN_MOTION_EN`, `FUNC_EN`).
    pub fn enable_significant_motion(&mut self, enabled: bool) -> Res<(), I2C> {
        let c10 = (self.inner.ctrl10 & !0x01) | if enabled { 0x01 } else { 0 };
        self.set_ctrl10(c10)?;
        self.func(FUNC_SIGM, enabled)
    }

    // -- self-test -----------------------------------------------------

    fn wait_sample<D: DelayNs>(&mut self, mask: u8, delay: &mut D) -> Res<(), I2C> {
        for _ in 0..=500 {
            if self.inner.r1(REG_STATUS)? & mask != 0 {
                return Ok(());
            }
            delay.delay_ms(1);
        }
        Err(Lsm6dslError::Timeout)
    }

    fn avg<D: DelayNs>(&mut self, reg: u8, mask: u8, delay: &mut D) -> Res<[f32; 3], I2C> {
        let mut acc = [0f32; 3];
        for _ in 0..5 {
            self.wait_sample(mask, delay)?;
            let mut b = [0u8; 6];
            self.inner.rd(reg, &mut b)?;
            for (i, a) in acc.iter_mut().enumerate() {
                *a += le16(&b, 2 * i) as f32;
            }
        }
        Ok([acc[0] / 5.0, acc[1] / 5.0, acc[2] / 5.0])
    }

    /// One self-test run: returns the per-axis output change in LSB.
    fn self_test_run<D: DelayNs>(&mut self, ctrl_reg: u8, ctrl_val: u8, st_val: u8, data_reg: u8,
                                 mask: u8, delay: &mut D) -> Res<[f32; 3], I2C> {
        let mut b = [0u8; 6];
        self.inner.w(ctrl_reg, ctrl_val)?;
        delay.delay_ms(100);
        self.wait_sample(mask, delay)?;
        self.inner.rd(data_reg, &mut b)?; // discard
        let off = self.avg(data_reg, mask, delay)?;
        self.inner.w(REG_CTRL5_C, st_val)?;
        delay.delay_ms(100);
        self.wait_sample(mask, delay)?;
        self.inner.rd(data_reg, &mut b)?;
        let on = self.avg(data_reg, mask, delay)?;
        let abs = |v: f32| if v < 0.0 { -v } else { v };
        Ok([abs(on[0] - off[0]), abs(on[1] - off[1]), abs(on[2] - off[2])])
    }

    #[allow(clippy::too_many_arguments)]
    fn self_test<D: DelayNs>(&mut self, ctrl_reg: u8, ctrl_val: u8, st_val: u8, data_reg: u8, mask: u8,
                             saved: u8, lo: f32, hi: f32, lsb: f32, scale: f32,
                             delay: &mut D) -> Res<(bool, [f32; 3]), I2C> {
        self.inner.w(REG_CTRL5_C, 0x00)?;
        let r = self.self_test_run(ctrl_reg, ctrl_val, st_val, data_reg, mask, delay);
        self.inner.w(REG_CTRL5_C, 0x00)?;
        self.inner.w(ctrl_reg, saved)?;
        delay.delay_ms(80);
        let d = r?;
        let delta = [d[0] * lsb, d[1] * lsb, d[2] * lsb];
        let ok = delta.iter().all(|&v| v >= lo && v <= hi);
        Ok((ok, [delta[0] / 1000.0 * scale, delta[1] / 1000.0 * scale, delta[2] / 1000.0 * scale]))
    }

    /// Run the accelerometer self-test (keep the device still).
    ///
    /// Returns `(passed, [x, y, z])` — output change in m/s²; passes when every axis changes by
    /// 90–1700 mg.
    pub fn self_test_accel<D: DelayNs>(&mut self, delay: &mut D) -> Res<(bool, [f32; 3]), I2C> {
        let saved = self.inner.ctrl1;
        self.self_test(REG_CTRL1_XL, 0x30, 0x01, REG_OUTX_L_XL, 0x01, saved, 90.0, 1700.0, 0.061, G, delay)
    }

    /// Run the gyroscope self-test (keep the device still).
    ///
    /// Returns `(passed, [x, y, z])` — output change in rad/s; passes when every axis changes by
    /// 150–700 dps.
    pub fn self_test_gyro<D: DelayNs>(&mut self, delay: &mut D) -> Res<(bool, [f32; 3]), I2C> {
        let saved = self.inner.ctrl2;
        self.self_test(REG_CTRL2_G, 0x5C, 0x04, REG_OUTX_L_G, 0x02, saved, 150000.0, 700000.0, 70.0,
                       DEG_TO_RAD, delay)
    }

    /// Soft reset and wait 35 ms; cached state returns to the reset values.
    pub fn reset<D: DelayNs>(&mut self, delay: &mut D) -> Res<(), I2C> {
        self.inner.soft_reset(delay)?;
        self.inner.ctrl1 = 0;
        self.inner.ctrl2 = 0;
        self.inner.ctrl4 = 0;
        self.inner.ctrl6 = 0;
        self.inner.ctrl7 = 0;
        self.inner.ctrl8 = 0;
        self.inner.ctrl10 = 0;
        self.inner.ctrl3 = 0x04;
        self.tap_cfg = 0;
        self.tap_ths = 0;
        self.wake_ths = 0;
        self.wake_dur = 0;
        self.int1 = 0;
        self.int2 = 0;
        self.md1 = 0;
        self.md2 = 0;
        self.fifo_mode_odr = 0;
        self.func_users = 0;
        self.inner.accel_fs = 0;
        self.inner.gyro_fs = 1;
        Ok(())
    }

    // -- interrupts ----------------------------------------------------

    /// Configure the interrupt pads.
    ///
    /// * `active_low` — pads active low (`H_LACTIVE`).
    /// * `open_drain` — open-drain instead of push-pull (`PP_OD`).
    /// * `latched` — latch event interrupts until the source register is read.
    /// * `pulsed_data_ready` — 75 µs data-ready pulses instead of latched.
    /// * `all_on_int1` — OR every source onto INT1 (`INT2_on_INT1`).
    pub fn configure_interrupt_pins(&mut self, active_low: bool, open_drain: bool, latched: bool,
                                    pulsed_data_ready: bool, all_on_int1: bool) -> Res<(), I2C> {
        let c3 = (self.inner.ctrl3 & !0x30) | if active_low { 0x20 } else { 0 } | if open_drain { 0x10 } else { 0 };
        self.set_ctrl3(c3)?;
        self.set_tap_cfg((self.tap_cfg & !0x01) | if latched { 0x01 } else { 0 })?;
        self.inner.w(REG_DRDY_PULSE, if pulsed_data_ready { 0x80 } else { 0x00 })?;
        let c4 = (self.inner.ctrl4 & !0x20) | if all_on_int1 { 0x20 } else { 0 };
        self.set_ctrl4(c4)
    }

    fn route(&mut self, source: u16, pin: u8, on: bool) -> Res<(), I2C> {
        let (ctrl_bit, md_bit, pins) = route_info(source).ok_or(Lsm6dslError::InvalidArgument)?;
        if !(pin == 1 || pin == 2) || pins & (1 << (pin - 1)) == 0 {
            return Err(Lsm6dslError::InvalidArgument);
        }
        let (reg, bit, cur) = if ctrl_bit != 0 {
            if pin == 1 { (REG_INT1_CTRL, ctrl_bit, &mut self.int1) } else { (REG_INT2_CTRL, ctrl_bit, &mut self.int2) }
        } else if pin == 1 {
            (REG_MD1_CFG, md_bit, &mut self.md1)
        } else {
            (REG_MD2_CFG, md_bit, &mut self.md2)
        };
        *cur = if on { *cur | bit } else { *cur & !bit };
        let v = *cur;
        self.inner.w(reg, v)
    }

    /// Route one interrupt source (`SOURCE_*` constant) to INT1 (`1`) or INT2 (`2`).
    ///
    /// # Errors
    /// [`Lsm6dslError::InvalidArgument`] on an unknown source or an impossible pin.
    pub fn enable_interrupt(&mut self, source: u16, pin: u8) -> Res<(), I2C> {
        self.route(source, pin, true)?;
        if route_info(source).map_or(false, |r| r.1 != 0) {
            self.basic_ints()?;
        }
        Ok(())
    }

    /// Remove one interrupt source from INT1 (`1`) or INT2 (`2`).
    pub fn disable_interrupt(&mut self, source: u16, pin: u8) -> Res<(), I2C> {
        self.route(source, pin, false)?;
        if self.md1 == 0 && self.md2 == 0 {
            self.enable_basic_interrupts(false)?;
        }
        Ok(())
    }

    /// Read the status and source registers (clears latched flags) and return the combined
    /// `SOURCE_*` bits. Call it from your INT-pin handler or a polling loop.
    pub fn poll_interrupt(&mut self) -> Res<u16, I2C> {
        let mut src = [0u8; 4]; // WAKE_UP_SRC, TAP_SRC, D6D_SRC, STATUS_REG
        self.inner.rd(REG_WAKE_UP_SRC, &mut src)?;
        let fifo = self.inner.r1(REG_FIFO_STATUS2)?;
        let func = self.inner.r1(REG_FUNC_SRC1)?;
        let (wu, tap, d6d, st) = (src[0], src[1], src[2], src[3]);
        let mut status = (st & 0x07) as u16;
        let mut set = |cond: bool, bit: u16| {
            if cond {
                status |= bit;
            }
        };
        set(fifo & 0x80 != 0, SOURCE_FIFO_THRESHOLD);
        set(fifo & 0x40 != 0, SOURCE_FIFO_OVERRUN);
        set(fifo & 0x20 != 0, SOURCE_FIFO_FULL);
        set(wu & 0x08 != 0, SOURCE_WAKE_UP);
        set(wu & 0x20 != 0, SOURCE_FREE_FALL);
        set(wu & 0x10 != 0, SOURCE_SLEEP);
        set(tap & 0x20 != 0, SOURCE_SINGLE_TAP);
        set(tap & 0x10 != 0, SOURCE_DOUBLE_TAP);
        set(d6d & 0x40 != 0, SOURCE_ORIENTATION);
        set(func & 0x20 != 0, SOURCE_TILT);
        set(func & 0x10 != 0, SOURCE_STEP_DETECTED);
        set(func & 0x40 != 0, SOURCE_SIGNIFICANT_MOTION);
        set(func & 0x08 != 0, SOURCE_STEP_OVERFLOW);
        Ok(status)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal::i2c::{ErrorKind, ErrorType, Operation};
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use std::collections::{HashMap, VecDeque};

    const ADDR: u8 = 0x6A;

    /// I²C fake: `SW_RESET` self-clears, status always ready, self-test shifts the outputs and
    /// `FIFO_DATA` is a queue.
    struct LsmI2c {
        regs: HashMap<u8, u8>,
        log: Vec<Vec<u8>>,
        fifo: VecDeque<u8>,
        st_shift: bool,
    }

    impl LsmI2c {
        fn new() -> Self {
            let mut s = Self { regs: HashMap::new(), log: Vec::new(), fifo: VecDeque::new(), st_shift: true };
            s.set(REG_WHO_AM_I, &[WHO_AM_I_VALUE]);
            s.set(REG_STATUS, &[0x07]);
            s
        }
        fn set(&mut self, reg: u8, values: &[u8]) {
            for (i, v) in values.iter().enumerate() {
                self.regs.insert(reg + i as u8, *v);
            }
        }
        fn wrote(&self, bytes: &[u8]) -> bool {
            self.log.iter().any(|d| d.as_slice() == bytes)
        }
        fn last(&self, reg: u8) -> i32 {
            self.log.iter().filter(|d| d.len() == 2 && d[0] == reg).last().map_or(-1, |d| d[1] as i32)
        }
        fn count(&self, reg: u8) -> usize {
            self.log.iter().filter(|d| d.len() == 2 && d[0] == reg).count()
        }
    }

    impl ErrorType for LsmI2c {
        type Error = ErrorKind;
    }

    impl I2c for LsmI2c {
        fn transaction(&mut self, _address: u8, operations: &mut [Operation<'_>]) -> Result<(), ErrorKind> {
            let mut reg = 0u8;
            for op in operations.iter_mut() {
                match op {
                    Operation::Write(data) => {
                        self.log.push(data.to_vec());
                        reg = data[0];
                        for (i, v) in data[1..].iter().enumerate() {
                            self.regs.insert(reg + i as u8, *v);
                        }
                        if data.len() == 2 && reg == REG_CTRL3_C {
                            self.regs.insert(REG_CTRL3_C, data[1] & !0x01);
                        }
                        if data.len() == 2 && reg == REG_CTRL5_C && self.st_shift {
                            let on = data[1] & 0x0F;
                            if on & 0x01 != 0 {
                                self.set(REG_OUTX_L_XL, &le(&[3278, 3278, 3278]));
                            } else if on & 0x04 != 0 {
                                self.set(REG_OUTX_L_G, &le(&[4286, 4286, 4286]));
                            } else {
                                self.set(REG_OUTX_L_XL, &le(&[0, 0, 0]));
                                self.set(REG_OUTX_L_G, &le(&[0, 0, 0]));
                            }
                        }
                    }
                    Operation::Read(buf) => {
                        for (i, b) in buf.iter_mut().enumerate() {
                            *b = if reg == REG_FIFO_DATA {
                                self.fifo.pop_front().unwrap_or(0)
                            } else {
                                *self.regs.get(&reg.wrapping_add(i as u8)).unwrap_or(&0)
                            };
                        }
                    }
                }
            }
            Ok(())
        }
    }

    fn le(vals: &[i16]) -> Vec<u8> {
        vals.iter().flat_map(|v| v.to_le_bytes()).collect()
    }

    fn make() -> Lsm6dslFull<LsmI2c> {
        Lsm6dslFull::new(LsmI2c::new(), ADDR, &mut NoopDelay::new()).expect("init")
    }

    fn near(a: f32, b: f32, tol: f32) -> bool {
        (a - b).abs() < tol
    }

    #[test]
    fn init_sequence() {
        let s = make();
        let log = &s.inner.i2c.log;
        assert_eq!(log[0], vec![REG_CTRL3_C, 0x01]);
        assert!(s.inner.i2c.wrote(&[REG_CTRL3_C, 0x44]));
        assert!(s.inner.i2c.wrote(&[REG_CTRL1_XL, 0x40]));
        assert_eq!(log.iter().filter(|d| d.len() == 2).last().unwrap(), &vec![REG_CTRL2_G, 0x40]);
    }

    #[test]
    fn who_am_i_mismatch() {
        let mut bus = LsmI2c::new();
        bus.set(REG_WHO_AM_I, &[0x00]);
        let r = Lsm6dslFull::new(bus, ADDR, &mut NoopDelay::new());
        assert!(matches!(r, Err(Lsm6dslError::BadWhoAmI(0x00))));
    }

    #[test]
    fn accel_gyro_conversion() {
        let mut s = make();
        s.inner.i2c.set(REG_OUTX_L_XL, &le(&[16384, -8192, 0]));
        let (x, y, z) = s.accel().unwrap();
        assert!(near(x, 16384.0 * 0.061 / 1000.0 * G, 1e-3));
        assert!(near(y, -8192.0 * 0.061 / 1000.0 * G, 1e-3) && near(z, 0.0, 1e-3));
        s.inner.i2c.set(REG_OUTX_L_G, &le(&[1000, -2000, 0]));
        let (x, y, _) = s.gyro().unwrap();
        assert!(near(x, 1000.0 * 8.75 / 1000.0 * DEG_TO_RAD, 1e-4));
        assert!(near(y, -2000.0 * 8.75 / 1000.0 * DEG_TO_RAD, 1e-4));
    }

    #[test]
    fn raw_read_all_temperature_data_ready() {
        let mut s = make();
        s.inner.i2c.set(REG_OUT_TEMP_L, &le(&[512, 1, 2, 3, 4, 5, 6]));
        let (a, g, t) = s.read_all().unwrap();
        assert!(near(t, 27.0, 1e-3));
        assert!(near(g.0, 8.75 / 1000.0 * DEG_TO_RAD, 1e-5));
        assert!(near(a.2, 6.0 * 0.061 / 1000.0 * G, 1e-5));
        assert!(near(s.temperature().unwrap(), 27.0, 1e-3));
        s.inner.i2c.set(REG_OUTX_L_XL, &le(&[16384, -8192, 0]));
        assert_eq!(s.accel_raw().unwrap(), (16384, -8192, 0));
        s.inner.i2c.set(REG_OUTX_L_G, &le(&[1000, -2000, 0]));
        assert_eq!(s.gyro_raw().unwrap(), (1000, -2000, 0));
        s.inner.i2c.set(REG_STATUS, &[0x05]);
        assert_eq!(s.data_ready().unwrap(), (true, false, true));
    }

    #[test]
    fn configure_accel_gyro() {
        let mut s = make();
        s.configure_accel(3, 6, false).unwrap();
        assert_eq!(s.inner.i2c.last(REG_CTRL1_XL), 0x64);
        s.inner.i2c.set(REG_OUTX_L_XL, &le(&[1000, 0, 0]));
        assert!(near(s.accel().unwrap().0, 1000.0 * 0.488 / 1000.0 * G, 1e-3));
        s.configure_accel(1, 4, false).unwrap();
        assert_eq!(s.inner.i2c.last(REG_CTRL1_XL), 0x48);
        s.configure_accel(0, 11, false).unwrap();
        assert_eq!(s.inner.i2c.last(REG_CTRL6_C) & 0x10, 0x10);
        s.configure_accel(0, 4, false).unwrap();
        assert_eq!(s.inner.i2c.last(REG_CTRL6_C) & 0x10, 0);
        s.configure_gyro(0, 3, false).unwrap();
        assert_eq!(s.inner.i2c.last(REG_CTRL2_G), 0x32);
        s.configure_gyro(4, 7, true).unwrap();
        assert_eq!(s.inner.i2c.last(REG_CTRL2_G), 0x7C);
        assert_eq!(s.inner.i2c.last(REG_CTRL7_G) & 0x80, 0x80);
        s.inner.i2c.set(REG_OUTX_L_G, &le(&[100, 0, 0]));
        assert!(near(s.gyro().unwrap().0, 100.0 * 70.0 / 1000.0 * DEG_TO_RAD, 1e-4));
        assert_eq!(s.configure_accel(4, 4, false), Err(Lsm6dslError::InvalidArgument));
        assert_eq!(s.configure_gyro(5, 4, false), Err(Lsm6dslError::InvalidArgument));
    }

    #[test]
    fn filters_sleep_timestamp_offsets() {
        let mut s = make();
        s.configure_accel_filters(true, true, true, 2, false, true).unwrap();
        assert_eq!(s.inner.i2c.last(REG_CTRL1_XL) & 0x03, 0x03);
        assert_eq!(s.inner.i2c.last(REG_CTRL8_XL), 0xC8);
        assert_eq!(s.inner.i2c.last(REG_CTRL10_C) & 0x04, 0x04);
        s.configure_accel_filters(false, false, false, 0, false, false).unwrap();
        assert_eq!(s.inner.i2c.last(REG_CTRL10_C) & 0x04, 0);
        s.configure_gyro_filters(true, 2, true, 3).unwrap();
        assert_eq!(s.inner.i2c.last(REG_CTRL4_C) & 0x02, 0x02);
        assert_eq!(s.inner.i2c.last(REG_CTRL6_C) & 0x03, 0x02);
        assert_eq!(s.inner.i2c.last(REG_CTRL7_G) & 0x70, 0x70);
        s.set_gyro_sleep(true).unwrap();
        assert_eq!(s.inner.i2c.last(REG_CTRL4_C) & 0x40, 0x40);
        s.enable_timestamp(true, true).unwrap();
        assert_eq!(s.inner.i2c.last(REG_CTRL10_C) & 0x20, 0x20);
        assert_eq!(s.inner.i2c.last(REG_WAKE_UP_DUR) & 0x10, 0x10);
        s.inner.i2c.set(REG_TIMESTAMP0, &[1, 2, 3]);
        assert_eq!(s.timestamp().unwrap(), 0x030201);
        s.reset_timestamp().unwrap();
        assert_eq!(s.inner.i2c.last(REG_TIMESTAMP2), 0xAA);
        s.set_accel_offset(G * 0.0625, 0.0, G * 0.0625).unwrap();
        assert_eq!(s.inner.i2c.last(REG_X_OFS_USR), 64);
        assert_eq!(s.inner.i2c.last(REG_X_OFS_USR + 2), 0xC0);
        assert_eq!(s.inner.i2c.last(REG_CTRL6_C) & 0x08, 0);
        s.set_accel_offset(G, 0.0, 0.0).unwrap();
        assert_eq!(s.inner.i2c.last(REG_X_OFS_USR), 64);
        assert_eq!(s.inner.i2c.last(REG_CTRL6_C) & 0x08, 0x08);
    }

    #[test]
    fn fifo() {
        let mut s = make();
        s.inner.i2c.log.clear();
        s.configure_fifo(6, 4, 1, 2, 300, true, true).unwrap();
        assert_eq!(s.inner.i2c.log[0], vec![REG_FIFO_CTRL5, 0x00]);
        assert_eq!(s.inner.i2c.last(REG_FIFO_CTRL1), (300 & 0xFF) as i32);
        assert_eq!(s.inner.i2c.last(REG_FIFO_CTRL2), 0x09);
        assert_eq!(s.inner.i2c.last(REG_FIFO_CTRL3), 0x0A);
        assert_eq!(s.inner.i2c.last(REG_FIFO_CTRL4), 0x88);
        assert_eq!(s.inner.i2c.last(REG_FIFO_CTRL5), 0x26);
        s.inner.i2c.set(REG_FIFO_STATUS1, &[0x03, 0x01, 0x05, 0x01]);
        assert_eq!(s.fifo_count().unwrap(), 0x103);
        assert_eq!(s.fifo_pattern().unwrap(), 0x105);
        s.inner.i2c.set(REG_FIFO_STATUS2, &[0xA0]);
        assert_eq!(s.fifo_status().unwrap(), 0xA0);
        s.inner.i2c.set(REG_FIFO_STATUS1, &[0x02, 0x00]);
        s.inner.i2c.fifo = VecDeque::from(vec![1, 2, 3, 4]);
        let mut buf = [0u8; 8];
        assert_eq!(s.read_fifo(&mut buf).unwrap(), 2);
        assert_eq!(&buf[..4], &[1, 2, 3, 4]);
        s.inner.i2c.set(REG_FIFO_STATUS1, &[0x05, 0x00]);
        let mut one = [0u8; 2];
        assert_eq!(s.read_fifo(&mut one).unwrap(), 1);
        s.inner.i2c.log.clear();
        s.reset_fifo().unwrap();
        assert_eq!(s.inner.i2c.count(REG_FIFO_CTRL5), 2);
        assert_eq!(s.inner.i2c.last(REG_FIFO_CTRL5), 0x26);
        s.configure_fifo(0, 4, 1, 1, 0, false, false).unwrap();
        assert_eq!(s.inner.i2c.last(REG_FIFO_CTRL5), 0x00);
        assert_eq!(s.configure_fifo(2, 4, 1, 1, 0, false, false), Err(Lsm6dslError::InvalidArgument));
    }

    #[test]
    fn embedded_functions() {
        let mut s = make();
        s.configure_wake_up(0.5, 2, false).unwrap();
        assert_eq!(s.inner.i2c.last(REG_WAKE_UP_THS), 16);
        assert_eq!(s.inner.i2c.last(REG_WAKE_UP_DUR) & 0x60, 0x40);
        assert_eq!(s.inner.i2c.last(REG_TAP_CFG) & 0x90, 0x90);
        s.configure_free_fall(300, 35).unwrap();
        assert_eq!(s.inner.i2c.last(REG_FREE_FALL), (((35 & 0x1F) << 3) | 3) as i32);
        assert_eq!(s.inner.i2c.last(REG_WAKE_UP_DUR) & 0x80, 0x80);
        s.configure_tap(1.0, 0x05, 1, 2, 5, true).unwrap();
        assert_eq!(s.inner.i2c.last(REG_TAP_THS_6D) & 0x1F, 16);
        assert_eq!(s.inner.i2c.last(REG_TAP_CFG) & 0x0E, 0x0A);
        assert_eq!(s.inner.i2c.last(REG_INT_DUR2), 0x59);
        assert_eq!(s.inner.i2c.last(REG_WAKE_UP_THS) & 0x80, 0x80);
        s.inner.i2c.set(REG_WAKE_UP_SRC + 1, &[0x3C]);
        assert_eq!(s.tap_status().unwrap(), (2, 1, true));
        s.inner.i2c.set(REG_WAKE_UP_SRC + 1, &[0x21]);
        assert_eq!(s.tap_status().unwrap(), (1, 4, false));
        s.configure_orientation(60, true).unwrap();
        assert_eq!(s.inner.i2c.last(REG_TAP_THS_6D) & 0xE0, 0xC0);
        s.inner.i2c.set(REG_WAKE_UP_SRC + 2, &[0x42]);
        assert_eq!(s.orientation().unwrap(), 0x42);
        s.configure_inactivity(2, 3).unwrap();
        assert_eq!(s.inner.i2c.last(REG_TAP_CFG) & 0x60, 0x40);
        assert_eq!(s.inner.i2c.last(REG_WAKE_UP_DUR) & 0x0F, 3);
        assert_eq!(s.configure_inactivity(4, 0), Err(Lsm6dslError::InvalidArgument));
    }

    #[test]
    fn pedometer_tilt_significant_motion() {
        let mut s = make();
        let mut d = NoopDelay::new();
        s.inner.i2c.log.clear();
        s.configure_pedometer(20, true, 10, 5, &mut d).unwrap();
        assert!(s.inner.i2c.wrote(&[REG_FUNC_CFG_ACCESS, 0x80]));
        assert!(s.inner.i2c.wrote(&[BANKA_PEDO_THS, 0x94]));
        assert!(s.inner.i2c.wrote(&[BANKA_PEDO_DEB, 0x55]));
        assert_eq!(s.inner.i2c.last(REG_FUNC_CFG_ACCESS), 0);
        assert_eq!(s.inner.i2c.log[0][1] & 0xF0, 0);
        s.enable_pedometer(true).unwrap();
        assert_eq!(s.inner.i2c.last(REG_CTRL10_C) & 0x14, 0x14);
        s.enable_tilt(true).unwrap();
        assert_eq!(s.inner.i2c.last(REG_CTRL10_C) & 0x0C, 0x0C);
        s.enable_pedometer(false).unwrap();
        assert_eq!(s.inner.i2c.last(REG_CTRL10_C) & 0x04, 0x04);
        s.enable_tilt(false).unwrap();
        assert_eq!(s.inner.i2c.last(REG_CTRL10_C) & 0x04, 0);
        s.inner.i2c.log.clear();
        s.configure_significant_motion(10, &mut d).unwrap();
        assert!(s.inner.i2c.wrote(&[BANKA_SM_THS, 0x0A]));
        s.enable_significant_motion(true).unwrap();
        assert_eq!(s.inner.i2c.last(REG_CTRL10_C) & 0x05, 0x05);
        s.inner.i2c.set(REG_STEP_COUNTER, &[0x34, 0x12]);
        assert_eq!(s.step_count().unwrap(), 0x1234);
        s.inner.i2c.log.clear();
        s.reset_step_count().unwrap();
        assert_eq!(s.inner.i2c.count(REG_CTRL10_C), 2);
        assert_eq!(s.inner.i2c.last(REG_CTRL10_C) & 0x02, 0);
    }

    #[test]
    fn self_tests() {
        let mut s = make();
        let mut d = NoopDelay::new();
        let (ok, v) = s.self_test_accel(&mut d).unwrap();
        assert!(ok);
        assert!(near(v[0], 3278.0 * 0.061 / 1000.0 * G, 0.01));
        let (ok, _) = s.self_test_gyro(&mut d).unwrap();
        assert!(ok);
        s.inner.i2c.st_shift = false;
        let (ok, _) = s.self_test_accel(&mut d).unwrap();
        assert!(!ok);
        assert_eq!(s.inner.i2c.last(REG_CTRL5_C), 0);
        assert_eq!(s.inner.i2c.last(REG_CTRL1_XL), 0x40);
    }

    #[test]
    fn interrupts() {
        let mut s = make();
        s.inner.i2c.log.clear();
        s.enable_interrupt(SOURCE_DATA_READY_XL, 1).unwrap();
        assert_eq!(s.inner.i2c.last(REG_INT1_CTRL), 0x01);
        s.enable_interrupt(SOURCE_FIFO_THRESHOLD, 2).unwrap();
        assert_eq!(s.inner.i2c.last(REG_INT2_CTRL), 0x08);
        s.enable_interrupt(SOURCE_SINGLE_TAP, 1).unwrap();
        assert_eq!(s.inner.i2c.last(REG_MD1_CFG), 0x40);
        s.enable_interrupt(SOURCE_STEP_DETECTED, 1).unwrap();
        assert_eq!(s.inner.i2c.last(REG_INT1_CTRL), 0x81);
        assert_eq!(s.enable_interrupt(SOURCE_STEP_DETECTED, 2), Err(Lsm6dslError::InvalidArgument));
        assert_eq!(s.enable_interrupt(0x0003, 1), Err(Lsm6dslError::InvalidArgument));
        s.disable_interrupt(SOURCE_SINGLE_TAP, 1).unwrap();
        assert_eq!(s.inner.i2c.last(REG_MD1_CFG), 0x00);
        assert_eq!(s.inner.i2c.last(REG_TAP_CFG) & 0x80, 0);
        s.configure_interrupt_pins(true, true, true, true, true).unwrap();
        assert_eq!(s.inner.i2c.last(REG_CTRL3_C) & 0x30, 0x30);
        assert_eq!(s.inner.i2c.last(REG_TAP_CFG) & 0x01, 0x01);
        assert_eq!(s.inner.i2c.last(REG_DRDY_PULSE), 0x80);
        assert_eq!(s.inner.i2c.last(REG_CTRL4_C) & 0x20, 0x20);
        s.inner.i2c.set(REG_WAKE_UP_SRC, &[0x28, 0x20, 0x40, 0x07]);
        s.inner.i2c.set(REG_FIFO_STATUS2, &[0xE0]);
        s.inner.i2c.set(REG_FUNC_SRC1, &[0x78]);
        let expect = SOURCE_DATA_READY_XL | SOURCE_DATA_READY_G | SOURCE_DATA_READY_TEMP
            | SOURCE_FIFO_THRESHOLD | SOURCE_FIFO_OVERRUN | SOURCE_FIFO_FULL | SOURCE_WAKE_UP
            | SOURCE_FREE_FALL | SOURCE_SINGLE_TAP | SOURCE_ORIENTATION | SOURCE_TILT
            | SOURCE_STEP_DETECTED | SOURCE_SIGNIFICANT_MOTION | SOURCE_STEP_OVERFLOW;
        assert_eq!(s.poll_interrupt().unwrap(), expect);
    }

    #[test]
    fn reset_restores_state() {
        let mut s = make();
        let mut d = NoopDelay::new();
        s.configure_accel(3, 6, false).unwrap();
        s.inner.i2c.log.clear();
        s.reset(&mut d).unwrap();
        assert_eq!(s.inner.i2c.log[0], vec![REG_CTRL3_C, 0x01]);
        s.inner.i2c.set(REG_OUTX_L_XL, &le(&[16384, 0, 0]));
        s.inner.i2c.set(REG_OUTX_L_XL, &le(&[16384, 0, 0]));
        assert!(near(s.accel().unwrap().0, 16384.0 * 0.061 / 1000.0 * G, 1e-3));
    }
}
