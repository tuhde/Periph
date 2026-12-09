//! IL91874 — black/white e-paper controller (up to 320 x 300; Waveshare 2.7inch
//! e-Paper V1 believed, unverified; the IL0373 / IL0398 command family with
//! partial-window commands). The datasheet is the Good Display IL91874
//! specification v0.3.
//!
//! The driver keeps the picture in a caller-supplied framebuffer (no heap:
//! `ceil(width / 8) * height` bytes, 12 000 bytes at 320 x 300; a second buffer of
//! the same size is needed only for the black/white/red mode) and sends it on
//! [`Il91874Minimal::show`]. Every update is the datasheet sequence
//! `DTM1 + DTM2 -> PON -> DRF -> POF`, waiting on BUSY_N (active low) after each
//! power/refresh step; `show` blocks for the whole refresh (no stated duration;
//! not yet measured).
//!
//! The driver is generic over [`DisplayBus`], implemented by
//! [`DisplayConnection`](crate::connection::display::DisplayConnection), which
//! owns CS#, D/C#, RES# and BUSY_N (see `specs/transport_display.md`).
//!
//! Pixel polarity: black/white mode (PSR.BWR = 1, CDI.DDX = 01): bit 1 = white,
//! bit 0 = black. The controller drives a pixel only when its NEW and OLD bits
//! differ, so the driver sends OLD = NOT NEW: every pixel is driven to its final
//! state and a refresh does not depend on the previous picture. PSR and CDI are
//! written explicitly at initialisation instead of relying on the OTP defaults.
//!
//! Register layouts follow the IL91874 datasheet; see `specs/display/il91874.md`. The `read_*`
//! methods of [`Il91874Full`] need a half-duplex wire mode.
//!
//! ## Constants
//!
//! Colours: [`BLACK`], [`WHITE`], [`RED`] (drawn as black in [`MODE_KW`]). Pixel modes: [`MODE_KW`], [`MODE_KWR`].

use crate::connection::display::DisplayBus;

pub const BLACK: u8 = 0;
pub const WHITE: u8 = 1;
pub const RED: u8 = 2;

pub const MODE_KW: u8 = 0;
pub const MODE_KWR: u8 = 1;

pub const MAX_WIDTH: u16 = 320;
pub const MAX_HEIGHT: u16 = 300;

const CMD_PSR: u8 = 0x00;
const CMD_PWR: u8 = 0x01;
const CMD_POF: u8 = 0x02;
const CMD_PFS: u8 = 0x03;
const CMD_PON: u8 = 0x04;
const CMD_BTST: u8 = 0x06;
const CMD_DSLP: u8 = 0x07;
const CMD_DTM1: u8 = 0x10;
const CMD_DRF: u8 = 0x12;
const CMD_DTM2: u8 = 0x13;
const CMD_PDTM1: u8 = 0x14;
const CMD_PDTM2: u8 = 0x15;
const CMD_PDRF: u8 = 0x16;
const CMD_LUTC: u8 = 0x20;
const CMD_OSC: u8 = 0x30;
const CMD_TSC: u8 = 0x40;
const CMD_TSE: u8 = 0x41;
const CMD_CDI: u8 = 0x50;
const CMD_LPD: u8 = 0x51;
const CMD_TRES: u8 = 0x61;
const CMD_REV: u8 = 0x70;
const CMD_FLG: u8 = 0x71;
const CMD_VV: u8 = 0x81;
const CMD_VDCS: u8 = 0x82;
const CMD_ROTP: u8 = 0xA2;

/// Error type of the IL91874 driver.
#[derive(Debug)]
pub enum Error<E> {
    /// The display connection reported an error.
    Bus(E),
    /// BUSY_N did not go high within the configured timeout.
    BusyTimeout,
    /// Width/height out of range (width even, 2..=320; height 1..=300),
    /// or a framebuffer is smaller than `buffer_size(width, height)`.
    InvalidSize,
    /// The requested window is empty or lies outside the panel.
    InvalidWindow,
    /// `MODE_KWR` was requested but no red buffer was supplied.
    NoRedBuffer,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

fn code(value: f32, base: f32, step: f32, max_code: u8) -> u8 {
    let c = ((value - base) / step + 0.5) as i32;
    c.clamp(0, max_code as i32) as u8
}

/// IL91874 black/white e-paper controller — minimal interface.
///
/// See the [module documentation](self) for the update sequence and buffer
/// ownership. `B` is the display connection ([`DisplayBus`]).
pub struct Il91874Minimal<'a, B: DisplayBus> {
    bus: B,
    bw: &'a mut [u8],
    red: Option<&'a mut [u8]>,
    width: u16,
    height: u16,
    timeout_ms: Option<u32>,
    psr: u8,
    cdi: u8,
    mode: u8,
    tse: Option<u8>,
    powered: bool,
    asleep: bool,
}

impl<'a, B: DisplayBus> Il91874Minimal<'a, B> {
    /// Bytes one framebuffer plane needs for a panel of `width` x `height`.
    pub const fn buffer_size(width: u16, height: u16) -> usize {
        ((width as usize + 7) / 8) * height as usize
    }

    /// Create the driver and run the initialisation sequence.
    ///
    /// Hardware reset, wait for BUSY_N, PSR `0x1F` (B/W, LUT from OTP, scan up,
    /// shift right, booster on), TRES, and CDI `0x97` (VBD = 10, DDX = 01 so the
    /// framebuffer polarity holds). The picture on the panel is left unchanged
    /// until [`show`](Self::show). The framebuffer is cleared to white.
    ///
    /// # Arguments
    ///
    /// * `bus`        – Display connection (CS#, D/C#, RES#, BUSY_N).
    /// * `bw`         – Framebuffer, at least `buffer_size(width, height)` bytes.
    /// * `red`        – Red plane of the same size for `MODE_KWR`
    ///   ([`Il91874Full::set_mode`]), or `None` for a black/white-only driver.
    /// * `width`      – Pixels per row, even, 2..=320.
    /// * `height`     – Rows, 1..=300.
    /// * `busy_timeout_ms` – Limit for every BUSY_N wait in milliseconds, `None` for
    ///   no limit (30 000 is a good default; the refresh has no stated duration).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidSize`] for a bad size or a too-small buffer,
    /// [`Error::BusyTimeout`] when BUSY_N never goes high.
    pub fn new(
        bus: B,
        bw: &'a mut [u8],
        red: Option<&'a mut [u8]>,
        width: u16,
        height: u16,
        busy_timeout_ms: Option<u32>,
    ) -> Result<Self, Error<B::Error>> {
        if width < 2 || width > MAX_WIDTH || width % 2 != 0 || height < 1 || height > MAX_HEIGHT {
            return Err(Error::InvalidSize);
        }
        let size = Self::buffer_size(width, height);
        if bw.len() < size || red.as_ref().map_or(false, |r| r.len() < size) {
            return Err(Error::InvalidSize);
        }
        let mut d = Self {
            bus,
            bw,
            red,
            width,
            height,
            timeout_ms: busy_timeout_ms,
            psr: 0x1F,
            cdi: 0x97,
            mode: MODE_KW,
            tse: None,
            powered: false,
            asleep: false,
        };
        d.clear(WHITE);
        d.init_sequence()?;
        Ok(d)
    }

