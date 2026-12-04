//! MLX90632 — far-infrared (FIR) thermometer (Melexis).
//!
//! Miniature factory-calibrated contactless thermometer: object temperature
//! (−20…+85 °C standard, ±0.2 °C in 35–42 °C on the medical version) and the
//! sensor (ambient) temperature over I²C (up to 1 MHz). Raw 16-bit RAM words
//! are converted with the factory calibration constants from the EEPROM: the
//! ambient temperature from a second-order polynomial, the object temperature
//! from a Stefan–Boltzmann equation solved iteratively (three passes) — see
//! `specs/temperature/mlx90632.md`.
//!
//! Register addresses are 16 bits (MSB first) and every register is a 16-bit
//! big-endian word; 32-bit calibration constants are stored low word first.
//! Calls that wait (EEPROM, new data, resets) take a [`DelayNs`] provider.

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;
use heapless::Vec;

use crate::connection::register;

const EE_ID0: u16 = 0x2405;
const EE_PRODUCT_CODE: u16 = 0x2409;
const EE_P_R: u16 = 0x240C;
const EE_KA: u16 = 0x242F;
const EE_HA: u16 = 0x2481;
const EE_MEAS_1: u16 = 0x24E1;
const EE_MEAS_2: u16 = 0x24E2;
const EE_FIRST: u16 = 0x2400;
const EE_LAST: u16 = 0x24FF;

const REG_CONTROL: u16 = 0x3001;
const REG_I2C_CMD: u16 = 0x3005;
const REG_STATUS: u16 = 0x3FFF;
const RAM_BASE: u16 = 0x4000; // RAM_1; RAM_n at RAM_BASE + n - 1

const CMD_RESET: u16 = 0x0006;
const CMD_EE_UNLOCK: u16 = 0x554C;
const STAT_NEW_DATA: u16 = 0x0001;
const STAT_BROWN_OUT: u16 = 0x0100;
const STAT_EEPROM_BUSY: u16 = 0x0200;
const CTRL_MODE: u16 = 0x0006;
const CTRL_SOC: u16 = 0x0008;
const CTRL_MEAS: u16 = 0x01F0;
const MEAS_EXTENDED: u16 = 0x11;
const REFRESH_MASK: u16 = 0x0700;

const NEW_DATA_TIMEOUT_MS: u32 = 7000;
const EEPROM_TIMEOUT_MS: u32 = 500;
const POLL_MS: u32 = 2;
const ITERATIONS: usize = 3;
const CHUNK_WORDS: usize = 8;

/// Default 7-bit slave address (ADDR low; `0x3B` with ADDR high).
pub const MLX90632_I2C_ADDRESS: u8 = 0x3A;

/// Errors from the MLX90632 driver.
#[derive(Debug)]
pub enum Mlx90632Error<E> {
    /// The underlying I²C bus returned an error.
    Bus(E),
    /// No new data within 7 s.
    Timeout,
    /// The EEPROM stayed busy for 500 ms.
    EepromBusy,
    /// An argument was out of range.
    InvalidArgument,
    /// `set_refresh_rate` without `allow_eeprom_write`.
    EepromGuard,
    /// `write_register` into the EEPROM region `0x2400`–`0x24FF`.
    Protected,
}

impl<E> From<E> for Mlx90632Error<E> {
    fn from(e: E) -> Self {
        Mlx90632Error::Bus(e)
    }
}

/// Operating mode (`REG_CONTROL` bits 2:1).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Mlx90632Mode {
    /// Halt (EEPROM operations).
    Halt = 0,
    /// Sleeping step mode.
    SleepStep = 1,
    /// Step mode.
    Step = 2,
    /// Continuous mode (default).
    Continuous = 3,
}

#[derive(Debug, Clone, Copy, Default)]
struct Calibration {
    p_r: f64,
    p_g: f64,
    p_t: f64,
    p_o: f64,
    ea: f64,
    eb: f64,
    fa: f64,
    fb: f64,
    ga: f64,
    gb: f64,
    ka: f64,
    ha: f64,
    hb: f64,
}

/// MLX90632 — minimal interface: object and ambient temperature with one call.
///
/// [`Self::init`] waits for the EEPROM copy, reads the calibration constants
/// once and sets `brown_out`; the chip stays in its default continuous
/// medical/standard measurement at the EEPROM refresh rate, emissivity 1.0.
pub struct Mlx90632Minimal<I2C> {
    i2c: I2C,
    addr: u8,
    cal: Calibration,
    emissivity: f64,
    extended: bool,
}

