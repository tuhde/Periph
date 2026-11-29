//! TEA5767 — single-chip FM stereo radio (NXP).
//!
//! Communicates over I²C at the fixed 7-bit address `0x60`. The TEA5767 has
//! no registers: every write sends five control bytes in fixed order and
//! every read returns five status bytes. This driver keeps a 5-byte shadow
//! of the control bytes and always writes all of them.
//!
//! Defaults match the common modules: 32.768 kHz crystal, high-side
//! injection, US/Europe search band, 50 µs de-emphasis, soft mute, high cut
//! control and stereo noise cancelling on.

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

/// Band limits for the search: 87.5-108 MHz (US/Europe).
pub const BAND_US_EUROPE: u8 = 0;
/// Band limits for the search: 76-91 MHz (Japan).
pub const BAND_JAPAN: u8 = 1;

/// Clock source: 32.768 kHz crystal (`XTAL`=1, `PLLREF`=0).
pub const CLOCK_32K: u8 = 0;
/// Clock source: 13 MHz crystal (`XTAL`=0, `PLLREF`=0).
pub const CLOCK_13M: u8 = 1;
/// Clock source: 6.5 MHz external clock on XTAL2 (`XTAL`=0, `PLLREF`=1).
pub const CLOCK_6M5: u8 = 2;

/// De-emphasis time constant 50 µs (Europe and most of the world).
pub const DE_EMPHASIS_50US: u8 = 0;
/// De-emphasis time constant 75 µs (US).
pub const DE_EMPHASIS_75US: u8 = 1;

/// Search stop level low (level ADC = 5).
pub const SSL_LOW: u8 = 1;
/// Search stop level mid (level ADC = 7).
pub const SSL_MID: u8 = 2;
/// Search stop level high (level ADC = 10).
pub const SSL_HIGH: u8 = 3;

// Write block bit masks (W1..W5 = index 0..4 of the shadow).
const MUTE: u8 = 0x80; // W1
const SM: u8 = 0x40; // W1
const SUD: u8 = 0x80; // W3
const SSL_SHIFT: u8 = 5; // W3 bits 6:5
const SSL_MASK: u8 = 0x60;
const HLSI: u8 = 0x10; // W3
const MS: u8 = 0x08; // W3
const MR: u8 = 0x04; // W3
const ML: u8 = 0x02; // W3
const SWP1: u8 = 0x01; // W3
const SWP2: u8 = 0x80; // W4
const STBY: u8 = 0x40; // W4
const BL: u8 = 0x20; // W4
const XTAL: u8 = 0x10; // W4
const SMUTE: u8 = 0x08; // W4
const HCC: u8 = 0x04; // W4
const SNC: u8 = 0x02; // W4
const SI: u8 = 0x01; // W4
const PLLREF: u8 = 0x80; // W5
const DTC: u8 = 0x40; // W5

// Read block bit masks.
const RF: u8 = 0x80; // R1
const BLF: u8 = 0x40; // R1
const STEREO: u8 = 0x80; // R3

const F_IF_HZ: i64 = 225_000;
const FREQ_MIN_MHZ: f32 = 76.0;
const FREQ_MAX_MHZ: f32 = 108.0;

// Datasheet Fig 3: PLL and level ADC are valid 10 ms after a write.
const SETTLE_MS: u32 = 10;
// RF poll after a preset tune: 18 x 5 ms (+ the 10 ms settle = 100 ms).
const TUNE_POLL_MS: u32 = 5;
const TUNE_POLLS: u32 = 18;
// Search: poll every 10 ms, give up after 10 s.
const SEEK_POLL_MS: u32 = 10;
const SEEK_POLLS: u32 = 1000;

/// Driver error.
#[derive(Debug, PartialEq, Eq)]
pub enum Tea5767Error<E> {
    /// Underlying I²C bus error.
    Bus(E),
    /// A frequency, port or configuration constant was out of range.
    InvalidArgument,
    /// A search did not finish within 10 s.
    Timeout,
}

