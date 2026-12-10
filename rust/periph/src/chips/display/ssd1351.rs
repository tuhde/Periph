//! SSD1351 — 128 x 128 RGB OLED controller (Waveshare 1.5inch RGB OLED, 1.27inch variant at 128 x 96).
//!
//! The driver keeps the picture in a caller-supplied RGB565 framebuffer (no
//! heap: [`BUFFER_SIZE`] = 32 768 bytes at 128 x 128, high byte first) and
//! sends it to the display RAM on [`Ssd1351Minimal::show`].
//!
//! The driver is generic over [`DisplayBus`], implemented by
//! [`DisplayConnection`](crate::connection::display::DisplayConnection); the
//! SSD1351 has no BUSY pin (pass `None::<NoPin>`). Unlike the SSD1331 the chip
//! takes command parameters with D/C# high, so commands go out as
//! `send_command(cmd, params)` and the RAM is written with
//! `send_command(0x5C, pixels)`. After reset the commands `0xA2`, `0xB1`,
//! `0xB3`, `0xBB` and `0xBE` are locked; the initialisation unlocks them with
//! `0xFD 0xB1`.
//!
//! See `specs/display/ssd1351.md`.
//!
//! ## Constants
//!
//! Panel size: [`WIDTH`], [`HEIGHT`], [`BUFFER_SIZE`]. RGB565 colours:
//! [`BLACK`], [`WHITE`], [`RED`], [`GREEN`], [`BLUE`], [`YELLOW`], [`CYAN`],
//! [`MAGENTA`], and [`rgb`] to pack 8-bit components. Display modes:
//! [`DisplayMode`].

use crate::connection::display::DisplayBus;

pub const WIDTH: u16 = 128;
pub const HEIGHT: u16 = 128;
pub const BUFFER_SIZE: usize = WIDTH as usize * HEIGHT as usize * 2;

pub const BLACK: u16 = 0x0000;
pub const WHITE: u16 = 0xFFFF;
pub const RED: u16 = 0xF800;
pub const GREEN: u16 = 0x07E0;
pub const BLUE: u16 = 0x001F;
pub const YELLOW: u16 = 0xFFE0;
pub const CYAN: u16 = 0x07FF;
pub const MAGENTA: u16 = 0xF81F;

/// Pack 8-bit R, G, B into RGB565.
pub const fn rgb(r: u8, g: u8, b: u8) -> u16 {
    (((r & 0xF8) as u16) << 8) | (((g & 0xFC) as u16) << 3) | ((b >> 3) as u16)
}

/// Display mode for [`Ssd1351Full::set_display_mode`].
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum DisplayMode {
    /// All pixels off, GS0 (`0xA4`).
    Off = 0xA4,
    /// All pixels on, GS63 (`0xA5`).
    On = 0xA5,
    /// Show the display RAM (`0xA6`, reset).
    Normal = 0xA6,
    /// Inverted display RAM (`0xA7`).
    Inverse = 0xA7,
}

const CMD_COLUMN: u8 = 0x15;
const CMD_ROW: u8 = 0x75;
const CMD_WRITE_RAM: u8 = 0x5C;
const CMD_REMAP: u8 = 0xA0;
const CMD_START_LINE: u8 = 0xA1;
const CMD_OFFSET: u8 = 0xA2;
const CMD_MODE_NORMAL: u8 = 0xA6;
const CMD_FUNCTION: u8 = 0xAB;
const CMD_DISPLAY_OFF: u8 = 0xAE;
const CMD_DISPLAY_ON: u8 = 0xAF;
const CMD_PHASE: u8 = 0xB1;
const CMD_CLOCK: u8 = 0xB3;
const CMD_VSL: u8 = 0xB4;
const CMD_GPIO: u8 = 0xB5;
const CMD_PRECHARGE2: u8 = 0xB6;
const CMD_GRAY_TABLE: u8 = 0xB8;
const CMD_GRAY_LINEAR: u8 = 0xB9;
const CMD_PRECHARGE_V: u8 = 0xBB;
const CMD_VCOMH: u8 = 0xBE;
const CMD_CONTRAST: u8 = 0xC1;
const CMD_MASTER: u8 = 0xC7;
const CMD_MUX: u8 = 0xCA;
const CMD_LOCK: u8 = 0xFD;
const CMD_SCROLL_SETUP: u8 = 0x96;
const CMD_SCROLL_STOP: u8 = 0x9E;
const CMD_SCROLL_START: u8 = 0x9F;

/// Error type of the SSD1351 driver.
#[derive(Debug)]
pub enum Error<E> {
    /// The display connection reported an error.
    Bus(E),
    /// The framebuffer is smaller than `width x height x 2` bytes, or the size is out of range.
    InvalidSize,
    /// An argument is out of range (for example a gray table that violates the rules).
    InvalidArgument,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

/// SSD1351 128 x 128 RGB OLED controller — minimal interface.
///
/// See the [module documentation](self). `B` is the display connection
/// ([`DisplayBus`]).
pub struct Ssd1351Minimal<'a, B: DisplayBus> {
    bus: B,
    fb: &'a mut [u8],
    width: u16,
    height: u16,
    remap: u8,
    deep: bool,
}