impl<I2C: I2c> Mlx90632Minimal<I2C> {
    /// Construct the driver for slave address `addr` (normally
    /// [`MLX90632_I2C_ADDRESS`]). Makes no bus access; call [`Self::init`].
    pub fn new(i2c: I2C, addr: u8) -> Self {
        Self { i2c, addr, cal: Calibration::default(), emissivity: 1.0, extended: false }
    }

    fn read_words(&mut self, address: u16, out: &mut [u16]) -> Result<(), Mlx90632Error<I2C::Error>> {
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

    fn read_word(&mut self, address: u16) -> Result<u16, Mlx90632Error<I2C::Error>> {
        let mut w = [0u16; 1];
        self.read_words(address, &mut w)?;
        Ok(w[0])
    }

    fn write_word(&mut self, address: u16, value: u16) -> Result<(), Mlx90632Error<I2C::Error>> {
        register::write_register(&mut self.i2c, self.addr, address as u32, 2, &value.to_be_bytes())?;
        Ok(())
    }

    fn wait_eeprom<D: DelayNs>(&mut self, delay: &mut D) -> Result<(), Mlx90632Error<I2C::Error>> {
        let mut waited = 0;
        loop {
            if self.read_word(REG_STATUS)? & STAT_EEPROM_BUSY == 0 {
                return Ok(());
            }
            if waited >= EEPROM_TIMEOUT_MS {
                return Err(Mlx90632Error::EepromBusy);
            }
            delay.delay_ms(1);
            waited += 1;
        }
    }

    fn init_device<D: DelayNs>(&mut self, delay: &mut D) -> Result<(), Mlx90632Error<I2C::Error>> {
        self.wait_eeprom(delay)?;
        let mut c = [0u16; (EE_KA - EE_P_R + 1) as usize];
        self.read_words(EE_P_R, &mut c)?;
        let s32 = |o: usize, shift: i32| ((c[o + 1] as u32) << 16 | c[o] as u32) as i32 as f64 / libm::pow(2.0, shift as f64);
        let s16 = |o: usize, shift: i32| c[o] as i16 as f64 / libm::pow(2.0, shift as f64);
        let mut h = [0u16; 2];
        self.read_words(EE_HA, &mut h)?;
        self.cal = Calibration {
            p_r: s32(0x00, 8),
            p_g: s32(0x02, 20),
            p_t: s32(0x04, 44),
            p_o: s32(0x06, 8),
            ea: s32(0x18, 16),
            eb: s32(0x1A, 8),
            fa: s32(0x1C, 46),
            fb: s32(0x1E, 36),
            ga: s32(0x20, 36),
            gb: s16(0x22, 10),
            ka: s16(0x23, 10),
            ha: h[0] as i16 as f64 / 16384.0,
            hb: h[1] as i16 as f64 / 1024.0,
        };
        let status = self.read_word(REG_STATUS)?;
        self.write_word(REG_STATUS, (status | STAT_BROWN_OUT) & !STAT_NEW_DATA)?;
        let control = self.read_word(REG_CONTROL)?;
        self.extended = (control & CTRL_MEAS) >> 4 == MEAS_EXTENDED;
        Ok(())
    }

    /// Wait for the EEPROM, read the calibration constants and set
    /// `brown_out`. Fails with [`Mlx90632Error::EepromBusy`] after 500 ms.
    pub fn init<D: DelayNs>(&mut self, delay: &mut D) -> Result<(), Mlx90632Error<I2C::Error>> {
        self.init_device(delay)
    }

    fn wait_new_data<D: DelayNs>(&mut self, delay: &mut D) -> Result<(), Mlx90632Error<I2C::Error>> {
        let mut waited = 0;
        loop {
            if self.read_word(REG_STATUS)? & STAT_NEW_DATA != 0 {
                return Ok(());
            }
            if waited >= NEW_DATA_TIMEOUT_MS {
                return Err(Mlx90632Error::Timeout);
            }
            delay.delay_ms(POLL_MS);
            waited += POLL_MS;
        }
    }

    fn ram(&mut self) -> Result<Vec<i16, 9>, Mlx90632Error<I2C::Error>> {
        let mut w = [0u16; 9];
        let (address, n) = if self.extended { (RAM_BASE + 51, 9) } else { (RAM_BASE + 3, 6) };
        self.read_words(address, &mut w[..n])?;
        Ok(w[..n].iter().map(|&v| v as i16).collect())
    }

    fn clear_new_data_inner(&mut self) -> Result<(), Mlx90632Error<I2C::Error>> {
        let s = self.read_word(REG_STATUS)?;
        self.write_word(REG_STATUS, s & !STAT_NEW_DATA)
    }

    fn acquire<D: DelayNs>(&mut self, delay: &mut D) -> Result<(u8, Vec<i16, 9>), Mlx90632Error<I2C::Error>> {
        self.wait_new_data(delay)?;
        let position = ((self.read_word(REG_STATUS)? >> 2) & 0x1F) as u8;
        let ram = self.ram()?;
        self.clear_new_data_inner()?;
        Ok((position, ram))
    }

    fn compute(&self, position: u8, r: &[i16]) -> (f32, f32) {
        let c = &self.cal;
        let r = |i: usize| r[i] as f64;
        let (amb_raw, ref_raw) = (r(2), r(5));
        let (s, fa) = if self.extended {
            ((r(0) - r(1) - r(3) + r(4)) / 2.0 + r(6) + r(7), c.fa / 2.0)
        } else if position == 2 {
            ((r(3) + r(4)) / 2.0, c.fa)
        } else {
            ((r(0) + r(1)) / 2.0, c.fa)
        };
        let vr_ta = ref_raw + c.gb * (amb_raw / 12.0);
        let amb = ((amb_raw / 12.0) / vr_ta) * 524288.0;
        let d = amb - c.p_r;
        let ambient = c.p_o + d / c.p_g + c.p_t * d * d;
        let vr_to = ref_raw + c.ka * (amb_raw / 12.0);
        let sto = ((s / 12.0) / vr_to) * 524288.0;
        let ta_dut = (amb - c.eb) / c.ea + 25.0;
        let ta_k = ta_dut + 273.15;
        let ta_k4 = ta_k * ta_k * ta_k * ta_k;
        let mut to = 25.0;
        for _ in 0..ITERATIONS {
            let alpha = self.emissivity * fa * c.ha * (1.0 + c.ga * (to - 25.0) + c.fb * (ta_dut - 25.0));
            to = libm::sqrt(libm::sqrt(sto / alpha + ta_k4)) - 273.15 - c.hb;
        }
        (to as f32, ambient as f32)
    }

    /// Wait for new data, read `cycle_position` and the RAM words, clear
    /// `new_data` and convert. Returns `(object_c, ambient_c)` in °C; fails
    /// with [`Mlx90632Error::Timeout`] after 7 s without new data.
    pub fn read<D: DelayNs>(&mut self, delay: &mut D) -> Result<(f32, f32), Mlx90632Error<I2C::Error>> {
        let (position, ram) = self.acquire(delay)?;
        Ok(self.compute(position, &ram))
    }

    /// Consume the driver and return the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.i2c
    }
}

