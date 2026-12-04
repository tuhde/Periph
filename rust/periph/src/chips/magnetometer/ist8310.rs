//! IST8310 — 3-axis AMR magnetometer (iSentek).
//!
//! 16-bit output at 3.3 LSB/µT (0.3 µT/LSB), ±1600 µT on X/Y and ±2500 µT on Z, on-chip
//! set/reset, 1–200 Hz output data rate. I²C addresses `0x0C`–`0x0F` (CAD0/CAD1; floating pins
//! give `0x0E`). The register map comes from open-source drivers (the public datasheet has none)
//! and is unverified on hardware.
//!
//! [`Ist8310Minimal::init`] checks WAI (`0x10`) and applies 16-sample averaging
//! (`AVGCNTL` = `0x24`) and the normal pulse duration (`PDCNTL` = `0xC0`). Every read starts a
//! single measurement. [`Ist8310Full::reset_pin`] takes the RSTN pin per call, so the driver
//! does not own it.

use embedded_hal::delay::DelayNs;
use embedded_hal::digital::OutputPin;
use embedded_hal::i2c::I2c;

use crate::connection::register;

/// Default 7-bit I²C address (CAD0/CAD1 floating).
pub const ADDRESS: u8 = 0x0E;

const REG_WAI: u8 = 0x00;
const REG_STAT1: u8 = 0x02;
const REG_DATAX_L: u8 = 0x03;
const REG_CNTL1: u8 = 0x0A;
const REG_CNTL2: u8 = 0x0B;
const REG_AVGCNTL: u8 = 0x41;
const REG_PDCNTL: u8 = 0x42;

const WAI_VALUE: u8 = 0x10;
const CNTL1_SINGLE: u8 = 0x01;
const CNTL2_SRST: u8 = 0x01;
const AVGCNTL_DEFAULT: u8 = 0x24;
const PDCNTL_NORMAL: u8 = 0xC0;
const STAT1_DRDY: u8 = 0x01;
const STAT1_DOR: u8 = 0x02;

const LSB_PER_UT: f32 = 3.3;
const TIMEOUT_MS: u32 = 50;
const RESET_MS: u32 = 50;

/// Driver error.
#[derive(Debug, PartialEq, Eq)]
pub enum Error<E> {
    /// I²C transfer failed.
    Bus(E),
    /// WAI is not `0x10`.
    Id,
    /// DRDY not set within 50 ms.
    Timeout,
    /// Argument out of range.
    InvalidArgument,
    /// Driving the RSTN pin failed.
    Pin,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

fn avg_code(samples: u8) -> Option<u8> {
    match samples {
        1 => Some(0),
        2 => Some(1),
        4 => Some(2),
        8 => Some(3),
        16 => Some(4),
        _ => None,
    }
}

fn to_ut(raw: [i16; 3]) -> (f32, f32, f32) {
    (raw[0] as f32 / LSB_PER_UT, raw[1] as f32 / LSB_PER_UT, raw[2] as f32 / LSB_PER_UT)
}

/// IST8310 minimal driver: the magnetic field in µT with one call.
///
/// Default behaviour (baked into Minimal): single-measurement mode on every call, 16-sample
/// averaging, normal pulse duration.
pub struct Ist8310Minimal<I2C, D> {
    i2c: I2C,
    delay: D,
    addr: u8,
    elapsed_ms: u32,
}

impl<I2C: I2c, D: DelayNs> Ist8310Minimal<I2C, D> {
    /// Create a new `Ist8310Minimal`; the constructor does no bus access.
    ///
    /// # Arguments
    /// * `i2c`   — Configured I²C bus implementing [`embedded_hal::i2c::I2c`] (≤ 400 kHz).
    /// * `delay` — Delay provider for the measurement wait.
    /// * `addr`  — 7-bit device address (`0x0C`–`0x0F`, [`ADDRESS`]).
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { i2c, delay, addr, elapsed_ms: 0 }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        (self.i2c, self.delay)
    }

    fn wait_ms(&mut self, ms: u32) {
        self.elapsed_ms = self.elapsed_ms.wrapping_add(ms);
        self.delay.delay_ms(ms);
    }

    fn read_reg(&mut self, reg: u8, buf: &mut [u8]) -> Result<(), Error<I2C::Error>> {
        register::read_register(&mut self.i2c, self.addr, reg.into(), 1, buf)?;
        Ok(())
    }

    fn write_reg(&mut self, reg: u8, value: u8) -> Result<(), Error<I2C::Error>> {
        register::write_register(&mut self.i2c, self.addr, reg.into(), 1, &[value])?;
        Ok(())
    }