    /// Panel width in pixels.
    pub fn width(&self) -> u16 {
        self.width
    }

    /// Panel height in pixels.
    pub fn height(&self) -> u16 {
        self.height
    }

    /// Consume the driver and return the display connection.
    pub fn release(self) -> B {
        self.bus
    }

    fn size(&self) -> usize {
        Self::buffer_size(self.width, self.height)
    }

    /// Fill the framebuffer with one colour. The panel is unchanged until `show`.
    ///
    /// `color` is [`WHITE`] (default use) or [`BLACK`]; [`RED`] in [`MODE_KWR`]
    /// (BLACK in [`MODE_KW`]).
    pub fn clear(&mut self, color: u8) {
        let size = self.size();
        let bw = if color == WHITE { 0xFF } else { 0x00 };
        self.bw[..size].iter_mut().for_each(|b| *b = bw);
        if let Some(red) = self.red.as_mut() {
            let v = if color == RED && self.mode == MODE_KWR { 0xFF } else { 0x00 };
            red[..size].iter_mut().for_each(|b| *b = v);
        }
    }

    /// Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
    ///
    /// `color` is [`BLACK`], [`WHITE`] or [`RED`] (RED is drawn as BLACK in [`MODE_KW`]).
    pub fn set_pixel(&mut self, x: i32, y: i32, color: u8) {
        if x < 0 || y < 0 || x >= self.width as i32 || y >= self.height as i32 {
            return;
        }
        let index = y as usize * ((self.width as usize + 7) / 8) + (x as usize >> 3);
        let mask = 0x80u8 >> (x & 7);
        if color == WHITE {
            self.bw[index] |= mask;
        } else {
            self.bw[index] &= !mask;
        }
        if let Some(red) = self.red.as_mut() {
            if color == RED && self.mode == MODE_KWR {
                red[index] |= mask;
            } else {
                red[index] &= !mask;
            }
        }
    }

    /// Write both planes to the controller and run a full display update.
    ///
    /// `DTM1`, `DTM2`, `PON`, wait BUSY_N, `DRF`, wait BUSY_N, `POF`, wait
    /// BUSY_N. Blocks for the whole refresh. A sleeping controller is woken
    /// (hardware reset + initialisation) first.
    pub fn show(&mut self) -> Result<(), Error<B::Error>> {
        if self.asleep {
            self.wake_internal()?;
        }
        self.write_planes()?;
        self.power_cycle_refresh()
    }

    /// Put the controller into deep sleep (`POF` if powered, then `DSLP` with check code `0xA5`).
    ///
    /// Only a hardware reset restores communication; `show` and
    /// [`Il91874Full::wake`] do that. The panel keeps its image.
    pub fn sleep(&mut self) -> Result<(), Error<B::Error>> {
        if self.powered {
            self.bus.send_command(CMD_POF, &[])?;
            self.powered = false;
            self.wait_ready()?;
        }
        self.bus.send_command(CMD_DSLP, &[0xA5])?;
        self.asleep = true;
        Ok(())
    }

    fn wait_ready(&mut self) -> Result<(), Error<B::Error>> {
        if self.bus.wait_busy(false, self.timeout_ms)? {
            Ok(())
        } else {
            Err(Error::BusyTimeout)
        }
    }

    fn init_sequence(&mut self) -> Result<(), Error<B::Error>> {
        self.powered = false;
        self.bus.reset()?;
        self.wait_ready()?;
        self.bus.send_command(CMD_PSR, &[self.psr])?;
        let tres = [
            ((self.width >> 8) & 1) as u8,
            (self.width & 0xFE) as u8,
            ((self.height >> 8) & 1) as u8,
            (self.height & 0xFF) as u8,
        ];
        self.bus.send_command(CMD_TRES, &tres)?;
        // KW: VBD = 10, DDX = 01 (0x97); KWR: VBD = 11, DDX = 01 (0xD7); interval 10 hsync
        self.bus.send_command(CMD_CDI, &[self.cdi])?;
        Ok(())
    }

    fn wake_internal(&mut self) -> Result<(), Error<B::Error>> {
        self.asleep = false;
        self.init_sequence()
    }

    fn send_zeros(bus: &mut B, mut total: usize) -> Result<(), B::Error> {
        let zeros = [0u8; 64];
        while total > 0 {
            let n = total.min(zeros.len());
            bus.send_data(&zeros[..n])?;
            total -= n;
        }
        Ok(())
    }

    /// Send `data` complemented (OLD = NOT NEW), streamed in 64-byte blocks.
    fn send_inverted(bus: &mut B, data: &[u8]) -> Result<(), B::Error> {
        let mut block = [0u8; 64];
        for chunk in data.chunks(block.len()) {
            for (o, i) in block.iter_mut().zip(chunk) {
                *o = !*i;
            }
            bus.send_data(&block[..chunk.len()])?;
        }
        Ok(())
    }

