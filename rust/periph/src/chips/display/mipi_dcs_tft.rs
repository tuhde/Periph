//! Shared base for colour TFT controllers of the MIPI DCS command family.
//!
//! See `specs/display/mipi_dcs_tft.md`. There is no driver for this module on
//! its own: chip modules wrap [`MipiTftMinimal`] and implement
//! [`MipiTftFullOps`]. The base has no framebuffer; every drawing call writes
//! straight to display RAM through an address window.

use crate::connection::display::{DisplayBus, PixelFormat};

/// RGB565 black.
pub const BLACK: u16 = 0x0000;
/// RGB565 white.
pub const WHITE: u16 = 0xFFFF;
/// RGB565 red.
pub const RED: u16 = 0xF800;
/// RGB565 green.
pub const GREEN: u16 = 0x07E0;
/// RGB565 blue.
pub const BLUE: u16 = 0x001F;
/// RGB565 yellow.
pub const YELLOW: u16 = 0xFFE0;
/// RGB565 cyan.
pub const CYAN: u16 = 0x07FF;
/// RGB565 magenta.
pub const MAGENTA: u16 = 0xF81F;

/// Pack 8-bit R, G, B into RGB565.
pub const fn color565(r: u8, g: u8, b: u8) -> u16 {
    (((r & 0xF8) as u16) << 8) | (((g & 0xFC) as u16) << 3) | ((b >> 3) as u16)
}

const CMD_SWRESET: u8 = 0x01;
const CMD_SLPIN: u8 = 0x10;
const CMD_SLPOUT: u8 = 0x11;
const CMD_PTLON: u8 = 0x12;
const CMD_NORON: u8 = 0x13;
const CMD_INVOFF: u8 = 0x20;
const CMD_INVON: u8 = 0x21;
const CMD_GAMSET: u8 = 0x26;
const CMD_DISPOFF: u8 = 0x28;
const CMD_DISPON: u8 = 0x29;
const CMD_CASET: u8 = 0x2A;
const CMD_RASET: u8 = 0x2B;
const CMD_RAMWR: u8 = 0x2C;
const CMD_PTLAR: u8 = 0x30;
const CMD_VSCRDEF: u8 = 0x33;
const CMD_TEOFF: u8 = 0x34;
const CMD_TEON: u8 = 0x35;
const CMD_MADCTL: u8 = 0x36;
const CMD_VSCSAD: u8 = 0x37;
const CMD_IDMOFF: u8 = 0x38;
const CMD_IDMON: u8 = 0x39;
const CMD_COLMOD: u8 = 0x3A;
const CMD_RDID1: u8 = 0xDA;

const ROTATION_BITS: [u8; 4] = [0x00, 0x60, 0xC0, 0xA0];

/// Constants of one controller, supplied by the chip module.
#[derive(Clone, Copy, Debug)]
pub struct MipiTftConfig {
    /// Controller RAM columns.
    pub ram_width: u16,
    /// Controller RAM rows.
    pub ram_height: u16,
    /// Wire format of the pixel data.
    pub format: PixelFormat,
    /// COLMOD value matching `format`.
    pub colmod: u8,
    /// Wait after the hardware reset.
    pub reset_wait_ms: u32,
    /// Wait after SWRESET.
    pub swreset_wait_ms: u32,
    /// Wait after SLPOUT.
    pub slpout_wait_ms: u32,
    /// Wait after SLPIN.
    pub slpin_wait_ms: u32,
}

/// Panel geometry and initial settings, given for rotation 0.
#[derive(Clone, Copy, Debug)]
pub struct MipiTftPanel {
    /// Visible columns.
    pub width: u16,
    /// Visible rows.
    pub height: u16,
    /// RAM column of the top-left visible pixel.
    pub x_offset: u16,
    /// RAM row of the top-left visible pixel.
    pub y_offset: u16,
    /// 0..=3, clockwise quarter turns.
    pub rotation: u8,
    /// Send INVON (`true`) or INVOFF during initialisation.
    pub invert: bool,
    /// Set the BGR bit of MADCTL.
    pub bgr: bool,
    /// Flip the MX bit of MADCTL in every rotation; only for panels centred on
    /// the RAM width.
    pub mirror_x: bool,
}

