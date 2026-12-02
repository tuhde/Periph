//! SGP40 — MOx VOC sensor (Sensirion), raw signal and VOC Index.
//!
//! The SGP40 speaks a command protocol on I²C (fixed address [`ADDRESS`] `0x59`): a 16-bit
//! command is written MSB first, optionally followed by parameter words each with a CRC-8
//! (polynomial `0x31`, init `0xFF`); commands themselves carry no CRC. The response is read in
//! a separate transaction after the measurement duration as 16-bit words, each followed by a
//! CRC-8. There is no register file, so the driver uses plain `write` / `read` transfers.
//!
//! The VOC Index (1–500, 100 = typical) is computed by the **Gas Index Algorithm**, ported from
//! Sensirion's open-source reference implementation
//! (<https://github.com/Sensirion/gas-index-algorithm>, version 3.2.0):
//!
//! > Copyright (c) 2022, Sensirion AG. All rights reserved.
//! > BSD 3-Clause License — redistribution and use in source and binary forms, with or without
//! > modification, are permitted provided that the copyright notice, the list of conditions and
//! > the disclaimer of the BSD 3-Clause License are retained; the name of Sensirion AG may not
//! > be used to endorse derived products without permission.
//!
//! The algorithm assumes one sample per second; the caller owns that cadence (the driver only
//! blocks for the 30 ms measurement). The driver owns the bus, so [`Sgp40Full::soft_reset`]
//! writes the general-call reset to address `0x00` itself; it resets every device on the bus
//! that supports the general call.

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

/// Fixed 7-bit I²C address.
pub const ADDRESS: u8 = 0x59;
/// General-call address used by [`Sgp40Full::soft_reset`].
pub const GENERAL_CALL_ADDRESS: u8 = 0x00;

const CMD_MEASURE_RAW: u16 = 0x260F;
const CMD_SELF_TEST: u16 = 0x280E;
const CMD_HEATER_OFF: u16 = 0x3615;
const CMD_GET_SERIAL_NUMBER: u16 = 0x3682;
const GENERAL_CALL_RESET: u8 = 0x06;
const SELF_TEST_PASSED: u8 = 0xD4;

const DEFAULT_RH_TICKS: u16 = 0x8000;
const DEFAULT_T_TICKS: u16 = 0x6666;

const MEASURE_MS: u32 = 30;
const SELF_TEST_MS: u32 = 320;
const SHORT_MS: u32 = 1;
const RESET_MS: u32 = 1;
const MAX_WORDS: usize = 4;

