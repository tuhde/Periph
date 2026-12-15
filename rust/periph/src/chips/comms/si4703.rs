//! Si4702/03 — FM stereo radio tuner (Silicon Labs, 76-108 MHz).
//!
//! One driver serves both parts: the Si4703 adds an RDS/RBDS decoder to the
//! otherwise identical Si4702. Communicates over I²C at the fixed 7-bit
//! address `0x10`.
//!
//! The chip has no register pointer: a write always starts at register
//! `0x02`, a read always starts at register `0x0A` (wrapping from `0x0F` to
//! `0x00`). The driver keeps a shadow of registers `0x02`-`0x07` and resends
//! `0x02` upward on every change; register `0x07` is only written during the
//! crystal start-up and in [`Si4703Full::standby`].
//!
//! The chip must be reset into 2-wire mode with [`reset_2wire`] or
//! [`reset_2wire_sdio`] before it answers on the bus. Its 3-wire interface is
//! not SPI compatible and is not supported.
//!
//! There is no `on_interrupt` callback in this port: configure GPIO2 with
//! [`Si4703Full::enable_interrupt`] and read the pin yourself, or call
//! [`Si4703Full::poll_interrupt`].

use embedded_hal::delay::DelayNs;
use embedded_hal::digital::OutputPin;
use embedded_hal::i2c::I2c;

/// Fixed 7-bit I²C address.
pub const ADDRESS: u8 = 0x10;

/// Band: 87.5-108 MHz (US, Europe).
pub const BAND_US_EUROPE: u8 = 0;
/// Band: 76-108 MHz (Japan wide).
pub const BAND_JAPAN_WIDE: u8 = 1;
/// Band: 76-90 MHz (Japan).
pub const BAND_JAPAN: u8 = 2;

/// Channel spacing: 200 kHz.
pub const SPACE_200K: u8 = 0;
/// Channel spacing: 100 kHz.
pub const SPACE_100K: u8 = 1;
/// Channel spacing: 50 kHz.
pub const SPACE_50K: u8 = 2;

/// GPIO mode: high impedance.
pub const GPIO_HIGH_Z: u8 = 0;
/// GPIO mode: function (GPIO2: interrupt, GPIO3: stereo indicator).
pub const GPIO_FUNCTION: u8 = 1;
/// GPIO mode: driven low.
pub const GPIO_LOW: u8 = 2;
/// GPIO mode: driven high.
pub const GPIO_HIGH: u8 = 3;

/// Interrupt source: a new RDS group is ready.
pub const SOURCE_RDS_READY: u8 = 0x01;
/// Interrupt source: seek/tune complete.
pub const SOURCE_SEEK_TUNE_COMPLETE: u8 = 0x02;

const BASE_KHZ: [u32; 3] = [87500, 76000, 76000];
const TOP_KHZ: [u32; 3] = [108000, 108000, 90000];
const SPACE_KHZ: [u32; 3] = [200, 100, 50];

const DEVICEID: u16 = 0x1242;

const DSMUTE: u16 = 0x8000;
const DMUTE: u16 = 0x4000;
const MONO: u16 = 0x2000;
const RDSM: u16 = 0x0800;
const SKMODE: u16 = 0x0400;
const SEEKUP: u16 = 0x0200;
const SEEK: u16 = 0x0100;
const DISABLE: u16 = 0x0040;
const ENABLE: u16 = 0x0001;

const TUNE: u16 = 0x8000;

const RDSIEN: u16 = 0x8000;
const STCIEN: u16 = 0x4000;
const RDS: u16 = 0x1000;
const DE: u16 = 0x0800;
const AGCD: u16 = 0x0400;

const VOLEXT: u16 = 0x0100;

const AHIZEN: u16 = 0x4000;

const RDSR: u16 = 0x8000;
const STC: u16 = 0x4000;
const SFBL: u16 = 0x2000;
const AFCRL: u16 = 0x1000;
const RDSS: u16 = 0x0800;
const ST: u16 = 0x0100;