impl<'a, B: DisplayBus> Ssd1351Minimal<'a, B> {
    /// Create the driver and run the initialisation sequence.
    ///
    /// Hardware reset (100 ms settle), unlock (`0xFD 0x12`, `0xFD 0xB1`),
    /// display off, multiplex `height`, start line and offset 0, re-map, linear
    /// gray table, reset contrast and master contrast, normal display, display
    /// RAM cleared, display on and a 200 ms wait. The framebuffer is cleared to
    /// black.
    ///
    /// # Arguments
    ///
    /// * `bus`    – Display connection (CS#, D/C#, RES#; no BUSY).
    /// * `buffer` – Framebuffer, at least `width x height x 2` bytes.
    /// * `width`  – Visible columns, 1..=128.
    /// * `height` – Visible rows, 16..=128 (96 for the 1.27inch module).
    /// * `remap`  – Re-map / colour depth byte (`0x44`: 65k, colour sequence swapped).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidSize`] for a too-small buffer or an out-of-range size,
    /// [`Error::Bus`] on a bus error.
    pub fn new(bus: B, buffer: &'a mut [u8], width: u16, height: u16, remap: u8) -> Result<Self, Error<B::Error>> {
        if !(1..=128).contains(&width) || !(16..=128).contains(&height) {
            return Err(Error::InvalidSize);
        }
        if buffer.len() < width as usize * height as usize * 2 {
            return Err(Error::InvalidSize);
        }
        let mut d = Self { bus, fb: buffer, width, height, remap, deep: false };
        d.clear(BLACK);
        d.init_sequence()?;
        Ok(d)
    }

    /// Visible columns.
    pub fn width(&self) -> u16 {
        self.width
    }

    /// Visible rows.
    pub fn height(&self) -> u16 {
        self.height
    }

    /// Consume the driver and return the display connection.
    pub fn release(self) -> B {
        self.bus
    }

    fn fb_len(&self) -> usize {
        self.width as usize * self.height as usize * 2
    }

    /// Fill the framebuffer with one RGB565 colour. The display is unchanged
    /// until [`show`](Self::show).
    pub fn clear(&mut self, color: u16) {
        let (hi, lo) = ((color >> 8) as u8, color as u8);
        let n = self.fb_len();
        for px in self.fb[..n].chunks_exact_mut(2) {
            px[0] = hi;
            px[1] = lo;
        }
    }

    /// Set one framebuffer pixel. Out-of-range coordinates are ignored.
    pub fn set_pixel(&mut self, x: i32, y: i32, color: u16) {
        if x < 0 || y < 0 || x >= self.width as i32 || y >= self.height as i32 {
            return;
        }
        let i = (y as usize * self.width as usize + x as usize) * 2;
        self.fb[i] = (color >> 8) as u8;
        self.fb[i + 1] = color as u8;
    }

    /// Send the whole framebuffer to the display RAM: the column and row
    /// windows, then one Write RAM (`0x5C`) command with the framebuffer.
    pub fn show(&mut self) -> Result<(), Error<B::Error>> {
        let (w, h) = (self.width as u8 - 1, self.height as u8 - 1);
        self.window(0, 0, w, h)?;
        let n = self.fb_len();
        self.bus.send_command(CMD_WRITE_RAM, &self.fb[..n])?;
        Ok(())
    }

    /// Switch the display on (`0xAF`); the RAM content is shown.
    pub fn display_on(&mut self) -> Result<(), Error<B::Error>> {
        self.cmd(CMD_DISPLAY_ON, &[])
    }

    /// Switch the display off (`0xAE`); the RAM content is kept.
    pub fn display_off(&mut self) -> Result<(), Error<B::Error>> {
        self.cmd(CMD_DISPLAY_OFF, &[])
    }

    /// One command with its parameters (parameters with D/C# high).
    fn cmd(&mut self, command: u8, params: &[u8]) -> Result<(), Error<B::Error>> {
        self.bus.send_command(command, params)?;
        Ok(())
    }

    fn window(&mut self, x0: u8, y0: u8, x1: u8, y1: u8) -> Result<(), Error<B::Error>> {
        self.cmd(CMD_COLUMN, &[x0, x1])?;
        self.cmd(CMD_ROW, &[y0, y1])
    }