impl<E> From<E> for Tea5767Error<E> {
    fn from(e: E) -> Self {
        Tea5767Error::Bus(e)
    }
}

/// Decoded status from one 5-byte read.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Tea5767Status {
    /// Tuned frequency in MHz, rounded to 0.05 MHz.
    pub frequency_mhz: f32,
    /// RF: the last preset or search has completed.
    pub ready: bool,
    /// BLF: a search ran into the band limit.
    pub band_limit: bool,
    /// STEREO: stereo reception.
    pub stereo: bool,
    /// Level ADC, 0-15.
    pub signal_level: u8,
    /// Raw IF counter, 0-127.
    pub if_counter: u8,
}

fn fref_hz(clock: u8) -> i64 {
    if clock == CLOCK_32K { 32_768 } else { 50_000 }
}

fn in_range(frequency_mhz: f32) -> bool {
    (FREQ_MIN_MHZ..=FREQ_MAX_MHZ).contains(&frequency_mhz)
}

fn freq_to_pll(frequency_mhz: f32, high_side: bool, clock: u8) -> u16 {
    // Quantize the input to 1 kHz first so float noise cannot move a rounding edge.
    let f_hz = (frequency_mhz * 1000.0 + 0.5) as i64 * 1000;
    let f_lo = if high_side { f_hz + F_IF_HZ } else { f_hz - F_IF_HZ };
    let fref = fref_hz(clock);
    // Round half up: floor((4*f_lo + fref/2) / fref).
    let n = (8 * f_lo + fref) / (2 * fref);
    n.clamp(0, 0x3FFF) as u16
}

fn pll_to_freq(pll: u16, high_side: bool, clock: u8) -> f32 {
    let lo_x4 = pll as i64 * fref_hz(clock);
    let f_x4 = if high_side { lo_x4 - 4 * F_IF_HZ } else { lo_x4 + 4 * F_IF_HZ };
    // Round to the nearest 50 kHz.
    let steps = (f_x4 + 100_000).div_euclid(200_000);
    steps as f32 / 20.0
}

fn pll_of(r: &[u8; 5]) -> u16 {
    (((r[0] & 0x3F) as u16) << 8) | r[1] as u16
}

/// TEA5767 minimal driver — tune, mute, and seek.
///
/// No configuration required beyond the connection.
pub struct TEA5767Minimal<I2C, D> {
    i2c: I2C,
    delay: D,
    addr: u8,
    w: [u8; 5],
    clock: u8,
    high_side: bool,
    muted: bool,
    freq: f32,
}

impl<I2C: I2c, D: DelayNs> TEA5767Minimal<I2C, D> {
    /// Create a new `TEA5767Minimal`, write all five control bytes and wait
    /// for the initial tuning to settle.
    ///
    /// # Arguments
    /// * `i2c`           — Configured I²C bus implementing [`embedded_hal::i2c::I2c`].
    /// * `delay`         — Delay provider for the 10 ms settle time and the polling.
    /// * `addr`          — 7-bit device address (fixed at `0x60` on this chip).
    /// * `frequency_mhz` — Initial frequency in MHz, 76.0-108.0.
    ///
    /// # Errors
    /// [`Tea5767Error::InvalidArgument`] if the frequency is out of range.
    pub fn new(i2c: I2C, delay: D, addr: u8, frequency_mhz: f32) -> Result<Self, Tea5767Error<I2C::Error>> {
        if !in_range(frequency_mhz) {
            return Err(Tea5767Error::InvalidArgument);
        }
        let pll = freq_to_pll(frequency_mhz, true, CLOCK_32K);
        let mut s = Self {
            i2c,
            delay,
            addr,
            w: [
                ((pll >> 8) & 0x3F) as u8,
                (pll & 0xFF) as u8,
                (SSL_MID << SSL_SHIFT) | HLSI,
                XTAL | SMUTE | HCC | SNC,
                0x00,
            ],
            clock: CLOCK_32K,
            high_side: true,
            muted: false,
            freq: frequency_mhz,
        };
        s.write()?;
        s.wait_tuned()?;
        Ok(s)
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        (self.i2c, self.delay)
    }