/// Error type of the Si4703 driver.
#[derive(Debug, PartialEq)]
pub enum Error<E> {
    /// The I²C bus (or a GPIO pin) reported an error.
    Bus(E),
    /// An argument was out of range (frequency, volume, band, GPIO pin …).
    InvalidArgument,
    /// DEVICEID did not read `0x1242`; carries the value read.
    ChipNotFound(u16),
    /// STC did not arrive in time.
    Timeout,
    /// The chip is in standby.
    Standby,
    /// RDS was requested on a Si4702.
    NoRds,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

/// Reset the chip into 2-wire mode with the board strapping GPIO1 and GPIO3 high (method 2): pulse RST.
pub fn reset_2wire<P: OutputPin, D: DelayNs>(rst: &mut P, delay: &mut D) -> Result<(), P::Error> {
    rst.set_low()?;
    delay.delay_ms(1);
    rst.set_high()?;
    delay.delay_ms(1);
    Ok(())
}

/// Reset the chip into 2-wire mode with SDIO held low during the RST rising edge (method 1; SEN must be
/// high). The caller releases SDIO and creates the I²C bus afterwards.
pub fn reset_2wire_sdio<P: OutputPin, S: OutputPin<Error = P::Error>, D: DelayNs>(
    rst: &mut P,
    sdio: &mut S,
    delay: &mut D,
) -> Result<(), P::Error> {
    sdio.set_low()?;
    reset_2wire(rst, delay)
}

fn words_to_bytes(regs: &[u16], buf: &mut [u8]) -> usize {
    for (i, r) in regs.iter().enumerate() {
        buf[i * 2] = (r >> 8) as u8;
        buf[i * 2 + 1] = (r & 0xFF) as u8;
    }
    regs.len() * 2
}

/// Si4702/03 minimal driver — tune, volume, mute and seek.
pub struct Si4703Minimal<I2C, D> {
    i2c: I2C,
    delay: D,
    regs: [u16; 6],
    band: u8,
    space: u8,
    xosc: bool,
    standby: bool,
    freq_mhz: f32,
    device: u8,
    revision: u8,
    firmware: u8,
}

impl<I2C: I2c, D: DelayNs> Si4703Minimal<I2C, D> {
    /// Create the driver, run the initialization sequence (about 0.3 s, 0.9 s with the crystal) and tune.
    ///
    /// # Arguments
    /// * `i2c` — I²C bus bound to the fixed address `0x10`.
    /// * `delay` — Delay provider.
    /// * `frequency_mhz` — Initial frequency in MHz.
    /// * `volume` — Initial volume, 0 (mute) to 15.
    /// * `crystal_oscillator` — `true` if a 32.768 kHz crystal sits on RCLK and GPIO3.
    pub fn new(
        i2c: I2C,
        delay: D,
        frequency_mhz: f32,
        volume: u8,
        crystal_oscillator: bool,
    ) -> Result<Self, Error<I2C::Error>> {
        if volume > 15 {
            return Err(Error::InvalidArgument);
        }
        let mut s = Self {
            i2c,
            delay,
            regs: [0; 6],
            band: BAND_US_EUROPE,
            space: SPACE_100K,
            xosc: crystal_oscillator,
            standby: false,
            freq_mhz: frequency_mhz,
            device: 0,
            revision: 0,
            firmware: 0,
        };
        s.check_frequency(frequency_mhz)?;

        let mut w = [0u16; 16];
        s.read_words(&mut w)?;
        if w[6] != DEVICEID {
            return Err(Error::ChipNotFound(w[6]));
        }
        s.regs.copy_from_slice(&w[8..14]);
        if s.xosc {
            s.regs[5] = 0x8100;
            s.write_regs(5)?;
            s.delay.delay_ms(500);
        }
        s.regs[0] = DMUTE | SKMODE | ENABLE;
        s.write_regs(0)?;
        s.delay.delay_ms(110);
        s.read_words(&mut w)?;
        s.device = ((w[7] >> 6) & 0x0F) as u8;
        s.revision = ((w[7] >> 10) & 0x3F) as u8;
        s.firmware = (w[7] & 0x3F) as u8;

        s.regs[2] = DE;
        s.regs[3] = (0x19 << 8) | ((SPACE_100K as u16) << 4) | volume as u16;
        s.regs[4] = (4 << 4) | 8;
        s.write_regs(4)?;
        s.set_frequency(frequency_mhz)?;
        Ok(s)
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        (self.i2c, self.delay)
    }

    fn write_regs(&mut self, last: usize) -> Result<(), Error<I2C::Error>> {
        let mut buf = [0u8; 12];
        let n = words_to_bytes(&self.regs[..=last], &mut buf);
        self.i2c.write(ADDRESS, &buf[..n])?;
        Ok(())
    }

    fn read_words(&mut self, words: &mut [u16]) -> Result<(), Error<I2C::Error>> {
        let mut buf = [0u8; 32];
        let n = words.len() * 2;
        self.i2c.read(ADDRESS, &mut buf[..n])?;
        for (i, w) in words.iter_mut().enumerate() {
            *w = ((buf[i * 2] as u16) << 8) | buf[i * 2 + 1] as u16;
        }
        Ok(())
    }

    fn check_active(&self) -> Result<(), Error<I2C::Error>> {
        if self.standby {
            Err(Error::Standby)
        } else {
            Ok(())
        }
    }

    fn khz(frequency_mhz: f32) -> i32 {
        (frequency_mhz * 1000.0 + 0.5) as i32
    }

    fn check_frequency(&self, frequency_mhz: f32) -> Result<(), Error<I2C::Error>> {
        let khz = Self::khz(frequency_mhz);
        if khz < BASE_KHZ[self.band as usize] as i32 || khz > TOP_KHZ[self.band as usize] as i32 {
            Err(Error::InvalidArgument)
        } else {
            Ok(())
        }
    }

    fn chan(&self, frequency_mhz: f32) -> u16 {
        let spacing = SPACE_KHZ[self.space as usize] as i32;
        ((Self::khz(frequency_mhz) - BASE_KHZ[self.band as usize] as i32 + spacing / 2) / spacing) as u16
    }

