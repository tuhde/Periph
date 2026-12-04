//! MLX90640 — 32 × 24 far-infrared thermal array (Melexis).
//!
//! Factory-calibrated 768-pixel thermal camera (−40…+300 °C, 55° or 110° FOV)
//! over I²C (up to 1 MHz). The chip measures two chess-pattern subpages
//! alternately; the driver reads the raw RAM words and computes every pixel
//! temperature from the EEPROM calibration data (datasheet section 11) — see
//! `specs/temperature/mlx90640.md`.
//!
//! Register addresses are 16 bits (MSB first) and every register is a 16-bit
//! big-endian word. Calls that wait (start-up, new data, EEPROM writes) take a
//! [`DelayNs`] provider.
//!
//! The calculation is a port of the Melexis reference library
//! mlx90640-library (<https://github.com/melexis/mlx90640-library>, Apache
//! License 2.0, `functions/MLX90640_API.c` at commit f6be7ca), checked against
//! the worked example of datasheet section 11.2. Where the two differ the
//! driver follows the datasheet formulas: emissivity before the gradient (TGC)
//! compensation, the compensation pixel chosen by the pixel pattern, and the
//! range-specific recalculation only outside 0 °C…CT3.
//!
//! Memory: the driver keeps the 832 EEPROM words (1664 bytes) and derives the
//! per-pixel parameters on the fly; a subpage read uses an 832-word RAM buffer
//! on the stack and the caller provides the 768-value frame. Each subpage
//! transfers 1664 bytes (about 40 ms at 400 kHz, 17 ms at 1 MHz), which limits
//! the usable refresh rate to 16 Hz at 400 kHz and 32 Hz at 1 MHz.

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

use crate::connection::register;

const RAM_BASE: u16 = 0x0400;
const EE_BASE: u16 = 0x2400;
const EE_LAST: u16 = 0x273F;
const EE_I2C_ADDRESS: u16 = 0x240F;
const REG_STATUS: u16 = 0x8000;
const REG_CONTROL1: u16 = 0x800D;

const STAT_START: u16 = 0x0020;
const STAT_NEW_DATA: u16 = 0x0008;
const STAT_SUBPAGE: u16 = 0x0007;
const CTRL_CHESS: u16 = 0x1000;
const CTRL_RES_MASK: u16 = 0x0C00;
const CTRL_RATE_MASK: u16 = 0x0380;
const CTRL_SELECT_MASK: u16 = 0x0070;
const CTRL_REPEAT: u16 = 0x0008;
const CTRL_SUBPAGES: u16 = 0x0001;

const CHUNK_WORDS: usize = 32;
const POLL_MS: u32 = 5;
const STARTUP_MS: u32 = 80;
const EEPROM_WRITE_MS: u32 = 5;
const TA_SHIFT: f64 = 8.0;

/// Default 7-bit slave address (programmable in EEPROM `0x240F`).
pub const MLX90640_I2C_ADDRESS: u8 = 0x33;
/// Pixels in a frame (24 rows × 32 columns).
pub const MLX90640_PIXELS: usize = 768;
/// RAM words (pixels plus auxiliary data).
pub const MLX90640_RAM_WORDS: usize = 832;
const EE_WORDS: usize = 832;
const ROWS: usize = 24;
const COLUMNS: usize = 32;

/// Errors from the MLX90640 driver.
#[derive(Debug)]
pub enum Mlx90640Error<E> {
    /// The underlying I²C bus returned an error.
    Bus(E),
    /// No subpage within three refresh periods.
    Timeout,
    /// An argument was out of range.
    InvalidArgument,
    /// `set_i2c_address` without `allow_eeprom_write`.
    EepromGuard,
    /// `write_register` into the EEPROM region `0x2400`–`0x273F`.
    Protected,
}

impl<E> From<E> for Mlx90640Error<E> {
    fn from(e: E) -> Self {
        Mlx90640Error::Bus(e)
    }
}

/// Subpage selection (control register 1 bits 6:3 and 0).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Mlx90640SubpageMode {
    /// Toggle between subpage 0 and 1 (default).
    Alternate,
    /// Repeat subpage 0 only.
    Subpage0,
    /// Repeat subpage 1 only.
    Subpage1,
}

fn sbits(value: u16, bits: u32) -> i32 {
    let v = (value as u32 & ((1 << bits) - 1)) as i32;
    if v >= 1 << (bits - 1) { v - (1 << bits) } else { v }
}

fn pow2(n: f64) -> f64 {
    libm::pow(2.0, n)
}

fn root4(x: f64) -> f64 {
    if x >= 0.0 { libm::sqrt(libm::sqrt(x)) } else { f64::NAN }
}

#[derive(Debug, Clone, Copy, Default)]
struct Params {
    k_vdd: f64,
    vdd25: f64,
    kv_ptat: f64,
    kt_ptat: f64,
    v_ptat25: f64,
    alpha_ptat: f64,
    gain_ee: f64,
    tgc: f64,
    res_ee: u16,
    ks_ta: f64,
    ct: [f64; 4],
    ks_to: [f64; 4],
    alpha_corr: [f64; 4],
    alpha_cp: [f64; 2],
    offset_cp: [f64; 2],
    kta_cp: f64,
    kv_cp: f64,
    cal_chess: bool,
    il_chess: [f64; 3],
    occ_row: [i8; ROWS],
    occ_col: [i8; COLUMNS],
    acc_row: [i8; ROWS],
    acc_col: [i8; COLUMNS],
    occ_scales: [u16; 3],
    acc_scales: [u16; 3],
    offset_ref: f64,
    alpha_ref: f64,
    alpha_div: f64,
    kta_rc: [f64; 4],
    kta_scale1: f64,
    kta_scale2: f64,
    kv_t: [f64; 4],
    kv_scale: f64,
}

/// MLX90640 — minimal interface: a complete 24 × 32 thermal image with one call.
///
/// Defaults baked into Minimal: chess pattern, 2 Hz per subpage, 18-bit ADC
/// (the EEPROM defaults; control register 1 is not rewritten), emissivity
/// 1.0, reflected temperature Ta − 8 °C, calibration read once in
/// [`Self::init`].
pub struct Mlx90640Minimal<I2C> {
    i2c: I2C,
    addr: u8,
    ee: [u16; EE_WORDS],
    p: Params,
    emissivity: f64,
    tr: Option<f64>,
    correct: bool,
}