    fn write(&mut self) -> Result<(), I2C::Error> {
        self.i2c.write(self.addr, &self.w)?;
        self.delay.delay_ms(SETTLE_MS);
        Ok(())
    }

    fn read(&mut self) -> Result<[u8; 5], I2C::Error> {
        let mut r = [0u8; 5];
        self.i2c.read(self.addr, &mut r)?;
        Ok(r)
    }

    fn set_pll(&mut self, pll: u16) {
        self.w[0] = (self.w[0] & 0xC0) | ((pll >> 8) as u8 & 0x3F);
        self.w[1] = (pll & 0xFF) as u8;
    }

    fn set_bit(&mut self, index: usize, mask: u8, enable: bool) {
        if enable { self.w[index] |= mask; } else { self.w[index] &= !mask; }
    }

    fn wait_tuned(&mut self) -> Result<(), I2C::Error> {
        if self.w[3] & STBY != 0 {
            return Ok(());
        }
        for _ in 0..TUNE_POLLS {
            if self.read()?[0] & RF != 0 {
                return Ok(());
            }
            self.delay.delay_ms(TUNE_POLL_MS);
        }
        Ok(())
    }

    fn tune(&mut self, frequency_mhz: f32) -> Result<(), I2C::Error> {
        self.set_pll(freq_to_pll(frequency_mhz, self.high_side, self.clock));
        self.freq = frequency_mhz;
        self.write()?;
        self.wait_tuned()
    }

    /// Preset-tune to a frequency, blocking until the tuning has settled.
    ///
    /// # Errors
    /// [`Tea5767Error::InvalidArgument`] (nothing written) if the frequency
    /// is outside 76.0-108.0 MHz.
    pub fn set_frequency(&mut self, frequency_mhz: f32) -> Result<(), Tea5767Error<I2C::Error>> {
        if !in_range(frequency_mhz) {
            return Err(Tea5767Error::InvalidArgument);
        }
        Ok(self.tune(frequency_mhz)?)
    }

    /// Read the currently tuned frequency in MHz from the chip's PLL word,
    /// rounded to the nearest 0.05 MHz.
    pub fn frequency(&mut self) -> Result<f32, I2C::Error> {
        let r = self.read()?;
        Ok(pll_to_freq(pll_of(&r), self.high_side, self.clock))
    }

    /// Mute (`true`) or unmute (`false`) both audio channels.
    pub fn mute(&mut self, enable: bool) -> Result<(), I2C::Error> {
        self.muted = enable;
        self.set_bit(0, MUTE, enable);
        self.write()
    }

    /// Search for the next station, blocking until the search ends.
    ///
    /// The audio is muted during the search. Returns `Some(frequency_mhz)`
    /// if a station was found, or `None` at the band limit (the tuner is
    /// then re-tuned to the frequency it had before the seek).
    ///
    /// # Errors
    /// [`Tea5767Error::Timeout`] if the search does not finish within 10 s
    /// (the tuner is re-tuned to the previous frequency first).
    pub fn seek(&mut self, up: bool) -> Result<Option<f32>, Tea5767Error<I2C::Error>> {
        let f0 = self.freq;
        let start = if up { f0 + 0.1 } else { f0 - 0.1 };
        self.set_pll(freq_to_pll(start, self.high_side, self.clock));
        self.w[0] |= SM | MUTE;
        self.set_bit(2, SUD, up);
        self.write()?;
        let mut found = None;
        for _ in 0..SEEK_POLLS {
            let r = self.read()?;
            if r[0] & RF != 0 {
                found = Some(r);
                break;
            }
            self.delay.delay_ms(SEEK_POLL_MS);
        }
        self.w[0] &= !SM;
        let muted = self.muted;
        self.set_bit(0, MUTE, muted);
        let r = match found {
            Some(r) => r,
            None => {
                self.tune(f0)?;
                return Err(Tea5767Error::Timeout);
            }
        };
        let pll = pll_of(&r);
        self.set_pll(pll);
        self.write()?;
        if r[0] & BLF != 0 {
            self.tune(f0)?;
            return Ok(None);
        }
        self.wait_tuned()?;
        self.freq = pll_to_freq(pll, self.high_side, self.clock);
        Ok(Some(self.freq))
    }
}