/// Driver error.
#[derive(Debug, PartialEq, Eq)]
pub enum Error<E> {
    /// I²C transfer failed.
    Bus(E),
    /// CRC-8 of a response word wrong.
    Crc,
    /// Argument out of range.
    InvalidArgument,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

/// One VOC measurement ([`Sgp40Minimal::read`]).
#[derive(Debug, PartialEq, Eq, Clone, Copy, Default)]
pub struct Measurement {
    /// `SRAW_VOC` ticks (0–65535).
    pub voc_raw: u16,
    /// VOC Index: 0 during the initial blackout, otherwise 1–500.
    pub voc_index: i32,
}

/// Sensirion CRC-8 (polynomial `0x31`, init `0xFF`; `crc8(&[0xBE, 0xEF]) == 0x92`).
pub fn crc8(data: &[u8]) -> u8 {
    let mut crc = 0xFFu8;
    for &b in data {
        crc ^= b;
        for _ in 0..8 {
            crc = if crc & 0x80 != 0 { (crc << 1) ^ 0x31 } else { crc << 1 };
        }
    }
    crc
}

/// Convert relative humidity (%RH, clamped to 0–100) and temperature (°C, clamped to -45–130)
/// to the two 16-bit compensation ticks `(rh_ticks, t_ticks)`.
pub fn compensation_ticks(humidity_rh: f32, temperature_c: f32) -> (u16, u16) {
    let rh = humidity_rh.clamp(0.0, 100.0);
    let t = temperature_c.clamp(-45.0, 130.0);
    (
        libm::floorf(rh * 65535.0 / 100.0 + 0.5) as u16,
        libm::floorf((t + 45.0) * 65535.0 / 175.0 + 0.5) as u16,
    )
}

// --- Gas Index Algorithm (VOC variant, default tuning) -------------------------------------
// Port of Sensirion's gas-index-algorithm 3.2.0 (BSD 3-Clause, Copyright (c) 2022 Sensirion AG).

const INITIAL_BLACKOUT: f32 = 45.0;
const INDEX_GAIN: f32 = 230.0;
const SRAW_STD_INITIAL: f32 = 50.0;
const SRAW_STD_BONUS: f32 = 220.0;
const TAU_INITIAL_MEAN: f32 = 20.0;
const INIT_DURATION_MEAN: f32 = 3600.0 * 0.75;
const INIT_TRANSITION_MEAN: f32 = 0.01;
const TAU_INITIAL_VARIANCE: f32 = 2500.0;
const INIT_DURATION_VARIANCE: f32 = 3600.0 * 1.45;
const INIT_TRANSITION_VARIANCE: f32 = 0.01;
const GATING_THRESHOLD: f32 = 340.0;
const GATING_THRESHOLD_INITIAL: f32 = 510.0;
const GATING_THRESHOLD_TRANSITION: f32 = 0.09;
const GATING_MAX_DURATION_MINUTES: f32 = 60.0 * 3.0;
const GATING_MAX_RATIO: f32 = 0.3;
const SIGMOID_L: f32 = 500.0;
const SIGMOID_K: f32 = -0.0065;
const SIGMOID_X0: f32 = 213.0;
const INDEX_OFFSET: f32 = 100.0;
const LP_TAU_FAST: f32 = 20.0;
const LP_TAU_SLOW: f32 = 500.0;
const LP_ALPHA: f32 = -0.2;
const SRAW_MINIMUM: i32 = 20000;
const TAU_MEAN_HOURS: f32 = 12.0;
const TAU_VARIANCE_HOURS: f32 = 12.0;
const GAMMA_SCALING: f32 = 64.0;
const ADDITIONAL_GAMMA_MEAN_SCALING: f32 = 8.0;
const FIX16_MAX: f32 = 32767.0;
const SAMPLING_INTERVAL: f32 = 1.0;

fn sigmoid(k: f32, x0: f32, sample: f32) -> f32 {
    let x = k * (sample - x0);
    if x < -50.0 {
        1.0
    } else if x > 50.0 {
        0.0
    } else {
        1.0 / (1.0 + libm::expf(x))
    }
}

fn sigmoid_scaled(sample: f32) -> f32 {
    let x = SIGMOID_K * (sample - SIGMOID_X0);
    if x < -50.0 {
        SIGMOID_L
    } else if x > 50.0 {
        0.0
    } else if sample >= 0.0 {
        // the VOC offset default (100) is not 1, so shift = (L - 5 * offset) / 4 = 0
        let shift = (SIGMOID_L - 5.0 * INDEX_OFFSET) / 4.0;
        (SIGMOID_L + shift) / (1.0 + libm::expf(x)) - shift
    } else {
        SIGMOID_L / (1.0 + libm::expf(x))
    }
}

/// Sensirion Gas Index Algorithm (VOC variant, default tuning).
///
/// Port of the reference implementation (BSD 3-Clause, Copyright (c) 2022 Sensirion AG). Feed
/// one raw sample per second to [`GasIndexAlgorithm::process`]. Index 100 is the typical
/// indoor level, the learning time is 12 h and the first 46 samples (initial blackout) return 0.
#[derive(Debug, Clone)]
pub struct GasIndexAlgorithm {
    uptime: f32,
    sraw: f32,
    gas_index: f32,
    initialized: bool,
    mean: f32,
    sraw_offset: f32,
    std: f32,
    gamma_mean: f32,
    gamma_variance: f32,
    gamma_initial_mean: f32,
    gamma_initial_variance: f32,
    g_mean: f32,
    g_variance: f32,
    uptime_gamma: f32,
    uptime_gating: f32,
    gating_duration_minutes: f32,
    mox_std: f32,
    mox_mean: f32,
    a1: f32,
    a2: f32,
    x1: f32,
    x2: f32,
    x3: f32,
    lp_initialized: bool,
}

impl Default for GasIndexAlgorithm {
    fn default() -> Self {
        Self::new()
    }
}

impl GasIndexAlgorithm {
    /// Create an initialised algorithm instance.
    pub fn new() -> Self {
        let h = SAMPLING_INTERVAL / 3600.0;
        Self {
            uptime: 0.0,
            sraw: 0.0,
            gas_index: 0.0,
            initialized: false,
            mean: 0.0,
            sraw_offset: 0.0,
            std: SRAW_STD_INITIAL,
            gamma_mean: (ADDITIONAL_GAMMA_MEAN_SCALING * GAMMA_SCALING * h) / (TAU_MEAN_HOURS + h),
            gamma_variance: (GAMMA_SCALING * h) / (TAU_VARIANCE_HOURS + h),
            gamma_initial_mean: (ADDITIONAL_GAMMA_MEAN_SCALING * GAMMA_SCALING * SAMPLING_INTERVAL)
                / (TAU_INITIAL_MEAN + SAMPLING_INTERVAL),
            gamma_initial_variance: (GAMMA_SCALING * SAMPLING_INTERVAL) / (TAU_INITIAL_VARIANCE + SAMPLING_INTERVAL),
            g_mean: 0.0,
            g_variance: 0.0,
            uptime_gamma: 0.0,
            uptime_gating: 0.0,
            gating_duration_minutes: 0.0,
            mox_std: SRAW_STD_INITIAL,
            mox_mean: 0.0,
            a1: SAMPLING_INTERVAL / (LP_TAU_FAST + SAMPLING_INTERVAL),
            a2: SAMPLING_INTERVAL / (LP_TAU_SLOW + SAMPLING_INTERVAL),
            x1: 0.0,
            x2: 0.0,
            x3: 0.0,
            lp_initialized: false,
        }
    }