/// Error type of the MIPI DCS TFT drivers.
#[derive(Debug)]
pub enum Error<E> {
    /// The display connection reported an error.
    Bus(E),
    /// The panel does not fit into the controller RAM.
    InvalidSize,
    /// An argument is out of range.
    InvalidArgument,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

/// Minimal interface of a MIPI DCS colour TFT controller.
///
/// Chip drivers wrap this struct and dereference to it, so these methods are the
/// methods of every `…Minimal` TFT driver. `B` is the display connection
/// ([`DisplayBus`]) without a BUSY pin.
pub struct MipiTftMinimal<B: DisplayBus> {
    pub(crate) bus: B,
    config: MipiTftConfig,
    panel: MipiTftPanel,
    width: u16,
    height: u16,
    col: u16,
    row: u16,
    scroll_top: u16,
    scroll_rows: u16,
}

impl<B: DisplayBus> MipiTftMinimal<B> {
    /// Create the driver and run the initialisation sequence.
    ///
    /// `init_extra` sends the chip's vendor commands.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidSize`] if the panel does not fit the controller RAM,
    /// [`Error::InvalidArgument`] for a rotation above 3, [`Error::Bus`] on a
    /// bus error.
    pub fn new(
        bus: B,
        config: MipiTftConfig,
        panel: MipiTftPanel,
        init_extra: impl FnOnce(&mut B) -> Result<(), B::Error>,
    ) -> Result<Self, Error<B::Error>> {
        if panel.width < 1
            || panel.height < 1
            || panel.x_offset as u32 + panel.width as u32 > config.ram_width as u32
            || panel.y_offset as u32 + panel.height as u32 > config.ram_height as u32
        {
            return Err(Error::InvalidSize);
        }
        if panel.mirror_x && 2 * panel.x_offset as u32 + panel.width as u32 != config.ram_width as u32 {
            return Err(Error::InvalidSize);
        }
        if panel.rotation > 3 {
            return Err(Error::InvalidArgument);
        }
        let mut d = Self { bus, config, panel, width: 0, height: 0, col: 0, row: 0, scroll_top: 0, scroll_rows: 0 };
        d.apply_rotation(panel.rotation);
        d.bus.set_backlight(false)?;
        d.bus.reset()?;
        d.bus.delay_ms(config.reset_wait_ms)?;
        d.bus.send_command(CMD_SWRESET, &[])?;
        d.bus.delay_ms(config.swreset_wait_ms)?;
        d.bus.send_command(CMD_SLPOUT, &[])?;
        d.bus.delay_ms(config.slpout_wait_ms)?;
        d.bus.send_command(CMD_COLMOD, &[config.colmod])?;
        d.send_madctl()?;
        d.bus.send_command(if panel.invert { CMD_INVON } else { CMD_INVOFF }, &[])?;
        init_extra(&mut d.bus)?;
        d.bus.send_command(CMD_NORON, &[])?;
        d.fill(BLACK)?;
        d.bus.send_command(CMD_DISPON, &[])?;
        d.bus.set_backlight(true)?;
        Ok(d)
    }

    fn apply_rotation(&mut self, rotation: u8) {
        let p = self.panel;
        let rest_x = self.config.ram_width - p.width - p.x_offset;
        let rest_y = self.config.ram_height - p.height - p.y_offset;
        self.panel.rotation = rotation;
        (self.width, self.height, self.col, self.row) = match rotation {
            0 => (p.width, p.height, p.x_offset, p.y_offset),
            1 => (p.height, p.width, p.y_offset, rest_x),
            2 => (p.width, p.height, rest_x, rest_y),
            _ => (p.height, p.width, rest_y, p.x_offset),
        };
    }

    fn send_madctl(&mut self) -> Result<(), Error<B::Error>> {
        let bits = ROTATION_BITS[self.panel.rotation as usize] ^ if self.panel.mirror_x { 0x40 } else { 0 };
        let value = bits | if self.panel.bgr { 0x08 } else { 0 };
        self.bus.send_command(CMD_MADCTL, &[value])?;
        Ok(())
    }