    fn write_planes(&mut self) -> Result<(), Error<B::Error>> {
        let size = self.size();
        if self.mode == MODE_KW {
            self.bus.send_command(CMD_DTM1, &[])?;
            Self::send_inverted(&mut self.bus, &self.bw[..size])?; // OLD = NOT NEW
            self.bus.send_command(CMD_DTM2, &[])?;
            self.bus.send_data(&self.bw[..size])?; // NEW
        } else {
            self.bus.send_command(CMD_DTM1, &[])?;
            self.bus.send_data(&self.bw[..size])?;
            self.bus.send_command(CMD_DTM2, &[])?;
            match self.red.as_deref() {
                Some(red) => self.bus.send_data(&red[..size])?,
                None => Self::send_zeros(&mut self.bus, size)?,
            }
        }
        Ok(())
    }

    fn power_cycle_refresh(&mut self) -> Result<(), Error<B::Error>> {
        self.power_on()?;
        self.bus.send_command(CMD_DRF, &[])?;
        self.wait_ready()?;
        self.power_off()
    }

    /// `PON`, wait BUSY_N, then the stored `TSE` (only active after `PON`).
    fn power_on(&mut self) -> Result<(), Error<B::Error>> {
        self.bus.send_command(CMD_PON, &[])?;
        self.powered = true;
        self.wait_ready()?;
        if let Some(tse) = self.tse {
            self.bus.send_command(CMD_TSE, &[tse])?;
        }
        Ok(())
    }

    fn power_off(&mut self) -> Result<(), Error<B::Error>> {
        self.bus.send_command(CMD_POF, &[])?;
        self.powered = false;
        self.wait_ready()
    }
}

/// IL91874 black/white e-paper controller — full interface.
///
/// Extends [`Il91874Minimal`] (reachable through `Deref`) with drawing helpers,
/// the partial-window update (`PDTM1` / `PDTM2` / `PDRF`), pixel mode / scan
/// direction, power, VCOM and power-off settings, oscillator, user LUTs and the
/// read commands.
pub struct Il91874Full<'a, B: DisplayBus> {
    inner: Il91874Minimal<'a, B>,
}

impl<'a, B: DisplayBus> core::ops::Deref for Il91874Full<'a, B> {
    type Target = Il91874Minimal<'a, B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<'a, B: DisplayBus> core::ops::DerefMut for Il91874Full<'a, B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<'a, B: DisplayBus> Il91874Full<'a, B> {
    /// Create the driver and run the initialisation sequence; see
    /// [`Il91874Minimal::new`] for the arguments.
    pub fn new(
        bus: B,
        bw: &'a mut [u8],
        red: Option<&'a mut [u8]>,
        width: u16,
        height: u16,
        busy_timeout_ms: Option<u32>,
    ) -> Result<Self, Error<B::Error>> {
        Ok(Self {
            inner: Il91874Minimal::new(bus, bw, red, width, height, busy_timeout_ms)?,
        })
    }

    /// Consume the driver and return the display connection.
    pub fn release(self) -> B {
        self.inner.release()
    }

    // ---- framebuffer -------------------------------------------------------------------

    /// Colour of one framebuffer pixel: [`BLACK`], [`WHITE`] or [`RED`] (in [`MODE_KWR`]; [`BLACK`] when out of range).
    pub fn get_pixel(&self, x: i32, y: i32) -> u8 {
        let d = &self.inner;
        if x < 0 || y < 0 || x >= d.width as i32 || y >= d.height as i32 {
            return BLACK;
        }
        let index = y as usize * ((d.width as usize + 7) / 8) + (x as usize >> 3);
        let mask = 0x80u8 >> (x & 7);
        if let Some(red) = d.red.as_deref().filter(|_| d.mode == MODE_KWR) {
            if red[index] & mask != 0 {
                return RED;
            }
        }
        if d.bw[index] & mask != 0 {
            WHITE
        } else {
            BLACK
        }
    }

    /// Bresenham line into the framebuffer.
    pub fn draw_line(&mut self, mut x0: i32, mut y0: i32, x1: i32, y1: i32, color: u8) {
        let dx = (x1 - x0).abs();
        let dy = -(y1 - y0).abs();
        let sx = if x0 < x1 { 1 } else { -1 };
        let sy = if y0 < y1 { 1 } else { -1 };
        let mut err = dx + dy;
        loop {
            self.inner.set_pixel(x0, y0, color);
            if x0 == x1 && y0 == y1 {
                break;
            }
            let e2 = 2 * err;
            if e2 >= dy {
                err += dy;
                x0 += sx;
            }
            if e2 <= dx {
                err += dx;
                y0 += sy;
            }
        }
    }

    /// Rectangle outline or filled rectangle into the framebuffer.
    pub fn draw_rect(&mut self, x: i32, y: i32, w: i32, h: i32, color: u8, fill: bool) {
        if w <= 0 || h <= 0 {
            return;
        }
        if fill {
            for j in 0..h {
                for i in 0..w {
                    self.inner.set_pixel(x + i, y + j, color);
                }
            }
            return;
        }
        self.draw_line(x, y, x + w - 1, y, color);
        self.draw_line(x, y + h - 1, x + w - 1, y + h - 1, color);
        self.draw_line(x, y, x, y + h - 1, color);
        self.draw_line(x + w - 1, y, x + w - 1, y + h - 1, color);
    }

    /// Copy a 1-bit-per-pixel bitmap into the framebuffer.
    ///
    /// Row-major, MSB-first, rows padded to whole bytes. Set bits are drawn in
    /// `color`, clear bits leave the framebuffer unchanged.
    pub fn blit(&mut self, x: i32, y: i32, data: &[u8], w: i32, h: i32, color: u8) {
        if w <= 0 || h <= 0 {
            return;
        }
        let row_bytes = ((w + 7) / 8) as usize;
        for j in 0..h {
            for i in 0..w {
                let byte = data[j as usize * row_bytes + (i as usize >> 3)];
                if byte & (0x80 >> (i & 7)) != 0 {
                    self.inner.set_pixel(x + i, y + j, color);
                }
            }
        }
    }

    // ---- updates ------------------------------------------------------------------------