/// TEA5767 full driver — extends [`TEA5767Minimal`] with band, clock,
/// injection and audio-processing configuration, standby, the software
/// ports, and status readout.
pub struct TEA5767Full<I2C, D> {
    inner: TEA5767Minimal<I2C, D>,
}

impl<I2C: I2c, D: DelayNs> TEA5767Full<I2C, D> {
    /// Create a new `TEA5767Full`. Same arguments as [`TEA5767Minimal::new`].
    pub fn new(i2c: I2C, delay: D, addr: u8, frequency_mhz: f32) -> Result<Self, Tea5767Error<I2C::Error>> {
        Ok(Self { inner: TEA5767Minimal::new(i2c, delay, addr, frequency_mhz)? })
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }

    /// Preset-tune to a frequency. Delegates to [`TEA5767Minimal::set_frequency`].
    pub fn set_frequency(&mut self, frequency_mhz: f32) -> Result<(), Tea5767Error<I2C::Error>> {
        self.inner.set_frequency(frequency_mhz)
    }

    /// Read the tuned frequency in MHz. Delegates to [`TEA5767Minimal::frequency`].
    pub fn frequency(&mut self) -> Result<f32, I2C::Error> {
        self.inner.frequency()
    }

    /// Mute or unmute. Delegates to [`TEA5767Minimal::mute`].
    pub fn mute(&mut self, enable: bool) -> Result<(), I2C::Error> {
        self.inner.mute(enable)
    }

    /// Search for the next station. Delegates to [`TEA5767Minimal::seek`].
    pub fn seek(&mut self, up: bool) -> Result<Option<f32>, Tea5767Error<I2C::Error>> {
        self.inner.seek(up)
    }

    /// Change tuner-level settings and re-tune to the current frequency.
    ///
    /// The PLL word is recomputed because clock and injection side change
    /// its meaning.
    ///
    /// # Arguments
    /// * `band`                — [`BAND_US_EUROPE`] (87.5-108 MHz) or [`BAND_JAPAN`] (76-91 MHz); bounds the search only.
    /// * `clock`               — [`CLOCK_32K`], [`CLOCK_13M`] or [`CLOCK_6M5`].
    /// * `high_side_injection` — `true` for high-side, `false` for low-side LO injection.
    /// * `de_emphasis`         — [`DE_EMPHASIS_50US`] or [`DE_EMPHASIS_75US`].
    /// * `search_stop_level`   — [`SSL_LOW`], [`SSL_MID`] or [`SSL_HIGH`].
    ///
    /// # Errors
    /// [`Tea5767Error::InvalidArgument`] (nothing changed) if a constant is out of range.
    pub fn configure(
        &mut self,
        band: u8,
        clock: u8,
        high_side_injection: bool,
        de_emphasis: u8,
        search_stop_level: u8,
    ) -> Result<(), Tea5767Error<I2C::Error>> {
        if band > BAND_JAPAN || clock > CLOCK_6M5 || de_emphasis > DE_EMPHASIS_75US
            || !(SSL_LOW..=SSL_HIGH).contains(&search_stop_level)
        {
            return Err(Tea5767Error::InvalidArgument);
        }
        let m = &mut self.inner;
        m.clock = clock;
        m.high_side = high_side_injection;
        m.set_bit(3, BL, band == BAND_JAPAN);
        m.set_bit(3, XTAL, clock == CLOCK_32K);
        m.set_bit(4, PLLREF, clock == CLOCK_6M5);
        m.set_bit(2, HLSI, high_side_injection);
        m.set_bit(4, DTC, de_emphasis == DE_EMPHASIS_75US);
        m.w[2] = (m.w[2] & !SSL_MASK) | (search_stop_level << SSL_SHIFT);
        let f = m.freq;
        Ok(m.tune(f)?)
    }