impl<I2C: I2c> Mlx90640Minimal<I2C> {
    /// Construct the driver for slave address `addr` (normally
    /// [`MLX90640_I2C_ADDRESS`]). Makes no bus access; call [`Self::init`].
    pub fn new(i2c: I2C, addr: u8) -> Self {
        Self { i2c, addr, ee: [0; EE_WORDS], p: Params::default(), emissivity: 1.0, tr: None, correct: false }
    }

    fn read_words(&mut self, address: u16, out: &mut [u16]) -> Result<(), Mlx90640Error<I2C::Error>> {
        let mut done = 0;
        while done < out.len() {
            let n = core::cmp::min(CHUNK_WORDS, out.len() - done);
            let mut buf = [0u8; 2 * CHUNK_WORDS];
            register::read_register(&mut self.i2c, self.addr, (address + done as u16) as u32, 2, &mut buf[..2 * n])?;
            for i in 0..n {
                out[done + i] = u16::from_be_bytes([buf[2 * i], buf[2 * i + 1]]);
            }
            done += n;
        }
        Ok(())
    }

    fn read_word(&mut self, address: u16) -> Result<u16, Mlx90640Error<I2C::Error>> {
        let mut w = [0u16; 1];
        self.read_words(address, &mut w)?;
        Ok(w[0])
    }

    fn write_word(&mut self, address: u16, value: u16) -> Result<(), Mlx90640Error<I2C::Error>> {
        register::write_register(&mut self.i2c, self.addr, address as u32, 2, &value.to_be_bytes())?;
        Ok(())
    }

    fn period_ms(&mut self) -> Result<u32, Mlx90640Error<I2C::Error>> {
        Ok(2000 >> ((self.read_word(REG_CONTROL1)? & CTRL_RATE_MASK) >> 7))
    }

    /// Wait the start-up time (80 ms plus one refresh period), read the whole
    /// EEPROM (832 words) and restore the calibration parameters.
    pub fn init<D: DelayNs>(&mut self, delay: &mut D) -> Result<(), Mlx90640Error<I2C::Error>> {
        let period = self.period_ms()?;
        delay.delay_ms(STARTUP_MS + period);
        let mut ee = [0u16; EE_WORDS];
        self.read_words(EE_BASE, &mut ee)?;
        self.ee = ee;
        self.extract();
        Ok(())
    }

    /// Restore the common calibration parameters (datasheet 11.1).
    fn extract(&mut self) {
        let ee = &self.ee;
        let mut p = Params {
            k_vdd: (sbits(ee[0x33] >> 8, 8) * 32) as f64,
            vdd25: (((ee[0x33] & 0xFF) as i32 - 256) * 32 - 8192) as f64,
            kv_ptat: sbits(ee[0x32] >> 10, 6) as f64 / 4096.0,
            kt_ptat: sbits(ee[0x32], 10) as f64 / 8.0,
            v_ptat25: ee[0x31] as i16 as f64,
            alpha_ptat: (ee[0x10] >> 12) as f64 / 4.0 + 8.0,
            gain_ee: ee[0x30] as i16 as f64,
            tgc: sbits(ee[0x3C], 8) as f64 / 32.0,
            res_ee: (ee[0x38] >> 12) & 0x3,
            ks_ta: sbits(ee[0x3C] >> 8, 8) as f64 / 8192.0,
            ..Params::default()
        };
        let step = (((ee[0x3F] >> 12) & 0x3) * 10) as f64;
        let ct3 = ((ee[0x3F] >> 4) & 0xF) as f64 * step;
        let ct4 = ct3 + ((ee[0x3F] >> 8) & 0xF) as f64 * step;
        p.ct = [-40.0, 0.0, ct3, ct4];
        let scale = pow2(((ee[0x3F] & 0xF) + 8) as f64);
        p.ks_to = [
            sbits(ee[0x3D], 8) as f64 / scale,
            sbits(ee[0x3D] >> 8, 8) as f64 / scale,
            sbits(ee[0x3E], 8) as f64 / scale,
            sbits(ee[0x3E] >> 8, 8) as f64 / scale,
        ];
        let k = p.ks_to;
        p.alpha_corr = [1.0 / (1.0 + k[0] * 40.0), 1.0, 1.0 + k[1] * ct3, (1.0 + k[1] * ct3) * (1.0 + k[2] * (ct4 - ct3))];
        let a0 = sbits(ee[0x39], 10) as f64 / pow2(((ee[0x20] >> 12) + 27) as f64);
        p.alpha_cp = [a0, a0 * (1.0 + sbits(ee[0x39] >> 10, 6) as f64 / 128.0)];
        let off0 = sbits(ee[0x3A], 10) as f64;
        p.offset_cp = [off0, off0 + sbits(ee[0x3A] >> 10, 6) as f64];
        let kta1 = (((ee[0x38] >> 4) & 0xF) + 8) as f64;
        let kvs = ((ee[0x38] >> 8) & 0xF) as f64;
        p.kta_cp = sbits(ee[0x3B], 8) as f64 / pow2(kta1);
        p.kv_cp = sbits(ee[0x3B] >> 8, 8) as f64 / pow2(kvs);
        p.cal_chess = ee[0x0A] & 0x0800 == 0;
        p.il_chess = [
            sbits(ee[0x35], 6) as f64 / 16.0,
            sbits(ee[0x35] >> 6, 5) as f64 / 2.0,
            sbits(ee[0x35] >> 11, 5) as f64 / 8.0,
        ];
        let nib = |base: usize, i: usize| sbits(ee[base + (i >> 2)] >> (4 * (i % 4)), 4) as i8;
        for i in 0..ROWS {
            p.occ_row[i] = nib(0x12, i);
            p.acc_row[i] = nib(0x22, i);
        }
        for j in 0..COLUMNS {
            p.occ_col[j] = nib(0x18, j);
            p.acc_col[j] = nib(0x28, j);
        }
        p.occ_scales = [(ee[0x10] >> 8) & 0xF, (ee[0x10] >> 4) & 0xF, ee[0x10] & 0xF];
        p.acc_scales = [(ee[0x20] >> 8) & 0xF, (ee[0x20] >> 4) & 0xF, ee[0x20] & 0xF];
        p.offset_ref = ee[0x11] as i16 as f64;
        p.alpha_ref = ee[0x21] as f64;
        p.alpha_div = pow2(((ee[0x20] >> 12) + 30) as f64);
        p.kta_rc = [
            sbits(ee[0x36] >> 8, 8) as f64,
            sbits(ee[0x37] >> 8, 8) as f64,
            sbits(ee[0x36], 8) as f64,
            sbits(ee[0x37], 8) as f64,
        ];
        p.kta_scale1 = pow2(kta1);
        p.kta_scale2 = pow2((ee[0x38] & 0xF) as f64);
        p.kv_t = [
            sbits(ee[0x34] >> 12, 4) as f64,
            sbits(ee[0x34] >> 4, 4) as f64,
            sbits(ee[0x34] >> 8, 4) as f64,
            sbits(ee[0x34], 4) as f64,
        ];
        p.kv_scale = pow2(kvs);
        self.p = p;
    }