    /// Send a command with 16-bit big-endian parameters (at most three).
    fn command16(&mut self, cmd: u8, values: &[u16]) -> Result<(), Error<B::Error>> {
        let mut params = [0u8; 6];
        for (i, v) in values.iter().enumerate() {
            params[2 * i..2 * i + 2].copy_from_slice(&v.to_be_bytes());
        }
        self.bus.send_command(cmd, &params[..2 * values.len()])?;
        Ok(())
    }

    fn set_window(&mut self, x: u16, y: u16, w: u16, h: u16) -> Result<(), Error<B::Error>> {
        self.command16(CMD_CASET, &[x + self.col, x + self.col + w - 1])?;
        self.command16(CMD_RASET, &[y + self.row, y + self.row + h - 1])
    }

    /// Intersect a rectangle with the screen; `None` when nothing is left.
    fn clip(&self, x: i32, y: i32, w: i32, h: i32) -> Option<(u16, u16, u16, u16)> {
        if w <= 0 || h <= 0 {
            return None;
        }
        let x1 = x.saturating_add(w).min(self.width as i32);
        let y1 = y.saturating_add(h).min(self.height as i32);
        let x = x.max(0);
        let y = y.max(0);
        (x1 > x && y1 > y).then(|| (x as u16, y as u16, (x1 - x) as u16, (y1 - y) as u16))
    }

    /// Logical width at the current rotation.
    pub fn width(&self) -> u16 {
        self.width
    }

    /// Logical height at the current rotation.
    pub fn height(&self) -> u16 {
        self.height
    }

    /// Fill the whole screen with one RGB565 colour.
    pub fn fill(&mut self, color: u16) -> Result<(), Error<B::Error>> {
        self.fill_rect(0, 0, self.width as i32, self.height as i32, color)
    }

    /// Fill a rectangle, clipped to the screen; nothing is sent if it is off screen.
    pub fn fill_rect(&mut self, x: i32, y: i32, w: i32, h: i32, color: u16) -> Result<(), Error<B::Error>> {
        let Some((x, y, w, h)) = self.clip(x, y, w, h) else {
            return Ok(());
        };
        self.set_window(x, y, w, h)?;
        self.bus.begin_write(CMD_RAMWR)?;
        let sent = self.bus.send_fill(color, w as u32 * h as u32, self.config.format);
        let closed = self.bus.end_write();
        sent?;
        closed?;
        Ok(())
    }

    /// Set one pixel; ignored outside the screen.
    pub fn draw_pixel(&mut self, x: i32, y: i32, color: u16) -> Result<(), Error<B::Error>> {
        self.fill_rect(x, y, 1, 1, color)
    }

    /// Copy an RGB565 big-endian byte bitmap to the screen, clipped to the screen.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] if `data` holds fewer than `w x h` pixels.
    pub fn blit(&mut self, x: i32, y: i32, w: i32, h: i32, data: &[u8]) -> Result<(), Error<B::Error>> {
        self.blit_with(x, y, w, h, data.len(), 2, |bus, format, range| bus.send_pixels(&data[range], format))
    }

    /// Copy a bitmap of 16-bit RGB565 values to the screen, clipped to the screen.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] if `pixels` holds fewer than `w x h` values.
    pub fn blit_u16(&mut self, x: i32, y: i32, w: i32, h: i32, pixels: &[u16]) -> Result<(), Error<B::Error>> {
        self.blit_with(x, y, w, h, pixels.len(), 1, |bus, format, range| bus.send_pixels_u16(&pixels[range], format))
    }

