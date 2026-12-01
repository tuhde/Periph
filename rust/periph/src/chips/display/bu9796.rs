//! BU9796 (BU97960MUV) — low duty LCD segment driver (ROHM).
//!
//! 1/8 duty (SEG0–SEG14 × COM0–COM7, up to 120 segments, 1/4 bias) or 1/4
//! duty (up to 76 segments, 1/3 bias) with a 15-byte display RAM, a 32-step
//! electrical volume register (EVR) for the contrast and a selectable frame
//! frequency. Fixed I²C address 0x3E.
//!
//! Every command byte carries a C bit (bit 7): 1 = another command follows,
//! 0 = display data follows. The driver keeps a 15-byte shadow of the
//! display RAM (one byte per DDRAM address, bit n = COMn in 1/8 duty).
//!
//! [`Bu9796Minimal::init`] runs the datasheet start sequence: software reset,
//! 80 Hz, EVR 0, 1/8 duty and 1/4 bias, all 15 RAM bytes cleared, then
//! display on (frame inversion) and a two-frame wait.

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

/// 7-bit I²C address (fixed).
pub const BU9796_I2C_ADDRESS: u8 = 0x3E;
/// Segment columns (display RAM bytes).
pub const BU9796_SEGMENTS: usize = 15;
/// Common lines in 1/8 duty.
pub const BU9796_COMMONS: u8 = 8;

// Command bytes with C = 1 (another command follows).
const ICSET: u8 = 0xF0;
const ICSET_RESET: u8 = 0xF2;
const ICSET_FRAME_INV: u8 = 0x04;
const ICSET_DISPLAY_ON: u8 = 0x01;
const DISCTL: u8 = 0xE2;
const EVRSET: u8 = 0xC0;
const MODESET: u8 = 0xFC;
const APCTL: u8 = 0xF8;
const ADSET_READ: u8 = 0x80;

// Frame frequency (Hz), DISCTL P3 P2 code, FRSEL.
const FRAME_RATES: [(u16, u8, u8); 8] = [
    (80, 0, 0), (71, 1, 0), (64, 2, 0), (50, 3, 0),
    (233, 0, 1), (197, 1, 1), (160, 2, 1), (122, 3, 1),
];

/// Errors of the BU9796 driver.
#[derive(Debug)]
pub enum Bu9796Error<E> {
    /// Bus error.
    I2c(E),
    /// An argument was out of range.
    InvalidArgument,
}

impl<E> From<E> for Bu9796Error<E> {
    fn from(e: E) -> Self {
        Bu9796Error::I2c(e)
    }
}

/// All-pixel mode for [`Bu9796Full::all_pixels`] (APCTL).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AllPixels {
    /// Show the display RAM.
    Normal,
    /// All pixels on (APON).
    On,
    /// All pixels off (APOFF).
    Off,
}

fn frame_rate(hz: u16) -> Option<(u8, u8)> {
    FRAME_RATES.iter().find(|r| r.0 == hz).map(|r| (r.1, r.2))
}

// Two nominal frames: covers one frame at the slowest oscillator spread.
fn frame_wait_ms(hz: u16) -> u32 {
    (2000 + u32::from(hz) - 1) / u32::from(hz)
}

/// BU9796 segment LCD driver — minimal interface.
///
/// Sets segments in a 15-byte shadow RAM and writes them to the chip.
pub struct Bu9796Minimal<I2C, D> {
    i2c: I2C,
    delay: D,
    addr: u8,
    shadow: [u8; BU9796_SEGMENTS],
    display: bool,
    frame_inversion: bool,
    duty8: bool,
    hz: u16,
}