    /// Update only a window: write just its bytes, then refresh it (`PDRF`).
    ///
    /// `PON`, `PDTM1` / `PDTM2` with the window's bytes (x and w widened to
    /// whole 8-pixel columns), `PDRF` with the window, wait BUSY_N, `POF`. Saves
    /// SPI time; the waveform is the OTP waveform (the datasheet defines no
    /// partial waveform), so flicker-freeness is unconfirmed.
    /// `data_follow_vcom` sets `DFV_EN` (B/W mode only): pixels whose NEW and OLD
    /// bits are equal in the window follow the VCOM LUT.
    pub fn show_region(
        &mut self,
        mut x: i32,
        mut y: i32,
        mut w: i32,
        mut h: i32,
        data_follow_vcom: bool,
    ) -> Result<(), Error<B::Error>> {
        if w <= 0 || h <= 0 {
            return Err(Error::InvalidWindow);
        }
        if x < 0 {
            w += x;
            x = 0;
        }
        if y < 0 {
            h += y;
            y = 0;
        }
        let d = &mut self.inner;
        if x >= d.width as i32 || y >= d.height as i32 || w <= 0 || h <= 0 {
            return Err(Error::InvalidWindow);
        }
        let row_bytes = (d.width as usize + 7) / 8;
        let x0 = x & !7;
        let x1 = ((x + w - 1) | 7).min(row_bytes as i32 * 8 - 1);
        let y0 = y;
        let y1 = (y + h - 1).min(d.height as i32 - 1);
        let ww = x1 - x0 + 1;
        let len = y1 - y0 + 1;
        let dfv = if data_follow_vcom && d.mode == MODE_KW { 0x80 } else { 0x00 };
        let mut win = [
            ((x0 >> 8) & 1) as u8,
            (x0 & 0xF8) as u8,
            ((y0 >> 8) & 1) as u8,
            (y0 & 0xFF) as u8,
            ((ww >> 8) & 1) as u8,
            (ww & 0xF8) as u8,
            ((len >> 8) & 1) as u8,
            (len & 0xFF) as u8,
        ];
        if d.asleep {
            d.wake_internal()?;
        }
        d.power_on()?;
        let win_bytes = (ww / 8) as usize;
        for plane in 0..2 {
            let cmd = if plane == 0 { CMD_PDTM1 } else { CMD_PDTM2 };
            d.bus.send_command(cmd, &win)?;
            // KW: PDTM1 = OLD = NOT NEW, PDTM2 = NEW (both from the B/W buffer);
            // KWR: PDTM1 = B/W plane, PDTM2 = red plane.
            let invert = d.mode == MODE_KW && plane == 0;
            let buf: Option<&[u8]> = if plane == 0 || d.mode == MODE_KW {
                Some(&d.bw[..])
            } else {
                d.red.as_deref()
            };
            for row in y0..=y1 {
                let start = row as usize * row_bytes + (x0 >> 3) as usize;
                match buf {
                    Some(b) if invert => Il91874Minimal::<B>::send_inverted(&mut d.bus, &b[start..start + win_bytes])?,
                    Some(b) => d.bus.send_data(&b[start..start + win_bytes])?,
                    None => Il91874Minimal::<B>::send_zeros(&mut d.bus, win_bytes)?,
                }
            }
        }
        win[0] |= dfv;
        d.bus.send_command(CMD_PDRF, &win)?;
        d.wait_ready()?;
        d.power_off()
    }

    /// Hardware reset and initialisation (exit from deep sleep). Framebuffers are kept.
    pub fn wake(&mut self) -> Result<(), Error<B::Error>> {
        self.inner.wake_internal()
    }

    /// Wait for BUSY_N to go high; `Ok(false)` on timeout. `None` waits without limit.
    pub fn wait_busy(&mut self, timeout_ms: Option<u32>) -> Result<bool, Error<B::Error>> {
        Ok(self.inner.bus.wait_busy(false, timeout_ms)?)
    }

    // ---- settings -----------------------------------------------------------------------

    fn write_psr(&mut self) -> Result<(), Error<B::Error>> {
        let psr = self.inner.psr;
        self.inner.bus.send_command(CMD_PSR, &[psr])?;
        Ok(())
    }

    /// Pixel mode (`PSR.BWR` and the matching `CDI` value): [`MODE_KW`]
    /// (black/white with NEW/OLD planes, default) or [`MODE_KWR`]
    /// (black/white/red; needs a red buffer and KWR waveforms in OTP). The
    /// framebuffer is kept.
    ///
    /// # Errors
    ///
    /// [`Error::NoRedBuffer`] for `MODE_KWR` without a red buffer.
    pub fn set_mode(&mut self, mode: u8) -> Result<(), Error<B::Error>> {
        if mode == MODE_KWR {
            if self.inner.red.is_none() {
                return Err(Error::NoRedBuffer);
            }
            self.inner.mode = MODE_KWR;
            self.inner.psr &= !0x10;
            self.inner.cdi = 0xD7;
        } else {
            self.inner.mode = MODE_KW;
            self.inner.psr |= 0x10;
            self.inner.cdi = 0x97;
        }
        self.write_psr()?;
        let cdi = self.inner.cdi;
        self.inner.bus.send_command(CMD_CDI, &[cdi])?;
        Ok(())
    }

    /// Mirror the picture: `horizontal` clears SHL, `vertical` clears UD
    /// (framebuffer unchanged).
    pub fn set_flip(&mut self, horizontal: bool, vertical: bool) -> Result<(), Error<B::Error>> {
        if horizontal {
            self.inner.psr &= !0x04;
        } else {
            self.inner.psr |= 0x04;
        }
        if vertical {
            self.inner.psr &= !0x08;
        } else {
            self.inner.psr |= 0x08;
        }
        self.write_psr()
    }

    /// Source/gate power (`PWR`, internal DC-DC).
    ///
    /// Advanced: the values must match the panel vendor's; a wrong set can
    /// drive the panel outside its rating. The driver does not write PWR by
    /// default. `vsh`/`vsl` are 2.4..11.0 V in 0.2 V steps (`vsl` as a
    /// magnitude), `vshr` is signed with |value| 2.4..11.0 V; `vgh` is 16, 15,
    /// 14 or 13 V (VGL = -VGH).
    pub fn set_power(
        &mut self,
        vsh: f32,
        vsl: f32,
        vshr: f32,
        vgh: f32,
    ) -> Result<(), Error<B::Error>> {
        let l = if vsl < 0.0 { -vsl } else { vsl };
        let r = if vshr < 0.0 { -vshr } else { vshr };
        let lv = ((16.0 - vgh + 0.5) as i32).clamp(0, 3) as u8;
        let p = [
            0x03, // VDS_EN | VDG_EN
            lv,   // VCOM_HV = 0, VGHL_LV[1:0]
            code(vsh, 2.4, 0.2, 0x2B),
            code(l, 2.4, 0.2, 0x2B),
            code(r, 2.4, 0.2, 0x2B) | if vshr < 0.0 { 0x40 } else { 0x00 },
        ];
        self.inner.bus.send_command(CMD_PWR, &p)?;
        Ok(())
    }