/// MLX90632 — full interface: extends [`Mlx90632Minimal`] with single
/// temperatures, raw RAM, status flags, emissivity, operating mode, step
/// measurements, measurement type, refresh rate (EEPROM), IDs, reset and raw
/// registers.
pub struct Mlx90632Full<I2C> {
    inner: Mlx90632Minimal<I2C>,
}

impl<I2C: I2c> Mlx90632Full<I2C> {
    /// Construct the driver for slave address `addr`. Makes no bus access;
    /// call [`Self::init`].
    pub fn new(i2c: I2C, addr: u8) -> Self {
        Self { inner: Mlx90632Minimal::new(i2c, addr) }
    }

    /// Wait for the EEPROM, read the calibration constants and set `brown_out`.
    pub fn init<D: DelayNs>(&mut self, delay: &mut D) -> Result<(), Mlx90632Error<I2C::Error>> {
        self.inner.init(delay)
    }

    /// Read `(object_c, ambient_c)` in °C (see [`Mlx90632Minimal::read`]).
    pub fn read<D: DelayNs>(&mut self, delay: &mut D) -> Result<(f32, f32), Mlx90632Error<I2C::Error>> {
        self.inner.read(delay)
    }

    /// Read the object temperature in °C (reads the full RAM set).
    pub fn read_object<D: DelayNs>(&mut self, delay: &mut D) -> Result<f32, Mlx90632Error<I2C::Error>> {
        Ok(self.inner.read(delay)?.0)
    }