    /// Re-initialise all state (drops the learned baseline; the blackout restarts).
    pub fn reset(&mut self) {
        *self = Self::new();
    }

    fn calculate_gamma(&mut self) {
        let limit = FIX16_MAX - SAMPLING_INTERVAL;
        if self.uptime_gamma < limit {
            self.uptime_gamma += SAMPLING_INTERVAL;
        }
        if self.uptime_gating < limit {
            self.uptime_gating += SAMPLING_INTERVAL;
        }
        let sigmoid_gamma_mean = sigmoid(INIT_TRANSITION_MEAN, INIT_DURATION_MEAN, self.uptime_gamma);
        let gamma_mean = self.gamma_mean + (self.gamma_initial_mean - self.gamma_mean) * sigmoid_gamma_mean;
        let gating_threshold_mean = GATING_THRESHOLD
            + (GATING_THRESHOLD_INITIAL - GATING_THRESHOLD)
                * sigmoid(INIT_TRANSITION_MEAN, INIT_DURATION_MEAN, self.uptime_gating);
        let sigmoid_gating_mean = sigmoid(GATING_THRESHOLD_TRANSITION, gating_threshold_mean, self.gas_index);
        self.g_mean = sigmoid_gating_mean * gamma_mean;
        let sigmoid_gamma_variance = sigmoid(INIT_TRANSITION_VARIANCE, INIT_DURATION_VARIANCE, self.uptime_gamma);
        let gamma_variance = self.gamma_variance
            + (self.gamma_initial_variance - self.gamma_variance) * (sigmoid_gamma_variance - sigmoid_gamma_mean);
        let gating_threshold_variance = GATING_THRESHOLD
            + (GATING_THRESHOLD_INITIAL - GATING_THRESHOLD)
                * sigmoid(INIT_TRANSITION_VARIANCE, INIT_DURATION_VARIANCE, self.uptime_gating);
        let sigmoid_gating_variance =
            sigmoid(GATING_THRESHOLD_TRANSITION, gating_threshold_variance, self.gas_index);
        self.g_variance = sigmoid_gating_variance * gamma_variance;
        self.gating_duration_minutes += (SAMPLING_INTERVAL / 60.0)
            * ((1.0 - sigmoid_gating_mean) * (1.0 + GATING_MAX_RATIO) - GATING_MAX_RATIO);
        if self.gating_duration_minutes < 0.0 {
            self.gating_duration_minutes = 0.0;
        }
        if self.gating_duration_minutes > GATING_MAX_DURATION_MINUTES {
            self.uptime_gating = 0.0;
        }
    }

