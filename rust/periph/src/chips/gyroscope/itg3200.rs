//! ITG3200 — three-axis MEMS gyroscope (InvenSense).
//!
//! Three 16-bit ADCs, fixed full-scale range of ±2000 °/s (14.375 LSB per
//! °/s), programmable low-pass filter and sample rate, die temperature,
//! selectable clock source and a data-ready / PLL-ready interrupt. Address
//! `0x68` (`AD0` = 0) or `0x69` (`AD0` = 1) — see `specs/gyroscope/itg3200.md`.
//!
//! ## Interrupts
//!
//! Rust exposes only [`Itg3200Full::poll_interrupt`] plus the INT pin
//! configuration (no callback subscription — polling is always
//! caller-managed in this crate's `no_std` Rust drivers).

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

use crate::connection::register;

const REG_WHO_AM_I: u8 = 0x00;
const REG_SMPLRT_DIV: u8 = 0x15;
const REG_DLPF_FS: u8 = 0x16;
const REG_INT_CFG: u8 = 0x17;
const REG_INT_STATUS: u8 = 0x1A;
const REG_TEMP_OUT_H: u8 = 0x1B;
const REG_GYRO_XOUT_H: u8 = 0x1D;
const REG_PWR_MGM: u8 = 0x3E;

const FS_SEL: u8 = 0x18; // ±2000 °/s, must always be written
const PWR_PLL_X: u8 = 0x01;
const PWR_RESET: u8 = 0x80;
const PWR_SLEEP: u8 = 0x40;
const PWR_STBY_MASK: u8 = 0x38;
const PWR_CLK_MASK: u8 = 0x07;
const INT_ENABLE_MASK: u8 = 0x05;
const INT_PIN_MASK: u8 = 0xF0;
const SENSITIVITY: f32 = 14.375; // LSB per °/s
const DEFAULT_DIV: u8 = 7; // 1 kHz output rate at the 8 kHz internal rate
const DLPF_BANDWIDTHS: [u16; 7] = [256, 188, 98, 42, 20, 10, 5];

/// Default 7-bit I²C address (`AD0` = GND). The other valid address is `0x69`.
pub const ITG3200_I2C_ADDRESS: u8 = 0x68;
/// Interrupt source: new data available (`RAW_RDY`).
pub const ITG3200_SOURCE_DATA_READY: u8 = 0x01;
/// Interrupt source: PLL ready after a clock change (`ITG_RDY`).
pub const ITG3200_SOURCE_PLL_READY: u8 = 0x04;

/// Errors from the ITG3200 driver's checked operations.
#[derive(Debug)]
pub enum Itg3200Error<E> {
    /// The underlying I²C bus returned an error.
    Bus(E),
    /// An argument outside the supported set (bandwidth, clock source, sample rate, source, samples).
    InvalidArgument,
}

impl<E> From<E> for Itg3200Error<E> {
    fn from(e: E) -> Self {
        Itg3200Error::Bus(e)
    }
}

fn temperature_of(raw: i16) -> f32 {
    35.0 + (raw as f32 + 13200.0) / 280.0
}

/// ITG3200 — minimal interface: angular rates in °/s.
pub struct Itg3200Minimal<I2C, D> {
    i2c: I2C,
    addr: u8,
    delay: D,
    offset: [f32; 3],
    dlpf: u8,
    div: u8,
    int_cfg: u8,
    pwr: u8,
}

impl<I2C: I2c, D: DelayNs> Itg3200Minimal<I2C, D> {
    /// Construct the driver and write the defaults: `DLPF_FS` = 0x18 (±2000 °/s,
    /// 256 Hz), `SMPLRT_DIV` = 7 (1 kHz output) and `PWR_MGM` = 0x01 (PLL on
    /// the X gyro). Wait at least 20 ms after power-on first. `addr` is
    /// `0x68` or `0x69`; `delay` times the PLL settling.
    pub fn new(i2c: I2C, addr: u8, delay: D) -> Result<Self, I2C::Error> {
        let mut s = Self {
            i2c, addr, delay, offset: [0.0; 3], dlpf: 0, div: DEFAULT_DIV, int_cfg: 0, pwr: PWR_PLL_X,
        };
        s.apply_defaults()?;
        Ok(s)
    }