    #[allow(clippy::too_many_arguments)]
    fn blit_with(
        &mut self,
        x: i32,
        y: i32,
        w: i32,
        h: i32,
        len: usize,
        unit: usize,
        mut send: impl FnMut(&mut B, PixelFormat, core::ops::Range<usize>) -> Result<(), B::Error>,
    ) -> Result<(), Error<B::Error>> {
        if w <= 0 || h <= 0 {
            return Ok(());
        }
        if ((len / unit) as u64) < w as u64 * h as u64 {
            return Err(Error::InvalidArgument);
        }
        let Some((cx, cy, cw, ch)) = self.clip(x, y, w, h) else {
            return Ok(());
        };
        self.set_window(cx, cy, cw, ch)?;
        let format = self.config.format;
        let (w, skip_x, skip_y) = (w as usize, (cx as i32 - x) as usize, (cy as i32 - y) as usize);
        let (cw, ch) = (cw as usize, ch as usize);
        self.bus.begin_write(CMD_RAMWR)?;
        let sent = if cw == w {
            let start = skip_y * w * unit;
            send(&mut self.bus, format, start..start + cw * ch * unit)
        } else {
            (skip_y..skip_y + ch).try_for_each(|row| {
                let start = (row * w + skip_x) * unit;
                send(&mut self.bus, format, start..start + cw * unit)
            })
        };
        let closed = self.bus.end_write();
        sent?;
        closed?;
        Ok(())
    }

    /// Switch the display on (DISPON).
    pub fn display_on(&mut self) -> Result<(), Error<B::Error>> {
        self.bus.send_command(CMD_DISPON, &[])?;
        Ok(())
    }

    /// Blank the display (DISPOFF); the RAM content is kept.
    pub fn display_off(&mut self) -> Result<(), Error<B::Error>> {
        self.bus.send_command(CMD_DISPOFF, &[])?;
        Ok(())
    }

    /// Switch the module backlight (no effect without a BL pin on the connection).
    pub fn set_backlight(&mut self, on: bool) -> Result<(), Error<B::Error>> {
        self.bus.set_backlight(on)?;
        Ok(())
    }
}

/// Generic Full operations of a MIPI DCS TFT, implemented by a chip's `…Full` driver.
///
/// An implementor only provides [`tft`](Self::tft); everything else is a default method.
pub trait MipiTftFullOps {
    /// The display connection type.
    type Bus: DisplayBus;

    /// The shared driver state.
    fn tft(&mut self) -> &mut MipiTftMinimal<Self::Bus>;

    /// Change the orientation, 0..=3 clockwise quarter turns. The screen is not redrawn.
    fn set_rotation(&mut self, rotation: u8) -> Result<(), Error<<Self::Bus as DisplayBus>::Error>> {
        if rotation > 3 {
            return Err(Error::InvalidArgument);
        }
        let t = self.tft();
        t.apply_rotation(rotation);
        t.send_madctl()
    }

    /// Select a blue-green-red (`true`) or red-green-blue colour filter.
    fn set_color_order(&mut self, bgr: bool) -> Result<(), Error<<Self::Bus as DisplayBus>::Error>> {
        let t = self.tft();
        t.panel.bgr = bgr;
        t.send_madctl()
    }

    /// Raw controller inversion state: INVON or INVOFF.
    fn set_inversion(&mut self, on: bool) -> Result<(), Error<<Self::Bus as DisplayBus>::Error>> {
        self.send_command(if on { CMD_INVON } else { CMD_INVOFF }, &[])
    }

    /// Horizontal line of `length` pixels starting at (x, y).
    fn draw_hline(&mut self, x: i32, y: i32, length: i32, color: u16) -> Result<(), Error<<Self::Bus as DisplayBus>::Error>> {
        self.tft().fill_rect(x, y, length, 1, color)
    }

    /// Vertical line of `length` pixels starting at (x, y).
    fn draw_vline(&mut self, x: i32, y: i32, length: i32, color: u16) -> Result<(), Error<<Self::Bus as DisplayBus>::Error>> {
        self.tft().fill_rect(x, y, 1, length, color)
    }

    /// Bresenham line; horizontal and vertical runs are sent as one window.
    fn draw_line(&mut self, x0: i32, y0: i32, x1: i32, y1: i32, color: u16) -> Result<(), Error<<Self::Bus as DisplayBus>::Error>> {
        let dx = (x1 - x0).abs();
        let dy = -(y1 - y0).abs();
        let sx = if x0 < x1 { 1 } else { -1 };
        let sy = if y0 < y1 { 1 } else { -1 };
        let x_major = dx >= -dy;
        let mut err = dx + dy;
        let (mut x, mut y, mut run_x, mut run_y) = (x0, y0, x0, y0);
        loop {
            let done = x == x1 && y == y1;
            let (mut nx, mut ny) = (x, y);
            if !done {
                let e2 = 2 * err;
                if e2 >= dy {
                    err += dy;
                    nx += sx;
                }
                if e2 <= dx {
                    err += dx;
                    ny += sy;
                }
            }
            if done || (if x_major { ny != y } else { nx != x }) {
                self.tft().fill_rect(run_x.min(x), run_y.min(y), (x - run_x).abs() + 1, (y - run_y).abs() + 1, color)?;
                run_x = nx;
                run_y = ny;
            }
            if done {
                return Ok(());
            }
            x = nx;
            y = ny;
        }
    }