    /// VCOM_DC (`VDCS`): -0.10 .. -3.00 V in 0.05 V steps.
    pub fn set_vcom_dc(&mut self, volts: f32) -> Result<(), Error<B::Error>> {
        let c = code(-0.10 - volts, 0.0, 0.05, 0x3A);
        self.inner.bus.send_command(CMD_VDCS, &[c])?;
        Ok(())
    }

    /// Oscillator / frame rate (`OSC`, `0x30`): raw `sel_div` 0..3 and `sel_f` 0..63.
    ///
    /// The datasheet maps them to 20..197 Hz (power-on `0x3C` = 76.29 Hz); the
    /// driver does not convert a frequency.
    pub fn set_osc(&mut self, sel_div: u8, sel_f: u8) -> Result<(), Error<B::Error>> {
        self.inner
            .bus
            .send_command(CMD_OSC, &[((sel_div & 3) << 6) | (sel_f & 0x3F)])?;
        Ok(())
    }

    /// Booster soft start (`BTST`): phase A, B, C bytes.
    pub fn set_soft_start(&mut self, a: u8, b: u8, c: u8) -> Result<(), Error<B::Error>> {
        self.inner.bus.send_command(CMD_BTST, &[a, b, c])?;
        Ok(())
    }

    /// Power-off sequence (`PFS`): VSH, VSL and VSHR off delays in ms (5, 10,
    /// 20 or 40; the nearest value is used).
    pub fn set_power_off_delays(
        &mut self,
        vsh_ms: u8,
        vsl_ms: u8,
        vshr_ms: u8,
    ) -> Result<(), Error<B::Error>> {
        fn code(ms: u8) -> u8 {
            if ms < 8 {
                0
            } else if ms < 15 {
                1
            } else if ms < 30 {
                2
            } else {
                3
            }
        }
        self.inner
            .bus
            .send_command(CMD_PFS, &[(code(vsh_ms) << 4) | (code(vsl_ms) << 2) | code(vshr_ms)])?;
        Ok(())
    }

    /// VCOM and data interval (`CDI`): interval `cdi` 0..15 (0b0111 = 10 hsync),
    /// border VBD 0..3 (2 in [`MODE_KW`] as at initialisation; the power-on value
    /// in [`MODE_KWR`] is 3), polarity DDX 0..3 (the framebuffer mapping assumes 1;
    /// changing it is the caller's responsibility).
    pub fn set_interval(
        &mut self,
        cdi: u8,
        border: u8,
        polarity: u8,
    ) -> Result<(), Error<B::Error>> {
        let v = ((border & 3) << 6) | ((polarity & 3) << 4) | (cdi & 0x0F);
        self.inner.cdi = v;
        self.inner.bus.send_command(CMD_CDI, &[v])?;
        Ok(())
    }

    /// Temperature sensor source (`TSE`): internal (default) or external LM75,
    /// offset -7..+7 degrees Celsius (sign + magnitude).
    ///
    /// `TSE` is only active after `PON`, so the value is stored and sent right
    /// after `PON` inside `show` / `show_region`.
    pub fn set_temperature_sensor(
        &mut self,
        external: bool,
        offset: i8,
    ) -> Result<(), Error<B::Error>> {
        let o = offset.clamp(-7, 7);
        self.inner.tse = Some(
            (if external { 0x80 } else { 0x00 }) | (if o < 0 { 0x08 } else { 0x00 }) | o.unsigned_abs(),
        );
        Ok(())
    }

    /// Load one user waveform table and select register LUTs (`PSR.REG = 1`).
    ///
    /// `LUTC` is 44 bytes, the other tables 42 (each checked). Untested: the
    /// datasheet gives no example waveform. `table` is 0 = VCOM, 1 = W-W,
    /// 2 = B-W (R), 3 = W-B (W), 4 = B-B (B) (commands `0x20`..`0x24`).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidSize`] when `table` is above 4 or `data` has the wrong length.
    pub fn write_lut(&mut self, table: u8, data: &[u8]) -> Result<(), Error<B::Error>> {
        if table > 4 || data.len() != if table == 0 { 44 } else { 42 } {
            return Err(Error::InvalidSize);
        }
        self.inner.bus.send_command(CMD_LUTC + table, data)?;
        self.inner.psr |= 0x20;
        self.write_psr()
    }

    /// Send a raw command and parameters (escape hatch).
    pub fn send_command(&mut self, command: u8, data: &[u8]) -> Result<(), Error<B::Error>> {
        self.inner.bus.send_command(command, data)?;
        Ok(())
    }

    // ---- reads (half-duplex wiring only) ------------------------------------------------

    fn read(&mut self, cmd: u8, buf: &mut [u8]) -> Result<(), Error<B::Error>> {
        self.inner.bus.send_command(cmd, &[])?;
        self.inner.bus.read_data(buf)?;
        Ok(())
    }

    /// Read `FLG`: 5 I2C_ERR, 4 I2C_BUSYN, 3 data_flag, 2 PON, 1 POF, 0 BUSY_N.
    pub fn read_status(&mut self) -> Result<u8, Error<B::Error>> {
        let mut b = [0u8; 1];
        self.read(CMD_FLG, &mut b)?;
        Ok(b[0])
    }

    /// Read the internal temperature sensor (`TSC`), signed degrees Celsius.
    /// The booster must be on, so the driver powers on around the read when it is off.
    pub fn read_temperature(&mut self) -> Result<i8, Error<B::Error>> {
        let was_on = self.inner.powered;
        if !was_on {
            self.inner.bus.send_command(CMD_PON, &[])?;
            self.inner.powered = true;
            self.inner.wait_ready()?;
        }
        let mut b = [0u8; 2];
        self.read(CMD_TSC, &mut b)?;
        if !was_on {
            self.inner.power_off()?;
        }
        Ok(b[0] as i8)
    }