    fn apply_defaults(&mut self) -> Result<(), I2C::Error> {
        self.dlpf = 0;
        self.div = DEFAULT_DIV;
        self.int_cfg = 0;
        self.pwr = PWR_PLL_X;
        self.write_reg(REG_DLPF_FS, FS_SEL | self.dlpf)?;
        self.write_reg(REG_SMPLRT_DIV, self.div)?;
        self.write_reg(REG_PWR_MGM, self.pwr)?;
        self.delay.delay_ms(1); // PLL settling
        Ok(())
    }

    fn write_reg(&mut self, reg: u8, value: u8) -> Result<(), I2C::Error> {
        register::write_register(&mut self.i2c, self.addr, reg.into(), 1, &[value])
    }

    fn read_reg(&mut self, reg: u8) -> Result<u8, I2C::Error> {
        let mut buf = [0u8; 1];
        register::read_register(&mut self.i2c, self.addr, reg.into(), 1, &mut buf)?;
        Ok(buf[0])
    }

    fn read_counts<const N: usize>(&mut self, reg: u8) -> Result<[i16; N], I2C::Error> {
        let mut buf = [0u8; 8];
        register::read_register(&mut self.i2c, self.addr, reg.into(), 1, &mut buf[..N * 2])?;
        let mut out = [0i16; N];
        for i in 0..N {
            out[i] = i16::from_be_bytes([buf[2 * i], buf[2 * i + 1]]);
        }
        Ok(out)
    }

    /// Read the angular rates `(x, y, z)` in °/s in one 6-byte burst, minus
    /// the software offset.
    pub fn read_gyro(&mut self) -> Result<(f32, f32, f32), I2C::Error> {
        let c = self.read_counts::<3>(REG_GYRO_XOUT_H)?;
        Ok((
            c[0] as f32 / SENSITIVITY - self.offset[0],
            c[1] as f32 / SENSITIVITY - self.offset[1],
            c[2] as f32 / SENSITIVITY - self.offset[2],
        ))
    }

    /// Consume the driver and return the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.i2c
    }
}

/// ITG3200 — full interface: extends [`Itg3200Minimal`] with raw values, the
/// temperature, sample rate, low-pass filter, clock source, axis standby,
/// sleep/reset, a software zero-rate offset and the INT configuration with
/// [`Self::poll_interrupt`].
pub struct Itg3200Full<I2C, D> {
    inner: Itg3200Minimal<I2C, D>,
}

impl<I2C: I2c, D: DelayNs> Itg3200Full<I2C, D> {
    /// Construct the driver and write the defaults (see [`Itg3200Minimal::new`]).
    pub fn new(i2c: I2C, addr: u8, delay: D) -> Result<Self, I2C::Error> {
        Ok(Self { inner: Itg3200Minimal::new(i2c, addr, delay)? })
    }

    /// Read the angular rates `(x, y, z)` in °/s. Delegates to [`Itg3200Minimal::read_gyro`].
    pub fn read_gyro(&mut self) -> Result<(f32, f32, f32), I2C::Error> {
        self.inner.read_gyro()
    }

    /// Read the raw signed rate counts `(x, y, z)` (14.375 LSB per °/s).
    pub fn read_raw(&mut self) -> Result<(i16, i16, i16), I2C::Error> {
        let c = self.inner.read_counts::<3>(REG_GYRO_XOUT_H)?;
        Ok((c[0], c[1], c[2]))
    }

    /// Read the die temperature in °C (`35 + (raw + 13200) / 280`).
    pub fn read_temperature(&mut self) -> Result<f32, I2C::Error> {
        Ok(temperature_of(self.inner.read_counts::<1>(REG_TEMP_OUT_H)?[0]))
    }