    fn init_sequence(&mut self) -> Result<(), Error<B::Error>> {
        self.bus.reset()?;
        self.bus.delay_ms(100)?;
        self.cmd(CMD_LOCK, &[0x12])?;
        self.cmd(CMD_LOCK, &[0xB1])?;
        self.cmd(CMD_DISPLAY_OFF, &[])?;
        let mux = self.height as u8 - 1;
        self.cmd(CMD_MUX, &[mux])?;
        self.cmd(CMD_START_LINE, &[0x00])?;
        self.cmd(CMD_OFFSET, &[0x00])?;
        let remap = self.remap;
        self.cmd(CMD_REMAP, &[remap])?;
        self.cmd(CMD_GRAY_LINEAR, &[])?;
        self.cmd(CMD_CONTRAST, &[0x8A, 0x51, 0x8A])?;
        self.cmd(CMD_MASTER, &[0x0F])?;
        self.cmd(CMD_MODE_NORMAL, &[])?;
        self.window(0, 0, 127, 127)?;
        let zeros = [0u8; 256];
        self.bus.send_command(CMD_WRITE_RAM, &zeros)?;
        for _ in 1..128 {
            self.bus.send_data(&zeros)?;
        }
        self.cmd(CMD_DISPLAY_ON, &[])?;
        self.bus.delay_ms(200)?;
        Ok(())
    }
}

/// SSD1351 128 x 128 RGB OLED controller — full interface.
///
/// Extends [`Ssd1351Minimal`] (reachable through `Deref`) with software
/// drawing into the framebuffer (the chip has no drawing engine), partial
/// transfers, per-colour and master contrast, display mode, re-map / flip /
/// colour order, start line, offset, MUX ratio, clock, phase length,
/// pre-charge, VCOMH, gray scale table, VSL source, VDD regulator, GPIO,
/// command lock, hardware horizontal scrolling and sleep.
pub struct Ssd1351Full<'a, B: DisplayBus> {
    inner: Ssd1351Minimal<'a, B>,
}

impl<'a, B: DisplayBus> core::ops::Deref for Ssd1351Full<'a, B> {
    type Target = Ssd1351Minimal<'a, B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<'a, B: DisplayBus> core::ops::DerefMut for Ssd1351Full<'a, B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<'a, B: DisplayBus> Ssd1351Full<'a, B> {
    /// Create the driver; see [`Ssd1351Minimal::new`].
    pub fn new(bus: B, buffer: &'a mut [u8], width: u16, height: u16, remap: u8) -> Result<Self, Error<B::Error>> {
        Ok(Self { inner: Ssd1351Minimal::new(bus, buffer, width, height, remap)? })
    }

    /// Consume the driver and return the display connection.
    pub fn release(self) -> B {
        self.inner.bus
    }

    // ---- framebuffer ---------------------------------------------------------------------

    /// RGB565 colour of one framebuffer pixel (0 when out of range).
    pub fn get_pixel(&self, x: i32, y: i32) -> u16 {
        if x < 0 || y < 0 || x >= self.inner.width as i32 || y >= self.inner.height as i32 {
            return 0;
        }
        let i = (y as usize * self.inner.width as usize + x as usize) * 2;
        ((self.inner.fb[i] as u16) << 8) | self.inner.fb[i + 1] as u16
    }

    /// Set the whole framebuffer to one colour (same as `clear`).
    pub fn fill(&mut self, color: u16) {
        self.inner.clear(color);
    }