    /// Read the sensor (ambient) temperature in °C (reads the full RAM set).
    pub fn read_ambient<D: DelayNs>(&mut self, delay: &mut D) -> Result<f32, Mlx90632Error<I2C::Error>> {
        Ok(self.inner.read(delay)?.1)
    }

    /// Read the current RAM words without waiting: RAM_4–RAM_9
    /// (medical/standard) or RAM_52–RAM_60 (extended range), signed.
    pub fn read_raw(&mut self) -> Result<Vec<i16, 9>, Mlx90632Error<I2C::Error>> {
        self.inner.ram()
    }

    /// Report `REG_STATUS.new_data`.
    pub fn new_data(&mut self) -> Result<bool, Mlx90632Error<I2C::Error>> {
        Ok(self.inner.read_word(REG_STATUS)? & STAT_NEW_DATA != 0)
    }

    /// Clear `REG_STATUS.new_data` (read-modify-write).
    pub fn clear_new_data(&mut self) -> Result<(), Mlx90632Error<I2C::Error>> {
        self.inner.clear_new_data_inner()
    }

    /// Read `REG_STATUS[6:2]`, the table position of the latest measurement
    /// (1 or 2 for the medical/standard table).
    pub fn cycle_position(&mut self) -> Result<u8, Mlx90632Error<I2C::Error>> {
        Ok(((self.inner.read_word(REG_STATUS)? >> 2) & 0x1F) as u8)
    }

    /// Set the driver-side emissivity (0.1–1.0) used in the object formula.
    pub fn set_emissivity(&mut self, epsilon: f32) -> Result<(), Mlx90632Error<I2C::Error>> {
        if !(0.1..=1.0).contains(&epsilon) {
            return Err(Mlx90632Error::InvalidArgument);
        }
        self.inner.emissivity = epsilon as f64;
        Ok(())
    }

    /// Emissivity used in the object formula.
    pub fn get_emissivity(&self) -> f32 {
        self.inner.emissivity as f32
    }

    /// Set `REG_CONTROL.mode`.
    pub fn set_mode(&mut self, mode: Mlx90632Mode) -> Result<(), Mlx90632Error<I2C::Error>> {
        let c = self.inner.read_word(REG_CONTROL)?;
        self.inner.write_word(REG_CONTROL, (c & !CTRL_MODE) | (mode as u16) << 1)
    }

    /// Run a measurement in a step mode: two `soc` triggers, each awaited
    /// through `new_data`. Returns `(object_c, ambient_c)` in °C.
    pub fn measure_once<D: DelayNs>(&mut self, delay: &mut D) -> Result<(f32, f32), Mlx90632Error<I2C::Error>> {
        let mut last = None;
        for _ in 0..2 {
            self.inner.clear_new_data_inner()?;
            let c = self.inner.read_word(REG_CONTROL)?;
            self.inner.write_word(REG_CONTROL, c | CTRL_SOC)?;
            last = Some(self.inner.acquire(delay)?);
        }
        let (position, ram) = last.unwrap_or((0, Vec::new()));
        Ok(self.inner.compute(position, &ram))
    }

    /// Switch between the medical/standard (`false`) and the extended-range
    /// (`true`, medical version only) measurement: addressed reset, halt with
    /// the new `meas_select`, then the previous mode is restored. Lasts until
    /// the next reset.
    pub fn set_measurement_type<D: DelayNs>(&mut self, delay: &mut D, extended: bool) -> Result<(), Mlx90632Error<I2C::Error>> {
        let mode = self.inner.read_word(REG_CONTROL)? & CTRL_MODE;
        self.inner.write_word(REG_I2C_CMD, CMD_RESET)?;
        delay.delay_ms(1);
        self.inner.init_device(delay)?;
        let meas = if extended { MEAS_EXTENDED } else { 0 };
        let c = self.inner.read_word(REG_CONTROL)?;
        self.inner.write_word(REG_CONTROL, (c & !(CTRL_MODE | CTRL_MEAS)) | meas << 4)?;
        let c = self.inner.read_word(REG_CONTROL)?;
        self.inner.write_word(REG_CONTROL, (c & !CTRL_MODE) | mode)?;
        self.inner.extended = extended;
        Ok(())
    }