    /// Read temperature and rates in one 8-byte burst: `(°C, (x, y, z))`, rates in °/s.
    pub fn read_all(&mut self) -> Result<(f32, (f32, f32, f32)), I2C::Error> {
        let c = self.inner.read_counts::<4>(REG_TEMP_OUT_H)?;
        let o = self.inner.offset;
        Ok((
            temperature_of(c[0]),
            (
                c[1] as f32 / SENSITIVITY - o[0],
                c[2] as f32 / SENSITIVITY - o[1],
                c[3] as f32 / SENSITIVITY - o[2],
            ),
        ))
    }

    fn internal_rate(&self) -> f32 {
        // black_box keeps LLVM from folding this into a constant-pool float select the Xtensa LLVM backend cannot lower.
        core::hint::black_box(1000u32 << (3 * (self.inner.dlpf == 0) as u32)) as f32
    }

    /// Set the output sample rate via `SMPLRT_DIV` (internal rate 8 kHz with
    /// the 256 Hz low-pass, 1 kHz otherwise, divided by `SMPLRT_DIV + 1`).
    /// Returns [`Itg3200Error::InvalidArgument`] if the rate is unreachable.
    pub fn set_sample_rate(&mut self, hz: f32) -> Result<(), Itg3200Error<I2C::Error>> {
        if !(hz > 0.0) {
            return Err(Itg3200Error::InvalidArgument);
        }
        let div = (self.internal_rate() / hz + 0.5) as i32 - 1;
        if !(0..=255).contains(&div) {
            return Err(Itg3200Error::InvalidArgument);
        }
        self.inner.div = div as u8;
        self.inner.write_reg(REG_SMPLRT_DIV, div as u8)?;
        Ok(())
    }

    /// The configured output sample rate in Hz (no bus access).
    pub fn get_sample_rate(&self) -> f32 {
        self.internal_rate() / (self.inner.div as f32 + 1.0)
    }

    /// Set the low-pass bandwidth (256, 188, 98, 42, 20, 10 or 5 Hz), keeping
    /// the output rate (the divider is recomputed and clamped to 0–255).
    pub fn set_dlpf(&mut self, bandwidth_hz: u16) -> Result<(), Itg3200Error<I2C::Error>> {
        let code = DLPF_BANDWIDTHS.iter().position(|&b| b == bandwidth_hz).ok_or(Itg3200Error::InvalidArgument)?;
        let rate = self.get_sample_rate();
        self.inner.dlpf = code as u8;
        let div = ((self.internal_rate() / rate + 0.5) as i32 - 1).clamp(0, 255) as u8;
        self.inner.div = div;
        self.inner.write_reg(REG_DLPF_FS, FS_SEL | code as u8)?;
        self.inner.write_reg(REG_SMPLRT_DIV, div)?;
        Ok(())
    }

    fn write_pwr(&mut self, clear: u8, set: u8) -> Result<(), I2C::Error> {
        self.inner.pwr = (self.inner.pwr & !clear) | set;
        self.inner.write_reg(REG_PWR_MGM, self.inner.pwr)
    }

    fn write_int_cfg(&mut self, clear: u8, set: u8) -> Result<(), I2C::Error> {
        self.inner.int_cfg = (self.inner.int_cfg & !clear) | set;
        self.inner.write_reg(REG_INT_CFG, self.inner.int_cfg)
    }

    /// Select the clock source (`CLK_SEL`): 0 internal, 1/2/3 PLL on X/Y/Z gyro,
    /// 4 external 32.768 kHz, 5 external 19.2 MHz. Waits 1 ms for the PLL.
    pub fn set_clock_source(&mut self, source: u8) -> Result<(), Itg3200Error<I2C::Error>> {
        if source > 5 {
            return Err(Itg3200Error::InvalidArgument);
        }
        self.write_pwr(PWR_CLK_MASK, source)?;
        self.inner.delay.delay_ms(1);
        Ok(())
    }