impl<I2C: I2c, D: DelayNs> Bu9796Minimal<I2C, D> {
    /// Create the driver; no bus traffic until [`init`](Self::init).
    ///
    /// * `delay` — Delay provider for the display-on wait.
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self {
            i2c,
            delay,
            addr,
            shadow: [0; BU9796_SEGMENTS],
            display: true,
            frame_inversion: true,
            duty8: true,
            hz: 80,
        }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        (self.i2c, self.delay)
    }

    fn icset(&self) -> u8 {
        ICSET
            | if self.frame_inversion { ICSET_FRAME_INV } else { 0 }
            | if self.display { ICSET_DISPLAY_ON } else { 0 }
    }

    fn reset_state(&mut self) {
        self.display = false;
        self.frame_inversion = true;
        self.duty8 = true;
        self.hz = 80;
    }

    fn write_data(&mut self, address: usize, len: usize) -> Result<(), I2C::Error> {
        let mut buf = [0u8; 1 + BU9796_SEGMENTS];
        buf[0] = address as u8; // ADSET with C = 0: display data follows
        buf[1..=len].copy_from_slice(&self.shadow[address..address + len]);
        self.i2c.write(self.addr, &buf[..=len])
    }

    /// Run the start sequence: software reset, DISCTL 80 Hz, EVR 0, MODESET
    /// 1/8 duty, ADSET 0 + 15 zero bytes in one transaction, then display on
    /// and a two-frame wait (25 ms).
    pub fn init(&mut self) -> Result<(), I2C::Error> {
        self.shadow = [0; BU9796_SEGMENTS];
        self.reset_state();
        self.display = true;
        let mut seq = [0u8; 5 + BU9796_SEGMENTS];
        seq[..5].copy_from_slice(&[ICSET_RESET, DISCTL, EVRSET, MODESET, 0x00]);
        self.i2c.write(self.addr, &seq)?;
        let on = self.icset();
        self.i2c.write(self.addr, &[on])?;
        self.delay.delay_ms(frame_wait_ms(self.hz));
        Ok(())
    }

    /// Zero all 15 RAM bytes (all segments off) and the shadow RAM.
    pub fn clear(&mut self) -> Result<(), I2C::Error> {
        self.shadow = [0; BU9796_SEGMENTS];
        self.write_data(0, BU9796_SEGMENTS)
    }

    /// Write display data starting at a DDRAM address (ADSET + data); the
    /// bytes are also copied into the shadow RAM.
    ///
    /// * `address` — DDRAM address, 0–14.
    /// * `data` — bytes (1/8 duty: one per segment column, bit n = COMn);
    ///   `address + data.len()` must not exceed 15.
    pub fn write_raw(&mut self, address: u8, data: &[u8]) -> Result<(), Bu9796Error<I2C::Error>> {
        let a = usize::from(address);
        if a >= BU9796_SEGMENTS || a + data.len() > BU9796_SEGMENTS {
            return Err(Bu9796Error::InvalidArgument);
        }
        self.shadow[a..a + data.len()].copy_from_slice(data);
        Ok(self.write_data(a, data.len())?)
    }

    /// Set or clear one segment in the shadow RAM and write its column.
    ///
    /// * `seg` — segment column, 0–14.
    /// * `com` — common line, 0–7.
    /// * `on` — true lights the segment, false clears it.
    pub fn set_segment(&mut self, seg: u8, com: u8, on: bool) -> Result<(), Bu9796Error<I2C::Error>> {
        if usize::from(seg) >= BU9796_SEGMENTS || com >= BU9796_COMMONS {
            return Err(Bu9796Error::InvalidArgument);
        }
        let s = usize::from(seg);
        if on {
            self.shadow[s] |= 1 << com;
        } else {
            self.shadow[s] &= !(1 << com);
        }
        Ok(self.write_data(s, 1)?)
    }

    /// Write the whole 15-byte shadow RAM in one transaction.
    pub fn update(&mut self) -> Result<(), I2C::Error> {
        self.write_data(0, BU9796_SEGMENTS)
    }
}

/// BU9796 full interface — extends Minimal with display on/off, contrast
/// (EVR), duty/bias, frame frequency, inversion mode, all-pixel control,
/// software reset, register read-back and shadow-RAM pixel read.
pub struct Bu9796Full<I2C, D> {
    inner: Bu9796Minimal<I2C, D>,
}