    fn wait_stc(&mut self, set: bool, poll_ms: u32, timeout_ms: u32) -> Result<[u16; 2], Error<I2C::Error>> {
        let mut elapsed = 0;
        loop {
            let mut status = [0u16; 2];
            self.read_words(&mut status)?;
            if ((status[0] & STC) != 0) == set {
                return Ok(status);
            }
            if elapsed >= timeout_ms {
                return Err(Error::Timeout);
            }
            self.delay.delay_ms(poll_ms);
            elapsed += poll_ms;
        }
    }

    /// Tune to the nearest channel, blocking until the tune completes.
    ///
    /// Returns [`Error::InvalidArgument`] outside the band, [`Error::Standby`] in standby and
    /// [`Error::Timeout`] if STC never arrives.
    pub fn set_frequency(&mut self, frequency_mhz: f32) -> Result<(), Error<I2C::Error>> {
        self.check_active()?;
        self.check_frequency(frequency_mhz)?;
        self.regs[1] = TUNE | self.chan(frequency_mhz);
        self.write_regs(1)?;
        self.delay.delay_ms(60);
        let waited = self.wait_stc(true, 10, 500);
        self.regs[1] &= !TUNE;
        self.write_regs(1)?;
        waited?;
        self.wait_stc(false, 10, 100)?;
        self.freq_mhz = frequency_mhz;
        Ok(())
    }

    /// Read the tuned frequency in MHz, from READCHAN.
    pub fn frequency(&mut self) -> Result<f32, Error<I2C::Error>> {
        self.check_active()?;
        let mut w = [0u16; 2];
        self.read_words(&mut w)?;
        Ok((BASE_KHZ[self.band as usize] + (w[1] & 0x03FF) as u32 * SPACE_KHZ[self.space as usize]) as f32 / 1000.0)
    }

    /// Set the output volume, 0 (mute) to 15.
    pub fn set_volume(&mut self, level: u8) -> Result<(), Error<I2C::Error>> {
        if level > 15 {
            return Err(Error::InvalidArgument);
        }
        self.regs[3] = (self.regs[3] & !0x000F) | level as u16;
        self.write_regs(3)
    }

    /// Mute (`true`, DMUTE = 0) or unmute (`false`) the audio output.
    pub fn mute(&mut self, enable: bool) -> Result<(), Error<I2C::Error>> {
        if enable {
            self.regs[0] &= !DMUTE;
        } else {
            self.regs[0] |= DMUTE;
        }
        self.write_regs(0)
    }

    /// Seek to the next station, blocking until the seek completes.
    ///
    /// Returns `Some(frequency_mhz)` if a station was found, `None` at the band limit (SF/BL set).
    pub fn seek(&mut self, up: bool) -> Result<Option<f32>, Error<I2C::Error>> {
        self.check_active()?;
        if up {
            self.regs[0] |= SEEKUP;
        } else {
            self.regs[0] &= !SEEKUP;
        }
        self.regs[0] |= SEEK;
        self.write_regs(0)?;
        let channels = (TOP_KHZ[self.band as usize] - BASE_KHZ[self.band as usize]) / SPACE_KHZ[self.space as usize] + 1;
        let waited = self.wait_stc(true, if self.xosc { 200 } else { 50 }, 60 * channels + 1000);
        self.regs[0] &= !SEEK;
        self.write_regs(0)?;
        let status = waited?;
        self.wait_stc(false, 10, 100)?;
        if status[0] & SFBL != 0 {
            return Ok(None);
        }
        self.freq_mhz =
            (BASE_KHZ[self.band as usize] + (status[1] & 0x03FF) as u32 * SPACE_KHZ[self.space as usize]) as f32 / 1000.0;
        Ok(Some(self.freq_mhz))
    }
}

/// Si4702/03 full driver — wraps [`Si4703Minimal`] and adds band and seek configuration, RDS,
/// status, standby and the GPIO2 interrupt sources.
pub struct Si4703Full<I2C, D> {
    inner: Si4703Minimal<I2C, D>,
    ahiz: bool,
    rds_before: bool,
    mute_before: bool,
}

impl<I2C: I2c, D: DelayNs> Si4703Full<I2C, D> {
    /// Create the full driver; same arguments as [`Si4703Minimal::new`].
    pub fn new(
        i2c: I2C,
        delay: D,
        frequency_mhz: f32,
        volume: u8,
        crystal_oscillator: bool,
    ) -> Result<Self, Error<I2C::Error>> {
        Ok(Self {
            inner: Si4703Minimal::new(i2c, delay, frequency_mhz, volume, crystal_oscillator)?,
            ahiz: false,
            rds_before: false,
            mute_before: false,
        })
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }

    /// Tune to a frequency; see [`Si4703Minimal::set_frequency`].
    pub fn set_frequency(&mut self, frequency_mhz: f32) -> Result<(), Error<I2C::Error>> {
        self.inner.set_frequency(frequency_mhz)
    }

    /// Read the tuned frequency; see [`Si4703Minimal::frequency`].
    pub fn frequency(&mut self) -> Result<f32, Error<I2C::Error>> {
        self.inner.frequency()
    }