    /// Put individual gyro axes into standby.
    pub fn set_standby(&mut self, x: bool, y: bool, z: bool) -> Result<(), I2C::Error> {
        let bits = (if x { 0x20 } else { 0 }) | (if y { 0x10 } else { 0 }) | (if z { 0x08 } else { 0 });
        self.write_pwr(PWR_STBY_MASK, bits)
    }

    /// Enter sleep mode (`SLEEP` = 1).
    pub fn sleep(&mut self) -> Result<(), I2C::Error> {
        self.write_pwr(0, PWR_SLEEP)
    }

    /// Leave sleep mode (`SLEEP` = 0).
    pub fn wake(&mut self) -> Result<(), I2C::Error> {
        self.write_pwr(PWR_SLEEP, 0)
    }

    /// Reset the device (`H_RESET`), wait 50 ms and re-apply the defaults.
    pub fn reset(&mut self) -> Result<(), I2C::Error> {
        self.inner.write_reg(REG_PWR_MGM, PWR_RESET)?;
        self.inner.delay.delay_ms(50);
        self.inner.apply_defaults()
    }

    /// Average `samples` readings at rest and store the mean as the
    /// zero-rate offset (replacing the old one). Returns the new offset in °/s.
    pub fn calibrate(&mut self, samples: u16) -> Result<(f32, f32, f32), Itg3200Error<I2C::Error>> {
        if samples == 0 {
            return Err(Itg3200Error::InvalidArgument);
        }
        let period_ms = ((1000.0 / self.get_sample_rate() + 0.5) as u32).max(1);
        let mut sum = [0f32; 3];
        for _ in 0..samples {
            let c = self.inner.read_counts::<3>(REG_GYRO_XOUT_H)?;
            for k in 0..3 {
                sum[k] += c[k] as f32;
            }
            self.inner.delay.delay_ms(period_ms);
        }
        for k in 0..3 {
            self.inner.offset[k] = sum[k] / samples as f32 / SENSITIVITY;
        }
        Ok(self.get_offset())
    }

    /// Set the software zero-rate offset (°/s) subtracted from every rate.
    pub fn set_offset(&mut self, x: f32, y: f32, z: f32) {
        self.inner.offset = [x, y, z];
    }

    /// The software zero-rate offset `(x, y, z)` in °/s.
    pub fn get_offset(&self) -> (f32, f32, f32) {
        (self.inner.offset[0], self.inner.offset[1], self.inner.offset[2])
    }

    /// Read `WHO_AM_I` (0x68 at `AD0` = 0).
    pub fn who_am_i(&mut self) -> Result<u8, I2C::Error> {
        self.inner.read_reg(REG_WHO_AM_I)
    }

    /// Configure the INT pin without changing the enabled sources.
    pub fn configure_interrupt(
        &mut self,
        active_low: bool,
        open_drain: bool,
        latch: bool,
        any_read_clear: bool,
    ) -> Result<(), I2C::Error> {
        let bits = (if active_low { 0x80 } else { 0 })
            | (if open_drain { 0x40 } else { 0 })
            | (if latch { 0x20 } else { 0 })
            | (if any_read_clear { 0x10 } else { 0 });
        self.write_int_cfg(INT_PIN_MASK, bits)
    }

    /// Enable an interrupt source ([`ITG3200_SOURCE_DATA_READY`] or [`ITG3200_SOURCE_PLL_READY`]).
    pub fn enable_interrupt(&mut self, source: u8) -> Result<(), Itg3200Error<I2C::Error>> {
        if source != ITG3200_SOURCE_DATA_READY && source != ITG3200_SOURCE_PLL_READY {
            return Err(Itg3200Error::InvalidArgument);
        }
        Ok(self.write_int_cfg(0, source)?)
    }