impl<I2C: I2c, D: DelayNs> Bu9796Full<I2C, D> {
    /// Create the driver; no bus traffic until [`init`](Self::init).
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { inner: Bu9796Minimal::new(i2c, delay, addr) }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }

    /// Run the start sequence (see [`Bu9796Minimal::init`]).
    pub fn init(&mut self) -> Result<(), I2C::Error> {
        self.inner.init()
    }

    /// Zero all RAM bytes (see [`Bu9796Minimal::clear`]).
    pub fn clear(&mut self) -> Result<(), I2C::Error> {
        self.inner.clear()
    }

    /// Write display data (see [`Bu9796Minimal::write_raw`]).
    pub fn write_raw(&mut self, address: u8, data: &[u8]) -> Result<(), Bu9796Error<I2C::Error>> {
        self.inner.write_raw(address, data)
    }

    /// Set or clear one segment (see [`Bu9796Minimal::set_segment`]).
    pub fn set_segment(&mut self, seg: u8, com: u8, on: bool) -> Result<(), Bu9796Error<I2C::Error>> {
        self.inner.set_segment(seg, com, on)
    }

    /// Write the whole shadow RAM (see [`Bu9796Minimal::update`]).
    pub fn update(&mut self) -> Result<(), I2C::Error> {
        self.inner.update()
    }

    fn command(&mut self, cmds: &[u8]) -> Result<(), I2C::Error> {
        let addr = self.inner.addr;
        self.inner.i2c.write(addr, cmds)
    }

    fn modeset(&self) -> u8 {
        let frsel = frame_rate(self.inner.hz).map_or(0, |r| r.1);
        MODESET | (frsel << 1) | if self.inner.duty8 { 0 } else { 1 }
    }

    /// Display on (ICSET P0, keeps the waveform bit), then wait two frames so
    /// a following display off is never sent within one frame.
    pub fn display_on(&mut self) -> Result<(), I2C::Error> {
        self.inner.display = true;
        let cmd = self.inner.icset();
        self.command(&[cmd])?;
        let wait = frame_wait_ms(self.inner.hz);
        self.inner.delay.delay_ms(wait);
        Ok(())
    }

    /// Display off (ICSET P0 = 0, keeps the waveform bit).
    pub fn display_off(&mut self) -> Result<(), I2C::Error> {
        self.inner.display = false;
        let cmd = self.inner.icset();
        self.command(&[cmd])
    }

    /// Set the electrical volume register (EVRSET).
    ///
    /// * `evr` — 0–31; 0 drives V0 = VLCD, 31 about 0.49 × VLCD.
    pub fn set_contrast(&mut self, evr: u8) -> Result<(), Bu9796Error<I2C::Error>> {
        if evr > 31 {
            return Err(Bu9796Error::InvalidArgument);
        }
        Ok(self.command(&[EVRSET | evr])?)
    }

    /// Select duty and bias (MODESET P0).
    ///
    /// * `duty8` — true = 1/8 duty and 1/4 bias, false = 1/4 duty and 1/3 bias.
    pub fn set_duty(&mut self, duty8: bool) -> Result<(), I2C::Error> {
        self.inner.duty8 = duty8;
        let cmd = self.modeset();
        self.command(&[cmd])
    }

    /// Set the frame frequency (DISCTL P3 P2 + MODESET FRSEL).
    ///
    /// * `hz` — 80, 71, 64 or 50 (normal mode) or 233, 197, 160 or 122 (200 Hz mode).
    pub fn set_frame_rate(&mut self, hz: u16) -> Result<(), Bu9796Error<I2C::Error>> {
        let (code, _) = frame_rate(hz).ok_or(Bu9796Error::InvalidArgument)?;
        self.inner.hz = hz;
        let cmds = [DISCTL | (code << 2), self.modeset()];
        Ok(self.command(&cmds)?)
    }

    /// Select the LCD drive waveform (ICSET P2, keeps the display bit).
    ///
    /// * `line` — true = line inversion, false = frame inversion (reset).
    pub fn set_inversion(&mut self, line: bool) -> Result<(), I2C::Error> {
        self.inner.frame_inversion = !line;
        let cmd = self.inner.icset();
        self.command(&[cmd])
    }

    /// Force all pixels on or off, or return to RAM display (APCTL).
    pub fn all_pixels(&mut self, mode: AllPixels) -> Result<(), I2C::Error> {
        let bits = match mode {
            AllPixels::Normal => 0,
            AllPixels::On => 2,
            AllPixels::Off => 1,
        };
        self.command(&[APCTL | bits])
    }

    /// Software reset (ICSET P1, 0xF2): display off, EVR 0, 80 Hz, frame
    /// inversion, 1/8 duty. The DDRAM and the shadow RAM keep their contents;
    /// call [`update`](Self::update) and [`display_on`](Self::display_on) afterwards.
    pub fn software_reset(&mut self) -> Result<(), I2C::Error> {
        self.command(&[ICSET_RESET])?;
        self.inner.reset_state();
        Ok(())
    }

    /// Read REG1 or REG2 in read mode (ADSET 0x8F / 0x90, then a separate read).
    ///
    /// * `which` — 1 (FRSEL, duty, reset condition, EVR) or 2 (frame
    ///   frequency, waveform, display, APON, APOFF).
    pub fn read_register(&mut self, which: u8) -> Result<u8, Bu9796Error<I2C::Error>> {
        let sel = match which {
            1 => 0x0F,
            2 => 0x10,
            _ => return Err(Bu9796Error::InvalidArgument),
        };
        self.command(&[ADSET_READ | sel])?;
        let mut buf = [0u8; 1];
        let addr = self.inner.addr;
        self.inner.i2c.read(addr, &mut buf)?;
        Ok(buf[0])
    }

    /// Return one segment from the shadow RAM (no bus access).
    ///
    /// * `seg` — segment column, 0–14; `com` — common line, 0–7.
    pub fn get_pixel(&self, seg: u8, com: u8) -> Result<bool, Bu9796Error<I2C::Error>> {
        if usize::from(seg) >= BU9796_SEGMENTS || com >= BU9796_COMMONS {
            return Err(Bu9796Error::InvalidArgument);
        }
        Ok(self.inner.shadow[usize::from(seg)] & (1 << com) != 0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as T};

    const ADDR: u8 = BU9796_I2C_ADDRESS;

    fn w(bytes: &[u8]) -> T {
        T::write(ADDR, bytes.to_vec())
    }

    fn init_seq() -> Vec<T> {
        let mut seq = vec![0xF2, 0xE2, 0xC0, 0xFC, 0x00];
        seq.extend([0u8; 15]);
        vec![w(&seq), w(&[0xF5])]
    }

    fn full(extra: Vec<T>) -> (I2cMock, Bu9796Full<I2cMock, NoopDelay>) {
        let mut t = init_seq();
        t.extend(extra);
        let i2c = I2cMock::new(&t);
        let mut chip = Bu9796Full::new(i2c.clone(), NoopDelay::new(), ADDR);
        chip.init().unwrap();
        (i2c, chip)
    }

    #[test]
    fn init_segments_and_update() {
        let mut t = init_seq();
        let mut upd = vec![0x00, 0, 0, 0, 0x01];
        upd.extend([0u8; 10]);
        upd.push(0x80);
        t.extend([w(&[0x03, 0x20]), w(&[0x03, 0x21]), w(&[0x03, 0x01]), w(&[0x0E, 0x80]), w(&upd)]);
        t.extend([w(&[0x0D, 0xAA, 0x55])]);
        let mut clr = vec![0x00];
        clr.extend([0u8; 15]);
        t.push(w(&clr));
        let mut i2c = I2cMock::new(&t);
        let mut chip = Bu9796Minimal::new(i2c.clone(), NoopDelay::new(), ADDR);
        chip.init().unwrap();
        chip.set_segment(3, 5, true).unwrap();
        chip.set_segment(3, 0, true).unwrap();
        chip.set_segment(3, 5, false).unwrap();
        chip.set_segment(14, 7, true).unwrap();
        assert!(matches!(chip.set_segment(15, 0, true), Err(Bu9796Error::InvalidArgument)));
        assert!(matches!(chip.set_segment(0, 8, true), Err(Bu9796Error::InvalidArgument)));
        chip.update().unwrap();
        chip.write_raw(13, &[0xAA, 0x55]).unwrap();
        assert!(matches!(chip.write_raw(14, &[1, 2]), Err(Bu9796Error::InvalidArgument)));
        assert!(matches!(chip.write_raw(15, &[]), Err(Bu9796Error::InvalidArgument)));
        chip.clear().unwrap();
        i2c.done();
    }

    #[test]
    fn display_inversion_and_contrast() {
        let (mut i2c, mut chip) = full(vec![
            w(&[0xF4]), w(&[0xF5]), w(&[0xF1]), w(&[0xF0]), w(&[0xF4]),
            w(&[0xC0]), w(&[0xDF]),
        ]);
        chip.display_off().unwrap();
        chip.display_on().unwrap();
        chip.set_inversion(true).unwrap();
        chip.display_off().unwrap();
        chip.set_inversion(false).unwrap();
        chip.set_contrast(0).unwrap();
        chip.set_contrast(31).unwrap();
        assert!(matches!(chip.set_contrast(32), Err(Bu9796Error::InvalidArgument)));
        i2c.done();
    }

    #[test]
    fn duty_and_frame_rates() {
        let rates: [(u16, u8, u8); 8] = [
            (80, 0xE2, 0xFC), (71, 0xE6, 0xFC), (64, 0xEA, 0xFC), (50, 0xEE, 0xFC),
            (233, 0xE2, 0xFE), (197, 0xE6, 0xFE), (160, 0xEA, 0xFE), (122, 0xEE, 0xFE),
        ];
        let mut t = vec![w(&[0xFD]), w(&[0xFC])];
        t.extend(rates.iter().map(|r| w(&[r.1, r.2])));
        t.push(w(&[0xFF]));
        let (mut i2c, mut chip) = full(t);
        chip.set_duty(false).unwrap();
        chip.set_duty(true).unwrap();
        for r in rates.iter() {
            chip.set_frame_rate(r.0).unwrap();
        }
        chip.set_duty(false).unwrap();
        assert!(matches!(chip.set_frame_rate(100), Err(Bu9796Error::InvalidArgument)));
        i2c.done();
    }

    #[test]
    fn all_pixels_and_registers() {
        let (mut i2c, mut chip) = full(vec![
            w(&[0xFA]), w(&[0xF9]), w(&[0xF8]),
            w(&[0x8F]), T::read(ADDR, vec![0x4A]),
            w(&[0x90]), T::read(ADDR, vec![0x24]),
        ]);
        chip.all_pixels(AllPixels::On).unwrap();
        chip.all_pixels(AllPixels::Off).unwrap();
        chip.all_pixels(AllPixels::Normal).unwrap();
        assert_eq!(chip.read_register(1).unwrap(), 0x4A);
        assert_eq!(chip.read_register(2).unwrap(), 0x24);
        assert!(matches!(chip.read_register(3), Err(Bu9796Error::InvalidArgument)));
        i2c.done();
    }

    #[test]
    fn pixel_shadow_and_software_reset() {
        let (mut i2c, mut chip) = full(vec![
            w(&[0x07, 0x04]),
            w(&[0xF1]), w(&[0xEE, 0xFE]), w(&[0xFF]),
            w(&[0xF2]), w(&[0xF5]), w(&[0xFD]),
        ]);
        chip.set_segment(7, 2, true).unwrap();
        assert!(chip.get_pixel(7, 2).unwrap());
        assert!(!chip.get_pixel(7, 3).unwrap());
        assert!(matches!(chip.get_pixel(15, 0), Err(Bu9796Error::InvalidArgument)));
        chip.set_inversion(true).unwrap();
        chip.set_frame_rate(122).unwrap();
        chip.set_duty(false).unwrap();
        chip.software_reset().unwrap();
        chip.display_on().unwrap();
        chip.set_duty(false).unwrap();
        assert!(chip.get_pixel(7, 2).unwrap());
        i2c.done();
    }
}