    /// Set the output volume; see [`Si4703Minimal::set_volume`].
    pub fn set_volume(&mut self, level: u8) -> Result<(), Error<I2C::Error>> {
        self.inner.set_volume(level)
    }

    /// Mute or unmute; see [`Si4703Minimal::mute`].
    pub fn mute(&mut self, enable: bool) -> Result<(), Error<I2C::Error>> {
        self.inner.mute(enable)
    }

    /// Seek to the next station; see [`Si4703Minimal::seek`].
    pub fn seek(&mut self, up: bool) -> Result<Option<f32>, Error<I2C::Error>> {
        self.inner.seek(up)
    }

    /// Select band, channel spacing, de-emphasis (50 or 75 µs) and the seek limit behaviour
    /// (`seek_wrap`); re-tunes to the current frequency, limited to the new band.
    pub fn configure(&mut self, band: u8, space: u8, de_emphasis_us: u8, seek_wrap: bool) -> Result<(), Error<I2C::Error>> {
        if band > 2 || space > 2 || (de_emphasis_us != 50 && de_emphasis_us != 75) {
            return Err(Error::InvalidArgument);
        }
        self.inner.check_active()?;
        let s = &mut self.inner;
        s.band = band;
        s.space = space;
        if de_emphasis_us == 50 {
            s.regs[2] |= DE;
        } else {
            s.regs[2] &= !DE;
        }
        s.regs[3] = (s.regs[3] & !0x00F0) | ((space as u16) << 4) | ((band as u16) << 6);
        if seek_wrap {
            s.regs[0] &= !SKMODE;
        } else {
            s.regs[0] |= SKMODE;
        }
        s.write_regs(3)?;
        let base = BASE_KHZ[band as usize] as f32 / 1000.0;
        let top = TOP_KHZ[band as usize] as f32 / 1000.0;
        let f = s.freq_mhz.clamp(base, top);
        s.set_frequency(f)
    }

    /// Set the seek qualifiers: RSSI `threshold` 0-127, `snr` 0 (off) to 7, `impulse` 0 (off) to 15.
    pub fn configure_seek(&mut self, threshold: u8, snr: u8, impulse: u8) -> Result<(), Error<I2C::Error>> {
        if threshold > 127 || snr > 7 || impulse > 15 {
            return Err(Error::InvalidArgument);
        }
        let s = &mut self.inner;
        s.regs[3] = (s.regs[3] & 0x00FF) | ((threshold as u16) << 8);
        s.regs[4] = (s.regs[4] & !0x00FF) | ((snr as u16) << 4) | impulse as u16;
        s.write_regs(4)
    }

    /// Force mono output (`true`) or allow stereo (`false`).
    pub fn set_mono(&mut self, enable: bool) -> Result<(), Error<I2C::Error>> {
        if enable {
            self.inner.regs[0] |= MONO;
        } else {
            self.inner.regs[0] &= !MONO;
        }
        self.inner.write_regs(0)
    }

    /// Configure soft mute: `enable` (DSMUTE = 0), attack/recover `rate` 0 (fastest) to 3 and
    /// `attenuation` 0 = 16 dB, 1 = 14 dB, 2 = 12 dB, 3 = 10 dB.
    pub fn set_softmute(&mut self, enable: bool, rate: u8, attenuation: u8) -> Result<(), Error<I2C::Error>> {
        if rate > 3 || attenuation > 3 {
            return Err(Error::InvalidArgument);
        }
        let s = &mut self.inner;
        if enable {
            s.regs[0] &= !DSMUTE;
        } else {
            s.regs[0] |= DSMUTE;
        }
        s.regs[4] = (s.regs[4] & 0x0FFF) | ((rate as u16) << 14) | ((attenuation as u16) << 12);
        s.write_regs(4)
    }

    /// Lower the volume range by 30 dB (VOLEXT).
    pub fn set_extended_volume_range(&mut self, enable: bool) -> Result<(), Error<I2C::Error>> {
        if enable {
            self.inner.regs[4] |= VOLEXT;
        } else {
            self.inner.regs[4] &= !VOLEXT;
        }
        self.inner.write_regs(4)
    }

    /// Set the stereo/mono blend range (BLNDADJ), 0-3.
    pub fn set_stereo_blend(&mut self, range: u8) -> Result<(), Error<I2C::Error>> {
        if range > 3 {
            return Err(Error::InvalidArgument);
        }
        self.inner.regs[2] = (self.inner.regs[2] & !0x00C0) | ((range as u16) << 6);
        self.inner.write_regs(2)
    }

    /// Enable (`true`, AGCD = 0) or disable the automatic gain control.
    pub fn set_agc(&mut self, enable: bool) -> Result<(), Error<I2C::Error>> {
        if enable {
            self.inner.regs[2] &= !AGCD;
        } else {
            self.inner.regs[2] |= AGCD;
        }
        self.inner.write_regs(2)
    }

