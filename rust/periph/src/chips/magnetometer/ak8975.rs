//! AK8975 — 3-axis magnetometer (Asahi Kasei Microdevices).
//!
//! Hall-sensor electronic compass: 13-bit output (0.3 µT/LSB typical, ±1229 µT) in a 16-bit
//! two's-complement register, single-measurement mode (7.3 ms typical, 9 ms maximum), a
//! self-test mode with an internal magnetic source and a fuse ROM with per-axis
//! sensitivity-adjustment values. I²C addresses `0x0C`–`0x0F` (CAD1/CAD0; the CSB pin must be
//! tied to VID).
//!
//! [`Ak8975Minimal::init`] checks WIA (`0x48`) and reads ASAX/Y/Z through the fuse-ROM access
//! mode, then returns the chip to power-down. Every read starts a single measurement (the chip
//! returns to power-down by itself). The `Full` driver exposes only [`Ak8975Full::poll_interrupt`]
//! for the DRDY pin: the caller wires it into an ISR or a polling loop and reads the data with
//! [`Ak8975Full::read_field`].

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

use crate::connection::register;

/// Default 7-bit I²C address (CAD1 = CAD0 = 0).
pub const ADDRESS: u8 = 0x0C;

const REG_WIA: u8 = 0x00;
const REG_INFO: u8 = 0x01;
const REG_ST1: u8 = 0x02;
const REG_HXL: u8 = 0x03;
const REG_ST2: u8 = 0x09;
const REG_CNTL: u8 = 0x0A;
const REG_ASTC: u8 = 0x0C;
const REG_I2CDIS: u8 = 0x0F;
const REG_ASAX: u8 = 0x10;

const WIA_VALUE: u8 = 0x48;
const MODE_POWER_DOWN: u8 = 0x00;
const MODE_SINGLE: u8 = 0x01;
const MODE_SELF_TEST: u8 = 0x08;
const MODE_FUSE_ROM: u8 = 0x0F;
const ASTC_SELF: u8 = 0x40;
const I2CDIS_KEY: u8 = 0x1B;
const ST1_DRDY: u8 = 0x01;
const ST2_HOFL: u8 = 0x08;
const ST2_DERR: u8 = 0x04;

const UT_PER_COUNT: f32 = 0.3;
const TIMEOUT_MS: u32 = 20;

/// Driver error.
#[derive(Debug, PartialEq, Eq)]
pub enum Error<E> {
    /// I²C transfer failed.
    Bus(E),
    /// WIA is not `0x48`.
    Id,
    /// DRDY not set within 20 ms.
    Timeout,
    /// ST2.HOFL: magnetic sensor overflow.
    Overflow,
    /// ST2.DERR: data read error.
    DataRead,
    /// Argument out of range.
    InvalidArgument,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

/// AK8975 minimal driver: the magnetic field in µT with one call.
///
/// Default behaviour (baked into Minimal): single-measurement mode on every call, fuse-ROM
/// sensitivity adjustment.
pub struct Ak8975Minimal<I2C, D> {
    i2c: I2C,
    delay: D,
    addr: u8,
    asa: [u8; 3],
    elapsed_ms: u32,
}

impl<I2C: I2c, D: DelayNs> Ak8975Minimal<I2C, D> {
    /// Create a new `Ak8975Minimal`; the constructor does no bus access.
    ///
    /// # Arguments
    /// * `i2c`   — Configured I²C bus implementing [`embedded_hal::i2c::I2c`] (≤ 400 kHz).
    /// * `delay` — Delay provider for the measurement wait.
    /// * `addr`  — 7-bit device address (`0x0C`–`0x0F`, [`ADDRESS`]).
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { i2c, delay, addr, asa: [128, 128, 128], elapsed_ms: 0 }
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