    /// Read `REV`: `LUT_REV` (one byte).
    pub fn read_revision(&mut self) -> Result<u8, Error<B::Error>> {
        let mut b = [0u8; 1];
        self.read(CMD_REV, &mut b)?;
        Ok(b[0])
    }

    /// Read the measured VCOM (`VV`): -0.10 V - 0.05 V x VV[5:0].
    pub fn read_vcom(&mut self) -> Result<f32, Error<B::Error>> {
        let mut b = [0u8; 1];
        self.read(CMD_VV, &mut b)?;
        Ok(-0.10 - 0.05 * (b[0] & 0x3F) as f32)
    }

    /// Read low-power detection (`LPD`): `true` when the supply is low.
    pub fn read_low_power(&mut self) -> Result<bool, Error<B::Error>> {
        let mut b = [0u8; 1];
        self.read(CMD_LPD, &mut b)?;
        Ok(b[0] & 1 == 0)
    }

    /// Read `buf.len()` OTP bytes from address 0 (`ROTP`; the dummy byte is dropped).
    pub fn read_otp(&mut self, buf: &mut [u8]) -> Result<(), Error<B::Error>> {
        self.inner.bus.send_command(CMD_ROTP, &[])?;
        let mut dummy = [0u8; 1];
        self.inner.bus.read_data(&mut dummy)?;
        self.inner.bus.read_data(buf)?;
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::connection::display::DisplayError;

    #[derive(Debug, PartialEq)]
    enum Ev {
        Reset,
        Wait(bool, Option<u32>),
        Cmd(u8, Vec<u8>),
        Data(Vec<u8>),
        Read(usize),
    }

    struct MockBus {
        events: Vec<Ev>,
        ready: bool,
        simplex: bool,
        read_queue: Vec<u8>,
    }

    impl MockBus {
        fn new() -> Self {
            Self { events: Vec::new(), ready: true, simplex: false, read_queue: Vec::new() }
        }
        fn commands(&self) -> Vec<(u8, Vec<u8>)> {
            self.events
                .iter()
                .filter_map(|e| match e {
                    Ev::Cmd(c, d) => Some((*c, d.clone())),
                    _ => None,
                })
                .collect()
        }
    }

    impl DisplayBus for MockBus {
        type Error = DisplayError<(), (), (), ()>;
        fn reset(&mut self) -> Result<(), Self::Error> {
            self.events.push(Ev::Reset);
            Ok(())
        }
        fn wait_busy(&mut self, active_high: bool, timeout: Option<u32>) -> Result<bool, Self::Error> {
            self.events.push(Ev::Wait(active_high, timeout));
            Ok(self.ready)
        }
        fn send_command(&mut self, cmd: u8, data: &[u8]) -> Result<(), Self::Error> {
            self.events.push(Ev::Cmd(cmd, data.to_vec()));
            Ok(())
        }
        fn send_data(&mut self, data: &[u8]) -> Result<(), Self::Error> {
            self.events.push(Ev::Data(data.to_vec()));
            Ok(())
        }
        fn read_data(&mut self, buf: &mut [u8]) -> Result<(), Self::Error> {
            if self.simplex {
                return Err(DisplayError::ReadUnavailable);
            }
            self.events.push(Ev::Read(buf.len()));
            for b in buf.iter_mut() {
                *b = if self.read_queue.is_empty() { 0 } else { self.read_queue.remove(0) };
            }
            Ok(())
        }
    }

    fn full<'a>(
        bw: &'a mut [u8],
        red: Option<&'a mut [u8]>,
        w: u16,
        h: u16,
    ) -> Il91874Full<'a, MockBus> {
        Il91874Full::new(MockBus::new(), bw, red, w, h, Some(30000)).unwrap()
    }

    #[test]
    fn init_sequence_default_size() {
        let mut bw = vec![0u8; 12000];
        let d = Il91874Minimal::new(MockBus::new(), &mut bw, None, 320, 300, Some(30000)).unwrap();
        let bus = d.release();
        assert_eq!(bus.events[0], Ev::Reset);
        assert_eq!(bus.events[1], Ev::Wait(false, Some(30000)));
        assert_eq!(
            bus.commands(),
            vec![(0x00, vec![0x1F]), (0x61, vec![0x01, 0x40, 0x01, 0x2C]), (0x50, vec![0x97])]
        );
    }

    #[test]
    fn init_sends_tres_for_smaller_panel() {
        let mut bw = vec![0u8; 2500];
        let d = Il91874Minimal::new(MockBus::new(), &mut bw, None, 200, 100, None).unwrap();
        let bus = d.release();
        assert_eq!(bus.events[1], Ev::Wait(false, None));
        assert!(bus.commands().contains(&(0x61, vec![0x00, 0xC8, 0x00, 0x64])));
    }

    #[test]
    fn invalid_sizes_are_rejected() {
        let mut bw = vec![0u8; 12000];
        assert!(matches!(
            Il91874Minimal::new(MockBus::new(), &mut bw, None, 321, 300, None),
            Err(Error::InvalidSize)
        ));
        assert!(matches!(
            Il91874Minimal::new(MockBus::new(), &mut bw, None, 322, 300, None),
            Err(Error::InvalidSize)
        ));
        assert!(matches!(
            Il91874Minimal::new(MockBus::new(), &mut bw, None, 320, 301, None),
            Err(Error::InvalidSize)
        ));
        let mut small = vec![0u8; 10];
        assert!(matches!(
            Il91874Minimal::new(MockBus::new(), &mut small, None, 320, 300, None),
            Err(Error::InvalidSize)
        ));
    }

    #[test]
    fn init_timeout() {
        let mut bw = vec![0u8; 4];
        let mut bus = MockBus::new();
        bus.ready = false;
        assert!(matches!(
            Il91874Minimal::new(bus, &mut bw, None, 16, 2, Some(10)),
            Err(Error::BusyTimeout)
        ));
    }

    #[test]
    fn framebuffer_mapping() {
        let mut bw = [0u8; 4];
        let mut red = [0u8; 4];
        let mut d = full(&mut bw, Some(&mut red), 16, 2);
        assert_eq!(d.get_pixel(0, 0), WHITE);
        d.set_pixel(0, 0, BLACK);
        assert_eq!(d.get_pixel(0, 0), BLACK);
        d.set_pixel(9, 1, RED);
        assert_eq!(d.get_pixel(9, 1), BLACK); // RED is drawn as BLACK in MODE_KW
        d.set_pixel(-1, 0, BLACK);
        d.set_pixel(16, 0, BLACK);
        d.set_pixel(0, 2, BLACK);
        d.set_pixel(0, 0, WHITE);
        assert_eq!(d.get_pixel(0, 0), WHITE);
        d.set_mode(MODE_KWR).unwrap();
        d.set_pixel(9, 1, RED);
        assert_eq!(d.get_pixel(9, 1), RED);
        let _ = d.release();
        assert_eq!(bw[3], 0xBF);
        assert_eq!(red[3], 0x40);
    }

    #[test]
    fn show_sequence_kw() {
        let mut bw = [0u8; 4];
        let mut d = Il91874Minimal::new(MockBus::new(), &mut bw, None, 16, 2, Some(1)).unwrap();
        d.set_pixel(0, 0, BLACK);
        let n = 5; // reset, wait, PSR, TRES (16 x 2), CDI
        d.show().unwrap();
        let bus = d.release();
        let tail = &bus.events[n..];
        assert_eq!(tail[0], Ev::Cmd(0x10, vec![]));
        assert_eq!(tail[1], Ev::Data(vec![0x80, 0, 0, 0])); // OLD = NOT NEW
        assert_eq!(tail[2], Ev::Cmd(0x13, vec![]));
        assert_eq!(tail[3], Ev::Data(vec![0x7F, 0xFF, 0xFF, 0xFF])); // NEW
        assert_eq!(tail[4], Ev::Cmd(0x04, vec![]));
        assert_eq!(tail[5], Ev::Wait(false, Some(1)));
        assert_eq!(tail[6], Ev::Cmd(0x12, vec![]));
        assert_eq!(tail[8], Ev::Cmd(0x02, vec![]));
        assert_eq!(tail.len(), 10);
    }

    #[test]
    fn show_sequence_kwr() {
        let mut bw = [0u8; 4];
        let mut red = [0u8; 4];
        let mut d = full(&mut bw, Some(&mut red), 16, 2);
        d.set_mode(MODE_KWR).unwrap();
        d.set_pixel(0, 0, RED);
        let n = d.bus.events.len();
        d.show().unwrap();
        let tail = &d.bus.events[n..];
        assert_eq!(tail[1], Ev::Data(vec![0x7F, 0xFF, 0xFF, 0xFF])); // B/W plane
        assert_eq!(tail[3], Ev::Data(vec![0x80, 0, 0, 0])); // red plane
    }

    #[test]
    fn kwr_needs_a_red_buffer() {
        let mut bw = [0u8; 4];
        let mut d = full(&mut bw, None, 16, 2);
        assert!(matches!(d.set_mode(MODE_KWR), Err(Error::NoRedBuffer)));
    }

    #[test]
    fn show_timeout_errors() {
        let mut bw = [0u8; 4];
        let mut d = Il91874Minimal::new(MockBus::new(), &mut bw, None, 16, 2, None).unwrap();
        d.bus.ready = false;
        assert!(matches!(d.show(), Err(Error::BusyTimeout)));
    }

    #[test]
    fn sleep_without_power_sends_no_pof() {
        let mut bw = [0u8; 4];
        let mut d = Il91874Minimal::new(MockBus::new(), &mut bw, None, 16, 2, None).unwrap();
        d.sleep().unwrap();
        let bus = d.release();
        assert!(!bus.commands().iter().any(|c| c.0 == 0x02));
        assert_eq!(bus.commands().last().unwrap(), &(0x07, vec![0xA5]));
    }

    #[test]
    fn sleep_then_show_wakes() {
        let mut bw = [0u8; 4];
        let mut d = Il91874Minimal::new(MockBus::new(), &mut bw, None, 16, 2, None).unwrap();
        d.sleep().unwrap();
        d.show().unwrap();
        let bus = d.release();
        assert!(bus.commands().contains(&(0x07, vec![0xA5])));
        assert_eq!(bus.events.iter().filter(|e| **e == Ev::Reset).count(), 2);
    }

    #[test]
    fn settings_encodings() {
        let mut bw = [0u8; 4];
        let mut red = [0u8; 4];
        let mut d = full(&mut bw, Some(&mut red), 16, 2);
        let base = d.bus.commands().len();
        d.set_mode(MODE_KWR).unwrap();
        d.set_mode(MODE_KW).unwrap();
        d.set_flip(true, false).unwrap();
        d.set_power(10.0, 10.0, 3.0, 16.0).unwrap();
        d.set_power(2.4, 15.0, 5.0, 13.0).unwrap();
        d.set_power(11.0, 11.0, -3.0, 16.0).unwrap();
        d.set_vcom_dc(-1.0).unwrap();
        d.set_osc(0, 60).unwrap();
        d.set_osc(2, 63).unwrap();
        d.set_soft_start(0x17, 0x17, 0x17).unwrap();
        d.set_power_off_delays(5, 10, 40).unwrap();
        d.set_interval(7, 2, 1).unwrap();
        d.set_temperature_sensor(true, -3).unwrap();
        let c = d.bus.commands();
        let c = &c[base..];
        assert_eq!(c[0], (0x00, vec![0x0F]));
        assert_eq!(c[1], (0x50, vec![0xD7]));
        assert_eq!(c[2], (0x00, vec![0x1F]));
        assert_eq!(c[3], (0x50, vec![0x97]));
        assert_eq!(c[4], (0x00, vec![0x1B]));
        assert_eq!(c[5], (0x01, vec![0x03, 0x00, 0x26, 0x26, 0x03]));
        assert_eq!(c[6], (0x01, vec![0x03, 0x03, 0x00, 0x2B, 0x0D]));
        assert_eq!(c[7], (0x01, vec![0x03, 0x00, 0x2B, 0x2B, 0x43])); // negative VSHR sets the sign bit
        assert_eq!(c[8], (0x82, vec![0x12]));
        assert_eq!(c[9], (0x30, vec![0x3C]));
        assert_eq!(c[10], (0x30, vec![0xBF]));
        assert_eq!(c[11], (0x06, vec![0x17, 0x17, 0x17]));
        assert_eq!(c[12], (0x03, vec![0x07]));
        assert_eq!(c[13], (0x50, vec![0x97]));
        assert_eq!(c.len(), 14); // TSE is stored, not sent before PON
    }

    #[test]
    fn tse_is_sent_right_after_pon() {
        let mut bw = [0u8; 4];
        let mut d = full(&mut bw, None, 16, 2);
        d.set_temperature_sensor(true, -3).unwrap();
        let n = d.bus.events.len();
        d.show().unwrap();
        let tail = &d.bus.events[n..];
        let pon = tail.iter().position(|e| *e == Ev::Cmd(0x04, vec![])).unwrap();
        assert_eq!(tail[pon + 2], Ev::Cmd(0x41, vec![0x8B]));
    }

    #[test]
    fn write_lut_sends_table_then_psr() {
        let mut bw = [0u8; 4];
        let mut d = full(&mut bw, None, 16, 2);
        let base = d.bus.commands().len();
        let t = [0u8; 42];
        d.write_lut(2, &t).unwrap();
        let c = d.bus.commands();
        assert_eq!(c[base].0, 0x22);
        assert_eq!(c[base].1.len(), 42);
        assert_eq!(c[base + 1], (0x00, vec![0x3F]));
        assert!(matches!(d.write_lut(5, &t), Err(Error::InvalidSize)));
        assert!(matches!(d.write_lut(0, &t), Err(Error::InvalidSize))); // VCOM needs 44 bytes
        d.write_lut(0, &[0u8; 44]).unwrap();
    }

    #[test]
    fn drawing_primitives() {
        let mut bw = [0u8; 4];
        let mut red = [0u8; 4];
        let mut d = full(&mut bw, Some(&mut red), 16, 2);
        d.set_mode(MODE_KWR).unwrap();
        d.draw_line(0, 0, 1, 1, BLACK);
        assert_eq!(d.get_pixel(0, 0), BLACK);
        assert_eq!(d.get_pixel(1, 1), BLACK);
        d.draw_rect(4, 0, 4, 2, RED, true);
        assert_eq!(d.get_pixel(4, 0), RED);
        assert_eq!(d.get_pixel(7, 1), RED);
        d.clear(WHITE);
        d.draw_rect(0, 0, 4, 2, BLACK, false);
        assert_eq!(d.get_pixel(3, 1), BLACK);
        assert_eq!(d.get_pixel(4, 0), WHITE);
        d.clear(WHITE);
        d.blit(8, 0, &[0xA0], 4, 1, BLACK);
        assert_eq!(
            [d.get_pixel(8, 0), d.get_pixel(9, 0), d.get_pixel(10, 0), d.get_pixel(11, 0)],
            [BLACK, WHITE, BLACK, WHITE]
        );
        d.clear(RED);
        assert_eq!(d.get_pixel(5, 1), RED);
    }

    #[test]
    fn partial_window() {
        let mut bw = [0u8; 16];
        let mut d = full(&mut bw, None, 32, 4);
        let n = d.bus.events.len();
        d.show_region(9, 1, 6, 2, false).unwrap();
        let tail = &d.bus.events[n..];
        let win = vec![0, 8, 0, 1, 0, 8, 0, 2];
        assert_eq!(tail[0], Ev::Cmd(0x04, vec![])); // PON first
        assert_eq!(tail[2], Ev::Cmd(0x14, win.clone()));
        assert_eq!(tail[3], Ev::Data(vec![0x00])); // OLD = NOT NEW of white
        assert_eq!(tail[4], Ev::Data(vec![0x00]));
        assert_eq!(tail[5], Ev::Cmd(0x15, win.clone()));
        assert_eq!(tail[6], Ev::Data(vec![0xFF]));
        assert_eq!(tail[8], Ev::Cmd(0x16, win));
        assert_eq!(tail[10], Ev::Cmd(0x02, vec![])); // POF after the BUSY wait
        d.show_region(0, 0, 8, 1, true).unwrap();
        assert!(d.bus.commands().contains(&(0x16, vec![0x80, 0, 0, 0, 0, 8, 0, 1])));
        assert!(matches!(d.show_region(0, 0, 0, 1, false), Err(Error::InvalidWindow)));
        assert!(matches!(d.show_region(40, 0, 4, 4, false), Err(Error::InvalidWindow)));
    }

    #[test]
    fn wait_busy_delegates() {
        let mut bw = [0u8; 4];
        let mut d = full(&mut bw, None, 16, 2);
        assert!(d.wait_busy(Some(10)).unwrap());
        assert_eq!(d.bus.events.last().unwrap(), &Ev::Wait(false, Some(10)));
    }

    #[test]
    fn reads() {
        let mut bw = [0u8; 4];
        let mut d = full(&mut bw, None, 16, 2);
        d.bus.read_queue = vec![0x05];
        assert_eq!(d.read_status().unwrap(), 5);
        d.bus.read_queue = vec![0xE7, 0x00];
        assert_eq!(d.read_temperature().unwrap(), -25);
        let c = d.bus.commands();
        let cmds: Vec<u8> = c.iter().rev().take(3).map(|x| x.0).collect();
        assert_eq!(cmds, vec![0x02, 0x40, 0x04]); // powers on around the read
        d.bus.read_queue = vec![0x2A];
        assert_eq!(d.read_revision().unwrap(), 0x2A);
        d.bus.read_queue = vec![0x0A];
        assert!((d.read_vcom().unwrap() - (-0.60)).abs() < 1e-6);
        d.bus.read_queue = vec![0x00];
        assert!(d.read_low_power().unwrap());
        d.bus.read_queue = vec![0xFF, 0x11, 0x22];
        let mut otp = [0u8; 2];
        d.read_otp(&mut otp).unwrap();
        assert_eq!(otp, [0x11, 0x22]);
        d.bus.simplex = true;
        assert!(matches!(d.read_status(), Err(Error::Bus(DisplayError::ReadUnavailable))));
    }
}