    fn apply_defaults(&mut self) -> Result<(), Error<I2C::Error>> {
        self.write_reg(REG_AVGCNTL, AVGCNTL_DEFAULT)?;
        self.write_reg(REG_PDCNTL, PDCNTL_NORMAL)
    }

    /// Check WAI (`0x10`) and apply the `AVGCNTL` / `PDCNTL` defaults.
    pub fn init(&mut self) -> Result<(), Error<I2C::Error>> {
        let mut wai = [0u8; 1];
        self.read_reg(REG_WAI, &mut wai)?;
        if wai[0] != WAI_VALUE {
            return Err(Error::Id);
        }
        self.apply_defaults()
    }

    fn measure_raw(&mut self) -> Result<[i16; 3], Error<I2C::Error>> {
        self.write_reg(REG_CNTL1, CNTL1_SINGLE)?;
        let mut waited = 0;
        loop {
            let mut stat1 = [0u8; 1];
            self.read_reg(REG_STAT1, &mut stat1)?;
            if stat1[0] & STAT1_DRDY != 0 {
                break;
            }
            if waited >= TIMEOUT_MS {
                return Err(Error::Timeout);
            }
            self.wait_ms(1);
            waited += 1;
        }
        let mut d = [0u8; 6];
        self.read_reg(REG_DATAX_L, &mut d)?;
        Ok([
            i16::from_le_bytes([d[0], d[1]]),
            i16::from_le_bytes([d[2], d[3]]),
            i16::from_le_bytes([d[4], d[5]]),
        ])
    }

    /// Measure the magnetic field (single measurement).
    ///
    /// Returns `(x, y, z)` in µT. Fails with [`Error::Timeout`] when DRDY is not set within 50 ms.
    pub fn read_field(&mut self) -> Result<(f32, f32, f32), Error<I2C::Error>> {
        let raw = self.measure_raw()?;
        Ok(to_ut(raw))
    }
}

/// IST8310 full driver: raw data, status flags, averaging, software and hardware reset,
/// hard-iron offset and heading.
///
/// Extends [`Ist8310Minimal`].
pub struct Ist8310Full<I2C, D> {
    inner: Ist8310Minimal<I2C, D>,
    offset: [f32; 3],
}