    fn estimator_process(&mut self, sraw: f32) {
        if !self.initialized {
            self.initialized = true;
            self.sraw_offset = sraw;
            self.mean = 0.0;
            return;
        }
        if self.mean >= 100.0 || self.mean <= -100.0 {
            self.sraw_offset += self.mean;
            self.mean = 0.0;
        }
        let sraw = sraw - self.sraw_offset;
        self.calculate_gamma();
        let delta = (sraw - self.mean) / GAMMA_SCALING;
        let c = if delta < 0.0 { self.std - delta } else { self.std + delta };
        let scaling = if c > 1440.0 { (c / 1440.0) * (c / 1440.0) } else { 1.0 };
        self.std = libm::sqrtf(scaling * (GAMMA_SCALING - self.g_variance))
            * libm::sqrtf(
                (self.std * (self.std / (GAMMA_SCALING * scaling))) + (((self.g_variance * delta) / scaling) * delta),
            );
        self.mean += (self.g_mean * delta) / ADDITIONAL_GAMMA_MEAN_SCALING;
    }

    fn lowpass(&mut self, sample: f32) -> f32 {
        if !self.lp_initialized {
            self.x1 = sample;
            self.x2 = sample;
            self.x3 = sample;
            self.lp_initialized = true;
        }
        self.x1 = (1.0 - self.a1) * self.x1 + self.a1 * sample;
        self.x2 = (1.0 - self.a2) * self.x2 + self.a2 * sample;
        let delta = libm::fabsf(self.x1 - self.x2);
        let tau = (LP_TAU_SLOW - LP_TAU_FAST) * libm::expf(LP_ALPHA * delta) + LP_TAU_FAST;
        let a3 = SAMPLING_INTERVAL / (SAMPLING_INTERVAL + tau);
        self.x3 = (1.0 - a3) * self.x3 + a3 * sample;
        self.x3
    }

    /// Feed one raw sample (one per second) and return the VOC Index: 0 during the initial
    /// blackout (first 46 samples), otherwise 1–500.
    ///
    /// # Arguments
    /// * `sraw` — `SRAW_VOC` ticks (0–65535).
    pub fn process(&mut self, sraw: u16) -> i32 {
        if self.uptime <= INITIAL_BLACKOUT {
            self.uptime += SAMPLING_INTERVAL;
        } else {
            let mut sraw = sraw as i32;
            if sraw > 0 && sraw < 65000 {
                if sraw < SRAW_MINIMUM + 1 {
                    sraw = SRAW_MINIMUM + 1;
                } else if sraw > SRAW_MINIMUM + 32767 {
                    sraw = SRAW_MINIMUM + 32767;
                }
                self.sraw = (sraw - SRAW_MINIMUM) as f32;
            }
            let model = ((self.sraw - self.mox_mean) / (-1.0 * (self.mox_std + SRAW_STD_BONUS))) * INDEX_GAIN;
            self.gas_index = sigmoid_scaled(model);
            self.gas_index = self.lowpass(self.gas_index);
            if self.gas_index < 0.5 {
                self.gas_index = 0.5;
            }
            if self.sraw > 0.0 {
                self.estimator_process(self.sraw);
                self.mox_std = self.std;
                self.mox_mean = self.mean + self.sraw_offset;
            }
        }
        (self.gas_index + 0.5) as i32
    }
}

// --- Driver ---------------------------------------------------------------------------------

/// SGP40 minimal driver — read the raw VOC signal and the VOC Index with one call.
///
/// Defaults: compensation 50 %RH / 25 °C, Gas Index Algorithm with default tuning. No
/// measurement is started by [`Sgp40Minimal::init`]; the hotplate starts with the first
/// [`Sgp40Minimal::read`].
pub struct Sgp40Minimal<I2C, D> {
    i2c: I2C,
    delay: D,
    addr: u8,
    algorithm: GasIndexAlgorithm,
    rh_ticks: u16,
    t_ticks: u16,
}

impl<I2C: I2c, D: DelayNs> Sgp40Minimal<I2C, D> {
    /// Create a new `Sgp40Minimal`; the constructor does no bus access.
    ///
    /// # Arguments
    /// * `i2c`   — Configured I²C bus implementing [`embedded_hal::i2c::I2c`] (≤ 400 kHz).
    /// * `delay` — Delay provider for the measurement durations.
    /// * `addr`  — 7-bit device address ([`ADDRESS`], `0x59`).
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self {
            i2c,
            delay,
            addr,
            algorithm: GasIndexAlgorithm::new(),
            rh_ticks: DEFAULT_RH_TICKS,
            t_ticks: DEFAULT_T_TICKS,
        }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        (self.i2c, self.delay)
    }