    /// Configure a general-purpose output: `pin` 1-3 and one of the `GPIO_*` modes.
    ///
    /// `GPIO_FUNCTION` is invalid on pin 1; pin 3 is invalid with the crystal oscillator.
    pub fn set_gpio(&mut self, pin: u8, mode: u8) -> Result<(), Error<I2C::Error>> {
        if !(1..=3).contains(&pin) || mode > 3 || (pin == 1 && mode == GPIO_FUNCTION) || (pin == 3 && self.inner.xosc) {
            return Err(Error::InvalidArgument);
        }
        let shift = [0u16, 2, 4][pin as usize - 1];
        self.inner.regs[2] = (self.inner.regs[2] & !(3 << shift)) | ((mode as u16) << shift);
        self.inner.write_regs(2)
    }

    fn status(&mut self) -> Result<u16, Error<I2C::Error>> {
        self.inner.check_active()?;
        let mut w = [0u16; 1];
        self.inner.read_words(&mut w)?;
        Ok(w[0])
    }

    /// Received signal strength in dBµV, 0-75.
    pub fn signal_strength(&mut self) -> Result<u8, Error<I2C::Error>> {
        Ok((self.status()? & 0x00FF) as u8)
    }

    /// `true` if the station is received in stereo.
    pub fn is_stereo(&mut self) -> Result<bool, Error<I2C::Error>> {
        Ok(self.status()? & ST != 0)
    }

    /// `true` if AFCRL is clear and RSSI is at least the seek threshold.
    pub fn is_station(&mut self) -> Result<bool, Error<I2C::Error>> {
        let status = self.status()?;
        Ok(status & AFCRL == 0 && (status & 0xFF) >= self.inner.regs[3] >> 8)
    }

    /// `true` on a Si4703 (CHIPID.DEV), `false` on a Si4702.
    pub fn has_rds(&self) -> bool {
        self.inner.device == 9
    }

    /// Enable or disable the RDS decoder (RDS and verbose RDSM). [`Error::NoRds`] on a Si4702.
    pub fn enable_rds(&mut self, enable: bool) -> Result<(), Error<I2C::Error>> {
        if !self.has_rds() {
            return Err(Error::NoRds);
        }
        if enable {
            self.inner.regs[2] |= RDS;
            self.inner.regs[0] |= RDSM;
        } else {
            self.inner.regs[2] &= !RDS;
            self.inner.regs[0] &= !RDSM;
        }
        self.inner.write_regs(2)
    }

    /// `true` if RDSS is set (verbose mode).
    pub fn rds_synchronized(&mut self) -> Result<bool, Error<I2C::Error>> {
        Ok(self.status()? & RDSS != 0)
    }

    /// `true` if a new RDS group is ready (RDSR).
    pub fn rds_ready(&mut self) -> Result<bool, Error<I2C::Error>> {
        Ok(self.status()? & RDSR != 0)
    }

    /// Read the four RDS blocks `[A, B, C, D]` if a group is ready; `None` if not, or if a block's
    /// error level exceeds `max_errors` (0-2).
    pub fn read_rds_group(&mut self, max_errors: u8) -> Result<Option<[u16; 4]>, Error<I2C::Error>> {
        if max_errors > 2 {
            return Err(Error::InvalidArgument);
        }
        self.inner.check_active()?;
        let mut w = [0u16; 6];
        self.inner.read_words(&mut w)?;
        if w[0] & RDSR == 0 {
            return Ok(None);
        }
        let levels = [(w[0] >> 9) & 3, (w[1] >> 14) & 3, (w[1] >> 12) & 3, (w[1] >> 10) & 3];
        if levels.iter().any(|&l| l > max_errors as u16) {
            return Ok(None);
        }
        Ok(Some([w[2], w[3], w[4], w[5]]))
    }

    fn set_ahiz(&mut self, enable: bool) -> Result<(), Error<I2C::Error>> {
        let mut w = [0u16; 14];
        self.inner.read_words(&mut w)?;
        let reg7 = if enable { w[13] | AHIZEN } else { w[13] & !AHIZEN };
        let mut words = [0u16; 6];
        words[..5].copy_from_slice(&self.inner.regs[..5]);
        words[5] = reg7;
        let mut buf = [0u8; 12];
        let n = words_to_bytes(&words, &mut buf);
        self.inner.i2c.write(ADDRESS, &buf[..n])?;
        self.ahiz = enable;
        Ok(())
    }