    /// Disable an interrupt source ([`ITG3200_SOURCE_DATA_READY`] or [`ITG3200_SOURCE_PLL_READY`]).
    pub fn disable_interrupt(&mut self, source: u8) -> Result<(), Itg3200Error<I2C::Error>> {
        if source != ITG3200_SOURCE_DATA_READY && source != ITG3200_SOURCE_PLL_READY {
            return Err(Itg3200Error::InvalidArgument);
        }
        Ok(self.write_int_cfg(source, 0)?)
    }

    /// Read `INT_STATUS` (this clears it); returns a mask of the `ITG3200_SOURCE_*` constants.
    pub fn poll_interrupt(&mut self) -> Result<u8, I2C::Error> {
        Ok(self.inner.read_reg(REG_INT_STATUS)? & INT_ENABLE_MASK)
    }

    /// Consume the driver and return the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.inner.release()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as I2cTransaction};

    const ADDR: u8 = 0x68;

    fn wr(reg: u8, value: u8) -> I2cTransaction {
        I2cTransaction::write(ADDR, vec![reg, value])
    }

    fn rd(reg: u8, data: Vec<u8>) -> I2cTransaction {
        I2cTransaction::write_read(ADDR, vec![reg], data)
    }

    fn init() -> Vec<I2cTransaction> {
        vec![wr(REG_DLPF_FS, 0x18), wr(REG_SMPLRT_DIV, 7), wr(REG_PWR_MGM, 0x01)]
    }

    fn be(v: i16) -> Vec<u8> {
        v.to_be_bytes().to_vec()
    }

    #[test]
    fn minimal_init_and_rates() {
        let mut t = init();
        let mut data = be(14375);
        data.extend(be(-14375));
        data.extend(be(0));
        t.push(rd(REG_GYRO_XOUT_H, data));
        let mut i2c = I2cMock::new(&t);
        let mut g = Itg3200Minimal::new(i2c.clone(), ADDR, NoopDelay::new()).unwrap();
        let (x, y, z) = g.read_gyro().unwrap();
        assert!((x - 1000.0).abs() < 0.01 && (y + 1000.0).abs() < 0.01 && z == 0.0);
        i2c.done();
    }

    #[test]
    fn temperature_raw_and_all() {
        let mut t = init();
        t.push(rd(REG_TEMP_OUT_H, be(-13200)));
        t.push(rd(REG_GYRO_XOUT_H, [be(1438), be(0), be(-1438)].concat()));
        t.push(rd(REG_TEMP_OUT_H, [be(280), be(1438), be(0), be(-1438)].concat()));
        let mut i2c = I2cMock::new(&t);
        let mut g = Itg3200Full::new(i2c.clone(), ADDR, NoopDelay::new()).unwrap();
        assert!((g.read_temperature().unwrap() - 35.0).abs() < 1e-4);
        assert_eq!(g.read_raw().unwrap(), (1438, 0, -1438));
        let (t, (x, _, z)) = g.read_all().unwrap();
        assert!((t - (35.0 + 13480.0 / 280.0)).abs() < 1e-3);
        assert!((x - 100.0).abs() < 0.1 && (z + 100.0).abs() < 0.1);
        i2c.done();
    }

    #[test]
    fn sample_rate_and_dlpf() {
        let mut t = init();
        t.extend([wr(REG_SMPLRT_DIV, 79), wr(REG_DLPF_FS, 0x1B), wr(REG_SMPLRT_DIV, 9)]);
        t.extend([wr(REG_SMPLRT_DIV, 0), wr(REG_DLPF_FS, 0x18), wr(REG_SMPLRT_DIV, 7)]);
        let mut i2c = I2cMock::new(&t);
        let mut g = Itg3200Full::new(i2c.clone(), ADDR, NoopDelay::new()).unwrap();
        assert_eq!(g.get_sample_rate(), 1000.0);
        g.set_sample_rate(100.0).unwrap();
        assert_eq!(g.get_sample_rate(), 100.0);
        g.set_dlpf(42).unwrap();
        g.set_sample_rate(1000.0).unwrap();
        g.set_dlpf(256).unwrap();
        assert!(matches!(g.set_sample_rate(10.0), Err(Itg3200Error::InvalidArgument)));
        assert!(matches!(g.set_dlpf(99), Err(Itg3200Error::InvalidArgument)));
        i2c.done();
    }

