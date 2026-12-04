//! MAG3110 — 3-axis magnetometer (Freescale / NXP Xtrinsic).
//!
//! ±1000 µT full scale, 16-bit signed output at 0.10 µT/LSB, 80 Hz … 0.08 Hz output data rate
//! with 16–128× oversampling, user offset registers, an 8-bit die temperature and a data-ready
//! output (INT1, active high). I²C address `0x0E` (the FXMS3110CD variant uses `0x0F`). Data
//! bursts start at `OUT_X_MSB` (`0x01`), big-endian X, Y, Z.
//!
//! [`Mag3110Minimal::init`] checks `WHO_AM_I` (`0xC4`), enables the automatic magnetic sensor
//! resets (`CTRL_REG2` = `0x80`) and starts continuous measurements at 80 Hz with OSR 16
//! (`CTRL_REG1` = `0x01`). The `Full` driver exposes [`Mag3110Full::poll_interrupt`] for the
//! INT1 data-ready line: the caller wires it into an ISR or a polling loop and reads the data
//! with [`Mag3110Minimal::read_field`].

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

use crate::connection::register;

/// Default 7-bit I²C address (the FXMS3110CD variant uses `0x0F`).
pub const ADDRESS: u8 = 0x0E;

const REG_DR_STATUS: u8 = 0x00;
const REG_OUT_X_MSB: u8 = 0x01;
const REG_WHO_AM_I: u8 = 0x07;
const REG_OFF_X_MSB: u8 = 0x09;
const REG_DIE_TEMP: u8 = 0x0F;
const REG_CTRL_REG1: u8 = 0x10;
const REG_CTRL_REG2: u8 = 0x11;

const WHO_AM_I_VALUE: u8 = 0xC4;
const CTRL1_AC: u8 = 0x01;
const CTRL1_TM: u8 = 0x02;
const CTRL1_FR: u8 = 0x04;
const CTRL1_DEFAULT: u8 = 0x01; // 80 Hz, OSR 16, active
const CTRL2_AUTO_MRST_EN: u8 = 0x80;
const CTRL2_RAW: u8 = 0x20;
const CTRL2_MAG_RST: u8 = 0x10;
const DR_ZYXDR: u8 = 0x08;

const UT_PER_COUNT: f32 = 0.1;
const TIMEOUT_MS: u32 = 100;
const OFFSET_LIMIT: i32 = 10000;

/// Driver error.
#[derive(Debug, PartialEq, Eq)]
pub enum Error<E> {
    /// I²C transfer failed.
    Bus(E),
    /// `WHO_AM_I` is not `0xC4`.
    Id,
    /// `ZYXDR` (or `Mag_RST` clearing) timed out.
    Timeout,
    /// Argument out of range.
    InvalidArgument,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

fn to_ut(raw: [i16; 3]) -> (f32, f32, f32) {
    (raw[0] as f32 * UT_PER_COUNT, raw[1] as f32 * UT_PER_COUNT, raw[2] as f32 * UT_PER_COUNT)
}

fn odr_of(dr: u8, os: u8) -> f32 {
    80.0 / (1u32 << (dr + os)) as f32
}

/// MAG3110 minimal driver: the magnetic field in µT with one call.
///
/// Default behaviour (baked into Minimal): ACTIVE at 80 Hz with 16× oversampling, automatic
/// magnetic sensor resets, user offsets applied (`RAW` = 0, offsets 0), full 16-bit reads.
pub struct Mag3110Minimal<I2C, D> {
    i2c: I2C,
    delay: D,
    addr: u8,
    fast: bool,
    raw_mode: bool,
    timeout_ms: u32,
}

impl<I2C: I2c, D: DelayNs> Mag3110Minimal<I2C, D> {
    /// Create a new `Mag3110Minimal`; the constructor does no bus access.
    ///
    /// # Arguments
    /// * `i2c`   — Configured I²C bus implementing [`embedded_hal::i2c::I2c`] (≤ 400 kHz).
    /// * `delay` — Delay provider for the data-ready wait.
    /// * `addr`  — 7-bit device address ([`ADDRESS`], `0x0F` for the FXMS3110CD).
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { i2c, delay, addr, fast: false, raw_mode: false, timeout_ms: TIMEOUT_MS }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        (self.i2c, self.delay)
    }

    fn read_reg(&mut self, reg: u8, buf: &mut [u8]) -> Result<(), Error<I2C::Error>> {
        register::read_register(&mut self.i2c, self.addr, reg.into(), 1, buf)?;
        Ok(())
    }