    /// Power the chip down (`enable`) or up and re-tune. With `audio_high_impedance` the audio outputs
    /// are held at VIO/2 while powered down. While in standby the tune, seek and status calls return
    /// [`Error::Standby`].
    pub fn standby(&mut self, enable: bool, audio_high_impedance: bool) -> Result<(), Error<I2C::Error>> {
        if enable {
            if self.inner.standby {
                return Ok(());
            }
            self.rds_before = self.inner.regs[2] & RDS != 0;
            self.mute_before = self.inner.regs[0] & DMUTE != 0;
            self.inner.regs[2] &= !RDS;
            self.inner.write_regs(2)?;
            if audio_high_impedance {
                self.set_ahiz(true)?;
            }
            self.inner.regs[0] = (self.inner.regs[0] & !DMUTE) | ENABLE | DISABLE;
            self.inner.write_regs(0)?;
            self.inner.delay.delay_ms(2);
            self.inner.regs[0] &= !(ENABLE | DISABLE);
            self.inner.standby = true;
        } else {
            if !self.inner.standby {
                return Ok(());
            }
            if self.ahiz {
                self.set_ahiz(false)?;
            }
            if self.mute_before {
                self.inner.regs[0] |= DMUTE;
            }
            self.inner.regs[0] |= ENABLE;
            self.inner.regs[0] &= !DISABLE;
            self.inner.write_regs(0)?;
            self.inner.delay.delay_ms(110);
            self.inner.standby = false;
            if self.rds_before {
                self.inner.regs[2] |= RDS;
                self.inner.write_regs(2)?;
            }
            let f = self.inner.freq_mhz;
            self.inner.set_frequency(f)?;
        }
        Ok(())
    }

    /// Part identification `(device, revision, firmware)`; device is 1 for the Si4702, 9 for the Si4703.
    pub fn part_info(&self) -> (u8, u8, u8) {
        (self.inner.device, self.inner.revision, self.inner.firmware)
    }

    /// Enable interrupt sources (`SOURCE_*` bits) on GPIO2.
    pub fn enable_interrupt(&mut self, source: u8) -> Result<(), Error<I2C::Error>> {
        if source & SOURCE_RDS_READY != 0 {
            self.inner.regs[2] |= RDSIEN;
        }
        if source & SOURCE_SEEK_TUNE_COMPLETE != 0 {
            self.inner.regs[2] |= STCIEN;
        }
        self.inner.regs[2] = (self.inner.regs[2] & !0x000C) | ((GPIO_FUNCTION as u16) << 2);
        self.inner.write_regs(2)
    }

    /// Disable interrupt sources; GPIO2 returns to high impedance when none remain.
    pub fn disable_interrupt(&mut self, source: u8) -> Result<(), Error<I2C::Error>> {
        if source & SOURCE_RDS_READY != 0 {
            self.inner.regs[2] &= !RDSIEN;
        }
        if source & SOURCE_SEEK_TUNE_COMPLETE != 0 {
            self.inner.regs[2] &= !STCIEN;
        }
        if self.inner.regs[2] & (RDSIEN | STCIEN) == 0 {
            self.inner.regs[2] &= !0x000C;
        }
        self.inner.write_regs(2)
    }

    /// Pending interrupt sources (`SOURCE_*` bits) from RDSR and STC.
    pub fn poll_interrupt(&mut self) -> Result<u8, Error<I2C::Error>> {
        let mut w = [0u16; 1];
        self.inner.read_words(&mut w)?;
        Ok((if w[0] & RDSR != 0 { SOURCE_RDS_READY } else { 0 }) | (if w[0] & STC != 0 { SOURCE_SEEK_TUNE_COMPLETE } else { 0 }))
    }
}

#[cfg(all(test, feature = "std"))]
mod tests {
    use super::*;
    use core::convert::Infallible;
    use embedded_hal::i2c::{ErrorType, Operation};
    use std::cell::RefCell;
    use std::rc::Rc;

    struct State {
        r: [u16; 16],
        writes: Vec<Vec<u8>>,
        seek_target: u16,
    }

    #[derive(Clone)]
    struct Sim(Rc<RefCell<State>>);

    impl Sim {
        fn new(dev: u16, deviceid: u16) -> Self {
            let mut r = [0u16; 16];
            r[0] = deviceid;
            r[1] = dev << 6;
            r[7] = 0x0100;
            Sim(Rc::new(RefCell::new(State { r, writes: Vec::new(), seek_target: 0x0A0 })))
        }
        fn r(&self, i: usize) -> u16 {
            self.0.borrow().r[i]
        }
        fn set(&self, i: usize, v: u16) {
            self.0.borrow_mut().r[i] = v;
        }
    }

    impl ErrorType for Sim {
        type Error = Infallible;
    }

    impl I2c for Sim {
        fn transaction(&mut self, _address: u8, operations: &mut [Operation<'_>]) -> Result<(), Infallible> {
            let mut s = self.0.borrow_mut();
            for op in operations {
                match op {
                    Operation::Write(data) => {
                        s.writes.push(data.to_vec());
                        for i in 0..data.len() / 2 {
                            let idx = 2 + i;
                            let old = s.r[idx];
                            s.r[idx] = ((data[2 * i] as u16) << 8) | data[2 * i + 1] as u16;
                            if idx == 3 {
                                if s.r[3] & 0x8000 != 0 && old & 0x8000 == 0 {
                                    s.r[11] = s.r[3] & 0x3FF;
                                    s.r[10] |= 0x4000;
                                } else if s.r[3] & 0x8000 == 0 {
                                    s.r[10] &= !0x4000;
                                }
                            }
                            if idx == 2 {
                                if s.r[2] & 0x0100 != 0 && old & 0x0100 == 0 {
                                    s.r[11] = s.seek_target & 0x3FF;
                                    s.r[10] |= 0x4000;
                                    if s.seek_target == 0xFFFF {
                                        s.r[10] |= 0x2000;
                                    }
                                } else if s.r[2] & 0x0100 == 0 {
                                    s.r[10] &= !(0x4000 | 0x2000);
                                }
                            }
                        }
                    }
                    Operation::Read(buf) => {
                        let mut idx = 0x0A;
                        for i in 0..buf.len() / 2 {
                            buf[2 * i] = (s.r[idx] >> 8) as u8;
                            buf[2 * i + 1] = (s.r[idx] & 0xFF) as u8;
                            idx = (idx + 1) & 0x0F;
                        }
                    }
                }
            }
            Ok(())
        }
    }