    fn set_and_write(&mut self, index: usize, mask: u8, enable: bool) -> Result<(), I2C::Error> {
        self.inner.set_bit(index, mask, enable);
        self.inner.write()
    }

    /// Force mono (`true`) or allow stereo (`false`).
    pub fn set_mono(&mut self, enable: bool) -> Result<(), I2C::Error> {
        self.set_and_write(2, MS, enable)
    }

    /// Mute the left and/or right channel; a muted channel forces mono.
    pub fn set_channel_mute(&mut self, left: bool, right: bool) -> Result<(), I2C::Error> {
        self.inner.set_bit(2, ML, left);
        self.inner.set_bit(2, MR, right);
        self.inner.write()
    }

    /// Enable or disable soft mute (attenuation at low RF level).
    pub fn set_soft_mute(&mut self, enable: bool) -> Result<(), I2C::Error> {
        self.set_and_write(3, SMUTE, enable)
    }

    /// Enable or disable high cut control (signal-dependent audio bandwidth).
    pub fn set_high_cut_control(&mut self, enable: bool) -> Result<(), I2C::Error> {
        self.set_and_write(3, HCC, enable)
    }

    /// Enable or disable stereo noise cancelling (signal-dependent blend).
    pub fn set_stereo_noise_cancel(&mut self, enable: bool) -> Result<(), I2C::Error> {
        self.set_and_write(3, SNC, enable)
    }

    /// Enter (`true`) or leave (`false`) standby. Leaving standby blocks
    /// until the tuning has settled.
    pub fn standby(&mut self, enable: bool) -> Result<(), I2C::Error> {
        self.set_and_write(3, STBY, enable)?;
        if !enable {
            self.inner.wait_tuned()?;
        }
        Ok(())
    }

    /// Drive one of the open-collector software ports: `port` 1 (SWPORT1) or
    /// 2 (SWPORT2); `high = true` releases the pin, `false` pulls it LOW.
    ///
    /// # Errors
    /// [`Tea5767Error::InvalidArgument`] (nothing written) if `port` is not 1 or 2.
    pub fn set_port(&mut self, port: u8, high: bool) -> Result<(), Tea5767Error<I2C::Error>> {
        match port {
            1 => Ok(self.set_and_write(2, SWP1, high)?),
            2 => Ok(self.set_and_write(3, SWP2, high)?),
            _ => Err(Tea5767Error::InvalidArgument),
        }
    }

    /// Route the ready flag to pin SWPORT1 (`true`) instead of software port 1.
    pub fn set_search_indicator(&mut self, enable: bool) -> Result<(), I2C::Error> {
        self.set_and_write(3, SI, enable)
    }

    /// `true` if the last preset or search has completed (RF).
    pub fn is_ready(&mut self) -> Result<bool, I2C::Error> {
        Ok(self.inner.read()?[0] & RF != 0)
    }

    /// `true` if a search ran into the band limit (BLF).
    pub fn band_limit_reached(&mut self) -> Result<bool, I2C::Error> {
        Ok(self.inner.read()?[0] & BLF != 0)
    }

    /// `true` if the station is received in stereo.
    pub fn is_stereo(&mut self) -> Result<bool, I2C::Error> {
        Ok(self.inner.read()?[2] & STEREO != 0)
    }

