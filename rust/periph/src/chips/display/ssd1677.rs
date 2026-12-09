//! SSD1677 — black/white/red e-paper controller, up to 960 x 680 pixels.
//!
//! The driver keeps the picture in caller-supplied framebuffers (no heap:
//! `width / 8 * height` bytes each, 48 000 bytes at 800 x 480) and sends it on
//! [`Ssd1677Minimal::show`], which writes both RAM planes and runs a full update
//! (`0x22` + `0x20`) with the OTP waveform. `show` blocks for the whole refresh
//! (several seconds, longer for three-colour panels).
//!
//! The driver is generic over [`DisplayBus`], implemented by
//! [`DisplayConnection`](crate::connection::display::DisplayConnection), which
//! owns CS#, D/C#, RES# and BUSY (see `specs/transport_display.md`). RES# and
//! BUSY must be wired; BUSY is active high. Build the connection with a reset
//! pulse of at least 10 000 us (`with_reset_timing(10_000, 10)`). Commands are
//! sent with [`DisplayBus::send_command_hold_cs`]; `DisplayConnection` sits on an
//! `SpiDevice`, which owns CS#, so it releases CS# between command and data.
//!
//! ## Constants
//!
//! Colours: [`BLACK`], [`WHITE`], [`RED`]. Update modes: [`MODE_COLOR`], [`MODE_BW`].

use crate::connection::display::DisplayBus;

/// Colour: black.
pub const BLACK: u8 = 0;
/// Colour: white.
pub const WHITE: u8 = 1;
/// Colour: red.
pub const RED: u8 = 2;

/// Update mode: three-colour waveform (default).
pub const MODE_COLOR: u8 = 0;
/// Update mode: black/white waveform.
pub const MODE_BW: u8 = 1;

/// Largest panel width in pixels (source outputs).
pub const MAX_WIDTH: u16 = 960;
/// Largest panel height in pixels (gate outputs).
pub const MAX_HEIGHT: u16 = 680;

const CMD_DRIVER_OUTPUT: u8 = 0x01;
const CMD_GATE_VOLTAGE: u8 = 0x03;
const CMD_SOURCE_VOLTAGE: u8 = 0x04;
const CMD_SOFT_START: u8 = 0x0C;
const CMD_DEEP_SLEEP: u8 = 0x10;
const CMD_DATA_ENTRY: u8 = 0x11;
const CMD_SW_RESET: u8 = 0x12;
const CMD_TEMP_SENSOR: u8 = 0x18;
const CMD_WRITE_TEMP: u8 = 0x1A;
const CMD_ACTIVATE: u8 = 0x20;
const CMD_UPDATE_CTRL2: u8 = 0x22;
const CMD_RAM_BW: u8 = 0x24;
const CMD_RAM_RED: u8 = 0x26;
const CMD_VCOM: u8 = 0x2C;
const CMD_LUT: u8 = 0x32;
const CMD_BORDER: u8 = 0x3C;
const CMD_RAM_X: u8 = 0x44;
const CMD_RAM_Y: u8 = 0x45;
const CMD_COUNTER_X: u8 = 0x4E;
const CMD_COUNTER_Y: u8 = 0x4F;

/// Error type of the SSD1677 driver.
#[derive(Debug)]
pub enum Error<E> {
    /// The display connection reported an error.
    Bus(E),
    /// BUSY did not go low within the timeout.
    BusyTimeout,
    /// Width/height out of range (width a multiple of 8, 8..=960; height 1..=680),
    /// or a framebuffer is smaller than `buffer_size(width, height)`.
    InvalidSize,
    /// The requested window is empty or lies outside the panel.
    InvalidWindow,
    /// VSH1 is lower than VSH2.
    InvalidVoltage,
    /// The waveform table is not 105 or 110 bytes long.
    InvalidLut,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

/// SSD1677 black/white/red e-paper controller — minimal interface.
///
/// See the [module documentation](self) for the update sequence and buffer
/// ownership. `B` is the display connection ([`DisplayBus`]).
pub struct Ssd1677Minimal<'a, B: DisplayBus> {
    bus: B,
    bw: &'a mut [u8],
    red: Option<&'a mut [u8]>,
    width: u16,
    height: u16,
    timeout_ms: Option<u32>,
    mode: u8,
    user_lut: bool,
    flip_h: bool,
    flip_v: bool,
    gate_scan: u8,
    asleep: bool,
}

impl<'a, B: DisplayBus> Ssd1677Minimal<'a, B> {
    /// Bytes one framebuffer plane needs for a panel of `width` x `height`.
    pub const fn buffer_size(width: u16, height: u16) -> usize {
        ((width as usize + 7) / 8) * height as usize
    }