    struct NoDelay;
    impl DelayNs for NoDelay {
        fn delay_ns(&mut self, _ns: u32) {}
    }

    fn full(dev: u16) -> (Sim, Si4703Full<Sim, NoDelay>) {
        let sim = Sim::new(dev, 0x1242);
        let fm = Si4703Full::new(sim.clone(), NoDelay, 100.0, 8, false).unwrap();
        (sim, fm)
    }

    #[test]
    fn init_sequence() {
        let (sim, fm) = full(9);
        assert_eq!(sim.r(2) & 0x4001, 0x4001);
        assert_ne!(sim.r(2) & SKMODE, 0);
        assert_ne!(sim.r(4) & DE, 0);
        assert_eq!(sim.r(5), (0x19 << 8) | 0x10 | 8);
        assert_eq!(sim.r(6), 0x48);
        assert_eq!(sim.r(3) & 0x3FF, 125);
        assert_eq!(sim.r(3) & TUNE, 0);
        assert_eq!(sim.r(7), 0x0100);
        assert!(sim.0.borrow().writes.iter().all(|w| w.len() <= 10));
        assert_eq!(fm.part_info().0, 9);
        assert!(fm.has_rds());
    }

    #[test]
    fn chip_not_found_and_si4702() {
        let r = Si4703Minimal::new(Sim::new(9, 0x1234), NoDelay, 100.0, 8, false);
        assert!(matches!(r, Err(Error::ChipNotFound(0x1234))));
        let (_sim, mut fm) = full(1);
        assert!(!fm.has_rds());
        assert_eq!(fm.enable_rds(true), Err(Error::NoRds));
    }

    #[test]
    fn crystal() {
        let sim = Sim::new(9, 0x1242);
        let mut fm = Si4703Full::new(sim.clone(), NoDelay, 100.0, 8, true).unwrap();
        assert_eq!(sim.r(7), 0x8100);
        assert_eq!(sim.0.borrow().writes[0].len(), 12);
        assert_eq!(fm.set_gpio(3, GPIO_LOW), Err(Error::InvalidArgument));
    }

    #[test]
    fn tune_volume_mute_seek() {
        let (sim, mut fm) = full(9);
        fm.set_frequency(97.5).unwrap();
        assert_eq!(sim.r(3) & 0x3FF, 100);
        assert!((fm.frequency().unwrap() - 97.5).abs() < 1e-3);
        assert_eq!(fm.set_frequency(80.0), Err(Error::InvalidArgument));
        fm.set_volume(15).unwrap();
        assert_eq!(sim.r(5) & 0xF, 15);
        assert_eq!(fm.set_volume(16), Err(Error::InvalidArgument));
        fm.mute(true).unwrap();
        assert_eq!(sim.r(2) & DMUTE, 0);
        fm.mute(false).unwrap();
        assert_ne!(sim.r(2) & DMUTE, 0);

        let f = fm.seek(true).unwrap().unwrap();
        assert!((f - 103.5).abs() < 1e-3);
        assert_eq!(sim.r(2) & SEEK, 0);
        assert_ne!(sim.r(2) & SEEKUP, 0);
        sim.0.borrow_mut().seek_target = 0xFFFF;
        assert_eq!(fm.seek(false).unwrap(), None);
        assert_eq!(sim.r(2) & SEEKUP, 0);
    }

    #[test]
    fn configuration() {
        let (sim, mut fm) = full(9);
        fm.configure(BAND_JAPAN, SPACE_50K, 75, true).unwrap();
        assert_eq!((sim.r(5) >> 6) & 3, 2);
        assert_eq!((sim.r(5) >> 4) & 3, 2);
        assert_eq!(sim.r(4) & DE, 0);
        assert_eq!(sim.r(2) & SKMODE, 0);
        assert!((fm.frequency().unwrap() - 90.0).abs() < 1e-3);
        assert_eq!(fm.configure(3, 0, 50, false), Err(Error::InvalidArgument));
        fm.configure_seek(30, 5, 10).unwrap();
        assert_eq!(sim.r(5) >> 8, 30);
        assert_eq!(sim.r(6) & 0xFF, 0x5A);
        fm.set_mono(true).unwrap();
        assert_ne!(sim.r(2) & MONO, 0);
        fm.set_softmute(false, 2, 3).unwrap();
        assert_ne!(sim.r(2) & DSMUTE, 0);
        assert_eq!(sim.r(6) >> 12, 0xB);
        fm.set_extended_volume_range(true).unwrap();
        assert_ne!(sim.r(6) & VOLEXT, 0);
        fm.set_stereo_blend(2).unwrap();
        assert_eq!((sim.r(4) >> 6) & 3, 2);
        fm.set_agc(false).unwrap();
        assert_ne!(sim.r(4) & AGCD, 0);
        fm.set_gpio(1, GPIO_HIGH).unwrap();
        fm.set_gpio(2, GPIO_FUNCTION).unwrap();
        fm.set_gpio(3, GPIO_LOW).unwrap();
        assert_eq!(sim.r(4) & 0x3F, 0x27);
        assert_eq!(fm.set_gpio(1, GPIO_FUNCTION), Err(Error::InvalidArgument));
    }