    /// Offset, alpha, Kta and Kv of pixel index `px` (datasheet 11.1.3–11.1.6).
    fn pixel_params(&self, px: usize) -> (f64, f64, f64, f64) {
        let p = &self.p;
        let w = self.ee[0x40 + px];
        let (i, j) = (px / COLUMNS, px % COLUMNS);
        let s = p.occ_scales;
        let offset = p.offset_ref
            + p.occ_row[i] as f64 * pow2(s[0] as f64)
            + p.occ_col[j] as f64 * pow2(s[1] as f64)
            + sbits(w >> 10, 6) as f64 * pow2(s[2] as f64);
        let s = p.acc_scales;
        let alpha = (p.alpha_ref
            + p.acc_row[i] as f64 * pow2(s[0] as f64)
            + p.acc_col[j] as f64 * pow2(s[1] as f64)
            + sbits(w >> 4, 6) as f64 * pow2(s[2] as f64))
            / p.alpha_div;
        let split = 2 * (i % 2) + (j % 2);
        let kta = (p.kta_rc[split] + sbits(w >> 1, 3) as f64 * p.kta_scale2) / p.kta_scale1;
        let kv = p.kv_t[split] / p.kv_scale;
        (offset, alpha, kta, kv)
    }

    fn wait_new_data<D: DelayNs>(&mut self, delay: &mut D) -> Result<u16, Mlx90640Error<I2C::Error>> {
        let timeout = 3 * self.period_ms()? + 100;
        let mut waited = 0;
        loop {
            let status = self.read_word(REG_STATUS)?;
            if status & STAT_NEW_DATA != 0 {
                return Ok(status);
            }
            if waited >= timeout {
                return Err(Mlx90640Error::Timeout);
            }
            delay.delay_ms(POLL_MS);
            waited += POLL_MS;
        }
    }

    fn clear_new_data(&mut self) -> Result<(), Mlx90640Error<I2C::Error>> {
        let status = self.read_word(REG_STATUS)?;
        self.write_word(REG_STATUS, status & !(STAT_NEW_DATA | STAT_START))
    }

    fn read_ram(&mut self, out: &mut [i16; MLX90640_RAM_WORDS]) -> Result<(), Mlx90640Error<I2C::Error>> {
        let mut words = [0u16; MLX90640_RAM_WORDS];
        self.read_words(RAM_BASE, &mut words)?;
        for (o, w) in out.iter_mut().zip(words.iter()) {
            *o = *w as i16;
        }
        Ok(())
    }

    /// Wait for a subpage, read RAM and control register 1, clear `new_data`.
    fn acquire<D: DelayNs>(&mut self, delay: &mut D, ram: &mut [i16; MLX90640_RAM_WORDS]) -> Result<(u8, u16), Mlx90640Error<I2C::Error>> {
        let status = self.wait_new_data(delay)?;
        self.read_ram(ram)?;
        self.clear_new_data()?;
        let control = self.read_word(REG_CONTROL1)?;
        Ok(((status & STAT_SUBPAGE) as u8, control))
    }

    fn vdd_ta(&self, ram: &[i16], control: u16) -> (f64, f64) {
        let p = &self.p;
        let res_corr = pow2(p.res_ee as f64) / pow2(((control & CTRL_RES_MASK) >> 10) as f64);
        let vdd = (res_corr * ram[810] as f64 - p.vdd25) / p.k_vdd + 3.3;
        let ptat = ram[800] as f64;
        let ptat_art = (ptat / (ptat * p.alpha_ptat + ram[768] as f64)) * 262144.0;
        let ta = (ptat_art / (1.0 + p.kv_ptat * (vdd - 3.3)) - p.v_ptat25) / p.kt_ptat + 25.0;
        (vdd, ta)
    }