    /// Check WIA and read ASAX/Y/Z through the fuse-ROM access mode, then return to power-down.
    pub fn init(&mut self) -> Result<(), Error<I2C::Error>> {
        let mut wia = [0u8; 1];
        self.read_reg(REG_WIA, &mut wia)?;
        if wia[0] != WIA_VALUE {
            return Err(Error::Id);
        }
        self.write_reg(REG_CNTL, MODE_POWER_DOWN)?;
        self.wait_ms(1);
        self.write_reg(REG_CNTL, MODE_FUSE_ROM)?;
        self.wait_ms(1);
        let mut asa = [0u8; 3];
        self.read_reg(REG_ASAX, &mut asa)?;
        self.asa = asa;
        self.write_reg(REG_CNTL, MODE_POWER_DOWN)?;
        self.wait_ms(1);
        Ok(())
    }

    fn wait_drdy(&mut self) -> Result<(), Error<I2C::Error>> {
        let mut waited = 0;
        loop {
            let mut st1 = [0u8; 1];
            self.read_reg(REG_ST1, &mut st1)?;
            if st1[0] & ST1_DRDY != 0 {
                return Ok(());
            }
            if waited >= TIMEOUT_MS {
                return Err(Error::Timeout);
            }
            self.wait_ms(1);
            waited += 1;
        }
    }

    fn read_data(&mut self) -> Result<[i16; 3], Error<I2C::Error>> {
        let mut d = [0u8; 7];
        self.read_reg(REG_HXL, &mut d)?;
        if d[6] & ST2_HOFL != 0 {
            return Err(Error::Overflow);
        }
        if d[6] & ST2_DERR != 0 {
            return Err(Error::DataRead);
        }
        Ok([
            i16::from_le_bytes([d[0], d[1]]),
            i16::from_le_bytes([d[2], d[3]]),
            i16::from_le_bytes([d[4], d[5]]),
        ])
    }

    fn measure_raw(&mut self, mode: u8) -> Result<[i16; 3], Error<I2C::Error>> {
        self.write_reg(REG_CNTL, mode)?;
        self.wait_drdy()?;
        self.read_data()
    }

    fn adjust(&self, raw: i16, axis: usize) -> f32 {
        raw as f32 * ((self.asa[axis] as f32 - 128.0) * 0.5 / 128.0 + 1.0)
    }

    fn field(&self, raw: [i16; 3]) -> (f32, f32, f32) {
        (
            self.adjust(raw[0], 0) * UT_PER_COUNT,
            self.adjust(raw[1], 1) * UT_PER_COUNT,
            self.adjust(raw[2], 2) * UT_PER_COUNT,
        )
    }

    /// Measure the magnetic field (single measurement, ≤ 9 ms).
    ///
    /// Returns `(x, y, z)` in µT, sensitivity-adjusted. Fails with [`Error::Timeout`] after 20 ms,
    /// [`Error::Overflow`] on HOFL and [`Error::DataRead`] on DERR.
    pub fn read_field(&mut self) -> Result<(f32, f32, f32), Error<I2C::Error>> {
        let raw = self.measure_raw(MODE_SINGLE)?;
        Ok(self.field(raw))
    }
}

/// AK8975 full driver: raw data, status, self-test, hard-iron offset, heading and DRDY polling.
///
/// Extends [`Ak8975Minimal`].
pub struct Ak8975Full<I2C, D> {
    inner: Ak8975Minimal<I2C, D>,
    offset: [f32; 3],
}

impl<I2C: I2c, D: DelayNs> Ak8975Full<I2C, D> {
    /// Create a new `Ak8975Full`; the constructor does no bus access.
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { inner: Ak8975Minimal::new(i2c, delay, addr), offset: [0.0; 3] }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }

    /// Check WIA and read ASAX/Y/Z through the fuse-ROM access mode, then return to power-down.
    pub fn init(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.init()
    }

    /// Measure the field with the software offset subtracted; `(x, y, z)` in µT.
    pub fn read_field(&mut self) -> Result<(f32, f32, f32), Error<I2C::Error>> {
        let (x, y, z) = self.inner.read_field()?;
        Ok((x - self.offset[0], y - self.offset[1], z - self.offset[2]))
    }