    fn command(&mut self, command: u16, words: &[u16]) -> Result<(), Error<I2C::Error>> {
        if words.len() > MAX_WORDS {
            return Err(Error::InvalidArgument);
        }
        let mut buf = [0u8; 2 + 3 * MAX_WORDS];
        buf[..2].copy_from_slice(&command.to_be_bytes());
        for (i, w) in words.iter().enumerate() {
            let b = w.to_be_bytes();
            buf[2 + 3 * i] = b[0];
            buf[3 + 3 * i] = b[1];
            buf[4 + 3 * i] = crc8(&b);
        }
        self.i2c.write(self.addr, &buf[..2 + 3 * words.len()])?;
        Ok(())
    }

    fn read_words(
        &mut self,
        command: u16,
        params: &[u16],
        words: &mut [u16],
        delay_ms: u32,
    ) -> Result<(), Error<I2C::Error>> {
        let n = words.len();
        if n > 3 {
            return Err(Error::InvalidArgument);
        }
        self.command(command, params)?;
        self.delay.delay_ms(delay_ms);
        let mut buf = [0u8; 9];
        self.i2c.read(self.addr, &mut buf[..3 * n])?;
        for i in 0..n {
            if crc8(&buf[3 * i..3 * i + 2]) != buf[3 * i + 2] {
                return Err(Error::Crc);
            }
        }
        for (i, w) in words.iter_mut().enumerate() {
            *w = u16::from_be_bytes([buf[3 * i], buf[3 * i + 1]]);
        }
        Ok(())
    }

    fn measure_raw(&mut self, rh_ticks: u16, t_ticks: u16) -> Result<u16, Error<I2C::Error>> {
        let mut w = [0u16; 1];
        self.read_words(CMD_MEASURE_RAW, &[rh_ticks, t_ticks], &mut w, MEASURE_MS)?;
        Ok(w[0])
    }

    /// Read the serial number (presence check); no measurement is started.
    pub fn init(&mut self) -> Result<(), Error<I2C::Error>> {
        let mut w = [0u16; 3];
        self.read_words(CMD_GET_SERIAL_NUMBER, &[], &mut w, SHORT_MS)
    }

    /// Measure the VOC signal (`0x260F` with the stored compensation, 30 ms) and return the raw
    /// ticks and the VOC Index. Call once per second; the first 46 samples (initial blackout)
    /// report a VOC Index of 0. On an error the algorithm is not advanced.
    pub fn read(&mut self) -> Result<Measurement, Error<I2C::Error>> {
        let raw = self.measure_raw(self.rh_ticks, self.t_ticks)?;
        Ok(Measurement { voc_raw: raw, voc_index: self.algorithm.process(raw) })
    }
}

/// SGP40 full driver — extends [`Sgp40Minimal`] with raw and index reads that take live
/// humidity/temperature, algorithm reset, stored compensation, the self-test, heater off, the
/// serial number, the general-call soft reset and raw command access.
pub struct Sgp40Full<I2C, D> {
    inner: Sgp40Minimal<I2C, D>,
}