    /// Compute To of the pixels measured in `subpage` into `out` (datasheet
    /// 11.2.2); only pixel `only` when given. Returns Ta.
    fn compute(&self, subpage: u8, ram: &[i16], control: u16, out: &mut [f32], only: Option<usize>) -> f64 {
        let p = &self.p;
        let (vdd, ta) = self.vdd_ta(ram, control);
        let dta = ta - 25.0;
        let dvdd = vdd - 3.3;
        let gain = p.gain_ee / ram[778] as f64;
        let chess = control & CTRL_CHESS != 0;
        let same_mode = chess == p.cal_chess;
        let cp_scale = (1.0 + p.kta_cp * dta) * (1.0 + p.kv_cp * dvdd);
        let cp = [
            ram[776] as f64 * gain - p.offset_cp[0] * cp_scale,
            ram[808] as f64 * gain - (p.offset_cp[1] + if same_mode { 0.0 } else { p.il_chess[0] }) * cp_scale,
        ];
        let tr = self.tr.unwrap_or(ta - TA_SHIFT);
        let ta4 = libm::pow(ta + 273.15, 4.0);
        let tr4 = libm::pow(tr + 273.15, 4.0);
        let eps = self.emissivity;
        let ta_tr = tr4 - (tr4 - ta4) / eps;
        let ks_ta = 1.0 + p.ks_ta * dta;
        let ks2 = p.ks_to[1];
        let range = match only {
            Some(px) => px..px + 1,
            None => 0..MLX90640_PIXELS,
        };
        for px in range {
            let il = (px / COLUMNS) % 2;
            let pattern = if chess { il ^ (px % 2) } else { il };
            if pattern != subpage as usize {
                continue;
            }
            let slot = if only.is_some() { 0 } else { px };
            if self.ee[0x40 + px] == 0 {
                out[slot] = f32::NAN;
                continue;
            }
            let (offset, alpha, kta, kv) = self.pixel_params(px);
            let mut ir = ram[px] as f64 * gain - offset * (1.0 + kta * dta) * (1.0 + kv * dvdd);
            if !same_mode {
                let q = |n: usize| (n / 4) as f64;
                let conv = (q(px + 2) - q(px + 3) + q(px + 1) - q(px)) * (1.0 - 2.0 * il as f64);
                ir += p.il_chess[2] * (2.0 * il as f64 - 1.0) - p.il_chess[1] * conv;
            }
            ir = ir / eps - p.tgc * cp[pattern];
            let a = (alpha - p.tgc * p.alpha_cp[pattern]) * ks_ta;
            let sx = ks2 * root4(a * a * a * ir + a * a * a * a * ta_tr);
            let mut to = root4(ir / (a * (1.0 - ks2 * 273.15) + sx) + ta_tr) - 273.15;
            if to < 0.0 || to >= p.ct[2] {
                let r = if to < 0.0 { 0 } else if to < p.ct[3] { 2 } else { 3 };
                to = root4(ir / (a * p.alpha_corr[r] * (1.0 + p.ks_to[r] * (to - p.ct[r]))) + ta_tr) - 273.15;
            }
            out[slot] = to as f32;
        }
        ta
    }

    fn is_bad(&self, px: usize) -> bool {
        let w = self.ee[0x40 + px];
        w == 0 || w & 1 == 1
    }

    fn correct_frame(&self, frame: &mut [f32; MLX90640_PIXELS]) {
        let plain = *frame;
        for (px, slot) in frame.iter_mut().enumerate() {
            if !self.is_bad(px) {
                continue;
            }
            let (i, j) = ((px / COLUMNS) as i32, (px % COLUMNS) as i32);
            let (mut sum, mut n) = (0.0f32, 0);
            for (di, dj) in [(-1, 0), (1, 0), (0, -1), (0, 1)] {
                let (r, c) = (i + di, j + dj);
                if r < 0 || r >= ROWS as i32 || c < 0 || c >= COLUMNS as i32 {
                    continue;
                }
                let q = (r * COLUMNS as i32 + c) as usize;
                if self.is_bad(q) || plain[q].is_nan() {
                    continue;
                }
                sum += plain[q];
                n += 1;
            }
            *slot = if n > 0 { sum / n as f32 } else { f32::NAN };
        }
    }

    /// Read a complete thermal image: waits for two subpages (clearing
    /// `new_data` after each) and computes every pixel into `frame` — 768
    /// temperatures in °C, row-major (24 rows × 32 columns); failed pixels
    /// (EEPROM word `0x0000`) are NaN. Fails with [`Mlx90640Error::Timeout`]
    /// when no subpage arrives within three refresh periods.
    pub fn read_frame<D: DelayNs>(&mut self, delay: &mut D, frame: &mut [f32; MLX90640_PIXELS]) -> Result<(), Mlx90640Error<I2C::Error>> {
        frame.fill(f32::NAN);
        let mut ram = [0i16; MLX90640_RAM_WORDS];
        for _ in 0..2 {
            let (subpage, control) = self.acquire(delay, &mut ram)?;
            self.compute(subpage, &ram, control, frame, None);
        }
        if self.correct {
            self.correct_frame(frame);
        }
        Ok(())
    }

    /// Read the ambient (sensor) temperature Ta in °C from a new subpage.
    pub fn read_ambient<D: DelayNs>(&mut self, delay: &mut D) -> Result<f32, Mlx90640Error<I2C::Error>> {
        let mut ram = [0i16; MLX90640_RAM_WORDS];
        let (_, control) = self.acquire(delay, &mut ram)?;
        Ok(self.vdd_ta(&ram, control).1 as f32)
    }

    /// Consume the driver and return the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.i2c
    }
}

/// MLX90640 — full interface: extends [`Mlx90640Minimal`] with subpages,
/// single pixels, raw RAM, `new_data` handling, refresh rate, resolution,
/// reading pattern, subpage mode, emissivity, reflected temperature, step
/// mode, bad pixels, the I²C address (EEPROM) and raw registers.
pub struct Mlx90640Full<I2C> {
    inner: Mlx90640Minimal<I2C>,
}

impl<I2C: I2c> Mlx90640Full<I2C> {
    /// Construct the driver for slave address `addr`. Makes no bus access;
    /// call [`Self::init`].
    pub fn new(i2c: I2C, addr: u8) -> Self {
        Self { inner: Mlx90640Minimal::new(i2c, addr) }
    }

    /// Wait the start-up time and read the EEPROM calibration.
    pub fn init<D: DelayNs>(&mut self, delay: &mut D) -> Result<(), Mlx90640Error<I2C::Error>> {
        self.inner.init(delay)
    }

    /// Read a complete thermal image (see [`Mlx90640Minimal::read_frame`]).
    pub fn read_frame<D: DelayNs>(&mut self, delay: &mut D, frame: &mut [f32; MLX90640_PIXELS]) -> Result<(), Mlx90640Error<I2C::Error>> {
        self.inner.read_frame(delay, frame)
    }

    /// Read the ambient (sensor) temperature in °C from a new subpage.
    pub fn read_ambient<D: DelayNs>(&mut self, delay: &mut D) -> Result<f32, Mlx90640Error<I2C::Error>> {
        self.inner.read_ambient(delay)
    }