    /// Create the driver and run the initialisation sequence.
    ///
    /// The picture on the panel is left unchanged until [`show`](Self::show).
    /// The framebuffers are cleared to white.
    ///
    /// # Arguments
    ///
    /// * `bus`    – Display connection (CS#, D/C#, RES#, BUSY).
    /// * `bw`     – Black/white plane, at least `buffer_size(width, height)` bytes.
    /// * `red`    – Red plane of the same size, or `None` for a black/white-only
    ///   picture (RED is then drawn as BLACK and the plane is sent as zeros).
    /// * `width`  – Pixels per row, a multiple of 8, 8..=960.
    /// * `height` – Rows, 1..=680.
    /// * `busy_timeout_ms` – Limit for every BUSY wait in milliseconds, `None` for
    ///   no limit (30 000 is a good default).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidSize`] for a bad size or a too-small buffer,
    /// [`Error::BusyTimeout`] when BUSY never goes low.
    pub fn new(
        bus: B,
        bw: &'a mut [u8],
        red: Option<&'a mut [u8]>,
        width: u16,
        height: u16,
        busy_timeout_ms: Option<u32>,
    ) -> Result<Self, Error<B::Error>> {
        if width < 8 || width > MAX_WIDTH || width % 8 != 0 || height < 1 || height > MAX_HEIGHT {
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
            mode: MODE_COLOR,
            user_lut: false,
            flip_h: false,
            flip_v: false,
            gate_scan: 0,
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

    /// Fill the framebuffers with one colour. The panel is unchanged until `show`.
    ///
    /// `color` is [`WHITE`] (default use), [`BLACK`] or [`RED`] (BLACK when no
    /// red buffer was supplied).
    pub fn clear(&mut self, color: u8) {
        let size = self.size();
        let bw = if color == WHITE { 0xFF } else { 0x00 };
        self.bw[..size].iter_mut().for_each(|b| *b = bw);
        if let Some(red) = self.red.as_mut() {
            let v = if color == RED { 0xFF } else { 0x00 };
            red[..size].iter_mut().for_each(|b| *b = v);
        }
    }

    /// Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
    ///
    /// `color` is [`BLACK`], [`WHITE`] or [`RED`] (BLACK when no red buffer was supplied).
    pub fn set_pixel(&mut self, x: i32, y: i32, color: u8) {
        if x < 0 || y < 0 || x >= self.width as i32 || y >= self.height as i32 {
            return;
        }
        let index = y as usize * (self.width as usize / 8) + (x as usize >> 3);
        let mask = 0x80u8 >> (x & 7);
        if color == WHITE {
            self.bw[index] |= mask;
        } else {
            self.bw[index] &= !mask;
        }
        if let Some(red) = self.red.as_mut() {
            if color == RED {
                red[index] |= mask;
            } else {
                red[index] &= !mask;
            }
        }
    }

    /// Write both planes to the controller RAM and run a full display update.
    ///
    /// Blocks until BUSY is low again. A sleeping controller is woken (hardware
    /// reset + initialisation) first.
    pub fn show(&mut self) -> Result<(), Error<B::Error>> {
        if self.asleep {
            self.wake_internal()?;
        }
        self.write_window(0, self.row_bytes() - 1, 0, self.height - 1)?;
        self.update()
    }

    /// Enter deep sleep (`0x10 0x03`; the controller RAM is lost).
    ///
    /// Only a hardware reset restores communication; `show` and
    /// [`Ssd1677Full::wake`] do that. The panel keeps its image; the
    /// framebuffers are kept.
    pub fn sleep(&mut self) -> Result<(), Error<B::Error>> {
        self.deep_sleep()
    }

    // ---- internals ---------------------------------------------------------------------

    fn row_bytes(&self) -> usize {
        self.width as usize / 8
    }

    fn command(&mut self, cmd: u8, data: &[u8]) -> Result<(), Error<B::Error>> {
        self.bus.send_command_hold_cs(cmd, data)?;
        Ok(())
    }

    fn wait_ready(&mut self, timeout_ms: Option<u32>) -> Result<(), Error<B::Error>> {
        if self.bus.wait_busy(true, timeout_ms)? {
            Ok(())
        } else {
            Err(Error::BusyTimeout)
        }
    }

    fn init_sequence(&mut self) -> Result<(), Error<B::Error>> {
        self.bus.delay_ms(10)?;
        self.bus.reset()?;
        self.wait_ready(self.timeout_ms)?;
        self.command(CMD_SW_RESET, &[])?;
        self.wait_ready(self.timeout_ms)?;
        self.bus.delay_ms(10)?;
        self.write_driver_output()?;
        self.write_data_entry()?;
        self.set_window(0, self.row_bytes() - 1, 0, self.height - 1)?;
        self.command(CMD_BORDER, &[0x05])?;
        self.command(CMD_TEMP_SENSOR, &[0x80])?;
        self.command(CMD_SOFT_START, &[0xAE, 0xC7, 0xC3, 0xC0, 0x40])?;
        self.set_counters(0, 0)?;
        self.wait_ready(self.timeout_ms)
    }

    fn wake_internal(&mut self) -> Result<(), Error<B::Error>> {
        self.asleep = false;
        self.user_lut = false; // the waveform registers do not survive the reset
        self.init_sequence()
    }

    fn deep_sleep(&mut self) -> Result<(), Error<B::Error>> {
        // BUSY stays high until the next hardware reset, so there is no wait here
        self.command(CMD_DEEP_SLEEP, &[0x03])?;
        self.asleep = true;
        Ok(())
    }

    fn write_driver_output(&mut self) -> Result<(), Error<B::Error>> {
        let last = self.height - 1;
        let data = [(last & 0xFF) as u8, (last >> 8) as u8, self.gate_scan];
        self.command(CMD_DRIVER_OUTPUT, &data)
    }

    fn write_data_entry(&mut self) -> Result<(), Error<B::Error>> {
        // AM = 0 (X first); ID1/ID0 = Y/X increment, cleared when mirrored
        let mut mode = 0x03;
        if self.flip_h {
            mode &= !0x01;
        }
        if self.flip_v {
            mode &= !0x02;
        }
        self.command(CMD_DATA_ENTRY, &[mode])
    }

    /// X addresses are pixels: the first pixel of the byte, or the last one when mirrored.
    fn x_start(&self, column_byte: usize) -> u16 {
        if self.flip_h {
            self.width - 1 - 8 * column_byte as u16
        } else {
            8 * column_byte as u16
        }
    }

    fn x_end(&self, column_byte: usize) -> u16 {
        if self.flip_h {
            self.width - 1 - (8 * column_byte as u16 + 7)
        } else {
            8 * column_byte as u16 + 7
        }
    }

    fn ram_y(&self, row: u16) -> u16 {
        if self.flip_v {
            self.height - 1 - row
        } else {
            row
        }
    }

    fn set_window(&mut self, bx0: usize, bx1: usize, y0: u16, y1: u16) -> Result<(), Error<B::Error>> {
        let (xs, xe) = (self.x_start(bx0), self.x_end(bx1));
        let x = [(xs & 0xFF) as u8, (xs >> 8) as u8, (xe & 0xFF) as u8, (xe >> 8) as u8];
        let (ys, ye) = (self.ram_y(y0), self.ram_y(y1));
        let y = [(ys & 0xFF) as u8, (ys >> 8) as u8, (ye & 0xFF) as u8, (ye >> 8) as u8];
        self.command(CMD_RAM_X, &x)?;
        self.command(CMD_RAM_Y, &y)
    }

    fn set_counters(&mut self, column_byte: usize, row: u16) -> Result<(), Error<B::Error>> {
        let xc = self.x_start(column_byte);
        let x = [(xc & 0xFF) as u8, (xc >> 8) as u8];
        let y = self.ram_y(row);
        self.command(CMD_COUNTER_X, &x)?;
        self.command(CMD_COUNTER_Y, &[(y & 0xFF) as u8, (y >> 8) as u8])
    }

    /// Write the window's bytes of one plane (`red_plane` selects which) to its RAM.
    fn write_plane(
        &mut self,
        red_plane: bool,
        bx0: usize,
        bx1: usize,
        y0: u16,
        y1: u16,
    ) -> Result<(), Error<B::Error>> {
        let row_bytes = self.row_bytes();
        let count = bx1 - bx0 + 1;
        let rows = y0 as usize..y1 as usize + 1;
        let (cmd, plane): (u8, Option<&[u8]>) = if red_plane {
            (CMD_RAM_RED, self.red.as_deref())
        } else {
            (CMD_RAM_BW, Some(&*self.bw))
        };
        let flip = self.flip_h;
        if let Some(plane) = plane {
            if count == row_bytes && !flip {
                let data = &plane[rows.start * row_bytes..rows.end * row_bytes];
                self.bus.send_command_hold_cs(cmd, data)?;
                return Ok(());
            }
        }
        self.bus.send_command_hold_cs(cmd, &[])?;
        let mut chunk = [0u8; 32];
        let mut used = 0;
        for row in rows {
            for column in bx0..=bx1 {
                let mut value = plane.map_or(0, |p| p[row * row_bytes + column]);
                if flip {
                    // X decrement mirrors the byte order only; the 8 pixels of a byte
                    // are mirrored here
                    value = value.reverse_bits();
                }
                chunk[used] = value;
                used += 1;
                if used == chunk.len() {
                    self.bus.send_data(&chunk)?;
                    used = 0;
                }
            }
        }
        if used > 0 {
            self.bus.send_data(&chunk[..used])?;
        }
        Ok(())
    }

    fn write_window(&mut self, bx0: usize, bx1: usize, y0: u16, y1: u16) -> Result<(), Error<B::Error>> {
        for red_plane in [false, true] {
            self.set_counters(bx0, y0)?;
            self.write_plane(red_plane, bx0, bx1, y0, y1)?;
        }
        Ok(())
    }

    fn update(&mut self) -> Result<(), Error<B::Error>> {
        // 0xF7 / 0xFF load temperature and OTP waveform; 0xC7 / 0xCF display only
        // and therefore keep a user waveform
        let sequence = match (self.user_lut, self.mode == MODE_BW) {
            (false, false) => 0xF7,
            (false, true) => 0xFF,
            (true, false) => 0xC7,
            (true, true) => 0xCF,
        };
        self.command(CMD_UPDATE_CTRL2, &[sequence])?;
        self.command(CMD_ACTIVATE, &[])?;
        self.wait_ready(self.timeout_ms)
    }
}

/// SSD1677 black/white/red e-paper controller — full interface.
///
/// Extends [`Ssd1677Minimal`] (reachable through `Deref`) with drawing helpers,
/// RAM-window updates, update mode, mirroring and gate scan order, gate/source/VCOM
/// voltages, border, soft start, temperature sensor, a user waveform and a raw
/// command.
pub struct Ssd1677Full<'a, B: DisplayBus> {
    inner: Ssd1677Minimal<'a, B>,
}

impl<'a, B: DisplayBus> core::ops::Deref for Ssd1677Full<'a, B> {
    type Target = Ssd1677Minimal<'a, B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<'a, B: DisplayBus> core::ops::DerefMut for Ssd1677Full<'a, B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<'a, B: DisplayBus> Ssd1677Full<'a, B> {
    /// Create the driver and run the initialisation sequence; see
    /// [`Ssd1677Minimal::new`] for the arguments.
    pub fn new(
        bus: B,
        bw: &'a mut [u8],
        red: Option<&'a mut [u8]>,
        width: u16,
        height: u16,
        busy_timeout_ms: Option<u32>,
    ) -> Result<Self, Error<B::Error>> {
        Ok(Self {
            inner: Ssd1677Minimal::new(bus, bw, red, width, height, busy_timeout_ms)?,
        })
    }