impl<I2C: I2c, D: DelayNs> Ist8310Full<I2C, D> {
    /// Create a new `Ist8310Full`; the constructor does no bus access.
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { inner: Ist8310Minimal::new(i2c, delay, addr), offset: [0.0; 3] }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }

    /// Check WAI (`0x10`) and apply the `AVGCNTL` / `PDCNTL` defaults.
    pub fn init(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.init()
    }

    /// Measure the field with the software offset subtracted; `(x, y, z)` in µT.
    pub fn read_field(&mut self) -> Result<(f32, f32, f32), Error<I2C::Error>> {
        let (x, y, z) = self.inner.read_field()?;
        Ok((x - self.offset[0], y - self.offset[1], z - self.offset[2]))
    }

    /// Measure and return the raw signed counts (3.3 LSB/µT).
    pub fn read_raw(&mut self) -> Result<(i16, i16, i16), Error<I2C::Error>> {
        let r = self.inner.measure_raw()?;
        Ok((r[0], r[1], r[2]))
    }

    /// Compass heading in degrees (0–360) from a fresh measurement (sensor plane level), plus
    /// `declination_deg`.
    pub fn heading(&mut self, declination_deg: f32) -> Result<f32, Error<I2C::Error>> {
        let (x, y, _) = self.read_field()?;
        let h = libm::atan2f(y, x) * 180.0 / core::f32::consts::PI + declination_deg + 360.0;
        Ok(libm::fmodf(h, 360.0))
    }

    fn stat1(&mut self, mask: u8) -> Result<bool, Error<I2C::Error>> {
        let mut b = [0u8; 1];
        self.inner.read_reg(REG_STAT1, &mut b)?;
        Ok(b[0] & mask != 0)
    }

    /// Report whether a measurement is ready (`STAT1` bit 0, DRDY).
    pub fn data_ready(&mut self) -> Result<bool, Error<I2C::Error>> {
        self.stat1(STAT1_DRDY)
    }

    /// Report whether data was overwritten before being read (`STAT1` bit 1, DOR).
    pub fn data_overrun(&mut self) -> Result<bool, Error<I2C::Error>> {
        self.stat1(STAT1_DOR)
    }

    /// Set the samples averaged per measurement (`AVGCNTL`) on X/Z and on Y: 1, 2, 4, 8 or 16.
    ///
    /// Fails with [`Error::InvalidArgument`] on any other count.
    pub fn set_averaging(&mut self, xz_samples: u8, y_samples: u8) -> Result<(), Error<I2C::Error>> {
        match (avg_code(xz_samples), avg_code(y_samples)) {
            (Some(xz), Some(y)) => self.inner.write_reg(REG_AVGCNTL, (y << 3) | xz),
            _ => Err(Error::InvalidArgument),
        }
    }

    /// Software reset (`CNTL2` SRST), wait 50 ms, re-apply the Minimal defaults.
    pub fn soft_reset(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.write_reg(REG_CNTL2, CNTL2_SRST)?;
        self.inner.wait_ms(RESET_MS);
        self.inner.apply_defaults()
    }

    /// Pulse RSTN low on `rst_pin`, wait 50 ms, re-apply the Minimal defaults.
    ///
    /// Fails with [`Error::Pin`] when the pin cannot be driven.
    pub fn reset_pin<P: OutputPin>(&mut self, rst_pin: &mut P) -> Result<(), Error<I2C::Error>> {
        rst_pin.set_low().map_err(|_| Error::Pin)?;
        self.inner.wait_ms(1);
        rst_pin.set_high().map_err(|_| Error::Pin)?;
        self.inner.wait_ms(RESET_MS);
        self.inner.apply_defaults()
    }

    /// Read the device ID (WAI, `0x10`).
    pub fn who_am_i(&mut self) -> Result<u8, Error<I2C::Error>> {
        let mut b = [0u8; 1];
        self.inner.read_reg(REG_WAI, &mut b)?;
        Ok(b[0])
    }

    /// Set the software hard-iron offset (µT) subtracted by [`Self::read_field`].
    pub fn set_offset(&mut self, x: f32, y: f32, z: f32) {
        self.offset = [x, y, z];
    }

    /// The software hard-iron offset `(x, y, z)` in µT.
    pub fn get_offset(&self) -> (f32, f32, f32) {
        (self.offset[0], self.offset[1], self.offset[2])
    }

    /// Min/max hard-iron calibration for `seconds` while the board is rotated; stores the midpoint
    /// per axis as the offset and returns it.
    pub fn calibrate(&mut self, seconds: f32) -> Result<(f32, f32, f32), Error<I2C::Error>> {
        self.offset = [0.0; 3];
        let mut lo = [0.0f32; 3];
        let mut hi = [0.0f32; 3];
        let mut any = false;
        let end = self.inner.elapsed_ms.wrapping_add((seconds * 1000.0) as u32);
        loop {
            match self.inner.measure_raw() {
                Ok(raw) => {
                    let (x, y, z) = to_ut(raw);
                    let f = [x, y, z];
                    for i in 0..3 {
                        if !any || f[i] < lo[i] {
                            lo[i] = f[i];
                        }
                        if !any || f[i] > hi[i] {
                            hi[i] = f[i];
                        }
                    }
                    any = true;
                }
                Err(Error::Bus(e)) => return Err(Error::Bus(e)),
                Err(_) => {}
            }
            if self.inner.elapsed_ms.wrapping_sub(end) < u32::MAX / 2 {
                break;
            }
            self.inner.wait_ms(10);
        }
        if any {
            for i in 0..3 {
                self.offset[i] = (lo[i] + hi[i]) / 2.0;
            }
        }
        Ok((self.offset[0], self.offset[1], self.offset[2]))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::digital::{Mock as PinMock, State, Transaction as PinT};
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

    fn wr(reg: u8, v: u8) -> T {
        T::write(A, vec![reg, v])
    }

    fn defaults() -> StdVec<T> {
        vec![wr(0x41, 0x24), wr(0x42, 0xC0)]
    }

    fn init_tx() -> StdVec<T> {
        seq(&[&[rd(0x00, &[0x10])], &defaults()])
    }

    fn data(x: i16, y: i16, z: i16) -> [u8; 6] {
        let (x, y, z) = (x.to_le_bytes(), y.to_le_bytes(), z.to_le_bytes());
        [x[0], x[1], y[0], y[1], z[0], z[1]]
    }

    /// One single measurement returning `d` (DRDY already set).
    fn meas(d: [u8; 6]) -> StdVec<T> {
        vec![wr(0x0A, 0x01), rd(0x02, &[0x01]), rd(0x03, &d)]
    }

    fn close(a: f32, b: f32) -> bool {
        (a - b).abs() < 1e-3
    }

    #[test]
    fn minimal_init_and_read_converts() {
        let t = seq(&[&init_tx(), &meas(data(330, -660, 3300)), &meas(data(32767, -32768, -1))]);
        let mut m = Ist8310Minimal::new(I2cMock::new(&t), NoopDelay, A);
        m.init().unwrap();
        let (x, y, z) = m.read_field().unwrap();
        assert!(close(x, 100.0) && close(y, -200.0) && close(z, 1000.0));
        let (x, y, z) = m.read_field().unwrap();
        assert!(close(x, 32767.0 / 3.3) && close(y, -32768.0 / 3.3) && close(z, -1.0 / 3.3));
        m.release().0.done();
    }

    #[test]
    fn wrong_wai_is_rejected() {
        let t = [rd(0x00, &[0x48])];
        let mut m = Ist8310Minimal::new(I2cMock::new(&t), NoopDelay, A);
        assert_eq!(m.init(), Err(Error::Id));
        m.release().0.done();
    }

    #[test]
    fn drdy_timeout() {
        let mut t = vec![wr(0x0A, 0x01)];
        for _ in 0..=TIMEOUT_MS {
            t.push(rd(0x02, &[0x00]));
        }
        let mut m = Ist8310Minimal::new(I2cMock::new(&t), NoopDelay, A);
        assert_eq!(m.read_field(), Err(Error::Timeout));
        m.release().0.done();
    }

    #[test]
    fn full_raw_status_identity_and_offset() {
        let t = seq(&[
            &init_tx(),
            &meas(data(10, 20, -30)),
            &[rd(0x02, &[0x02]), rd(0x02, &[0x02]), rd(0x02, &[0x01]), rd(0x00, &[0x10])],
            &meas(data(330, 330, 330)),
        ]);
        let mut f = Ist8310Full::new(I2cMock::new(&t), NoopDelay, A);
        f.init().unwrap();
        assert_eq!(f.read_raw().unwrap(), (10, 20, -30));
        assert!(!f.data_ready().unwrap());
        assert!(f.data_overrun().unwrap());
        assert!(f.data_ready().unwrap());
        assert_eq!(f.who_am_i().unwrap(), 0x10);
        f.set_offset(1.0, 2.0, -3.0);
        assert_eq!(f.get_offset(), (1.0, 2.0, -3.0));
        let (x, y, z) = f.read_field().unwrap();
        assert!(close(x, 99.0) && close(y, 98.0) && close(z, 103.0));
        f.release().0.done();
    }

    #[test]
    fn averaging_codes() {
        let t = [wr(0x41, 0x00), wr(0x41, 0x0C), wr(0x41, 0x1A)];
        let mut f = Ist8310Full::new(I2cMock::new(&t), NoopDelay, A);
        f.set_averaging(1, 1).unwrap();
        f.set_averaging(16, 2).unwrap();
        f.set_averaging(4, 8).unwrap();
        assert_eq!(f.set_averaging(3, 1), Err(Error::InvalidArgument));
        assert_eq!(f.set_averaging(1, 32), Err(Error::InvalidArgument));
        f.release().0.done();
    }

    #[test]
    fn soft_and_pin_reset() {
        let t = seq(&[&[wr(0x0B, 0x01)], &defaults(), &defaults()]);
        let mut pin = PinMock::new(&[PinT::set(State::Low), PinT::set(State::High)]);
        let mut f = Ist8310Full::new(I2cMock::new(&t), NoopDelay, A);
        f.soft_reset().unwrap();
        f.reset_pin(&mut pin).unwrap();
        pin.done();
        f.release().0.done();
    }

    #[test]
    fn heading_quadrants() {
        let mut parts: StdVec<T> = init_tx();
        for (x, y) in [(100, 0), (0, 100), (-100, 0), (0, -100), (0, -100), (100, 0)] {
            parts.extend(meas(data(x, y, 0)));
        }
        let mut f = Ist8310Full::new(I2cMock::new(&parts), NoopDelay, A);
        f.init().unwrap();
        assert!(close(f.heading(0.0).unwrap(), 0.0));
        assert!(close(f.heading(0.0).unwrap(), 90.0));
        assert!(close(f.heading(0.0).unwrap(), 180.0));
        assert!(close(f.heading(0.0).unwrap(), 270.0));
        assert!(close(f.heading(10.0).unwrap(), 280.0));
        assert!(close(f.heading(-10.0).unwrap(), 350.0));
        f.release().0.done();
    }

    #[test]
    fn calibrate_constant_field() {
        // 0.05 s of calibration: samples until 50 ms of waiting have elapsed (10 ms between samples)
        let mut parts: StdVec<T> = StdVec::new();
        for _ in 0..6 {
            parts.extend(meas(data(99, 33, 66)));
        }
        let mut f = Ist8310Full::new(I2cMock::new(&parts), NoopDelay, A);
        let (x, y, z) = f.calibrate(0.05).unwrap();
        assert!(close(x, 30.0) && close(y, 10.0) && close(z, 20.0));
        assert_eq!(f.get_offset(), (x, y, z));
        f.release().0.done();
    }
}