    /// Read and compute one subpage into `values` (768 temperatures in °C;
    /// only the pixels of the subpage are valid, the others NaN). Returns
    /// the subpage number (0 or 1).
    pub fn read_subpage<D: DelayNs>(&mut self, delay: &mut D, values: &mut [f32; MLX90640_PIXELS]) -> Result<u8, Mlx90640Error<I2C::Error>> {
        values.fill(f32::NAN);
        let mut ram = [0i16; MLX90640_RAM_WORDS];
        let (subpage, control) = self.inner.acquire(delay, &mut ram)?;
        self.inner.compute(subpage, &ram, control, values, None);
        Ok(subpage)
    }

    /// Temperature in °C of one pixel (`row` 0–23, `column` 0–31): reads
    /// subpages until the one holding the pixel arrives and computes only
    /// that pixel (no frame buffer is kept). Bad-pixel correction does not
    /// apply here; a failed pixel reads NaN.
    pub fn read_pixel<D: DelayNs>(&mut self, delay: &mut D, row: u8, column: u8) -> Result<f32, Mlx90640Error<I2C::Error>> {
        if row as usize >= ROWS || column as usize >= COLUMNS {
            return Err(Mlx90640Error::InvalidArgument);
        }
        let px = row as usize * COLUMNS + column as usize;
        let mut ram = [0i16; MLX90640_RAM_WORDS];
        let mut out = [f32::NAN; 1];
        for _ in 0..2 {
            let (subpage, control) = self.inner.acquire(delay, &mut ram)?;
            let il = row as usize % 2;
            let pattern = if control & CTRL_CHESS != 0 { il ^ (px % 2) } else { il };
            if pattern == subpage as usize {
                self.inner.compute(subpage, &ram, control, &mut out, Some(px));
                return Ok(out[0]);
            }
        }
        Err(Mlx90640Error::Timeout)
    }

    /// Read the RAM block `0x0400`–`0x073F` (832 signed words) without
    /// waiting for new data.
    pub fn read_raw(&mut self, out: &mut [i16; MLX90640_RAM_WORDS]) -> Result<(), Mlx90640Error<I2C::Error>> {
        self.inner.read_ram(out)
    }

    /// Report `new_data` in the status register.
    pub fn data_ready(&mut self) -> Result<bool, Mlx90640Error<I2C::Error>> {
        Ok(self.inner.read_word(REG_STATUS)? & STAT_NEW_DATA != 0)
    }

    /// Clear `new_data` in the status register.
    pub fn clear_data_ready(&mut self) -> Result<(), Mlx90640Error<I2C::Error>> {
        self.inner.clear_new_data()
    }

    fn update_control(&mut self, mask: u16, value: u16) -> Result<(), Mlx90640Error<I2C::Error>> {
        let c = self.inner.read_word(REG_CONTROL1)?;
        self.inner.write_word(REG_CONTROL1, (c & !mask) | value)
    }

    /// Set the subpage refresh rate: 0.5, 1, 2, 4, 8, 16, 32 or 64 Hz
    /// (control register 1 bits 9:7, RAM — not the EEPROM).
    pub fn set_refresh_rate(&mut self, hertz: f32) -> Result<(), Mlx90640Error<I2C::Error>> {
        let code = (0..8u16).find(|&c| libm::fabs(0.5 * (1u32 << c) as f64 - hertz as f64) < 1e-6);
        let code = code.ok_or(Mlx90640Error::InvalidArgument)?;
        self.update_control(CTRL_RATE_MASK, code << 7)
    }

    /// Read the subpage refresh rate in Hz (0.5–64).
    pub fn get_refresh_rate(&mut self) -> Result<f32, Mlx90640Error<I2C::Error>> {
        let c = self.inner.read_word(REG_CONTROL1)?;
        Ok(0.5 * (1u32 << ((c & CTRL_RATE_MASK) >> 7)) as f32)
    }

    /// Set the ADC resolution (16–19 bits); the driver corrects for it in
    /// the calculation.
    pub fn set_resolution(&mut self, bits: u8) -> Result<(), Mlx90640Error<I2C::Error>> {
        if !(16..=19).contains(&bits) {
            return Err(Mlx90640Error::InvalidArgument);
        }
        self.update_control(CTRL_RES_MASK, ((bits - 16) as u16) << 10)
    }

    /// Read the ADC resolution in bits (16–19).
    pub fn get_resolution(&mut self) -> Result<u8, Mlx90640Error<I2C::Error>> {
        Ok(16 + ((self.inner.read_word(REG_CONTROL1)? & CTRL_RES_MASK) >> 10) as u8)
    }

    /// Select the reading pattern: `true` for the chess pattern (factory
    /// calibration), `false` for the interleaved mode (offset correction
    /// applied, lower accuracy).
    pub fn set_chess_mode(&mut self, chess: bool) -> Result<(), Mlx90640Error<I2C::Error>> {
        self.update_control(CTRL_CHESS, if chess { CTRL_CHESS } else { 0 })
    }

    /// Select alternating subpages or a repeated single subpage.
    pub fn set_subpage_mode(&mut self, mode: Mlx90640SubpageMode) -> Result<(), Mlx90640Error<I2C::Error>> {
        let value = match mode {
            Mlx90640SubpageMode::Alternate => CTRL_SUBPAGES,
            Mlx90640SubpageMode::Subpage0 => CTRL_SUBPAGES | CTRL_REPEAT,
            Mlx90640SubpageMode::Subpage1 => CTRL_SUBPAGES | CTRL_REPEAT | 1 << 4,
        };
        self.update_control(CTRL_SUBPAGES | CTRL_REPEAT | CTRL_SELECT_MASK, value)
    }

    /// Set the driver-side emissivity (0.1–1.0).
    pub fn set_emissivity(&mut self, epsilon: f32) -> Result<(), Mlx90640Error<I2C::Error>> {
        if !(0.1..=1.0).contains(&epsilon) {
            return Err(Mlx90640Error::InvalidArgument);
        }
        self.inner.emissivity = epsilon as f64;
        Ok(())
    }