    /// Level ADC, 0-15 (about 3 dB per step, no absolute scale).
    pub fn signal_level(&mut self) -> Result<u8, I2C::Error> {
        Ok(self.inner.read()?[3] >> 4)
    }

    /// Raw IF counter, 0-127; about `0x37` (225 kHz) when on tune.
    pub fn if_counter(&mut self) -> Result<u8, I2C::Error> {
        Ok(self.inner.read()?[2] & 0x7F)
    }

    /// Read and decode all status fields from one 5-byte read.
    pub fn read_status(&mut self) -> Result<Tea5767Status, I2C::Error> {
        let r = self.inner.read()?;
        Ok(Tea5767Status {
            frequency_mhz: pll_to_freq(pll_of(&r), self.inner.high_side, self.inner.clock),
            ready: r[0] & RF != 0,
            band_limit: r[0] & BLF != 0,
            stereo: r[2] & STEREO != 0,
            signal_level: r[3] >> 4,
            if_counter: r[2] & 0x7F,
        })
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as I2cTransaction};

    const ADDR: u8 = 0x60;
    // Datasheet example: 100 MHz, high side, 32.768 kHz -> N = 12234 = 0x2FCA.
    const INIT: [u8; 5] = [0x2F, 0xCA, 0x50, 0x1E, 0x00];
    const INIT_UP: [u8; 5] = [0x2F, 0xCA, SUD | 0x50, 0x1E, 0x00];

    fn status(pll: u16, rf: bool, blf: bool, stereo: bool, if_count: u8, level: u8) -> Vec<u8> {
        vec![
            (if rf { RF } else { 0 }) | (if blf { BLF } else { 0 }) | ((pll >> 8) as u8 & 0x3F),
            (pll & 0xFF) as u8,
            (if stereo { STEREO } else { 0 }) | if_count,
            level << 4,
            0x00,
        ]
    }

    fn ok(pll: u16) -> Vec<u8> {
        status(pll, true, false, false, 0x37, 0)
    }

    fn wr(data: &[u8]) -> I2cTransaction {
        I2cTransaction::write(ADDR, data.to_vec())
    }

    fn rd(data: Vec<u8>) -> I2cTransaction {
        I2cTransaction::read(ADDR, data)
    }

    fn with_pll(w: [u8; 5], pll: u16) -> [u8; 5] {
        let mut o = w;
        o[0] = (o[0] & 0xC0) | (pll >> 8) as u8;
        o[1] = (pll & 0xFF) as u8;
        o
    }

    fn init() -> Vec<I2cTransaction> {
        vec![wr(&INIT), rd(ok(0x2FCA))]
    }

    fn make(rest: Vec<I2cTransaction>) -> (I2cMock, TEA5767Full<I2cMock, NoopDelay>) {
        let mut t = init();
        t.extend(rest);
        let i2c = I2cMock::new(&t);
        let fm = TEA5767Full::new(i2c.clone(), NoopDelay::new(), ADDR, 100.0).unwrap();
        (i2c, fm)
    }

    #[test]
    fn pll_conversion() {
        assert_eq!(freq_to_pll(100.0, true, CLOCK_32K), 12234);
        assert_eq!(freq_to_pll(87.5, true, CLOCK_32K), 10709);
        assert_eq!(freq_to_pll(100.1, true, CLOCK_32K), 12247);
        assert_eq!(freq_to_pll(100.0, true, CLOCK_13M), 8018);
        assert_eq!(freq_to_pll(100.0, false, CLOCK_32K), 12180);
        assert_eq!(pll_to_freq(12234, true, CLOCK_32K), 100.0);
        assert!((pll_to_freq(12369, true, CLOCK_32K) - 101.1).abs() < 1e-4);
        assert_eq!(pll_to_freq(12180, false, CLOCK_32K), 100.0);
    }