    /// Rectangle: one-pixel outline, or filled when `fill`.
    fn draw_rect(&mut self, x: i32, y: i32, w: i32, h: i32, color: u16, fill: bool) -> Result<(), Error<<Self::Bus as DisplayBus>::Error>> {
        let t = self.tft();
        if fill {
            return t.fill_rect(x, y, w, h, color);
        }
        if w <= 0 || h <= 0 {
            return Ok(());
        }
        t.fill_rect(x, y, w, 1, color)?;
        if h > 1 {
            t.fill_rect(x, y + h - 1, w, 1, color)?;
        }
        if h > 2 {
            t.fill_rect(x, y + 1, 1, h - 2, color)?;
            if w > 1 {
                t.fill_rect(x + w - 1, y + 1, 1, h - 2, color)?;
            }
        }
        Ok(())
    }

    /// Set the window and open a memory write; no other driver call until [`end_pixels`](Self::end_pixels).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] if the window does not lie inside the screen.
    fn begin_pixels(&mut self, x: i32, y: i32, w: i32, h: i32) -> Result<(), Error<<Self::Bus as DisplayBus>::Error>> {
        let t = self.tft();
        if x < 0 || y < 0 || w < 1 || h < 1 || x as i64 + w as i64 > t.width as i64 || y as i64 + h as i64 > t.height as i64 {
            return Err(Error::InvalidArgument);
        }
        t.set_window(x as u16, y as u16, w as u16, h as u16)?;
        t.bus.begin_write(CMD_RAMWR)?;
        Ok(())
    }

    /// Append big-endian RGB565 bytes to the open memory write.
    fn write_pixels(&mut self, data: &[u8]) -> Result<(), Error<<Self::Bus as DisplayBus>::Error>> {
        let t = self.tft();
        if data.len() % 2 != 0 {
            return Err(Error::InvalidArgument);
        }
        t.bus.send_pixels(data, t.config.format)?;
        Ok(())
    }

    /// Append 16-bit RGB565 values to the open memory write.
    fn write_pixels_u16(&mut self, pixels: &[u16]) -> Result<(), Error<<Self::Bus as DisplayBus>::Error>> {
        let t = self.tft();
        t.bus.send_pixels_u16(pixels, t.config.format)?;
        Ok(())
    }

    /// Close the memory write opened by [`begin_pixels`](Self::begin_pixels).
    fn end_pixels(&mut self) -> Result<(), Error<<Self::Bus as DisplayBus>::Error>> {
        self.tft().bus.end_write()?;
        Ok(())
    }

    /// Define fixed rows at the top and bottom; the rows between them scroll.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] unless in rotation 0 with at least one scrolling row.
    fn set_scroll_area(&mut self, top: u16, bottom: u16) -> Result<(), Error<<Self::Bus as DisplayBus>::Error>> {
        let t = self.tft();
        if t.panel.rotation != 0 || top as u32 + bottom as u32 >= t.height as u32 {
            return Err(Error::InvalidArgument);
        }
        let rows = t.height - top - bottom;
        let tfa = t.panel.y_offset + top;
        t.scroll_top = top;
        t.scroll_rows = rows;
        t.command16(CMD_VSCRDEF, &[tfa, rows, t.config.ram_height - tfa - rows])
    }