    fn read8(&mut self, reg: u8) -> Result<u8, Error<I2C::Error>> {
        let mut b = [0u8; 1];
        self.read_reg(reg, &mut b)?;
        Ok(b[0])
    }

    fn write_reg(&mut self, reg: u8, data: &[u8]) -> Result<(), Error<I2C::Error>> {
        register::write_register(&mut self.i2c, self.addr, reg.into(), 1, data)?;
        Ok(())
    }

    /// Check `WHO_AM_I` (`0xC4`), write `CTRL_REG2` = `0x80` and, through STANDBY,
    /// `CTRL_REG1` = `0x01` (80 Hz, OSR 16, active).
    pub fn init(&mut self) -> Result<(), Error<I2C::Error>> {
        if self.read8(REG_WHO_AM_I)? != WHO_AM_I_VALUE {
            return Err(Error::Id);
        }
        self.write_reg(REG_CTRL_REG2, &[CTRL2_AUTO_MRST_EN])?;
        let c = self.read8(REG_CTRL_REG1)?;
        self.write_reg(REG_CTRL_REG1, &[c & !CTRL1_AC])?;
        self.fast = false;
        self.raw_mode = false;
        self.timeout_ms = TIMEOUT_MS;
        self.write_reg(REG_CTRL_REG1, &[CTRL1_DEFAULT])
    }

    fn wait_ready(&mut self) -> Result<(), Error<I2C::Error>> {
        let mut waited = 0;
        loop {
            if self.read8(REG_DR_STATUS)? & DR_ZYXDR != 0 {
                return Ok(());
            }
            if waited >= self.timeout_ms {
                return Err(Error::Timeout);
            }
            self.delay.delay_ms(1);
            waited += 1;
        }
    }

    /// Burst-read the data registers from `OUT_X_MSB` (clears `ZYXDR`).
    fn read_data(&mut self) -> Result<[i16; 3], Error<I2C::Error>> {
        if self.fast {
            let mut d = [0u8; 3];
            self.read_reg(REG_OUT_X_MSB, &mut d)?;
            return Ok([(d[0] as i8 as i16) * 256, (d[1] as i8 as i16) * 256, (d[2] as i8 as i16) * 256]);
        }
        let mut d = [0u8; 6];
        self.read_reg(REG_OUT_X_MSB, &mut d)?;
        Ok([
            i16::from_be_bytes([d[0], d[1]]),
            i16::from_be_bytes([d[2], d[3]]),
            i16::from_be_bytes([d[4], d[5]]),
        ])
    }

    fn read_raw_arr(&mut self) -> Result<[i16; 3], Error<I2C::Error>> {
        self.wait_ready()?;
        self.read_data()
    }

    /// Wait for new data and return the signed counts (0.10 µT each).
    ///
    /// Fails with [`Error::Timeout`] when `ZYXDR` is not set in time (100 ms at 80 Hz).
    pub fn read_raw(&mut self) -> Result<(i16, i16, i16), Error<I2C::Error>> {
        let r = self.read_raw_arr()?;
        Ok((r[0], r[1], r[2]))
    }

    /// Wait for new data and return `(x, y, z)` in µT.
    ///
    /// Fails with [`Error::Timeout`] when `ZYXDR` is not set in time (100 ms at 80 Hz).
    pub fn read_field(&mut self) -> Result<(f32, f32, f32), Error<I2C::Error>> {
        Ok(to_ut(self.read_raw_arr()?))
    }
}

/// MAG3110 full driver: data rate, standby/active, triggered measurement, fast read, raw mode,
/// user offsets, die temperature, sensor reset, heading and the INT1 data-ready flag.
///
/// Extends [`Mag3110Minimal`].
pub struct Mag3110Full<I2C, D> {
    inner: Mag3110Minimal<I2C, D>,
}