    /// Emissivity used in the calculation.
    pub fn get_emissivity(&self) -> f32 {
        self.inner.emissivity as f32
    }

    /// Set the reflected temperature Tr in °C; `None` selects the default
    /// Ta − 8 °C.
    pub fn set_reflected_temperature(&mut self, celsius: Option<f32>) {
        self.inner.tr = celsius.map(|c| c as f64);
    }

    /// Start a measurement in step mode (sets `start_of_measurement`).
    pub fn step_measurement(&mut self) -> Result<(), Mlx90640Error<I2C::Error>> {
        let s = self.inner.read_word(REG_STATUS)?;
        self.inner.write_word(REG_STATUS, (s | STAT_START) & !STAT_NEW_DATA)
    }

    /// Write the failed (EEPROM word `0x0000`) and outlier pixels into `out`
    /// as frame indices (row × 32 + column). Returns the number of bad
    /// pixels, which may exceed `out.len()` (only `out.len()` are written).
    pub fn bad_pixels(&self, out: &mut [u16]) -> usize {
        let mut n = 0;
        for px in 0..MLX90640_PIXELS {
            if self.inner.is_bad(px) {
                if n < out.len() {
                    out[n] = px as u16;
                }
                n += 1;
            }
        }
        n
    }

    /// Replace failed and outlier pixels in `read_frame` by the mean of
    /// their valid horizontal and vertical neighbours (default off).
    pub fn correct_bad_pixels(&mut self, on: bool) {
        self.inner.correct = on;
    }

    /// Program a new I²C address (0x01–0x7F) into EEPROM `0x240F`, effective
    /// after a power cycle: erase (`0x0000`), wait 5 ms, write, wait 5 ms.
    /// The EEPROM allows about 10 write cycles; refused with
    /// [`Mlx90640Error::EepromGuard`] unless `allow_eeprom_write`.
    pub fn set_i2c_address<D: DelayNs>(&mut self, delay: &mut D, address: u8, allow_eeprom_write: bool) -> Result<(), Mlx90640Error<I2C::Error>> {
        if !(0x01..=0x7F).contains(&address) {
            return Err(Mlx90640Error::InvalidArgument);
        }
        if !allow_eeprom_write {
            return Err(Mlx90640Error::EepromGuard);
        }
        let old = self.inner.read_word(EE_I2C_ADDRESS)?;
        self.inner.write_word(EE_I2C_ADDRESS, 0x0000)?;
        delay.delay_ms(EEPROM_WRITE_MS);
        self.inner.write_word(EE_I2C_ADDRESS, (old & 0xFF00) | address as u16)?;
        delay.delay_ms(EEPROM_WRITE_MS);
        Ok(())
    }

    /// Read a raw 16-bit word (diagnostics).
    pub fn read_register(&mut self, address: u16) -> Result<u16, Mlx90640Error<I2C::Error>> {
        self.inner.read_word(address)
    }

    /// Write a raw 16-bit word (diagnostics); the EEPROM region
    /// `0x2400`–`0x273F` is refused with [`Mlx90640Error::Protected`].
    pub fn write_register(&mut self, address: u16, value: u16) -> Result<(), Mlx90640Error<I2C::Error>> {
        if (EE_BASE..=EE_LAST).contains(&address) {
            return Err(Mlx90640Error::Protected);
        }
        self.inner.write_word(address, value)
    }

    /// Consume the driver and return the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.inner.release()
    }
}

#[cfg(test)]
mod tests {
    //! The EEPROM holds the calibration words of datasheet Table 12 and every
    //! pixel word of pixel (12, 16); the RAM holds the input data of Table 11.
    //! The datasheet prints To = 80.36 °C for pixel (12, 16), but that number
    //! uses pix_OS_CP_SP1 = 21.63, an arithmetic slip (its formula gives
    //! 25.78); with the pixel's own subpage-0 compensation pixel the same
    //! steps give 80.153 °C.
    extern crate std;
    use super::*;
    use core::cell::RefCell;
    use embedded_hal::i2c::{ErrorKind, ErrorType, Operation};
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use std::collections::HashMap;
    use std::rc::Rc;
    use std::vec::Vec as StdVec;

    const CAL: [u16; 48] = [0x4210, 0xFFBB, 0x0202, 0xF202, 0xF2F2, 0xE2E2, 0xD1E1, 0xB1D1,
        0xF10F, 0xF00F, 0xE0EF, 0xE0EF, 0xE1E1, 0xF3F2, 0xF404, 0xE504,
        0x79A6, 0x2F44, 0xFFDD, 0x2210, 0x3333, 0x2233, 0xEF01, 0x9ACC,
        0xEEDC, 0x10FF, 0x2221, 0x3333, 0x2333, 0x0112, 0xEEFF, 0xBBDD,
        0x18EF, 0x2FF1, 0x5952, 0x9D68, 0x5454, 0x0994, 0x6956, 0x5354,
        0x2363, 0xE446, 0xFBB5, 0x044B, 0xF020, 0x9797, 0x9797, 0x2889];
    const PIXEL_WORD: u16 = 0x08A0;
    const FAILED: usize = 5;
    const OUTLIER: usize = 100;
    const EXAMPLE: usize = 11 * 32 + 15;
    const EXAMPLE_TO: f64 = 80.153;

    /// MLX90640 model: clearing `new_data` makes the other subpage available.
    struct State {
        words: HashMap<u16, u16>,
        auto_new_data: bool,
        max_read: usize,
        writes: StdVec<(u16, u16)>,
    }

    impl State {
        fn w(&self, a: u16) -> u16 {
            *self.words.get(&a).unwrap_or(&0)
        }
        fn ram(&self) -> [i16; MLX90640_RAM_WORDS] {
            let mut r = [0i16; MLX90640_RAM_WORDS];
            for (i, v) in r.iter_mut().enumerate() {
                *v = self.w(0x0400 + i as u16) as i16;
            }
            r
        }
        fn write(&mut self, reg: u16, v: u16) {
            self.writes.push((reg, v));
            if reg == 0x8000 {
                let old = self.w(0x8000);
                if v & 0x0008 == 0 && old & 0x0008 != 0 {
                    let n = ((old ^ 1) & 7) | if self.auto_new_data { 8 } else { 0 };
                    self.words.insert(0x8000, n);
                }
                return;
            }
            self.words.insert(reg, v);
        }
    }