    /// Scroll the scroll area by `offset` rows (wraps). Only in rotation 0.
    fn scroll(&mut self, offset: i32) -> Result<(), Error<<Self::Bus as DisplayBus>::Error>> {
        let t = self.tft();
        if t.panel.rotation != 0 {
            return Err(Error::InvalidArgument);
        }
        let rows = if t.scroll_rows != 0 { t.scroll_rows } else { t.height };
        let line = t.panel.y_offset + t.scroll_top + offset.rem_euclid(rows as i32) as u16;
        t.command16(CMD_VSCSAD, &[line])
    }

    /// Leave scroll mode.
    fn scroll_off(&mut self) -> Result<(), Error<<Self::Bus as DisplayBus>::Error>> {
        let t = self.tft();
        t.bus.send_command(CMD_NORON, &[])?;
        t.command16(CMD_VSCSAD, &[0])
    }

    /// Partial mode showing only panel rows `first_row..=last_row`. Only in rotation 0.
    fn set_partial_area(&mut self, first_row: u16, last_row: u16) -> Result<(), Error<<Self::Bus as DisplayBus>::Error>> {
        let t = self.tft();
        if t.panel.rotation != 0 || first_row > last_row || last_row >= t.height {
            return Err(Error::InvalidArgument);
        }
        let y0 = t.panel.y_offset;
        t.command16(CMD_PTLAR, &[y0 + first_row, y0 + last_row])?;
        self.send_command(CMD_PTLON, &[])
    }

    /// Return to normal display mode.
    fn partial_off(&mut self) -> Result<(), Error<<Self::Bus as DisplayBus>::Error>> {
        self.send_command(CMD_NORON, &[])
    }

    /// Idle mode (8 colours) on or off.
    fn set_idle(&mut self, on: bool) -> Result<(), Error<<Self::Bus as DisplayBus>::Error>> {
        self.send_command(if on { CMD_IDMON } else { CMD_IDMOFF }, &[])
    }

    /// Tearing-effect output; `hblank` also pulses on every H-blank.
    fn set_tearing(&mut self, on: bool, hblank: bool) -> Result<(), Error<<Self::Bus as DisplayBus>::Error>> {
        if on {
            self.send_command(CMD_TEON, &[hblank as u8])
        } else {
            self.send_command(CMD_TEOFF, &[])
        }
    }

    /// Select built-in gamma curve 1..=4.
    fn set_gamma_curve(&mut self, curve: u8) -> Result<(), Error<<Self::Bus as DisplayBus>::Error>> {
        if !(1..=4).contains(&curve) {
            return Err(Error::InvalidArgument);
        }
        self.send_command(CMD_GAMSET, &[1 << (curve - 1)])
    }

    /// Backlight off, display off, then sleep mode.
    fn sleep(&mut self) -> Result<(), Error<<Self::Bus as DisplayBus>::Error>> {
        let t = self.tft();
        t.bus.set_backlight(false)?;
        t.bus.send_command(CMD_DISPOFF, &[])?;
        t.bus.send_command(CMD_SLPIN, &[])?;
        t.bus.delay_ms(t.config.slpin_wait_ms)?;
        Ok(())
    }

    /// Leave sleep mode, display on, backlight on.
    fn wake(&mut self) -> Result<(), Error<<Self::Bus as DisplayBus>::Error>> {
        let t = self.tft();
        t.bus.send_command(CMD_SLPOUT, &[])?;
        t.bus.delay_ms(t.config.slpout_wait_ms)?;
        t.bus.send_command(CMD_DISPON, &[])?;
        t.bus.set_backlight(true)?;
        Ok(())
    }

    /// Read the identification bytes RDID1..=RDID3 (needs a half-duplex wire mode).
    fn read_id(&mut self) -> Result<[u8; 3], Error<<Self::Bus as DisplayBus>::Error>> {
        let t = self.tft();
        let mut id = [0u8; 3];
        for (i, slot) in id.iter_mut().enumerate() {
            t.bus.send_command(CMD_RDID1 + i as u8, &[])?;
            t.bus.read_data(core::slice::from_mut(slot))?;
        }
        Ok(id)
    }

    /// Send a raw command with parameter bytes (escape hatch).
    fn send_command(&mut self, cmd: u8, params: &[u8]) -> Result<(), Error<<Self::Bus as DisplayBus>::Error>> {
        self.tft().bus.send_command(cmd, params)?;
        Ok(())
    }
}