    fn write_eeprom<D: DelayNs>(&mut self, delay: &mut D, address: u16, value: u16) -> Result<(), Mlx90632Error<I2C::Error>> {
        for v in [0x0000, value] {
            self.inner.write_word(REG_I2C_CMD, CMD_EE_UNLOCK)?;
            self.inner.write_word(address, v)?;
            self.inner.wait_eeprom(delay)?;
        }
        Ok(())
    }

    /// Write the medical/standard refresh rate (0.5, 1, 2, 4, 8, 16, 32 or
    /// 64 Hz) to `EE_MEAS_1`/`EE_MEAS_2`. EEPROM write: refused with
    /// [`Mlx90632Error::EepromGuard`] unless `allow_eeprom_write`; words
    /// already holding the rate are not rewritten; the device is halted
    /// during the erase/write and its mode restored.
    pub fn set_refresh_rate<D: DelayNs>(&mut self, delay: &mut D, hertz: f32, allow_eeprom_write: bool) -> Result<(), Mlx90632Error<I2C::Error>> {
        let code = (0..8u16).find(|&c| libm::fabs(0.5 * (1u32 << c) as f64 - hertz as f64) < 1e-6);
        let code = code.ok_or(Mlx90632Error::InvalidArgument)?;
        if !allow_eeprom_write {
            return Err(Mlx90632Error::EepromGuard);
        }
        let control = self.inner.read_word(REG_CONTROL)?;
        self.inner.write_word(REG_CONTROL, control & !CTRL_MODE)?;
        let mut result = Ok(());
        for address in [EE_MEAS_1, EE_MEAS_2] {
            result = self.inner.read_word(address).and_then(|old| {
                let nv = (old & !REFRESH_MASK) | code << 8;
                if nv != old { self.write_eeprom(delay, address, nv) } else { Ok(()) }
            });
            if result.is_err() {
                break;
            }
        }
        let restored = self.inner.write_word(REG_CONTROL, control);
        result.and(restored)
    }

    /// Read the medical/standard refresh rate in Hz from `EE_MEAS_1`.
    pub fn get_refresh_rate(&mut self) -> Result<f32, Mlx90632Error<I2C::Error>> {
        let w = self.inner.read_word(EE_MEAS_1)?;
        Ok(0.5 * (1u32 << ((w & REFRESH_MASK) >> 8)) as f32)
    }

    /// Read `EE_PRODUCT_CODE` (sensor version and field of view).
    pub fn product_code(&mut self) -> Result<u16, Mlx90632Error<I2C::Error>> {
        self.inner.read_word(EE_PRODUCT_CODE)
    }

    /// Read the unique chip ID words `[id0, id1, id2]`.
    pub fn chip_id(&mut self) -> Result<[u16; 3], Mlx90632Error<I2C::Error>> {
        let mut id = [0u16; 3];
        self.inner.read_words(EE_ID0, &mut id)?;
        Ok(id)
    }

    /// Addressed reset (`0x3005` ← `0x0006`), wait, then re-initialise; mode
    /// and measurement type return to their EEPROM defaults.
    pub fn soft_reset<D: DelayNs>(&mut self, delay: &mut D) -> Result<(), Mlx90632Error<I2C::Error>> {
        self.inner.write_word(REG_I2C_CMD, CMD_RESET)?;
        delay.delay_ms(1);
        self.inner.init_device(delay)
    }

    /// Read a raw 16-bit word (diagnostics).
    pub fn read_register(&mut self, address: u16) -> Result<u16, Mlx90632Error<I2C::Error>> {
        self.inner.read_word(address)
    }