    /// Bresenham line into the framebuffer.
    pub fn draw_line(&mut self, mut x0: i32, mut y0: i32, x1: i32, y1: i32, color: u16) {
        let dx = (x1 - x0).abs();
        let dy = -(y1 - y0).abs();
        let sx = if x0 < x1 { 1 } else { -1 };
        let sy = if y0 < y1 { 1 } else { -1 };
        let mut err = dx + dy;
        loop {
            self.set_pixel(x0, y0, color);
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
    pub fn draw_rect(&mut self, x: i32, y: i32, w: i32, h: i32, color: u16, fill: bool) {
        if w <= 0 || h <= 0 {
            return;
        }
        for j in 0..h {
            for i in 0..w {
                if fill || i == 0 || j == 0 || i == w - 1 || j == h - 1 {
                    self.set_pixel(x + i, y + j, color);
                }
            }
        }
    }

    /// Copy a row-major `w` x `h` RGB565 bitmap (two bytes per pixel, high byte first) into the framebuffer.
    pub fn blit(&mut self, x: i32, y: i32, data: &[u8], w: i32, h: i32) {
        for j in 0..h {
            for i in 0..w {
                let k = (j * w + i) as usize * 2;
                if k + 1 < data.len() {
                    self.set_pixel(x + i, y + j, ((data[k] as u16) << 8) | data[k + 1] as u16);
                }
            }
        }
    }

    /// Send only a rectangle of the framebuffer (one window, one Write RAM:
    /// the first row with the `0x5C` command, the following rows as data).
    ///
    /// The region is clipped to the panel.
    pub fn show_region(&mut self, mut x: i32, mut y: i32, mut w: i32, mut h: i32) -> Result<(), Error<B::Error>> {
        if x < 0 {
            w += x;
            x = 0;
        }
        if y < 0 {
            h += y;
            y = 0;
        }
        w = w.min(self.inner.width as i32 - x);
        h = h.min(self.inner.height as i32 - y);
        if w <= 0 || h <= 0 {
            return Ok(());
        }
        self.inner.window(x as u8, y as u8, (x + w - 1) as u8, (y + h - 1) as u8)?;
        for j in 0..h {
            let start = ((y + j) as usize * self.inner.width as usize + x as usize) * 2;
            let row = &self.inner.fb[start..start + w as usize * 2];
            if j == 0 {
                self.inner.bus.send_command(CMD_WRITE_RAM, row)?;
            } else {
                self.inner.bus.send_data(row)?;
            }
        }
        Ok(())
    }

    // ---- settings ------------------------------------------------------------------------

    /// Contrast currents of colour channels A, B, C (`0xC1`), 0..255.
    pub fn set_contrast(&mut self, a: u8, b: u8, c: u8) -> Result<(), Error<B::Error>> {
        self.inner.cmd(CMD_CONTRAST, &[a, b, c])
    }

    /// Master contrast (`0xC7`), `n`/16 for `n` = 1..=16 (clamped).
    pub fn set_master_contrast(&mut self, n: u8) -> Result<(), Error<B::Error>> {
        self.inner.cmd(CMD_MASTER, &[n.clamp(1, 16) - 1])
    }

    /// Display mode (`0xA4..0xA7`).
    pub fn set_display_mode(&mut self, mode: DisplayMode) -> Result<(), Error<B::Error>> {
        self.inner.cmd(mode as u8, &[])
    }

    /// Raw re-map and colour depth byte (`0xA0`).
    pub fn set_remap(&mut self, value: u8) -> Result<(), Error<B::Error>> {
        self.inner.remap = value;
        self.inner.cmd(CMD_REMAP, &[value])
    }

    /// Mirror horizontally (column remap, bit 1) and/or vertically (COM scan reverse, bit 4).
    pub fn set_flip(&mut self, horizontal: bool, vertical: bool) -> Result<(), Error<B::Error>> {
        let mut r = self.inner.remap & !0x12;
        if horizontal {
            r |= 0x02;
        }
        if vertical {
            r |= 0x10;
        }
        self.set_remap(r)
    }

    /// Colour sequence (remap bit 2): `true` = C -> B -> A (RGB565 words on RGB panels), `false` = A -> B -> C.
    pub fn set_color_order(&mut self, bgr: bool) -> Result<(), Error<B::Error>> {
        let mut r = self.inner.remap & !0x04;
        if bgr {
            r |= 0x04;
        }
        self.set_remap(r)
    }

    /// RAM row shown at COM0 (`0xA1`), 0..127: hardware vertical scroll.
    pub fn set_start_line(&mut self, line: u8) -> Result<(), Error<B::Error>> {
        self.inner.cmd(CMD_START_LINE, &[line & 0x7F])
    }

    /// Vertical shift by COM (`0xA2`), 0..127.
    pub fn set_display_offset(&mut self, offset: u8) -> Result<(), Error<B::Error>> {
        self.inner.cmd(CMD_OFFSET, &[offset & 0x7F])
    }

    /// Multiplex ratio (`0xCA`), 16..=128 (clamped).
    pub fn set_multiplex(&mut self, ratio: u8) -> Result<(), Error<B::Error>> {
        self.inner.cmd(CMD_MUX, &[ratio.clamp(16, 128) - 1])
    }

    /// Clock divider code 0..10 (divide by 2^code) and oscillator 0..15 (`0xB3`).
    pub fn set_clock(&mut self, divide_code: u8, osc: u8) -> Result<(), Error<B::Error>> {
        self.inner.cmd(CMD_CLOCK, &[((osc & 0x0F) << 4) | (divide_code & 0x0F)])
    }

    /// Phase 1 (code 2..15) and phase 2 (code 3..15) lengths (`0xB1`).
    pub fn set_phase_length(&mut self, phase1: u8, phase2: u8) -> Result<(), Error<B::Error>> {
        self.inner.cmd(CMD_PHASE, &[((phase2 & 0x0F) << 4) | (phase1 & 0x0F)])
    }

    /// Second pre-charge period (`0xB6`), 1..15 DCLK.
    pub fn set_second_precharge(&mut self, period: u8) -> Result<(), Error<B::Error>> {
        self.inner.cmd(CMD_PRECHARGE2, &[period & 0x0F])
    }

    /// Pre-charge voltage (`0xBB`), 0..31 (`0x00` = 0.20 x VCC .. `0x1F` = 0.60 x VCC).
    pub fn set_precharge_voltage(&mut self, value: u8) -> Result<(), Error<B::Error>> {
        self.inner.cmd(CMD_PRECHARGE_V, &[value & 0x1F])
    }

    /// VCOMH voltage (`0xBE`), 0..7.
    pub fn set_vcomh(&mut self, value: u8) -> Result<(), Error<B::Error>> {
        self.inner.cmd(CMD_VCOMH, &[value & 0x07])
    }

    /// Set the 63-entry gray scale table (`0xB8`): values 0..=180, each more than 1 above the previous one.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] if the table is not 63 values long or violates the rules.
    pub fn set_gray_table(&mut self, settings: &[u8]) -> Result<(), Error<B::Error>> {
        if settings.len() != 63 {
            return Err(Error::InvalidArgument);
        }
        for (i, &s) in settings.iter().enumerate() {
            if s > 180 || (i > 0 && s as u16 <= settings[i - 1] as u16 + 1) {
                return Err(Error::InvalidArgument);
            }
        }
        self.inner.cmd(CMD_GRAY_TABLE, settings)
    }

    /// Restore the built-in linear gray scale table (`0xB9`).
    pub fn set_gray_linear(&mut self) -> Result<(), Error<B::Error>> {
        self.inner.cmd(CMD_GRAY_LINEAR, &[])
    }

    /// Segment low voltage source (`0xB4`): `true` = internal, `false` = external (reset).
    pub fn set_vsl(&mut self, internal: bool) -> Result<(), Error<B::Error>> {
        self.inner.cmd(CMD_VSL, &[if internal { 0xA2 } else { 0xA0 }, 0xB5, 0x55])
    }

    /// Internal VDD regulator (`0xAB`): `true` = enabled (reset), `false` = external VDD.
    pub fn set_vdd_regulator(&mut self, internal: bool) -> Result<(), Error<B::Error>> {
        self.inner.cmd(CMD_FUNCTION, &[u8::from(internal)])
    }

    /// GPIO0 and GPIO1 modes (`0xB5`), each 0..3.
    pub fn set_gpio(&mut self, gpio0: u8, gpio1: u8) -> Result<(), Error<B::Error>> {
        self.inner.cmd(CMD_GPIO, &[(gpio0 & 3) | ((gpio1 & 3) << 2)])
    }

    /// Command lock (`0xFD`): `true` = lock (everything but `0xFD` ignored), `false` = unlock.
    pub fn set_command_lock(&mut self, lock: bool) -> Result<(), Error<B::Error>> {
        self.inner.cmd(CMD_LOCK, &[if lock { 0x16 } else { 0x12 }])
    }

    // ---- scrolling and power -------------------------------------------------------------

    /// Set up horizontal scrolling (`0x96`); start it with [`scroll_start`](Self::scroll_start).
    ///
    /// `right` scrolls toward SEG127, `columns` per step 1..127, `start_row`,
    /// `rows` (`start_row + rows <= 128`), `interval` 1 = normal, 2 = slow,
    /// 3 = slowest (0 is a test mode).
    pub fn scroll_horizontal(
        &mut self,
        right: bool,
        columns: u8,
        start_row: u8,
        rows: u8,
        interval: u8,
    ) -> Result<(), Error<B::Error>> {
        let a = (columns & 0x7F) | if right { 0 } else { 0x80 };
        self.inner.cmd(CMD_SCROLL_SETUP, &[a, start_row & 0x7F, rows, 0x00, interval & 3])
    }

    /// Start the scroll configured with [`scroll_horizontal`](Self::scroll_horizontal) (`0x9F`).
    pub fn scroll_start(&mut self) -> Result<(), Error<B::Error>> {
        self.inner.cmd(CMD_SCROLL_START, &[])
    }

    /// Stop scrolling (`0x9E`) and rewrite the RAM from the framebuffer, as the datasheet requires.
    pub fn scroll_stop(&mut self) -> Result<(), Error<B::Error>> {
        self.inner.cmd(CMD_SCROLL_STOP, &[])?;
        self.inner.show()
    }

    /// Enter sleep (`0xAE`); with `deep` also disable the internal VDD regulator (`0xAB`).
    pub fn sleep(&mut self, deep: bool) -> Result<(), Error<B::Error>> {
        self.inner.cmd(CMD_DISPLAY_OFF, &[])?;
        if deep {
            self.inner.cmd(CMD_FUNCTION, &[0])?;
            self.inner.deep = true;
        }
        Ok(())
    }

    /// Leave sleep: re-enable the regulator if deep-slept (1 ms), display on (`0xAF`), wait 200 ms.
    pub fn wake(&mut self) -> Result<(), Error<B::Error>> {
        if self.inner.deep {
            self.inner.cmd(CMD_FUNCTION, &[1])?;
            self.inner.bus.delay_ms(1)?;
            self.inner.deep = false;
        }
        self.inner.cmd(CMD_DISPLAY_ON, &[])?;
        self.inner.bus.delay_ms(200)?;
        Ok(())
    }

    /// Send any command with parameters (parameters with D/C# high).
    pub fn send_command(&mut self, command: u8, params: &[u8]) -> Result<(), Error<B::Error>> {
        self.inner.cmd(command, params)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::connection::display::DisplayError;

    #[derive(Debug, PartialEq)]
    enum Ev {
        Reset,
        Delay(u32),
        Cmd(u8, Vec<u8>),
        Data(Vec<u8>),
    }

    struct MockBus {
        events: Vec<Ev>,
    }

    impl MockBus {
        fn new() -> Self {
            Self { events: Vec::new() }
        }
    }

    impl DisplayBus for MockBus {
        type Error = DisplayError<(), (), (), ()>;
        fn reset(&mut self) -> Result<(), Self::Error> {
            self.events.push(Ev::Reset);
            Ok(())
        }
        fn delay_ms(&mut self, ms: u32) -> Result<(), Self::Error> {
            self.events.push(Ev::Delay(ms));
            Ok(())
        }
        fn wait_busy(&mut self, _: bool, _: Option<u32>) -> Result<bool, Self::Error> {
            Ok(true)
        }
        fn send_command(&mut self, cmd: u8, data: &[u8]) -> Result<(), Self::Error> {
            self.events.push(Ev::Cmd(cmd, data.to_vec()));
            Ok(())
        }
        fn send_data(&mut self, data: &[u8]) -> Result<(), Self::Error> {
            self.events.push(Ev::Data(data.to_vec()));
            Ok(())
        }
        fn read_data(&mut self, _: &mut [u8]) -> Result<(), Self::Error> {
            Err(DisplayError::ReadUnavailable)
        }
    }

    /// Commands (with parameters) between `from` and the end, excluding Write RAM payloads.
    fn cmds(bus: &MockBus, from: usize) -> Vec<(u8, Vec<u8>)> {
        bus.events[from..]
            .iter()
            .filter_map(|e| match e {
                Ev::Cmd(c, d) if *c == 0x5C => Some((*c, vec![d.len() as u8])),
                Ev::Cmd(c, d) => Some((*c, d.clone())),
                _ => None,
            })
            .collect()
    }

    fn ram_bytes(bus: &MockBus, from: usize) -> usize {
        bus.events[from..]
            .iter()
            .map(|e| match e {
                Ev::Data(d) => d.len(),
                Ev::Cmd(0x5C, d) => d.len(),
                _ => 0,
            })
            .sum()
    }

    fn full(buf: &mut [u8]) -> Ssd1351Full<'_, MockBus> {
        Ssd1351Full::new(MockBus::new(), buf, 128, 128, 0x44).unwrap()
    }

    #[test]
    fn init_sequence() {
        let mut buf = [0xAAu8; BUFFER_SIZE];
        let d = Ssd1351Minimal::new(MockBus::new(), &mut buf, 128, 128, 0x44).unwrap();
        let bus = d.release();
        assert_eq!(bus.events[0], Ev::Reset);
        assert_eq!(bus.events[1], Ev::Delay(100));
        let head: Vec<(u8, Vec<u8>)> = cmds(&bus, 2).into_iter().take(13).collect();
        assert_eq!(
            head,
            vec![
                (0xFD, vec![0x12]),
                (0xFD, vec![0xB1]),
                (0xAE, vec![]),
                (0xCA, vec![0x7F]),
                (0xA1, vec![0]),
                (0xA2, vec![0]),
                (0xA0, vec![0x44]),
                (0xB9, vec![]),
                (0xC1, vec![0x8A, 0x51, 0x8A]),
                (0xC7, vec![0x0F]),
                (0xA6, vec![]),
                (0x15, vec![0, 0x7F]),
                (0x75, vec![0, 0x7F]),
            ]
        );
        assert_eq!(ram_bytes(&bus, 0), 32768);
        assert_eq!(bus.events[bus.events.len() - 2], Ev::Cmd(0xAF, vec![]));
        assert_eq!(bus.events[bus.events.len() - 1], Ev::Delay(200));
    }

    #[test]
    fn init_clears_framebuffer_and_checks_size() {
        let mut buf = [0xAAu8; BUFFER_SIZE];
        let d = Ssd1351Minimal::new(MockBus::new(), &mut buf, 128, 128, 0x44).unwrap();
        assert_eq!((d.width(), d.height()), (128, 128));
        drop(d);
        assert!(buf.iter().all(|&b| b == 0));
        let mut small = [0u8; 100];
        assert!(matches!(Ssd1351Minimal::new(MockBus::new(), &mut small, 128, 128, 0x44), Err(Error::InvalidSize)));
        let mut big = [0u8; BUFFER_SIZE];
        for (w, h) in [(0, 128), (129, 128), (128, 15), (128, 129)] {
            assert!(matches!(Ssd1351Minimal::new(MockBus::new(), &mut big, w, h, 0x44), Err(Error::InvalidSize)));
        }
        let mut b96 = [0u8; 128 * 96 * 2];
        let d = Ssd1351Minimal::new(MockBus::new(), &mut b96, 128, 96, 0x74).unwrap();
        let bus = d.release();
        assert!(cmds(&bus, 0).contains(&(0xCA, vec![0x5F])));
        assert!(cmds(&bus, 0).contains(&(0xA0, vec![0x74])));
    }

    #[test]
    fn framebuffer_mapping() {
        let mut buf = [0u8; BUFFER_SIZE];
        let mut d = full(&mut buf);
        d.set_pixel(0, 0, RED);
        d.set_pixel(127, 127, BLUE);
        d.set_pixel(1, 2, 0x1234);
        d.set_pixel(-1, 0, WHITE);
        d.set_pixel(128, 0, WHITE);
        d.set_pixel(0, 128, WHITE);
        assert_eq!(d.get_pixel(0, 0), RED);
        assert_eq!(d.get_pixel(127, 127), BLUE);
        assert_eq!(d.get_pixel(1, 2), 0x1234);
        assert_eq!(d.get_pixel(200, 200), 0);
        drop(d);
        assert_eq!((buf[0], buf[1]), (0xF8, 0x00));
        assert_eq!((buf[32766], buf[32767]), (0x00, 0x1F));
        assert_eq!(buf[(2 * 128 + 1) * 2], 0x12);
    }

    #[test]
    fn rgb_packing_and_clear() {
        assert_eq!(rgb(255, 0, 0), 0xF800);
        assert_eq!(rgb(0, 255, 0), 0x07E0);
        assert_eq!(rgb(0, 0, 255), 0x001F);
        assert_eq!(rgb(255, 255, 255), 0xFFFF);
        let mut buf = [0u8; BUFFER_SIZE];
        let mut d = full(&mut buf);
        d.clear(GREEN);
        assert_eq!(d.get_pixel(0, 0), GREEN);
        assert_eq!(d.get_pixel(127, 127), GREEN);
        d.fill(WHITE);
        assert_eq!(d.get_pixel(50, 30), WHITE);
    }

    #[test]
    fn drawing_helpers() {
        let mut buf = [0u8; BUFFER_SIZE];
        let mut d = full(&mut buf);
        d.draw_line(0, 0, 4, 4, WHITE);
        assert!(d.get_pixel(0, 0) == WHITE && d.get_pixel(2, 2) == WHITE && d.get_pixel(4, 4) == WHITE);
        assert_eq!(d.get_pixel(4, 0), 0);
        d.clear(BLACK);
        d.draw_rect(2, 2, 4, 3, WHITE, false);
        assert!(d.get_pixel(2, 2) == WHITE && d.get_pixel(5, 4) == WHITE);
        assert!(d.get_pixel(3, 3) == 0 && d.get_pixel(6, 2) == 0);
        d.draw_rect(10, 10, 3, 3, RED, true);
        assert!(d.get_pixel(11, 11) == RED && d.get_pixel(13, 13) == 0);
        d.blit(20, 20, &[0, 1, 0, 2, 0, 3, 0, 4], 2, 2);
        assert_eq!([d.get_pixel(20, 20), d.get_pixel(21, 20), d.get_pixel(20, 21), d.get_pixel(21, 21)], [1, 2, 3, 4]);
    }

    #[test]
    fn show_and_show_region() {
        let mut buf = [0u8; BUFFER_SIZE];
        let mut d = full(&mut buf);
        d.clear(RED);
        let mut n = d.inner.bus.events.len();
        d.show().unwrap();
        assert_eq!(cmds(&d.inner.bus, n), vec![(0x15, vec![0, 0x7F]), (0x75, vec![0, 0x7F]), (0x5C, vec![0])]);
        assert!(matches!(&d.inner.bus.events[n + 2], Ev::Cmd(0x5C, v) if v.len() == 32768 && v[0] == 0xF8));
        d.set_pixel(10, 20, 0x1234);
        n = d.inner.bus.events.len();
        d.show_region(10, 20, 4, 2).unwrap();
        assert_eq!(cmds(&d.inner.bus, n)[..2], [(0x15, vec![10, 13]), (0x75, vec![20, 21])]);
        assert_eq!(ram_bytes(&d.inner.bus, n), 16);
        assert!(matches!(&d.inner.bus.events[n + 2], Ev::Cmd(0x5C, v) if v.len() == 8 && v[0] == 0x12 && v[1] == 0x34));
        n = d.inner.bus.events.len();
        d.show_region(120, 120, 20, 20).unwrap();
        assert_eq!(cmds(&d.inner.bus, n)[..2], [(0x15, vec![120, 127]), (0x75, vec![120, 127])]);
        assert_eq!(ram_bytes(&d.inner.bus, n), 128);
        n = d.inner.bus.events.len();
        d.show_region(200, 0, 5, 5).unwrap();
        assert_eq!(d.inner.bus.events.len(), n);
    }

    #[test]
    fn settings() {
        let mut buf = [0u8; BUFFER_SIZE];
        let mut d = full(&mut buf);
        let mut n = d.inner.bus.events.len();
        d.set_contrast(1, 2, 3).unwrap();
        d.set_master_contrast(16).unwrap();
        d.set_master_contrast(0).unwrap();
        d.set_display_mode(DisplayMode::Off).unwrap();
        d.set_display_mode(DisplayMode::On).unwrap();
        d.set_display_mode(DisplayMode::Normal).unwrap();
        d.set_display_mode(DisplayMode::Inverse).unwrap();
        assert_eq!(
            cmds(&d.inner.bus, n),
            vec![
                (0xC1, vec![1, 2, 3]),
                (0xC7, vec![0x0F]),
                (0xC7, vec![0]),
                (0xA4, vec![]),
                (0xA5, vec![]),
                (0xA6, vec![]),
                (0xA7, vec![]),
            ]
        );
        n = d.inner.bus.events.len();
        d.set_remap(0x74).unwrap();
        d.set_flip(false, false).unwrap();
        d.set_flip(true, true).unwrap();
        d.set_color_order(false).unwrap();
        d.set_color_order(true).unwrap();
        assert_eq!(
            cmds(&d.inner.bus, n),
            vec![(0xA0, vec![0x74]), (0xA0, vec![0x64]), (0xA0, vec![0x76]), (0xA0, vec![0x72]), (0xA0, vec![0x76])]
        );
        n = d.inner.bus.events.len();
        d.set_start_line(0xFF).unwrap();
        d.set_display_offset(32).unwrap();
        d.set_multiplex(96).unwrap();
        d.set_multiplex(4).unwrap();
        d.set_clock(1, 13).unwrap();
        d.set_phase_length(2, 8).unwrap();
        d.set_second_precharge(8).unwrap();
        d.set_precharge_voltage(0xFF).unwrap();
        d.set_vcomh(5).unwrap();
        d.set_gray_linear().unwrap();
        assert_eq!(
            cmds(&d.inner.bus, n),
            vec![
                (0xA1, vec![0x7F]),
                (0xA2, vec![0x20]),
                (0xCA, vec![0x5F]),
                (0xCA, vec![0x0F]),
                (0xB3, vec![0xD1]),
                (0xB1, vec![0x82]),
                (0xB6, vec![8]),
                (0xBB, vec![0x1F]),
                (0xBE, vec![5]),
                (0xB9, vec![]),
            ]
        );
        let table: Vec<u8> = (0..63).map(|i| 2 * i as u8).collect();
        n = d.inner.bus.events.len();
        d.set_gray_table(&table).unwrap();
        assert!(matches!(&d.inner.bus.events[n], Ev::Cmd(0xB8, v) if *v == table));
        let mut bad = table.clone();
        bad[5] = bad[4] + 1;
        n = d.inner.bus.events.len();
        assert!(matches!(d.set_gray_table(&bad), Err(Error::InvalidArgument)));
        assert!(matches!(d.set_gray_table(&table[..62]), Err(Error::InvalidArgument)));
        let mut big = table.clone();
        big[62] = 200;
        assert!(matches!(d.set_gray_table(&big), Err(Error::InvalidArgument)));
        assert_eq!(d.inner.bus.events.len(), n);
        d.set_vsl(true).unwrap();
        d.set_vsl(false).unwrap();
        d.set_vdd_regulator(false).unwrap();
        d.set_gpio(2, 3).unwrap();
        d.set_command_lock(true).unwrap();
        d.set_command_lock(false).unwrap();
        assert_eq!(
            cmds(&d.inner.bus, n),
            vec![
                (0xB4, vec![0xA2, 0xB5, 0x55]),
                (0xB4, vec![0xA0, 0xB5, 0x55]),
                (0xAB, vec![0]),
                (0xB5, vec![0x0E]),
                (0xFD, vec![0x16]),
                (0xFD, vec![0x12]),
            ]
        );
    }

    #[test]
    fn scrolling_and_power() {
        let mut buf = [0u8; BUFFER_SIZE];
        let mut d = full(&mut buf);
        let mut n = d.inner.bus.events.len();
        d.scroll_horizontal(true, 1, 0, 128, 1).unwrap();
        d.scroll_horizontal(false, 2, 8, 16, 3).unwrap();
        d.scroll_start().unwrap();
        assert_eq!(
            cmds(&d.inner.bus, n),
            vec![(0x96, vec![1, 0, 0x80, 0, 1]), (0x96, vec![0x82, 8, 16, 0, 3]), (0x9F, vec![])]
        );
        n = d.inner.bus.events.len();
        d.scroll_stop().unwrap();
        let c = cmds(&d.inner.bus, n);
        assert_eq!((c[0].0, c[1].0, c[2].0, c[3].0), (0x9E, 0x15, 0x75, 0x5C));
        n = d.inner.bus.events.len();
        d.sleep(false).unwrap();
        d.wake().unwrap();
        assert_eq!(
            d.inner.bus.events[n..],
            [Ev::Cmd(0xAE, vec![]), Ev::Cmd(0xAF, vec![]), Ev::Delay(200)]
        );
        n = d.inner.bus.events.len();
        d.sleep(true).unwrap();
        d.wake().unwrap();
        assert_eq!(
            d.inner.bus.events[n..],
            [
                Ev::Cmd(0xAE, vec![]),
                Ev::Cmd(0xAB, vec![0]),
                Ev::Cmd(0xAB, vec![1]),
                Ev::Delay(1),
                Ev::Cmd(0xAF, vec![]),
                Ev::Delay(200)
            ]
        );
        n = d.inner.bus.events.len();
        d.display_off().unwrap();
        d.display_on().unwrap();
        d.send_command(0xAA, &[0x12, 0x34]).unwrap();
        assert_eq!(cmds(&d.inner.bus, n), vec![(0xAE, vec![]), (0xAF, vec![]), (0xAA, vec![0x12, 0x34])]);
    }
}