    #[test]
    fn status_and_rds() {
        let (sim, mut fm) = full(9);
        sim.set(10, 0x1000 | 0x0100 | 50);
        assert_eq!(fm.signal_strength().unwrap(), 50);
        assert!(fm.is_stereo().unwrap());
        assert!(!fm.is_station().unwrap());
        sim.set(10, 0x0100 | 50);
        assert!(fm.is_station().unwrap());
        sim.set(10, 0x0100 | 10);
        assert!(!fm.is_station().unwrap());

        fm.enable_rds(true).unwrap();
        assert_ne!(sim.r(4) & RDS, 0);
        assert_ne!(sim.r(2) & RDSM, 0);
        sim.set(10, 0x8000 | 0x0800);
        assert!(fm.rds_ready().unwrap());
        assert!(fm.rds_synchronized().unwrap());
        for (i, v) in [0x1111u16, 0x2222, 0x3333, 0x4444].iter().enumerate() {
            sim.set(12 + i, *v);
        }
        sim.set(11, 0);
        assert_eq!(fm.read_rds_group(2).unwrap(), Some([0x1111, 0x2222, 0x3333, 0x4444]));
        sim.set(11, 3 << 14);
        assert_eq!(fm.read_rds_group(2).unwrap(), None);
        sim.set(11, 1 << 14);
        assert!(fm.read_rds_group(1).unwrap().is_some());
        assert_eq!(fm.read_rds_group(0).unwrap(), None);
        sim.set(10, 0);
        assert_eq!(fm.read_rds_group(2).unwrap(), None);
    }

    #[test]
    fn standby_and_interrupt() {
        let (sim, mut fm) = full(9);
        fm.mute(true).unwrap();
        fm.enable_rds(true).unwrap();
        fm.standby(true, true).unwrap();
        assert_eq!(sim.r(4) & RDS, 0);
        assert_ne!(sim.r(7) & AHIZEN, 0);
        assert_eq!(fm.set_frequency(100.0), Err(Error::Standby));
        sim.set(2, 0);
        fm.standby(false, false).unwrap();
        assert_eq!(sim.r(7) & AHIZEN, 0);
        assert_eq!(sim.r(2) & 0x4001, 0x0001);
        assert_ne!(sim.r(4) & RDS, 0);
        assert_eq!(sim.r(3) & 0x3FF, 125);

        fm.enable_interrupt(SOURCE_SEEK_TUNE_COMPLETE | SOURCE_RDS_READY).unwrap();
        assert_eq!(sim.r(4) & 0xC000, 0xC000);
        assert_eq!((sim.r(4) >> 2) & 3, 1);
        fm.disable_interrupt(SOURCE_RDS_READY).unwrap();
        assert_eq!((sim.r(4) >> 2) & 3, 1);
        fm.disable_interrupt(SOURCE_SEEK_TUNE_COMPLETE).unwrap();
        assert_eq!((sim.r(4) >> 2) & 3, 0);
        sim.set(10, 0x8000 | 0x4000);
        assert_eq!(fm.poll_interrupt().unwrap(), 3);
    }

    struct Pin(Rc<RefCell<Vec<(&'static str, bool)>>>, &'static str);
    impl embedded_hal::digital::ErrorType for Pin {
        type Error = Infallible;
    }
    impl OutputPin for Pin {
        fn set_low(&mut self) -> Result<(), Infallible> {
            self.0.borrow_mut().push((self.1, false));
            Ok(())
        }
        fn set_high(&mut self) -> Result<(), Infallible> {
            self.0.borrow_mut().push((self.1, true));
            Ok(())
        }
    }

    #[test]
    fn reset_sequence() {
        let log = Rc::new(RefCell::new(Vec::new()));
        reset_2wire_sdio(&mut Pin(log.clone(), "rst"), &mut Pin(log.clone(), "sdio"), &mut NoDelay).unwrap();
        assert_eq!(*log.borrow(), vec![("sdio", false), ("rst", false), ("rst", true)]);
        log.borrow_mut().clear();
        reset_2wire(&mut Pin(log.clone(), "rst"), &mut NoDelay).unwrap();
        assert_eq!(*log.borrow(), vec![("rst", false), ("rst", true)]);
    }
}