    #[derive(Clone)]
    struct WordBus(Rc<RefCell<State>>);

    impl WordBus {
        fn new() -> Self {
            let mut words = HashMap::new();
            for (a, v) in [(0x240C, 0x1901), (0x240F, 0xBE33), (0x800D, 0x1901), (0x8000, 0x0008)] {
                words.insert(a, v);
            }
            for (i, v) in CAL.iter().enumerate() {
                words.insert(0x2410 + i as u16, *v);
            }
            for px in 0..768u16 {
                words.insert(0x2440 + px, PIXEL_WORD);
                words.insert(0x0400 + px, 609);
            }
            words.insert(0x2440 + FAILED as u16, 0);
            words.insert(0x2440 + OUTLIER as u16, PIXEL_WORD | 1);
            for (a, v) in [(0x0700, 0x4BF2), (0x0708, 0xFFCA), (0x070A, 0x1881), (0x0720, 0x06AF), (0x0728, 0xFFC8), (0x072A, 0xCCC5)] {
                words.insert(a, v);
            }
            WordBus(Rc::new(RefCell::new(State { words, auto_new_data: true, max_read: 0, writes: StdVec::new() })))
        }
        fn st(&self) -> std::cell::RefMut<'_, State> {
            self.0.borrow_mut()
        }
    }

    impl ErrorType for WordBus {
        type Error = ErrorKind;
    }

    impl I2c for WordBus {
        fn transaction(&mut self, _addr: u8, ops: &mut [Operation<'_>]) -> Result<(), ErrorKind> {
            let mut st = self.0.borrow_mut();
            let mut ptr = 0u16;
            for op in ops {
                match op {
                    Operation::Write(d) => {
                        ptr = u16::from_be_bytes([d[0], d[1]]);
                        if d.len() >= 4 {
                            st.write(ptr, u16::from_be_bytes([d[2], d[3]]));
                        }
                    }
                    Operation::Read(buf) => {
                        st.max_read = st.max_read.max(buf.len());
                        for i in 0..buf.len() / 2 {
                            let w = st.w(ptr + i as u16).to_be_bytes();
                            buf[2 * i] = w[0];
                            buf[2 * i + 1] = w[1];
                        }
                    }
                }
            }
            Ok(())
        }
    }

    fn near(a: f64, b: f64, tol: f64) -> bool {
        (a - b).abs() <= tol
    }

    #[test]
    fn calibration_and_worked_example() {
        let bus = WordBus::new();
        let mut d = NoopDelay::new();
        let mut m = Mlx90640Minimal::new(bus.clone(), MLX90640_I2C_ADDRESS);
        assert_eq!(bus.st().max_read, 0);
        m.init(&mut d).unwrap();
        assert!(bus.st().max_read <= 64 && bus.st().writes.is_empty());
        let (vdd, ta) = m.vdd_ta(&bus.st().ram(), 0x1901);
        assert!(near(vdd, 3.3186237, 1e-6) && near(ta, 39.184, 1e-3));
        let p = m.p;
        assert!(p.k_vdd == -3168.0 && p.vdd25 == -13056.0 && p.kt_ptat == 42.25 && p.v_ptat25 == 12273.0 && p.alpha_ptat == 9.0);
        let (off, alpha, kta, kv) = m.pixel_params(EXAMPLE);
        assert!(off == -75.0 && near(alpha, 1.26223312690854e-07, 1e-15) && kta == 0.005126953125 && kv == 0.5);
        assert!(p.gain_ee == 6383.0 && p.tgc == 1.0 && p.ks_ta == -0.001953125 && p.res_ee == 2);
        assert!(p.ct == [-40.0, 0.0, 160.0, 320.0] && near(p.ks_to[1], -0.00080108642578125, 1e-12));
        assert!(p.offset_cp == [-75.0, -77.0] && near(p.alpha_cp[0], 4.07453626394272e-09, 1e-18));
        assert!(near(p.alpha_cp[1], 3.85171006200835e-09, 1e-18) && p.kta_cp == 0.00457763671875 && p.kv_cp == 0.5);
        assert!(p.il_chess == [1.25, 3.0, 0.125] && p.cal_chess);

        let mut frame = [0f32; MLX90640_PIXELS];
        m.read_frame(&mut d, &mut frame).unwrap();
        assert!(near(frame[EXAMPLE] as f64, EXAMPLE_TO, 0.01));
        assert!(frame[FAILED].is_nan() && frame.iter().filter(|t| !t.is_nan()).count() == 767);
        assert_eq!(bus.st().writes.iter().filter(|(r, v)| *r == 0x8000 && v & 8 == 0).count(), 2);
        assert!(bus.st().max_read <= 64);
        assert!(near(m.read_ambient(&mut d).unwrap() as f64, 39.184, 1e-3));
        bus.st().auto_new_data = false;
        bus.st().words.insert(0x8000, 0);
        assert!(matches!(m.read_frame(&mut d, &mut frame), Err(Mlx90640Error::Timeout)));
    }

    fn full() -> (WordBus, Mlx90640Full<WordBus>, NoopDelay) {
        let bus = WordBus::new();
        let mut d = NoopDelay::new();
        let mut f = Mlx90640Full::new(bus.clone(), MLX90640_I2C_ADDRESS);
        f.init(&mut d).unwrap();
        (bus, f, d)
    }

    #[test]
    fn subpages_pixel_raw() {
        let (bus, mut f, mut d) = full();
        let mut v = [0f32; MLX90640_PIXELS];
        assert_eq!(f.read_subpage(&mut d, &mut v).unwrap(), 0);
        assert!(v[EXAMPLE - 1].is_nan() && near(v[EXAMPLE] as f64, EXAMPLE_TO, 0.01));
        assert_eq!(f.read_subpage(&mut d, &mut v).unwrap(), 1);
        assert!(!v[EXAMPLE - 1].is_nan() && v[EXAMPLE].is_nan());
        // Next subpage is 0 again; pixel (11, 15) is in subpage 0.
        assert!(near(f.read_pixel(&mut d, 11, 15).unwrap() as f64, EXAMPLE_TO, 0.01));
        // Next is subpage 1; pixel (11, 15) needs a second subpage.
        assert!(near(f.read_pixel(&mut d, 11, 15).unwrap() as f64, EXAMPLE_TO, 0.01));
        assert!(matches!(f.read_pixel(&mut d, 24, 0), Err(Mlx90640Error::InvalidArgument)));
        let mut raw = [0i16; MLX90640_RAM_WORDS];
        f.read_raw(&mut raw).unwrap();
        assert!(raw[810] == -13115 && raw[367] == 609);

        bus.st().words.insert(0x8000, 0x0009);
        assert!(f.data_ready().unwrap());
        f.clear_data_ready().unwrap();
        assert_eq!(*bus.st().writes.last().unwrap(), (0x8000, 0x0001));
        bus.st().words.insert(0x8000, 0);
        assert!(!f.data_ready().unwrap());
    }

    #[test]
    fn control_register() {
        let (bus, mut f, _d) = full();
        f.set_refresh_rate(4.0).unwrap();
        assert!(bus.st().w(0x800D) == 0x1981 && f.get_refresh_rate().unwrap() == 4.0);
        assert!(matches!(f.set_refresh_rate(3.0), Err(Mlx90640Error::InvalidArgument)));
        f.set_refresh_rate(2.0).unwrap();
        f.set_resolution(16).unwrap();
        assert!(bus.st().w(0x800D) == 0x1101 && f.get_resolution().unwrap() == 16);
        let ram = bus.st().ram();
        let vdd = f.inner.vdd_ta(&ram, 0x1101).0;
        assert!(near(vdd, (4.0 * -13115.0 + 13056.0) / -3168.0 + 3.3, 1e-9));
        assert!(matches!(f.set_resolution(20), Err(Mlx90640Error::InvalidArgument)));
        f.set_resolution(18).unwrap();
        f.set_chess_mode(false).unwrap();
        assert_eq!(bus.st().w(0x800D), 0x0901);
        f.set_chess_mode(true).unwrap();
        f.set_subpage_mode(Mlx90640SubpageMode::Subpage1).unwrap();
        assert_eq!(bus.st().w(0x800D), 0x1919);
        f.set_subpage_mode(Mlx90640SubpageMode::Subpage0).unwrap();
        assert_eq!(bus.st().w(0x800D), 0x1909);
        f.set_subpage_mode(Mlx90640SubpageMode::Alternate).unwrap();
        assert_eq!(bus.st().w(0x800D), 0x1901);
        bus.st().words.insert(0x8000, 0);
        f.step_measurement().unwrap();
        assert_eq!(*bus.st().writes.last().unwrap(), (0x8000, 0x0020));
    }

    #[test]
    fn emissivity_reflected_bad_pixels() {
        let (bus, mut f, mut d) = full();
        let mut v = [0f32; MLX90640_PIXELS];
        assert!(f.set_emissivity(0.05).is_err() && f.set_emissivity(1.1).is_err());
        f.set_emissivity(0.95).unwrap();
        assert_eq!(f.get_emissivity(), 0.95);
        bus.st().words.insert(0x8000, 0x0008);
        f.read_subpage(&mut d, &mut v).unwrap();
        assert!(v[EXAMPLE] as f64 > EXAMPLE_TO + 0.5);
        f.set_emissivity(0.9).unwrap();
        f.set_reflected_temperature(Some(60.0));
        bus.st().words.insert(0x8000, 0x0008);
        f.read_subpage(&mut d, &mut v).unwrap();
        let hot = v[EXAMPLE];
        f.set_reflected_temperature(None);
        bus.st().words.insert(0x8000, 0x0008);
        f.read_subpage(&mut d, &mut v).unwrap();
        assert!(hot < v[EXAMPLE]);
        f.set_emissivity(1.0).unwrap();

        let mut bad = [0u16; 4];
        assert_eq!(f.bad_pixels(&mut bad), 2);
        assert_eq!(&bad[..2], &[FAILED as u16, OUTLIER as u16]);
        let mut plain = [0f32; MLX90640_PIXELS];
        bus.st().words.insert(0x8000, 0x0008);
        f.read_frame(&mut d, &mut plain).unwrap();
        f.correct_bad_pixels(true);
        bus.st().words.insert(0x8000, 0x0008);
        f.read_frame(&mut d, &mut v).unwrap();
        let exp = (plain[FAILED - 1] + plain[FAILED + 1] + plain[FAILED + 32]) / 3.0;
        assert!(near(v[FAILED] as f64, exp as f64, 1e-4));
        let exp = (plain[OUTLIER - 32] + plain[OUTLIER + 32] + plain[OUTLIER - 1] + plain[OUTLIER + 1]) / 4.0;
        assert!(!plain[OUTLIER].is_nan() && near(v[OUTLIER] as f64, exp as f64, 1e-4));
    }

    #[test]
    fn address_and_registers() {
        let (bus, mut f, mut d) = full();
        assert!(matches!(f.set_i2c_address(&mut d, 0x34, false), Err(Mlx90640Error::EepromGuard)));
        assert!(matches!(f.set_i2c_address(&mut d, 0x80, true), Err(Mlx90640Error::InvalidArgument)));
        bus.st().writes.clear();
        f.set_i2c_address(&mut d, 0x34, true).unwrap();
        assert_eq!(bus.st().writes, [(0x240F, 0x0000), (0x240F, 0xBE34)]);
        assert_eq!(f.read_register(0x800D).unwrap(), 0x1901);
        f.write_register(0x800D, 0x1981).unwrap();
        assert_eq!(bus.st().w(0x800D), 0x1981);
        assert!(matches!(f.write_register(0x2410, 0), Err(Mlx90640Error::Protected)));
    }
}