    /// Measure and return the raw signed counts (−4096…+4095), without the sensitivity adjustment.
    pub fn read_raw(&mut self) -> Result<(i16, i16, i16), Error<I2C::Error>> {
        let r = self.inner.measure_raw(MODE_SINGLE)?;
        Ok((r[0], r[1], r[2]))
    }

    /// Decode ST1 and ST2 as `(drdy, hofl, derr)`; reading ST2 clears DRDY.
    pub fn read_status(&mut self) -> Result<(bool, bool, bool), Error<I2C::Error>> {
        let mut st1 = [0u8; 1];
        let mut st2 = [0u8; 1];
        self.inner.read_reg(REG_ST1, &mut st1)?;
        self.inner.read_reg(REG_ST2, &mut st2)?;
        Ok((st1[0] & ST1_DRDY != 0, st2[0] & ST2_HOFL != 0, st2[0] & ST2_DERR != 0))
    }

    /// The fuse-ROM sensitivity-adjustment values `(asax, asay, asaz)` read by [`Self::init`].
    pub fn read_sensitivity(&self) -> (u8, u8, u8) {
        (self.inner.asa[0], self.inner.asa[1], self.inner.asa[2])
    }

    /// Compass heading in degrees (0–360) from a fresh measurement (board flat), plus `declination_deg`.
    pub fn heading(&mut self, declination_deg: f32) -> Result<f32, Error<I2C::Error>> {
        let (x, y, _) = self.read_field()?;
        let h = libm::atan2f(y, x) * 180.0 / core::f32::consts::PI + declination_deg + 360.0;
        Ok(libm::fmodf(h, 360.0))
    }

    /// Run the self-test with the internal magnetic source.
    ///
    /// Returns `(passed, (x, y, z))` with the sensitivity-adjusted counts; passed when
    /// −100 ≤ X ≤ 100, −100 ≤ Y ≤ 100 and −1000 ≤ Z ≤ −300.
    pub fn self_test(&mut self) -> Result<(bool, (f32, f32, f32)), Error<I2C::Error>> {
        self.inner.write_reg(REG_CNTL, MODE_POWER_DOWN)?;
        self.inner.wait_ms(1);
        self.inner.write_reg(REG_ASTC, ASTC_SELF)?;
        let result = self.inner.measure_raw(MODE_SELF_TEST);
        let cleared = self.inner.write_reg(REG_ASTC, 0x00);
        let raw = result?;
        cleared?;
        let x = self.inner.adjust(raw[0], 0);
        let y = self.inner.adjust(raw[1], 1);
        let z = self.inner.adjust(raw[2], 2);
        let passed = (-100.0..=100.0).contains(&x) && (-100.0..=100.0).contains(&y) && (-1000.0..=-300.0).contains(&z);
        Ok((passed, (x, y, z)))
    }

    /// Set power-down mode (`CNTL` ← `0x00`).
    pub fn power_down(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.write_reg(REG_CNTL, MODE_POWER_DOWN)
    }

    /// Read the device ID (WIA, `0x48`).
    pub fn who_am_i(&mut self) -> Result<u8, Error<I2C::Error>> {
        let mut b = [0u8; 1];
        self.inner.read_reg(REG_WIA, &mut b)?;
        Ok(b[0])
    }