    #[test]
    fn init_and_frequency() {
        let (mut i2c, mut fm) = make(vec![rd(ok(0x2FCA))]);
        assert_eq!(fm.frequency().unwrap(), 100.0);
        i2c.done();
    }

    #[test]
    fn new_rejects_out_of_range() {
        let mut i2c = I2cMock::new(&[]);
        assert!(matches!(
            TEA5767Minimal::new(i2c.clone(), NoopDelay::new(), ADDR, 75.0),
            Err(Tea5767Error::InvalidArgument)
        ));
        i2c.done();
    }

    #[test]
    fn set_frequency() {
        let (mut i2c, mut fm) = make(vec![wr(&with_pll(INIT, 10709)), rd(ok(10709))]);
        fm.set_frequency(87.5).unwrap();
        assert_eq!(fm.set_frequency(110.0), Err(Tea5767Error::InvalidArgument));
        i2c.done();
    }

    #[test]
    fn mute() {
        let (mut i2c, mut fm) = make(vec![wr(&[0x2F | MUTE, 0xCA, 0x50, 0x1E, 0x00]), wr(&INIT)]);
        fm.mute(true).unwrap();
        fm.mute(false).unwrap();
        i2c.done();
    }

    #[test]
    fn seek_up_found() {
        let start = 12247u16; // 100.1 MHz
        let (mut i2c, mut fm) = make(vec![
            wr(&[SM | MUTE | (start >> 8) as u8, (start & 0xFF) as u8, SUD | 0x50, 0x1E, 0x00]),
            rd(ok(12369)),
            wr(&with_pll(INIT_UP, 12369)),
            rd(ok(12369)),
        ]);
        let f = fm.seek(true).unwrap().unwrap();
        assert!((f - 101.1).abs() < 1e-4);
        i2c.done();
    }

    #[test]
    fn seek_down_write() {
        let start = 12222u16; // 99.9 MHz
        let (mut i2c, mut fm) = make(vec![
            wr(&[SM | MUTE | (start >> 8) as u8, (start & 0xFF) as u8, 0x50, 0x1E, 0x00]),
            rd(ok(12369)),
            wr(&with_pll(INIT, 12369)),
            rd(ok(12369)),
        ]);
        fm.seek(false).unwrap();
        i2c.done();
    }

    #[test]
    fn seek_band_limit_retunes() {
        let start = 12247u16;
        let (mut i2c, mut fm) = make(vec![
            wr(&[SM | MUTE | (start >> 8) as u8, (start & 0xFF) as u8, SUD | 0x50, 0x1E, 0x00]),
            rd(status(13211, true, true, false, 0x37, 0)),
            wr(&with_pll(INIT_UP, 13211)),
            wr(&INIT_UP),
            rd(ok(0x2FCA)),
        ]);
        assert_eq!(fm.seek(true).unwrap(), None);
        i2c.done();
    }

    #[test]
    fn configure_13m_and_6m5() {
        let (mut i2c, mut fm) = make(vec![
            wr(&[(8018 >> 8) as u8, (8018 & 0xFF) as u8, 0x50, 0x0E, 0x00]),
            rd(ok(8018)),
            rd(ok(8018)),
            wr(&[(8018 >> 8) as u8, (8018 & 0xFF) as u8, 0x50, 0x0E, PLLREF]),
            rd(ok(8018)),
        ]);
        fm.configure(BAND_US_EUROPE, CLOCK_13M, true, DE_EMPHASIS_50US, SSL_MID).unwrap();
        assert_eq!(fm.frequency().unwrap(), 100.0);
        fm.configure(BAND_US_EUROPE, CLOCK_6M5, true, DE_EMPHASIS_50US, SSL_MID).unwrap();
        i2c.done();
    }