    /// Write a raw 16-bit word (diagnostics); the EEPROM region
    /// `0x2400`–`0x24FF` is refused with [`Mlx90632Error::Protected`].
    pub fn write_register(&mut self, address: u16, value: u16) -> Result<(), Mlx90632Error<I2C::Error>> {
        if (EE_FIRST..=EE_LAST).contains(&address) {
            return Err(Mlx90632Error::Protected);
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
    extern crate std;
    use super::*;
    use core::cell::RefCell;
    use embedded_hal::i2c::{ErrorKind, ErrorType, Operation};
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use std::collections::HashMap;
    use std::rc::Rc;
    use std::vec::Vec as StdVec;

    /// MLX90632 model: 16-bit words at 16-bit addresses, status/control side
    /// effects and the EEPROM unlock.
    struct State {
        words: HashMap<u16, u16>,
        unlocked: bool,
        violation: bool,
        ee_writes: StdVec<(u16, u16)>,
        resets: u32,
        soc_count: u32,
        auto_new_data: bool,
    }

    impl State {
        fn s32(&mut self, a: u16, v: i32) {
            self.words.insert(a, v as u32 as u16);
            self.words.insert(a + 1, (v as u32 >> 16) as u16);
        }
        fn w(&self, a: u16) -> u16 {
            *self.words.get(&a).unwrap_or(&0)
        }
        fn set_ram(&mut self, n: u16, vals: &[i32]) {
            for (i, v) in vals.iter().enumerate() {
                self.words.insert(0x4000 + n - 1 + i as u16, *v as i16 as u16);
            }
        }
        fn set_status(&mut self, pos: u16) {
            let s = (self.w(0x3FFF) & !0x7C) | 1 | pos << 2;
            self.words.insert(0x3FFF, s);
        }
        fn write(&mut self, reg: u16, mut v: u16) {
            if reg == 0x3005 {
                if v == 0x0006 {
                    self.resets += 1;
                    self.words.insert(0x3001, 0x0006);
                    let s = self.w(0x3FFF) & !0x0100;
                    self.words.insert(0x3FFF, s);
                } else if v == 0x554C {
                    self.unlocked = true;
                }
                return;
            }
            if (0x2400..=0x24FF).contains(&reg) {
                if !self.unlocked || self.w(0x3001) & 6 != 0 {
                    self.violation = true;
                }
                self.unlocked = false;
                self.ee_writes.push((reg, v));
            } else if reg == 0x3001 && v & 0x0008 != 0 {
                self.soc_count += 1;
                v &= !0x0008;
                if self.auto_new_data {
                    let s = self.w(0x3FFF) | 1;
                    self.words.insert(0x3FFF, s);
                }
            }
            self.words.insert(reg, v);
        }
    }

    #[derive(Clone)]
    struct WordBus(Rc<RefCell<State>>);

    impl WordBus {
        fn new() -> Self {
            let mut st = State {
                words: HashMap::new(),
                unlocked: false,
                violation: false,
                ee_writes: StdVec::new(),
                resets: 0,
                soc_count: 0,
                auto_new_data: true,
            };
            for (a, v) in [(0x240C, 0x00587F5B), (0x240E, 0x04A10289), (0x2410, -432392), (0x2412, 0x1E0F),
                (0x2424, 4859535), (0x2426, 5686508), (0x2428, 53855361), (0x242A, 42874149), (0x242C, -14556410)] {
                st.s32(a, v);
            }
            for (a, v) in [(0x242E, 9728), (0x242F, 10752), (0x2481, 16384), (0x2482, 0), (0x2405, 0x1111),
                (0x2406, 0x2222), (0x2407, 0x3333), (0x2409, 0x0105), (0x24E1, 0x820D), (0x24E2, 0x821D),
                (0x3001, 0x0006), (0x3FFF, 0)] {
                st.words.insert(a, v);
            }
            WordBus(Rc::new(RefCell::new(st)))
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

    const RAM6: i32 = 19874;
    const RAM9: i32 = 23030;

    fn pre(num: f64, amb: f64, rf: f64, k: f64) -> f64 {
        ((num / 12.0) / (rf + k * amb / 12.0)) * 524288.0
    }
    fn amb() -> f64 {
        pre(RAM6 as f64, RAM6 as f64, RAM9 as f64, 9.5)
    }
    fn ta_exp() -> f64 {
        let pr = 0x00587F5B as f64 / 256.0;
        let d = amb() - pr;
        0x1E0F as f64 / 256.0 + d / (0x04A10289 as f64 / 1048576.0) + (-432392.0 / libm::pow(2.0, 44.0)) * d * d
    }
    fn fa() -> f64 {
        53855361.0 / libm::pow(2.0, 46.0)
    }
    fn raw_s(to: f64, eps: f64, fa: f64) -> f64 {
        let ta_dut = (amb() - 5686508.0 / 256.0) / (4859535.0 / 65536.0) + 25.0;
        let alpha = eps * fa * (1.0 + (-14556410.0 / libm::pow(2.0, 36.0)) * (to - 25.0) + (42874149.0 / libm::pow(2.0, 36.0)) * (ta_dut - 25.0));
        let sto = alpha * (libm::pow(to + 273.15, 4.0) - libm::pow(ta_dut + 273.15, 4.0));
        sto / 524288.0 * 12.0 * (RAM9 as f64 + 10.5 * RAM6 as f64 / 12.0)
    }
    fn near(a: f32, b: f64, tol: f64) -> bool {
        (a as f64 - b).abs() < tol
    }

    #[test]
    fn worked_example() {
        assert!((pre(22500.0, 22500.0, 23000.0, 9.5) - 24086.738).abs() < 0.001);
        let bus = WordBus::new();
        {
            let mut st = bus.st();
            st.s32(0x240C, 0);
            st.s32(0x240E, 1 << 20);
            st.s32(0x2410, 0);
            st.s32(0x2412, 0);
            st.set_ram(4, &[0, 0, 22500, 0, 0, 23000]);
        }
        let mut d = NoopDelay::new();
        let mut m = Mlx90632Minimal::new(bus.clone(), MLX90632_I2C_ADDRESS);
        m.init(&mut d).unwrap();
        bus.st().set_status(1);
        assert!(near(m.read(&mut d).unwrap().1, 24086.738, 0.01));
    }

    #[test]
    fn minimal_read_and_timeouts() {
        let bus = WordBus::new();
        bus.st().words.insert(0x3FFF, 1);
        let s1 = raw_s(36.6, 1.0, fa()) as i32;
        let s2 = raw_s(60.0, 1.0, fa()) as i32;
        bus.st().set_ram(4, &[s1, s1 + 1, RAM6, s2, s2 + 1, RAM9]);
        let mut d = NoopDelay::new();
        let mut m = Mlx90632Minimal::new(bus.clone(), MLX90632_I2C_ADDRESS);
        m.init(&mut d).unwrap();
        assert!(bus.st().w(0x3FFF) & 0x0100 != 0 && bus.st().w(0x3FFF) & 1 == 0);
        assert!((m.cal.p_t - (-432392.0 / libm::pow(2.0, 44.0))).abs() < 1e-20);
        assert!(m.cal.gb == 9.5 && m.cal.ka == 10.5 && m.cal.ha == 1.0);
        bus.st().set_status(1);
        let (o, a) = m.read(&mut d).unwrap();
        assert!(near(o, 36.6, 0.02), "pos1 {o}");
        assert!(near(a, ta_exp(), 1e-3), "ambient {a}");
        assert!(bus.st().w(0x3FFF) & 1 == 0);
        bus.st().set_status(2);
        assert!(near(m.read(&mut d).unwrap().0, 60.0, 0.02));
        bus.st().auto_new_data = false;
        assert!(matches!(m.read(&mut d), Err(Mlx90632Error::Timeout)));
    }

    #[test]
    fn eeprom_busy() {
        let bus = WordBus::new();
        bus.st().words.insert(0x3FFF, 0x0200);
        let mut m = Mlx90632Minimal::new(bus, MLX90632_I2C_ADDRESS);
        assert!(matches!(m.init(&mut NoopDelay::new()), Err(Mlx90632Error::EepromBusy)));
    }

    #[test]
    fn full_api() {
        let bus = WordBus::new();
        let s1 = raw_s(36.6, 1.0, fa()) as i32;
        bus.st().set_ram(4, &[s1, s1 + 1, RAM6, s1, s1 + 1, RAM9]);
        let mut f = Mlx90632Full::new(bus.clone(), MLX90632_I2C_ADDRESS);
        let mut d = NoopDelay::new();
        f.init(&mut d).unwrap();
        bus.st().set_status(1);
        assert!(near(f.read_object(&mut d).unwrap(), 36.6, 0.02));
        bus.st().set_status(1);
        assert!(near(f.read_ambient(&mut d).unwrap(), ta_exp(), 1e-3));
        let raw = f.read_raw().unwrap();
        assert!(raw.len() == 6 && raw[2] == RAM6 as i16 && raw[0] == s1 as i16);
        bus.st().set_status(2);
        assert!(f.new_data().unwrap());
        assert_eq!(f.cycle_position().unwrap(), 2);
        f.clear_new_data().unwrap();
        assert!(!f.new_data().unwrap() && bus.st().w(0x3FFF) & 0x0100 != 0);

        assert!(matches!(f.set_emissivity(0.05), Err(Mlx90632Error::InvalidArgument)));
        assert!(matches!(f.set_emissivity(1.1), Err(Mlx90632Error::InvalidArgument)));
        f.set_emissivity(0.95).unwrap();
        let se = raw_s(36.6, 0.95f32 as f64, fa()) as i32;
        bus.st().set_ram(4, &[se, se, RAM6, se, se, RAM9]);
        bus.st().set_status(1);
        assert!(near(f.read_object(&mut d).unwrap(), 36.6, 0.03));
        assert!(near(f.get_emissivity(), 0.95, 1e-6));
        f.set_emissivity(1.0).unwrap();

        for (mode, bits) in [(Mlx90632Mode::Halt, 0), (Mlx90632Mode::SleepStep, 2), (Mlx90632Mode::Step, 4), (Mlx90632Mode::Continuous, 6)] {
            f.set_mode(mode).unwrap();
            assert_eq!(bus.st().w(0x3001) & 6, bits);
        }

        f.set_mode(Mlx90632Mode::Step).unwrap();
        bus.st().set_ram(4, &[s1, s1 + 1, RAM6, s1, s1 + 1, RAM9]);
        bus.st().soc_count = 0;
        let (o, a) = f.measure_once(&mut d).unwrap();
        assert!(bus.st().soc_count == 2 && near(o, 36.6, 0.02) && near(a, ta_exp(), 1e-3) && bus.st().w(0x3001) & 6 == 4);

        f.set_mode(Mlx90632Mode::Continuous).unwrap();
        bus.st().resets = 0;
        f.set_measurement_type(&mut d, true).unwrap();
        {
            let st = bus.st();
            assert!(st.resets == 1 && (st.w(0x3001) >> 4) & 0x1F == 0x11 && st.w(0x3001) & 6 == 6 && st.w(0x3FFF) & 0x0100 != 0);
        }
        let sx = raw_s(36.6, 1.0, fa() / 2.0);
        let half = (sx / 2.0) as i32;
        bus.st().set_ram(52, &[200, 100, RAM6, 50, 150, RAM9, half, sx as i32 - half - 100, 0]);
        let s = bus.st().w(0x3FFF) | 1;
        bus.st().words.insert(0x3FFF, s);
        let (o, a) = f.read(&mut d).unwrap();
        assert!(near(o, 36.6, 0.02) && near(a, ta_exp(), 1e-3), "extended {o} {a}");
        assert_eq!(f.read_raw().unwrap().len(), 9);
        f.set_measurement_type(&mut d, false).unwrap();
        assert!((bus.st().w(0x3001) >> 4) & 0x1F == 0 && f.read_raw().unwrap().len() == 6);

        assert_eq!(f.get_refresh_rate().unwrap(), 2.0);
        assert!(matches!(f.set_refresh_rate(&mut d, 8.0, false), Err(Mlx90632Error::EepromGuard)));
        assert!(bus.st().ee_writes.is_empty());
        assert!(matches!(f.set_refresh_rate(&mut d, 3.0, true), Err(Mlx90632Error::InvalidArgument)));
        f.set_refresh_rate(&mut d, 8.0, true).unwrap();
        assert_eq!(bus.st().ee_writes, std::vec![(0x24E1, 0), (0x24E1, 0x840D), (0x24E2, 0), (0x24E2, 0x841D)]);
        assert!(!bus.st().violation);
        assert!(f.get_refresh_rate().unwrap() == 8.0 && bus.st().w(0x3001) & 6 == 6);
        bus.st().ee_writes.clear();
        f.set_refresh_rate(&mut d, 8.0, true).unwrap();
        assert!(bus.st().ee_writes.is_empty());

        assert_eq!(f.product_code().unwrap(), 0x0105);
        assert_eq!(f.chip_id().unwrap(), [0x1111, 0x2222, 0x3333]);
        bus.st().resets = 0;
        bus.st().words.insert(0x3001, 0x0116);
        f.soft_reset(&mut d).unwrap();
        {
            let st = bus.st();
            assert!(st.resets == 1 && st.w(0x3001) == 0x0006 && st.w(0x3FFF) & 0x0100 != 0);
        }
        assert_eq!(f.read_register(0x2409).unwrap(), 0x0105);
        assert!(matches!(f.write_register(0x24C0, 1), Err(Mlx90632Error::Protected)));
        f.write_register(0x25C0, 0x1234).unwrap();
        assert_eq!(bus.st().w(0x25C0), 0x1234);
    }
}