    /// Read the AKM device information register.
    pub fn info(&mut self) -> Result<u8, Error<I2C::Error>> {
        let mut b = [0u8; 1];
        self.inner.read_reg(REG_INFO, &mut b)?;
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
            match self.inner.measure_raw(MODE_SINGLE) {
                Ok(raw) => {
                    let (x, y, z) = self.inner.field(raw);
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

    /// Write `0x1B` to `I2CDIS`; the I²C interface stays disabled until VDD/VID are power-cycled.
    ///
    /// Fails with [`Error::InvalidArgument`] unless `confirm` is `true`.
    pub fn disable_i2c(&mut self, confirm: bool) -> Result<(), Error<I2C::Error>> {
        if !confirm {
            return Err(Error::InvalidArgument);
        }
        self.inner.write_reg(REG_I2CDIS, I2CDIS_KEY)
    }

    /// Report whether DRDY is set (reads `ST1`, does not clear it).
    ///
    /// The caller is responsible for wiring this into an ISR or polling loop.
    pub fn poll_interrupt(&mut self) -> Result<bool, Error<I2C::Error>> {
        let mut st1 = [0u8; 1];
        self.inner.read_reg(REG_ST1, &mut st1)?;
        Ok(st1[0] & ST1_DRDY != 0)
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

    fn wr(reg: u8, v: u8) -> T {
        T::write(A, vec![reg, v])
    }

    fn init_tx(asa: [u8; 3]) -> StdVec<T> {
        vec![rd(0x00, &[0x48]), wr(0x0A, 0x00), wr(0x0A, 0x0F), rd(0x10, &asa), wr(0x0A, 0x00)]
    }

    fn data(x: i16, y: i16, z: i16, st2: u8) -> [u8; 7] {
        let (x, y, z) = (x.to_le_bytes(), y.to_le_bytes(), z.to_le_bytes());
        [x[0], x[1], y[0], y[1], z[0], z[1], st2]
    }

    /// One single measurement returning `d` (DRDY already set).
    fn meas(mode: u8, d: [u8; 7]) -> StdVec<T> {
        vec![wr(0x0A, mode), rd(0x02, &[0x01]), rd(0x03, &d)]
    }

    fn close(a: f32, b: f32) -> bool {
        (a - b).abs() < 1e-3
    }

    #[test]
    fn minimal_init_and_read_applies_sensitivity() {
        let t = seq(&[&init_tx([128, 160, 96]), &meas(MODE_SINGLE, data(100, -200, 1000, 0))]);
        let mut m = Ak8975Minimal::new(I2cMock::new(&t), NoopDelay, A);
        m.init().unwrap();
        let (x, y, z) = m.read_field().unwrap();
        assert!(close(x, 30.0) && close(y, -200.0 * 1.125 * 0.3) && close(z, 1000.0 * 0.875 * 0.3));
        m.release().0.done();
    }

    #[test]
    fn datasheet_examples() {
        let t = seq(&[&init_tx([128; 3]), &meas(MODE_SINGLE, data(0x0FFF, 1, -1, 0))]);
        let mut m = Ak8975Minimal::new(I2cMock::new(&t), NoopDelay, A);
        m.init().unwrap();
        let (x, y, z) = m.read_field().unwrap();
        assert!(close(x, 4095.0 * 0.3) && close(y, 0.3) && close(z, -0.3));
        m.release().0.done();
    }

    #[test]
    fn wrong_wia_is_rejected() {
        let t = [rd(0x00, &[0x49])];
        let mut m = Ak8975Minimal::new(I2cMock::new(&t), NoopDelay, A);
        assert_eq!(m.init(), Err(Error::Id));
        m.release().0.done();
    }

    #[test]
    fn hofl_derr_and_timeout() {
        let mut t = seq(&[&meas(MODE_SINGLE, data(0, 0, 0, 0x08)), &meas(MODE_SINGLE, data(0, 0, 0, 0x04))]);
        t.push(wr(0x0A, MODE_SINGLE));
        for _ in 0..=TIMEOUT_MS {
            t.push(rd(0x02, &[0x00]));
        }
        let mut m = Ak8975Minimal::new(I2cMock::new(&t), NoopDelay, A);
        assert_eq!(m.read_field(), Err(Error::Overflow));
        assert_eq!(m.read_field(), Err(Error::DataRead));
        assert_eq!(m.read_field(), Err(Error::Timeout));
        m.release().0.done();
    }

    #[test]
    fn full_raw_status_identity_and_offset() {
        let t = seq(&[
            &init_tx([130, 128, 126]),
            &meas(MODE_SINGLE, data(10, 20, 30, 0)),
            &[rd(0x02, &[0x01]), rd(0x09, &[0x0C])],
            &[rd(0x00, &[0x48]), rd(0x01, &[0x5A])],
            &meas(MODE_SINGLE, data(100, 100, 100, 0)),
        ]);
        let mut f = Ak8975Full::new(I2cMock::new(&t), NoopDelay, A);
        f.init().unwrap();
        assert_eq!(f.read_sensitivity(), (130, 128, 126));
        assert_eq!(f.read_raw().unwrap(), (10, 20, 30));
        assert_eq!(f.read_status().unwrap(), (true, true, true));
        assert_eq!(f.who_am_i().unwrap(), 0x48);
        assert_eq!(f.info().unwrap(), 0x5A);
        f.set_offset(1.0, 2.0, -3.0);
        assert_eq!(f.get_offset(), (1.0, 2.0, -3.0));
        let (x, y, z) = f.read_field().unwrap();
        assert!(close(x, 100.0 * (1.0 + 2.0 * 0.5 / 128.0) * 0.3 - 1.0) && close(y, 100.0 * 0.3 - 2.0) && close(z, 100.0 * (1.0 - 2.0 * 0.5 / 128.0) * 0.3 + 3.0));
        f.release().0.done();
    }

    #[test]
    fn heading_quadrants() {
        let mut parts: StdVec<T> = init_tx([128; 3]);
        for (x, y) in [(100, 0), (0, 100), (-100, 0), (0, -100), (0, -100), (100, 0)] {
            parts.extend(meas(MODE_SINGLE, data(x, y, 0, 0)));
        }
        let mut f = Ak8975Full::new(I2cMock::new(&parts), NoopDelay, A);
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
    fn self_test_sequence_and_verdict() {
        let mut parts: StdVec<T> = init_tx([128; 3]);
        for d in [data(10, -20, -500, 0), data(10, -20, -200, 0), data(101, 0, -500, 0)] {
            parts.push(wr(0x0A, 0x00));
            parts.push(wr(0x0C, 0x40));
            parts.extend(meas(MODE_SELF_TEST, d));
            parts.push(wr(0x0C, 0x00));
        }
        // overflow: ASTC is cleared even though the measurement failed
        parts.push(wr(0x0A, 0x00));
        parts.push(wr(0x0C, 0x40));
        parts.extend(meas(MODE_SELF_TEST, data(0, 0, -500, 0x08)));
        parts.push(wr(0x0C, 0x00));
        let mut f = Ak8975Full::new(I2cMock::new(&parts), NoopDelay, A);
        f.init().unwrap();
        let (ok, (x, _, z)) = f.self_test().unwrap();
        assert!(ok && close(x, 10.0) && close(z, -500.0));
        assert!(!f.self_test().unwrap().0);
        assert!(!f.self_test().unwrap().0);
        assert_eq!(f.self_test(), Err(Error::Overflow));
        f.release().0.done();
    }

    #[test]
    fn power_down_disable_and_poll() {
        let t = [
            wr(0x0A, 0x00),
            wr(0x0F, 0x1B),
            rd(0x02, &[0x01]),
            rd(0x02, &[0x00]),
        ];
        let mut f = Ak8975Full::new(I2cMock::new(&t), NoopDelay, A);
        f.power_down().unwrap();
        assert_eq!(f.disable_i2c(false), Err(Error::InvalidArgument));
        f.disable_i2c(true).unwrap();
        assert!(f.poll_interrupt().unwrap());
        assert!(!f.poll_interrupt().unwrap());
        f.release().0.done();
    }

    #[test]
    fn calibrate_constant_field() {
        // 0.05 s of calibration: samples until 50 ms of waiting have elapsed (10 ms between samples)
        let mut parts: StdVec<T> = StdVec::new();
        for _ in 0..6 {
            parts.extend(meas(MODE_SINGLE, data(100, 50, 20, 0)));
        }
        let mut f = Ak8975Full::new(I2cMock::new(&parts), NoopDelay, A);
        let (x, y, z) = f.calibrate(0.05).unwrap();
        assert!(close(x, 30.0) && close(y, 15.0) && close(z, 6.0));
        assert_eq!(f.get_offset(), (x, y, z));
        f.release().0.done();
    }
}