    #[test]
    fn configure_low_side_japan() {
        let (mut i2c, mut fm) = make(vec![
            wr(&[(12180 >> 8) as u8, (12180 & 0xFF) as u8, 0x60, 0x1E | BL, DTC]),
            rd(ok(12180)),
            rd(ok(12180)),
        ]);
        fm.configure(BAND_JAPAN, CLOCK_32K, false, DE_EMPHASIS_75US, SSL_HIGH).unwrap();
        assert_eq!(fm.frequency().unwrap(), 100.0);
        assert_eq!(
            fm.configure(BAND_JAPAN, CLOCK_32K, false, DE_EMPHASIS_75US, 0),
            Err(Tea5767Error::InvalidArgument)
        );
        i2c.done();
    }

    #[test]
    fn audio_setters() {
        let (mut i2c, mut fm) = make(vec![
            wr(&[0x2F, 0xCA, 0x50 | MS, 0x1E, 0x00]),
            wr(&[0x2F, 0xCA, 0x50 | MS | ML, 0x1E, 0x00]),
            wr(&[0x2F, 0xCA, 0x50 | MS | MR, 0x1E, 0x00]),
            wr(&[0x2F, 0xCA, 0x50 | MS | MR, 0x1E & !SMUTE, 0x00]),
            wr(&[0x2F, 0xCA, 0x50 | MS | MR, 0x1E & !SMUTE & !HCC, 0x00]),
            wr(&[0x2F, 0xCA, 0x50 | MS | MR, 0x1E & !SMUTE & !HCC & !SNC, 0x00]),
        ]);
        fm.set_mono(true).unwrap();
        fm.set_channel_mute(true, false).unwrap();
        fm.set_channel_mute(false, true).unwrap();
        fm.set_soft_mute(false).unwrap();
        fm.set_high_cut_control(false).unwrap();
        fm.set_stereo_noise_cancel(false).unwrap();
        i2c.done();
    }

    #[test]
    fn ports_and_indicator() {
        let (mut i2c, mut fm) = make(vec![
            wr(&[0x2F, 0xCA, 0x51, 0x1E, 0x00]),
            wr(&[0x2F, 0xCA, 0x51, 0x9E, 0x00]),
            wr(&[0x2F, 0xCA, 0x51, 0x9F, 0x00]),
        ]);
        fm.set_port(1, true).unwrap();
        fm.set_port(2, true).unwrap();
        fm.set_search_indicator(true).unwrap();
        assert_eq!(fm.set_port(3, true), Err(Tea5767Error::InvalidArgument));
        i2c.done();
    }

    #[test]
    fn standby_cycle() {
        let (mut i2c, mut fm) = make(vec![
            wr(&[0x2F, 0xCA, 0x50, 0x1E | STBY, 0x00]),
            wr(&INIT),
            rd(ok(0x2FCA)),
        ]);
        fm.standby(true).unwrap();
        fm.standby(false).unwrap();
        i2c.done();
    }

    #[test]
    fn status_accessors() {
        let (mut i2c, mut fm) = make(vec![
            rd(status(0x2FCA, false, false, false, 0x37, 0)),
            rd(status(0x2FCA, true, true, false, 0x37, 0)),
            rd(status(0x2FCA, true, false, true, 0x37, 0)),
            rd(status(0x2FCA, true, false, false, 0x37, 11)),
            rd(status(0x2FCA, true, false, false, 0x36, 0)),
            rd(status(12369, true, false, true, 0x38, 9)),
        ]);
        assert!(!fm.is_ready().unwrap());
        assert!(fm.band_limit_reached().unwrap());
        assert!(fm.is_stereo().unwrap());
        assert_eq!(fm.signal_level().unwrap(), 11);
        assert_eq!(fm.if_counter().unwrap(), 0x36);
        let s = fm.read_status().unwrap();
        assert!((s.frequency_mhz - 101.1).abs() < 1e-4);
        assert!(s.ready && !s.band_limit && s.stereo);
        assert_eq!((s.signal_level, s.if_counter), (9, 0x38));
        i2c.done();
    }
}