impl<I2C: I2c, D: DelayNs> Mag3110Full<I2C, D> {
    /// Create a new `Mag3110Full`; the constructor does no bus access.
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { inner: Mag3110Minimal::new(i2c, delay, addr) }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }

    /// See [`Mag3110Minimal::init`].
    pub fn init(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.init()
    }

    /// See [`Mag3110Minimal::read_field`].
    pub fn read_field(&mut self) -> Result<(f32, f32, f32), Error<I2C::Error>> {
        self.inner.read_field()
    }

    /// See [`Mag3110Minimal::read_raw`].
    pub fn read_raw(&mut self) -> Result<(i16, i16, i16), Error<I2C::Error>> {
        self.inner.read_raw()
    }

    fn write_ctrl1(&mut self, value: u8) -> Result<(), Error<I2C::Error>> {
        let c = self.inner.read8(REG_CTRL_REG1)?;
        if c & CTRL1_AC != 0 {
            self.inner.write_reg(REG_CTRL_REG1, &[c & !CTRL1_AC])?;
        }
        self.inner.write_reg(REG_CTRL_REG1, &[value])
    }

    fn write_ctrl2(&mut self, extra: u8) -> Result<(), Error<I2C::Error>> {
        let raw = if self.inner.raw_mode { CTRL2_RAW } else { 0 };
        self.inner.write_reg(REG_CTRL_REG2, &[CTRL2_AUTO_MRST_EN | raw | extra])
    }

    /// Select the `DR` code whose ODR (`80 / 2^(DR + OS)` Hz) is nearest to `odr_hz` for the
    /// given oversampling ratio (16, 32, 64 or 128). The chip passes through STANDBY and its
    /// mode is restored. Invalid arguments fail with [`Error::InvalidArgument`].
    pub fn set_rate(&mut self, odr_hz: f32, oversampling: u8) -> Result<(), Error<I2C::Error>> {
        let os = match oversampling {
            16 => 0,
            32 => 1,
            64 => 2,
            128 => 3,
            _ => return Err(Error::InvalidArgument),
        };
        if !(odr_hz > 0.0) {
            return Err(Error::InvalidArgument);
        }
        let mut best = 0u8;
        for dr in 1..8u8 {
            if libm::fabsf(odr_of(dr, os) - odr_hz) < libm::fabsf(odr_of(best, os) - odr_hz) {
                best = dr;
            }
        }
        let c = self.inner.read8(REG_CTRL_REG1)?;
        self.write_ctrl1((best << 5) | (os << 3) | (c & (CTRL1_FR | CTRL1_AC)))?;
        let t = (2000.0 / odr_of(best, os)) as u32;
        self.inner.timeout_ms = if t > TIMEOUT_MS { t } else { TIMEOUT_MS };
        Ok(())
    }

    /// Read `(odr_hz, oversampling)` from `CTRL_REG1`.
    pub fn get_rate(&mut self) -> Result<(f32, u8), Error<I2C::Error>> {
        let c = self.inner.read8(REG_CTRL_REG1)?;
        let os = (c >> 3) & 0x03;
        Ok((odr_of(c >> 5, os), 16u8 << os))
    }

    /// Enter STANDBY (`AC` ← 0).
    pub fn standby(&mut self) -> Result<(), Error<I2C::Error>> {
        let c = self.inner.read8(REG_CTRL_REG1)?;
        self.inner.write_reg(REG_CTRL_REG1, &[c & !(CTRL1_AC | CTRL1_TM)])
    }

    /// Enter ACTIVE: continuous measurements at the programmed ODR (`AC` ← 1).
    pub fn active(&mut self) -> Result<(), Error<I2C::Error>> {
        let c = self.inner.read8(REG_CTRL_REG1)?;
        self.inner.write_reg(REG_CTRL_REG1, &[(c & !CTRL1_TM) | CTRL1_AC])
    }

    /// Triggered single measurement from STANDBY (`TM` ← 1); returns `(x, y, z)` in µT and the
    /// chip stays in STANDBY.
    pub fn trigger(&mut self) -> Result<(f32, f32, f32), Error<I2C::Error>> {
        self.standby()?;
        self.inner.read_data()?; // clear a stale ZYXDR
        let c = self.inner.read8(REG_CTRL_REG1)?;
        self.inner.write_reg(REG_CTRL_REG1, &[(c & !CTRL1_AC) | CTRL1_TM])?;
        self.inner.read_field()
    }

    /// Enable or disable Fast Read (`FR`): only the MSB registers are read, so the resolution is
    /// 256 counts (25.6 µT). The chip passes through STANDBY and its mode is restored.
    pub fn set_fast_read(&mut self, on: bool) -> Result<(), Error<I2C::Error>> {
        let mut c = self.inner.read8(REG_CTRL_REG1)? & !(CTRL1_TM | CTRL1_FR);
        if on {
            c |= CTRL1_FR;
        }
        self.write_ctrl1(c)?;
        self.inner.fast = on;
        Ok(())
    }

    /// Select raw data (`true`: no user offset; the factory calibration stays applied) or
    /// offset-corrected data (`RAW` bit).
    pub fn set_raw_mode(&mut self, raw: bool) -> Result<(), Error<I2C::Error>> {
        self.inner.raw_mode = raw;
        self.write_ctrl2(0)
    }

    fn write_offsets(&mut self, off: [i32; 3]) -> Result<(), Error<I2C::Error>> {
        let mut d = [0u8; 6];
        for i in 0..3 {
            if off[i] < -OFFSET_LIMIT || off[i] > OFFSET_LIMIT {
                return Err(Error::InvalidArgument);
            }
            let w = ((off[i] as i16) << 1) as u16;
            d[2 * i..2 * i + 2].copy_from_slice(&w.to_be_bytes());
        }
        self.inner.write_reg(REG_OFF_X_MSB, &d)
    }

    /// Write the user offset registers in counts (±10000; applied when `RAW` = 0).
    pub fn set_offsets(&mut self, x: i16, y: i16, z: i16) -> Result<(), Error<I2C::Error>> {
        self.write_offsets([x as i32, y as i32, z as i32])
    }

    /// Read the user offset registers: `(x, y, z)` in counts.
    pub fn get_offsets(&mut self) -> Result<(i16, i16, i16), Error<I2C::Error>> {
        let mut d = [0u8; 6];
        self.inner.read_reg(REG_OFF_X_MSB, &mut d)?;
        let o = |i: usize| i16::from_be_bytes([d[i], d[i + 1]]) >> 1;
        Ok((o(0), o(2), o(4)))
    }

    /// Hard-iron calibration: rotate the board through all orientations while it samples
    /// `samples` raw readings (`RAW` = 1); `(max + min) / 2` per axis is stored in the offset
    /// registers, the previous `RAW` setting restored and the offsets returned.
    pub fn calibrate_offsets(&mut self, samples: u16) -> Result<(i16, i16, i16), Error<I2C::Error>> {
        if samples == 0 {
            return Err(Error::InvalidArgument);
        }
        let was_raw = self.inner.raw_mode;
        self.set_raw_mode(true)?;
        let mut lo = [i32::from(i16::MAX); 3];
        let mut hi = [i32::from(i16::MIN); 3];
        let mut result = Ok(());
        for _ in 0..samples {
            match self.inner.read_raw_arr() {
                Ok(r) => {
                    for i in 0..3 {
                        lo[i] = lo[i].min(r[i] as i32);
                        hi[i] = hi[i].max(r[i] as i32);
                    }
                }
                Err(e) => {
                    result = Err(e);
                    break;
                }
            }
        }
        let restored = self.set_raw_mode(was_raw);
        result?;
        restored?;
        let mut off = [0i32; 3];
        for i in 0..3 {
            off[i] = ((lo[i] + hi[i]) / 2).clamp(-OFFSET_LIMIT, OFFSET_LIMIT);
        }
        self.write_offsets(off)?;
        Ok((off[0] as i16, off[1] as i16, off[2] as i16))
    }

    /// Die temperature in °C (1 °C/LSB, offset not trimmed).
    pub fn read_temperature(&mut self) -> Result<f32, Error<I2C::Error>> {
        Ok(self.inner.read8(REG_DIE_TEMP)? as i8 as f32)
    }

    /// Read `DR_STATUS` (`ZYXOW` … `XDR` flags).
    pub fn read_status(&mut self) -> Result<u8, Error<I2C::Error>> {
        self.inner.read8(REG_DR_STATUS)
    }

    /// One-shot magnetic sensor reset (`Mag_RST`); waits until it self-clears (100 ms timeout).
    pub fn sensor_reset(&mut self) -> Result<(), Error<I2C::Error>> {
        self.write_ctrl2(CTRL2_MAG_RST)?;
        let mut waited = 0;
        loop {
            if self.inner.read8(REG_CTRL_REG2)? & CTRL2_MAG_RST == 0 {
                return Ok(());
            }
            if waited >= TIMEOUT_MS {
                return Err(Error::Timeout);
            }
            self.inner.delay.delay_ms(1);
            waited += 1;
        }
    }

    /// Read the device ID (`WHO_AM_I`, `0xC4`).
    pub fn who_am_i(&mut self) -> Result<u8, Error<I2C::Error>> {
        self.inner.read8(REG_WHO_AM_I)
    }

    /// Compass heading in degrees (0–360) from `atan2(y, x)` of a fresh reading; the board must
    /// be level (no tilt compensation).
    pub fn heading(&mut self) -> Result<f32, Error<I2C::Error>> {
        let (x, y, _) = self.read_field()?;
        let h = libm::atan2f(y, x) * 180.0 / core::f32::consts::PI + 360.0;
        Ok(libm::fmodf(h, 360.0))
    }

    /// Report whether `ZYXDR` is set (reads `DR_STATUS` only; does not clear INT1).
    pub fn poll_interrupt(&mut self) -> Result<bool, Error<I2C::Error>> {
        Ok(self.inner.read8(REG_DR_STATUS)? & DR_ZYXDR != 0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as T};
    use std::vec;
    use std::vec::Vec as StdVec;

    const A: u8 = ADDRESS;

    fn seq(parts: &[&[T]]) -> StdVec<T> {
        parts.iter().flat_map(|p| p.iter().cloned()).collect()
    }

    fn rd(reg: u8, data: &[u8]) -> T {
        T::write_read(A, vec![reg], data.to_vec())
    }

    fn wr(reg: u8, data: &[u8]) -> T {
        let mut v = vec![reg];
        v.extend_from_slice(data);
        T::write(A, v)
    }

    fn init_tx() -> StdVec<T> {
        vec![rd(0x07, &[0xC4]), wr(0x11, &[0x80]), rd(0x10, &[0x00]), wr(0x10, &[0x00]), wr(0x10, &[0x01])]
    }

    fn data(x: i16, y: i16, z: i16) -> [u8; 6] {
        let (x, y, z) = (x.to_be_bytes(), y.to_be_bytes(), z.to_be_bytes());
        [x[0], x[1], y[0], y[1], z[0], z[1]]
    }

    /// One reading returning `d` (ZYXDR already set).
    fn reading(d: [u8; 6]) -> StdVec<T> {
        vec![rd(0x00, &[0x08]), rd(0x01, &d)]
    }

    fn close(a: f32, b: f32) -> bool {
        (a - b).abs() < 1e-3
    }

    #[test]
    fn minimal_init_and_read_converts() {
        let t = seq(&[&init_tx(), &reading(data(4660, -1000, 10000)), &reading(data(32767, -32768, -1))]);
        let mut m = Mag3110Minimal::new(I2cMock::new(&t), NoopDelay, A);
        m.init().unwrap();
        let (x, y, z) = m.read_field().unwrap();
        assert!(close(x, 466.0) && close(y, -100.0) && close(z, 1000.0));
        assert_eq!(m.read_raw().unwrap(), (32767, -32768, -1));
        m.release().0.done();
    }

    #[test]
    fn wrong_who_am_i_is_rejected() {
        let t = [rd(0x07, &[0x48])];
        let mut m = Mag3110Minimal::new(I2cMock::new(&t), NoopDelay, A);
        assert_eq!(m.init(), Err(Error::Id));
        m.release().0.done();
    }

    #[test]
    fn zyxdr_timeout() {
        let t: StdVec<T> = (0..=TIMEOUT_MS).map(|_| rd(0x00, &[0x07])).collect();
        let mut m = Mag3110Minimal::new(I2cMock::new(&t), NoopDelay, A);
        assert_eq!(m.read_field(), Err(Error::Timeout));
        m.release().0.done();
    }

    #[test]
    fn rate_selection() {
        let t = seq(&[
            &init_tx(),
            // set_rate(0.63, 32): read, then standby + write 0xC9
            &[rd(0x10, &[0x01]), rd(0x10, &[0x01]), wr(0x10, &[0x00]), wr(0x10, &[0xC9])],
            &[rd(0x10, &[0xC9])],
            // set_rate(5, 128) from standby: DR 1, OS 3
            &[rd(0x10, &[0x00]), rd(0x10, &[0x00]), wr(0x10, &[(1 << 5) | (3 << 3)])],
        ]);
        let mut f = Mag3110Full::new(I2cMock::new(&t), NoopDelay, A);
        f.init().unwrap();
        f.set_rate(0.63, 32).unwrap();
        assert!(f.inner.timeout_ms >= 3200);
        let (odr, osr) = f.get_rate().unwrap();
        assert!(close(odr, 0.625) && osr == 32);
        f.set_rate(5.0, 128).unwrap();
        assert_eq!(f.set_rate(10.0, 48), Err(Error::InvalidArgument));
        assert_eq!(f.set_rate(0.0, 16), Err(Error::InvalidArgument));
        f.release().0.done();
    }

    #[test]
    fn modes_trigger_fast_read_raw() {
        let t = seq(&[
            &init_tx(),
            &[rd(0x10, &[0x01]), wr(0x10, &[0x00])],                 // standby
            &[rd(0x10, &[0x00]), wr(0x10, &[0x01])],                 // active
            // trigger: standby, clear, TM, reading
            &[rd(0x10, &[0x01]), wr(0x10, &[0x00]), rd(0x01, &[0; 6]), rd(0x10, &[0x00]), wr(0x10, &[0x02])],
            &reading(data(100, 200, 300)),
            // fast read on: read, standby, write 0x05
            &[rd(0x10, &[0x01]), rd(0x10, &[0x01]), wr(0x10, &[0x00]), wr(0x10, &[0x05])],
            &[rd(0x00, &[0x08]), rd(0x01, &[0x12, 0xFE, 0x7F])],
            // raw mode on / off
            &[wr(0x11, &[0xA0]), wr(0x11, &[0x80])],
        ]);
        let mut f = Mag3110Full::new(I2cMock::new(&t), NoopDelay, A);
        f.init().unwrap();
        f.standby().unwrap();
        f.active().unwrap();
        let (x, y, z) = f.trigger().unwrap();
        assert!(close(x, 10.0) && close(y, 20.0) && close(z, 30.0));
        f.set_fast_read(true).unwrap();
        assert_eq!(f.read_raw().unwrap(), (0x12 * 256, -2 * 256, 0x7F * 256));
        f.set_raw_mode(true).unwrap();
        f.set_raw_mode(false).unwrap();
        f.release().0.done();
    }

    #[test]
    fn offsets_and_calibration() {
        let t = seq(&[
            &init_tx(),
            &[wr(0x09, &[0x07, 0xD0, 0xFF, 0xFE, 0xB1, 0xE0])],
            &[rd(0x09, &[0x07, 0xD0, 0xFF, 0xFE, 0xB1, 0xE0])],
            &[wr(0x11, &[0xA0])],
            &reading(data(100, -50, 0)),
            &reading(data(300, 50, 21)),
            &[wr(0x11, &[0x80])],
            &[wr(0x09, &[0x01, 0x90, 0x00, 0x00, 0x00, 0x14])],
        ]);
        let mut f = Mag3110Full::new(I2cMock::new(&t), NoopDelay, A);
        f.init().unwrap();
        f.set_offsets(1000, -1, -10000).unwrap();
        assert_eq!(f.get_offsets().unwrap(), (1000, -1, -10000));
        assert_eq!(f.set_offsets(10001, 0, 0), Err(Error::InvalidArgument));
        assert_eq!(f.calibrate_offsets(2).unwrap(), (200, 0, 10));
        assert_eq!(f.calibrate_offsets(0), Err(Error::InvalidArgument));
        f.release().0.done();
    }

    #[test]
    fn status_temperature_reset_heading() {
        let mut stuck: StdVec<T> = vec![wr(0x11, &[0x90])];
        stuck.extend((0..=TIMEOUT_MS).map(|_| rd(0x11, &[0x10])));
        let t = seq(&[
            &init_tx(),
            &[rd(0x07, &[0xC4]), rd(0x0F, &[0xF6]), rd(0x00, &[0x88]), rd(0x00, &[0x88]), rd(0x00, &[0x07])],
            &[wr(0x11, &[0x90]), rd(0x11, &[0x10]), rd(0x11, &[0x00])],
            &stuck,
            &reading(data(100, 0, 0)),
            &reading(data(0, 100, 0)),
            &reading(data(-100, 0, 0)),
            &reading(data(0, -100, 0)),
        ]);
        let mut f = Mag3110Full::new(I2cMock::new(&t), NoopDelay, A);
        f.init().unwrap();
        assert_eq!(f.who_am_i().unwrap(), 0xC4);
        assert_eq!(f.read_temperature().unwrap(), -10.0);
        assert_eq!(f.read_status().unwrap(), 0x88);
        assert!(f.poll_interrupt().unwrap());
        assert!(!f.poll_interrupt().unwrap());
        f.sensor_reset().unwrap();
        assert_eq!(f.sensor_reset(), Err(Error::Timeout));
        for want in [0.0, 90.0, 180.0, 270.0] {
            assert!(close(f.heading().unwrap(), want));
        }
        f.release().0.done();
    }
}