impl<I2C: I2c, D: DelayNs> Sgp40Full<I2C, D> {
    /// Create the driver; same arguments as [`Sgp40Minimal::new`].
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { inner: Sgp40Minimal::new(i2c, delay, addr) }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }

    /// Read the serial number. See [`Sgp40Minimal::init`].
    pub fn init(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.init()
    }

    /// Measure and return the raw signal and VOC Index. See [`Sgp40Minimal::read`].
    pub fn read(&mut self) -> Result<Measurement, Error<I2C::Error>> {
        self.inner.read()
    }

    /// Read one raw `SRAW_VOC` signal (`0x260F`, 30 ms) with the stored compensation (default
    /// 50 %RH / 25 °C). The Gas Index Algorithm is not advanced.
    pub fn read_raw(&mut self) -> Result<u16, Error<I2C::Error>> {
        self.inner.measure_raw(self.inner.rh_ticks, self.inner.t_ticks)
    }

    /// Read one raw signal with live humidity (%RH, 0–100) and temperature (°C, -45–130) for
    /// this measurement only. The algorithm is not advanced.
    pub fn read_raw_compensated(&mut self, humidity_rh: f32, temperature_c: f32) -> Result<u16, Error<I2C::Error>> {
        let (rh, t) = compensation_ticks(humidity_rh, temperature_c);
        self.inner.measure_raw(rh, t)
    }

    /// Read one raw sample with the stored compensation and return the VOC Index (advances the
    /// algorithm once): 0 during the initial blackout, otherwise 1–500.
    pub fn read_voc_index(&mut self) -> Result<i32, Error<I2C::Error>> {
        Ok(self.inner.read()?.voc_index)
    }

    /// Like [`Sgp40Full::read_voc_index`] with live humidity (%RH) and temperature (°C) for this
    /// measurement only.
    pub fn read_voc_index_compensated(
        &mut self,
        humidity_rh: f32,
        temperature_c: f32,
    ) -> Result<i32, Error<I2C::Error>> {
        let raw = self.read_raw_compensated(humidity_rh, temperature_c)?;
        Ok(self.inner.algorithm.process(raw))
    }

    /// Re-initialise the Gas Index Algorithm (drops the learned baseline; the blackout restarts).
    pub fn reset_algorithm(&mut self) {
        self.inner.algorithm.reset();
    }

    /// Store the humidity (%RH) and temperature (°C) used by later `read`, `read_raw` and
    /// `read_voc_index` calls.
    pub fn set_compensation(&mut self, humidity_rh: f32, temperature_c: f32) {
        let (rh, t) = compensation_ticks(humidity_rh, temperature_c);
        self.inner.rh_ticks = rh;
        self.inner.t_ticks = t;
    }

    /// Restore the default compensation (50 %RH, 25 °C).
    pub fn clear_compensation(&mut self) {
        self.inner.rh_ticks = DEFAULT_RH_TICKS;
        self.inner.t_ticks = DEFAULT_T_TICKS;
    }

    /// Run the hotplate/MOX self-test (`0x280E`, 320 ms); `true` when the result byte is `0xD4`.
    pub fn self_test(&mut self) -> Result<bool, Error<I2C::Error>> {
        let mut w = [0u16; 1];
        self.inner.read_words(CMD_SELF_TEST, &[], &mut w, SELF_TEST_MS)?;
        Ok((w[0] >> 8) as u8 == SELF_TEST_PASSED)
    }

    /// Turn the hotplate off (`0x3615`); the next measurement restarts it (allow warm-up).
    pub fn heater_off(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.command(CMD_HEATER_OFF, &[])?;
        self.inner.delay.delay_ms(SHORT_MS);
        Ok(())
    }

    /// Read the 48-bit serial number (`0x3682`): `word0 << 32 | word1 << 16 | word2`.
    pub fn serial_number(&mut self) -> Result<u64, Error<I2C::Error>> {
        let mut w = [0u16; 3];
        self.inner.read_words(CMD_GET_SERIAL_NUMBER, &[], &mut w, SHORT_MS)?;
        Ok(((w[0] as u64) << 32) | ((w[1] as u64) << 16) | w[2] as u64)
    }

    /// Send the general-call soft reset (`0x06` to address `0x00`), wait 1 ms and clear the
    /// algorithm state. The reset reaches **every** device on the bus that supports the general
    /// call — use a dedicated bus.
    pub fn soft_reset(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.i2c.write(GENERAL_CALL_ADDRESS, &[GENERAL_CALL_RESET])?;
        self.inner.delay.delay_ms(RESET_MS);
        self.inner.algorithm.reset();
        Ok(())
    }

    /// Raw read: write a 16-bit command, wait 30 ms and read one CRC-checked word.
    pub fn read_word(&mut self, command: u16) -> Result<u16, Error<I2C::Error>> {
        let mut w = [0u16; 1];
        self.inner.read_words(command, &[], &mut w, MEASURE_MS)?;
        Ok(w[0])
    }

    /// Raw write: a 16-bit command followed by `data` (MSB-first parameter words without CRCs,
    /// even length, at most 8 bytes); the driver appends a CRC to every word and waits 1 ms.
    pub fn write_command(&mut self, command: u16, data: &[u8]) -> Result<(), Error<I2C::Error>> {
        if data.len() % 2 != 0 || data.len() > 2 * MAX_WORDS {
            return Err(Error::InvalidArgument);
        }
        let mut words = [0u16; MAX_WORDS];
        for (i, c) in data.chunks(2).enumerate() {
            words[i] = u16::from_be_bytes([c[0], c[1]]);
        }
        self.inner.command(command, &words[..data.len() / 2])?;
        self.inner.delay.delay_ms(SHORT_MS);
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal::i2c::ErrorKind;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as T};
    use std::vec;
    use std::vec::Vec as StdVec;

    const A: u8 = ADDRESS;

    fn words(ws: &[u16]) -> StdVec<u8> {
        ws.iter()
            .flat_map(|w| {
                let b = w.to_be_bytes();
                [b[0], b[1], crc8(&b)]
            })
            .collect()
    }

    fn cmd(c: u16, args: &[u16]) -> T {
        let mut v = c.to_be_bytes().to_vec();
        v.extend(words(args));
        T::write(A, v)
    }

    fn rd(c: u16, ws: &[u16]) -> [T; 2] {
        [cmd(c, &[]), T::read(A, words(ws))]
    }

    /// One `0x260F` measurement with the given compensation words.
    fn meas(rh: u16, t: u16, raw: u16) -> [T; 2] {
        [cmd(CMD_MEASURE_RAW, &[rh, t]), T::read(A, words(&[raw]))]
    }

    fn seq(parts: &[&[T]]) -> StdVec<T> {
        parts.iter().flat_map(|p| p.iter().cloned()).collect()
    }

    #[test]
    fn crc_matches_datasheet() {
        assert_eq!(crc8(&[0xBE, 0xEF]), 0x92);
        assert_eq!(crc8(&[0x80, 0x00]), 0xA2);
        assert_eq!(crc8(&[0x66, 0x66]), 0x93);
        assert_eq!(crc8(&[0x00, 0x00]), 0x81);
        assert_eq!(crc8(&[0xFF, 0xFF]), 0xAC);
    }

    #[test]
    fn minimal_init_and_read() {
        let t = seq(&[
            &rd(CMD_GET_SERIAL_NUMBER, &[0x0000, 0x0123, 0x4567]),
            &meas(0x8000, 0x6666, 30000),
        ]);
        let mut m = Sgp40Minimal::new(I2cMock::new(&t), NoopDelay, A);
        m.init().unwrap();
        assert_eq!(m.read().unwrap(), Measurement { voc_raw: 30000, voc_index: 0 });
        m.release().0.done();
    }

    #[test]
    fn crc_error_and_bus_error() {
        let mut bad = words(&[30000]);
        bad[2] ^= 0xFF;
        let t = [
            cmd(CMD_MEASURE_RAW, &[0x8000, 0x6666]),
            T::read(A, bad),
            cmd(CMD_MEASURE_RAW, &[0x8000, 0x6666]),
            T::read(A, vec![0; 3]).with_error(ErrorKind::Other),
        ];
        let mut m = Sgp40Minimal::new(I2cMock::new(&t), NoopDelay, A);
        assert_eq!(m.read(), Err(Error::Crc));
        assert_eq!(m.read(), Err(Error::Bus(ErrorKind::Other)));
        m.release().0.done();
    }

    #[test]
    fn gas_index_algorithm() {
        let mut a = GasIndexAlgorithm::new();
        for _ in 0..46 {
            assert_eq!(a.process(30000), 0);
        }
        for _ in 0..300 {
            let v = a.process(30000);
            assert!((1..=500).contains(&v));
        }
        let mut b = GasIndexAlgorithm::new();
        for _ in 0..1500 {
            b.process(30000);
        }
        let steady = b.process(30000);
        assert!((50..=150).contains(&steady), "steady state {}", steady);
        let mut drop = 0;
        for _ in 0..120 {
            drop = b.process(25000);
        }
        assert!(drop > steady);
        b.reset();
        assert_eq!(b.process(30000), 0);
    }

    #[test]
    fn compensation_conversion() {
        assert_eq!(compensation_ticks(50.0, 25.0), (0x8000, 0x6666));
        assert_eq!(compensation_ticks(100.0, 130.0), (0xFFFF, 0xFFFF));
        assert_eq!(compensation_ticks(0.0, -45.0), (0, 0));
        assert_eq!(compensation_ticks(150.0, 200.0), (0xFFFF, 0xFFFF));
        assert_eq!(compensation_ticks(45.0, 22.5), (29491, 25278));
    }

    #[test]
    fn raw_and_index_with_compensation() {
        let t = seq(&[
            &meas(0x8000, 0x6666, 31000),
            &meas(29491, 25278, 31000),
            &meas(29491, 25278, 31000),
            &meas(29491, 25278, 31000),
            &meas(29491, 25278, 31000),
            &meas(0x8000, 0x6666, 31000),
            &meas(0xFFFF, 0xFFFF, 31000),
        ]);
        let mut f = Sgp40Full::new(I2cMock::new(&t), NoopDelay, A);
        assert_eq!(f.read_raw().unwrap(), 31000);
        assert_eq!(f.read_raw_compensated(45.0, 22.5).unwrap(), 31000);
        f.set_compensation(45.0, 22.5);
        assert_eq!(f.read_raw().unwrap(), 31000);
        assert_eq!(f.read().unwrap().voc_raw, 31000);
        assert_eq!(f.read_voc_index().unwrap(), 0);
        f.clear_compensation();
        assert_eq!(f.read_raw().unwrap(), 31000);
        assert_eq!(f.read_voc_index_compensated(100.0, 130.0).unwrap(), 0);
        f.release().0.done();
    }

    #[test]
    fn index_blackout_and_reset() {
        let mut t = StdVec::new();
        for _ in 0..48 {
            t.extend(meas(0x8000, 0x6666, 30000));
        }
        let mut f = Sgp40Full::new(I2cMock::new(&t), NoopDelay, A);
        for _ in 0..46 {
            assert_eq!(f.read_voc_index().unwrap(), 0);
        }
        assert!((1..=500).contains(&f.read_voc_index().unwrap()));
        f.reset_algorithm();
        assert_eq!(f.read_voc_index().unwrap(), 0);
        f.release().0.done();
    }

    #[test]
    fn diagnostics() {
        let t = seq(&[
            &rd(CMD_SELF_TEST, &[0xD400]),
            &rd(CMD_SELF_TEST, &[0x4B00]),
            &rd(CMD_SELF_TEST, &[0xD4FF]),
            &[cmd(CMD_HEATER_OFF, &[])],
            &rd(CMD_GET_SERIAL_NUMBER, &[0x0000, 0x0123, 0x4567]),
            &rd(CMD_GET_SERIAL_NUMBER, &[0xFFFF, 0xFFFF, 0xFFFF]),
            &[T::write(GENERAL_CALL_ADDRESS, vec![0x06])],
            &meas(0x8000, 0x6666, 30000),
        ]);
        let mut f = Sgp40Full::new(I2cMock::new(&t), NoopDelay, A);
        assert!(f.self_test().unwrap());
        assert!(!f.self_test().unwrap());
        assert!(f.self_test().unwrap());
        f.heater_off().unwrap();
        assert_eq!(f.serial_number().unwrap(), 0x0000_0123_4567);
        assert_eq!(f.serial_number().unwrap(), 0xFFFF_FFFF_FFFF);
        f.soft_reset().unwrap();
        assert_eq!(f.read().unwrap().voc_index, 0);
        f.release().0.done();
    }

    #[test]
    fn raw_access() {
        let t = seq(&[
            &rd(0x3682, &[0xBEEF]),
            &[T::write(A, vec![0x26, 0x0F, 0xBE, 0xEF, 0x92]), T::write(A, vec![0x36, 0x15])],
        ]);
        let mut f = Sgp40Full::new(I2cMock::new(&t), NoopDelay, A);
        assert_eq!(f.read_word(0x3682).unwrap(), 0xBEEF);
        f.write_command(0x260F, &[0xBE, 0xEF]).unwrap();
        f.write_command(0x3615, &[]).unwrap();
        assert_eq!(f.write_command(0x260F, &[0x01]), Err(Error::InvalidArgument));
        f.release().0.done();
    }
}