    #[test]
    fn power_management_read_modify_write() {
        let mut t = init();
        t.extend([wr(REG_PWR_MGM, 0x03), wr(REG_PWR_MGM, 0x2B), wr(REG_PWR_MGM, 0x6B), wr(REG_PWR_MGM, 0x2B)]);
        t.extend([wr(REG_PWR_MGM, 0x03), wr(REG_PWR_MGM, 0x80)]);
        t.extend(init());
        let mut i2c = I2cMock::new(&t);
        let mut g = Itg3200Full::new(i2c.clone(), ADDR, NoopDelay::new()).unwrap();
        g.set_clock_source(3).unwrap();
        g.set_standby(true, false, true).unwrap();
        g.sleep().unwrap();
        g.wake().unwrap();
        g.set_standby(false, false, false).unwrap();
        assert!(matches!(g.set_clock_source(6), Err(Itg3200Error::InvalidArgument)));
        g.reset().unwrap();
        i2c.done();
    }

    #[test]
    fn offset_and_calibration() {
        let mut t = init();
        let c = [be(144), be(-72), be(29)].concat();
        t.push(rd(REG_GYRO_XOUT_H, c.clone()));
        t.push(rd(REG_GYRO_XOUT_H, c.clone()));
        t.push(rd(REG_GYRO_XOUT_H, c));
        let mut i2c = I2cMock::new(&t);
        let mut g = Itg3200Full::new(i2c.clone(), ADDR, NoopDelay::new()).unwrap();
        g.set_offset(1.0, 2.0, -3.0);
        assert_eq!(g.get_offset(), (1.0, 2.0, -3.0));
        let (x, y, z) = g.calibrate(1).unwrap();
        assert!((x - 144.0 / 14.375).abs() < 1e-4 && (y + 72.0 / 14.375).abs() < 1e-4 && (z - 29.0 / 14.375).abs() < 1e-4);
        let (rx, _, _) = g.read_gyro().unwrap();
        assert!(rx.abs() < 1e-4);
        assert!(matches!(g.calibrate(0), Err(Itg3200Error::InvalidArgument)));
        let _ = g.read_gyro();
        i2c.done();
    }

    #[test]
    fn interrupt_configuration() {
        let mut t = init();
        t.extend([wr(REG_INT_CFG, 0xC0), wr(REG_INT_CFG, 0x30), wr(REG_INT_CFG, 0x31), wr(REG_INT_CFG, 0x35)]);
        t.extend([wr(REG_INT_CFG, 0x34), wr(REG_INT_CFG, 0x24)]);
        t.push(rd(REG_INT_STATUS, vec![0x05]));
        t.push(rd(REG_WHO_AM_I, vec![0x68]));
        let mut i2c = I2cMock::new(&t);
        let mut g = Itg3200Full::new(i2c.clone(), ADDR, NoopDelay::new()).unwrap();
        g.configure_interrupt(true, true, false, false).unwrap();
        g.configure_interrupt(false, false, true, true).unwrap();
        g.enable_interrupt(ITG3200_SOURCE_DATA_READY).unwrap();
        g.enable_interrupt(ITG3200_SOURCE_PLL_READY).unwrap();
        g.disable_interrupt(ITG3200_SOURCE_DATA_READY).unwrap();
        g.configure_interrupt(false, false, true, false).unwrap();
        assert!(matches!(g.enable_interrupt(0x02), Err(Itg3200Error::InvalidArgument)));
        assert_eq!(g.poll_interrupt().unwrap(), 0x05);
        assert_eq!(g.who_am_i().unwrap(), 0x68);
        i2c.done();
    }
}