    /// Consume the driver and return the display connection.
    pub fn release(self) -> B {
        self.inner.release()
    }

    // ---- framebuffer -------------------------------------------------------------------

    /// Colour of one framebuffer pixel: [`BLACK`], [`WHITE`] or [`RED`] ([`BLACK`] when out of range).
    pub fn get_pixel(&self, x: i32, y: i32) -> u8 {
        let d = &self.inner;
        if x < 0 || y < 0 || x >= d.width as i32 || y >= d.height as i32 {
            return BLACK;
        }
        let index = y as usize * (d.width as usize / 8) + (x as usize >> 3);
        let mask = 0x80u8 >> (x & 7);
        if let Some(red) = d.red.as_deref() {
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

    /// Write only the RAM window covering a region, then run a full update.
    ///
    /// `x` and `w` are widened to whole 8-pixel columns and the region is clipped
    /// to the panel. Saves SPI time, not refresh time; call `show` once first.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidWindow`] if the region is empty or outside the panel.
    pub fn show_region(&mut self, mut x: i32, mut y: i32, mut w: i32, mut h: i32) -> Result<(), Error<B::Error>> {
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
        let bx0 = x as usize >> 3;
        let bx1 = (x + w - 1).min(d.width as i32 - 1) as usize >> 3;
        let y1 = (y + h - 1).min(d.height as i32 - 1) as u16;
        let y0 = y as u16;
        if d.asleep {
            d.wake_internal()?;
        }
        d.set_window(bx0, bx1, y0, y1)?;
        d.write_window(bx0, bx1, y0, y1)?;
        d.set_window(0, d.row_bytes() - 1, 0, d.height - 1)?;
        d.update()
    }

    /// Run the display update again from the current RAM, without writing it.
    ///
    /// After `sleep(false)` the RAM content is undefined: use `show`.
    pub fn refresh(&mut self) -> Result<(), Error<B::Error>> {
        if self.inner.asleep {
            self.inner.wake_internal()?;
        }
        self.inner.update()
    }

    /// Select the waveform kind of subsequent updates: [`MODE_COLOR`] or [`MODE_BW`].
    pub fn set_update_mode(&mut self, mode: u8) {
        self.inner.mode = if mode == MODE_BW { MODE_BW } else { MODE_COLOR };
    }

    /// Hardware reset and initialisation (exit from deep sleep).
    ///
    /// The framebuffers, update mode, flip and gate scan order are kept; other
    /// settings return to the initialisation values.
    pub fn wake(&mut self) -> Result<(), Error<B::Error>> {
        self.inner.wake_internal()
    }

    /// Enter deep sleep (`0x10 0x03`; the controller RAM is lost, the framebuffers are not).
    pub fn sleep(&mut self) -> Result<(), Error<B::Error>> {
        self.inner.deep_sleep()
    }

    /// Wait for BUSY to go low, `timeout_ms` milliseconds at most (`None`: no limit).
    ///
    /// # Errors
    ///
    /// [`Error::BusyTimeout`] if BUSY stays high longer than the limit.
    pub fn wait_busy(&mut self, timeout_ms: Option<u32>) -> Result<(), Error<B::Error>> {
        self.inner.wait_ready(timeout_ms)
    }

    // ---- settings -----------------------------------------------------------------------

    /// Mirror the picture; takes effect with the next `show`. The framebuffer is unchanged.
    pub fn set_flip(&mut self, horizontal: bool, vertical: bool) -> Result<(), Error<B::Error>> {
        let d = &mut self.inner;
        d.flip_h = horizontal;
        d.flip_v = vertical;
        d.write_data_entry()?;
        d.set_window(0, d.row_bytes() - 1, 0, d.height - 1)?;
        d.set_counters(0, 0)
    }

    /// Gate scan order (driver output control B[2:0]; TB is always 0): `gd` first
    /// output gate line, `sm` interlaced order.
    pub fn set_gate_scan(&mut self, gd: bool, sm: bool) -> Result<(), Error<B::Error>> {
        self.inner.gate_scan = ((gd as u8) << 2) | ((sm as u8) << 1);
        self.inner.write_driver_output()
    }

    /// Gate driving voltage VGH, 12.0..=20.0 V in 0.5 V steps (clamped).
    pub fn set_gate_voltage(&mut self, volts: f32) -> Result<(), Error<B::Error>> {
        let code = 0x07 + nearest((volts.clamp(12.0, 20.0) - 12.0) / 0.5);
        self.inner.command(CMD_GATE_VOLTAGE, &[code])
    }

    /// Source driving voltages.
    ///
    /// `vsh1`: 9.0..=17.0 V in 0.2 V steps (clamped); `vsh2`: 2.4..=17.0 V (0.1 V
    /// steps up to 8.8 V, 0.2 V from 9.0 V); `vsl`: -9.0..=-17.0 V in 0.5 V steps (clamped).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidVoltage`] if `vsh1` is lower than `vsh2`.
    pub fn set_source_voltage(&mut self, vsh1: f32, vsh2: f32, vsl: f32) -> Result<(), Error<B::Error>> {
        if vsh1 < vsh2 {
            return Err(Error::InvalidVoltage);
        }
        let vsl_code = 0x1A + 2 * nearest((-9.0 - vsl.clamp(-17.0, -9.0)) / 0.5);
        let vsh1_code = 0x23 + nearest((vsh1.clamp(9.0, 17.0) - 9.0) / 0.2);
        self.inner.command(CMD_SOURCE_VOLTAGE, &[vsh1_code, vsh_code(vsh2), vsl_code])
    }

    /// VCOM voltage, -0.2..=-4.0 V in 0.1 V steps (clamped).
    pub fn set_vcom(&mut self, volts: f32) -> Result<(), Error<B::Error>> {
        let code = 0x08 + 4 * nearest((-0.2 - volts.clamp(-4.0, -0.2)) / 0.1);
        self.inner.command(CMD_VCOM, &[code])
    }

    /// Border waveform control (command `0x3C`, `0x05` after initialisation).
    pub fn set_border(&mut self, value: u8) -> Result<(), Error<B::Error>> {
        self.inner.command(CMD_BORDER, &[value])
    }

    /// Booster soft start (command `0x0C`, five bytes; `0xAE 0xC7 0xC3 0xC0 0x40` after initialisation).
    pub fn set_soft_start(&mut self, a: u8, b: u8, c: u8, d: u8, e: u8) -> Result<(), Error<B::Error>> {
        self.inner.command(CMD_SOFT_START, &[a, b, c, d, e])
    }

    /// Select the on-chip (`true`) or an external I2C temperature sensor.
    pub fn set_temperature_sensor(&mut self, internal: bool) -> Result<(), Error<B::Error>> {
        self.inner.command(CMD_TEMP_SENSOR, &[if internal { 0x80 } else { 0x48 }])
    }

    /// Write the temperature register (12 bit, 1/16 °C), -128.0..=127.9375 °C (clamped).
    pub fn write_temperature(&mut self, celsius: f32) -> Result<(), Error<B::Error>> {
        let raw = (celsius.clamp(-128.0, 127.9375) * 16.0 + 2048.5) as i32 - 2048;
        let value = (raw & 0xFFF) as u16;
        self.inner.command(CMD_WRITE_TEMP, &[(value >> 4) as u8, ((value & 0x0F) << 4) as u8])
    }

    /// Load a user waveform: 105 bytes, or 110 where the last five set VGH, VSH1,
    /// VSH2, VSL and VCOM.
    ///
    /// Subsequent updates use the display-only sequence (`0xC7` / `0xCF`), which
    /// keeps it; `wake` returns to the OTP waveform.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidLut`] for any other length.
    pub fn write_lut(&mut self, lut: &[u8]) -> Result<(), Error<B::Error>> {
        if lut.len() != 105 && lut.len() != 110 {
            return Err(Error::InvalidLut);
        }
        self.inner.command(CMD_LUT, &lut[..105])?;
        if lut.len() == 110 {
            self.inner.command(CMD_GATE_VOLTAGE, &lut[105..106])?;
            self.inner.command(CMD_SOURCE_VOLTAGE, &lut[106..109])?;
            self.inner.command(CMD_VCOM, &lut[109..110])?;
        }
        self.inner.user_lut = true;
        Ok(())
    }

    /// Send a raw command and parameters (escape hatch); no BUSY wait.
    pub fn send_command(&mut self, command: u8, data: &[u8]) -> Result<(), Error<B::Error>> {
        self.inner.command(command, data)
    }
}

// round half up for the non-negative voltage step counts
fn nearest(value: f32) -> u8 {
    (value + 0.5) as u8
}

fn vsh_code(volts: f32) -> u8 {
    let v = volts.clamp(2.4, 17.0);
    if v < 8.9 {
        0x8E + nearest((v.min(8.8) - 2.4) / 0.1)
    } else {
        0x23 + nearest((v.max(9.0) - 9.0) / 0.2)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[derive(Default)]
    struct MockBus {
        // commands with their parameters; data streamed afterwards is appended
        commands: Vec<(u8, Vec<u8>)>,
        waits: Vec<(bool, Option<u32>)>,
        delays: Vec<u32>,
        resets: usize,
        busy_stuck: bool,
        unheld: usize,
    }

    impl DisplayBus for MockBus {
        type Error = ();
        fn reset(&mut self) -> Result<(), ()> {
            self.resets += 1;
            Ok(())
        }
        fn delay_ms(&mut self, ms: u32) -> Result<(), ()> {
            self.delays.push(ms);
            Ok(())
        }
        fn wait_busy(&mut self, active_high: bool, timeout: Option<u32>) -> Result<bool, ()> {
            self.waits.push((active_high, timeout));
            Ok(!self.busy_stuck)
        }
        fn send_command(&mut self, cmd: u8, data: &[u8]) -> Result<(), ()> {
            self.unheld += 1;
            self.commands.push((cmd, data.to_vec()));
            Ok(())
        }
        fn send_command_hold_cs(&mut self, cmd: u8, data: &[u8]) -> Result<(), ()> {
            self.commands.push((cmd, data.to_vec()));
            Ok(())
        }
        fn send_data(&mut self, data: &[u8]) -> Result<(), ()> {
            self.commands.last_mut().unwrap().1.extend_from_slice(data);
            Ok(())
        }
        fn read_data(&mut self, _buf: &mut [u8]) -> Result<(), ()> {
            Err(())
        }
    }

    fn trace(commands: &[(u8, Vec<u8>)]) -> String {
        let one = |(c, d): &(u8, Vec<u8>)| {
            format!("{:02X}:{}", c, d.iter().map(|b| format!("{:02X}", b)).collect::<String>())
        };
        commands.iter().map(one).collect::<Vec<_>>().join(" ")
    }

    fn since(d: &mut Ssd1677Full<'_, MockBus>, f: impl FnOnce(&mut Ssd1677Full<'_, MockBus>)) -> String {
        let n = d.inner.bus.commands.len();
        f(d);
        trace(&d.inner.bus.commands[n..])
    }

    fn full<'a>(bw: &'a mut [u8], red: &'a mut [u8], w: u16, h: u16) -> Ssd1677Full<'a, MockBus> {
        Ssd1677Full::new(MockBus::default(), bw, Some(red), w, h, Some(60000)).unwrap()
    }

    #[test]
    fn init_sequence_default_size() {
        let mut bw = vec![0u8; 48000];
        let d = Ssd1677Minimal::new(MockBus::default(), &mut bw, None, 800, 480, Some(60000)).unwrap();
        let bus = d.release();
        assert_eq!(
            trace(&bus.commands),
            "12: 01:DF0100 11:03 44:00001F03 45:0000DF01 3C:05 18:80 0C:AEC7C3C040 4E:0000 4F:0000"
        );
        assert_eq!((bus.resets, bus.unheld), (1, 0));
        assert_eq!(bus.delays, vec![10, 10]);
        assert_eq!(bus.waits, vec![(true, Some(60000)); 3]);
    }

    #[test]
    fn invalid_sizes_and_timeout_are_rejected() {
        let mut bw = vec![0u8; 8000];
        for (w, h) in [(122u16, 480u16), (968, 480), (800, 681), (800, 0)] {
            assert!(matches!(
                Ssd1677Minimal::new(MockBus::default(), &mut bw, None, w, h, None),
                Err(Error::InvalidSize)
            ));
        }
        let mut small = vec![0u8; 10];
        assert!(matches!(
            Ssd1677Minimal::new(MockBus::default(), &mut small, None, 200, 200, None),
            Err(Error::InvalidSize)
        ));
        let stuck = MockBus { busy_stuck: true, ..MockBus::default() };
        assert!(matches!(
            Ssd1677Minimal::new(stuck, &mut bw, None, 200, 200, Some(5)),
            Err(Error::BusyTimeout)
        ));
    }

    #[test]
    fn show_writes_planes_and_updates() {
        let (mut bw, mut red) = (vec![0u8; 4], vec![0u8; 4]);
        let mut d = full(&mut bw, &mut red, 16, 2);
        assert_eq!(d.get_pixel(0, 0), WHITE);
        d.set_pixel(0, 0, BLACK);
        d.set_pixel(9, 1, RED);
        d.set_pixel(16, 0, BLACK);
        d.set_pixel(0, -1, BLACK);
        assert_eq!((d.get_pixel(0, 0), d.get_pixel(9, 1)), (BLACK, RED));
        assert_eq!(
            since(&mut d, |d| d.show().unwrap()),
            "4E:0000 4F:0000 24:7FFFFFBF 4E:0000 4F:0000 26:00000040 22:F7 20:"
        );
        d.set_update_mode(MODE_BW);
        assert_eq!(since(&mut d, |d| d.refresh().unwrap()), "22:FF 20:");
    }

    #[test]
    fn missing_red_plane_sends_zeros_and_draws_black() {
        let mut bw = vec![0u8; 100];
        let mut d = Ssd1677Full::new(MockBus::default(), &mut bw, None, 200, 4, None).unwrap();
        d.set_pixel(0, 0, RED);
        assert_eq!(d.get_pixel(0, 0), BLACK);
        let out = since(&mut d, |d| d.show().unwrap());
        assert!(out.contains(&format!("26:{} ", "00".repeat(100))));
    }

    #[test]
    fn show_region_uses_a_byte_aligned_window() {
        let (mut bw, mut red) = (vec![0u8; 16], vec![0u8; 16]);
        let mut d = full(&mut bw, &mut red, 32, 4);
        d.set_pixel(8, 1, BLACK);
        assert_eq!(
            since(&mut d, |d| d.show_region(9, 1, 3, 2).unwrap()),
            "44:08000F00 45:01000200 4E:0800 4F:0100 24:7FFF 4E:0800 4F:0100 26:0000 44:00001F00 45:00000300 22:F7 20:"
        );
        assert!(matches!(d.show_region(0, 0, 0, 1), Err(Error::InvalidWindow)));
        assert!(matches!(d.show_region(32, 0, 8, 1), Err(Error::InvalidWindow)));
    }

    #[test]
    fn flip_mirrors_addresses_and_bits() {
        let (mut bw, mut red) = (vec![0u8; 4], vec![0u8; 4]);
        let mut d = full(&mut bw, &mut red, 16, 2);
        assert_eq!(
            since(&mut d, |d| d.set_flip(true, true).unwrap()),
            "11:00 44:0F000000 45:01000000 4E:0F00 4F:0100"
        );
        d.set_pixel(0, 0, BLACK);
        assert!(since(&mut d, |d| d.show().unwrap()).contains("24:FEFFFFFF"));
        assert_eq!(d.get_pixel(0, 0), BLACK);
    }

    #[test]
    fn sleep_and_wake() {
        let (mut bw, mut red) = (vec![0u8; 4], vec![0u8; 4]);
        let mut d = full(&mut bw, &mut red, 16, 2);
        assert_eq!(since(&mut d, |d| d.sleep().unwrap()), "10:03");
        d.show().unwrap();
        assert_eq!(d.inner.bus.resets, 2);
        d.wake().unwrap();
        assert_eq!(d.inner.bus.resets, 3);
    }

    #[test]
    fn settings_encode_registers() {
        let (mut bw, mut red) = (vec![0u8; 4], vec![0u8; 4]);
        let mut d = full(&mut bw, &mut red, 16, 2);
        assert_eq!(since(&mut d, |d| d.set_gate_scan(true, false).unwrap()), "01:010004");
        assert_eq!(since(&mut d, |d| d.set_gate_voltage(20.0).unwrap()), "03:17");
        assert_eq!(since(&mut d, |d| d.set_gate_voltage(12.0).unwrap()), "03:07");
        assert_eq!(since(&mut d, |d| d.set_gate_voltage(16.0).unwrap()), "03:0F");
        assert_eq!(since(&mut d, |d| d.set_source_voltage(15.0, 5.0, -15.0).unwrap()), "04:41A832");
        assert_eq!(since(&mut d, |d| d.set_source_voltage(17.0, 2.4, -17.0).unwrap()), "04:4B8E3A");
        assert_eq!(since(&mut d, |d| d.set_source_voltage(9.0, 8.8, -9.0).unwrap()), "04:23CE1A");
        assert_eq!(since(&mut d, |d| d.set_source_voltage(15.0, 9.0, -9.0).unwrap()), "04:41231A");
        assert_eq!(since(&mut d, |d| d.set_source_voltage(10.0, 8.95, -9.0).unwrap()), "04:28231A");
        assert_eq!(since(&mut d, |d| d.set_source_voltage(20.0, 5.0, -5.0).unwrap()), "04:4BA81A");
        assert!(matches!(d.set_source_voltage(5.0, 6.0, -15.0), Err(Error::InvalidVoltage)));
        assert_eq!(since(&mut d, |d| d.set_vcom(-0.2).unwrap()), "2C:08");
        assert_eq!(since(&mut d, |d| d.set_vcom(-3.0).unwrap()), "2C:78");
        assert_eq!(since(&mut d, |d| d.set_vcom(-4.0).unwrap()), "2C:A0");
        assert_eq!(since(&mut d, |d| d.set_vcom(-9.0).unwrap()), "2C:A0");
        assert_eq!(since(&mut d, |d| d.set_border(0xC0).unwrap()), "3C:C0");
        assert_eq!(since(&mut d, |d| d.set_soft_start(1, 2, 3, 4, 5).unwrap()), "0C:0102030405");
        assert_eq!(since(&mut d, |d| d.set_temperature_sensor(false).unwrap()), "18:48");
        assert_eq!(since(&mut d, |d| d.write_temperature(25.0).unwrap()), "1A:1900");
        assert_eq!(since(&mut d, |d| d.write_temperature(-25.0).unwrap()), "1A:E700");
        assert_eq!(since(&mut d, |d| d.write_temperature(0.5).unwrap()), "1A:0080");
        assert_eq!(since(&mut d, |d| d.send_command(0x7F, &[]).unwrap()), "7F:");
    }

    #[test]
    fn user_lut_selects_display_only_updates() {
        let (mut bw, mut red) = (vec![0u8; 4], vec![0u8; 4]);
        let mut d = full(&mut bw, &mut red, 16, 2);
        let mut lut = [0u8; 110];
        lut[105..].copy_from_slice(&[0x17, 0x41, 0xA8, 0x32, 0x36]);
        assert!(matches!(d.write_lut(&lut[..100]), Err(Error::InvalidLut)));
        assert_eq!(since(&mut d, |d| d.write_lut(&lut[..105]).unwrap()), format!("32:{}", "00".repeat(105)));
        assert_eq!(since(&mut d, |d| d.refresh().unwrap()), "22:C7 20:");
        assert!(since(&mut d, |d| d.write_lut(&lut).unwrap()).ends_with(" 03:17 04:41A832 2C:36"));
        d.set_update_mode(MODE_BW);
        assert_eq!(since(&mut d, |d| d.refresh().unwrap()), "22:CF 20:");
        d.wake().unwrap();
        assert_eq!(since(&mut d, |d| d.refresh().unwrap()), "22:FF 20:");
    }

    #[test]
    fn drawing_and_busy_timeout() {
        let (mut bw, mut red) = (vec![0u8; 16], vec![0u8; 16]);
        let mut d = full(&mut bw, &mut red, 16, 8);
        d.clear(RED);
        assert_eq!(d.get_pixel(5, 5), RED);
        d.clear(WHITE);
        d.draw_line(0, 0, 7, 7, BLACK);
        assert_eq!((d.get_pixel(3, 3), d.get_pixel(3, 4)), (BLACK, WHITE));
        d.clear(WHITE);
        d.draw_rect(1, 1, 4, 4, BLACK, false);
        assert_eq!((d.get_pixel(1, 1), d.get_pixel(2, 2)), (BLACK, WHITE));
        d.draw_rect(1, 1, 4, 4, RED, true);
        assert_eq!(d.get_pixel(2, 2), RED);
        d.clear(WHITE);
        d.blit(8, 0, &[0xA0], 4, 1, BLACK);
        assert_eq!((d.get_pixel(8, 0), d.get_pixel(9, 0), d.get_pixel(10, 0)), (BLACK, WHITE, BLACK));
        d.inner.bus.busy_stuck = true;
        assert!(matches!(d.wait_busy(Some(5)), Err(Error::BusyTimeout)));
        assert!(matches!(d.show(), Err(Error::BusyTimeout)));
        d.inner.bus.busy_stuck = false;
        d.show().unwrap();
    }
}
