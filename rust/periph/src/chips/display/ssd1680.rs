//! SSD1680 — black/white/red e-paper controller, up to 176 x 296 pixels.
//!
//! The driver keeps the picture in caller-supplied framebuffers (no heap:
//! `width / 8 * height` bytes each, 6 512 bytes at 176 x 296) and sends it on
//! [`Ssd1680Minimal::show`], which writes both RAM planes and runs a full update
//! (`0x22` + `0x20`) with the OTP waveform. `show` blocks for the whole refresh
//! (several seconds, about 15 s for three-colour panels).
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
pub const MAX_WIDTH: u16 = 176;
/// Largest panel height in pixels (gate outputs).
pub const MAX_HEIGHT: u16 = 296;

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
const CMD_UPDATE_CTRL1: u8 = 0x21;
const CMD_UPDATE_CTRL2: u8 = 0x22;
const CMD_RAM_BW: u8 = 0x24;
const CMD_RAM_RED: u8 = 0x26;
const CMD_VCOM: u8 = 0x2C;
const CMD_LUT: u8 = 0x32;
const CMD_BORDER: u8 = 0x3C;
const CMD_END_OPTION: u8 = 0x3F;
const CMD_RAM_X: u8 = 0x44;
const CMD_RAM_Y: u8 = 0x45;
const CMD_COUNTER_X: u8 = 0x4E;
const CMD_COUNTER_Y: u8 = 0x4F;

/// Error type of the SSD1680 driver.
#[derive(Debug)]
pub enum Error<E> {
    /// The display connection reported an error.
    Bus(E),
    /// BUSY did not go low within the timeout.
    BusyTimeout,
    /// Width/height out of range (width a multiple of 8, 8..=176; height 1..=296),
    /// or a framebuffer is smaller than `buffer_size(width, height)`.
    InvalidSize,
    /// The requested window is empty or lies outside the panel.
    InvalidWindow,
    /// VSH1 is lower than VSH2.
    InvalidVoltage,
    /// The waveform table is not 153 or 159 bytes long.
    InvalidLut,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

/// SSD1680 black/white/red e-paper controller — minimal interface.
///
/// See the [module documentation](self) for the update sequence and buffer
/// ownership. `B` is the display connection ([`DisplayBus`]).
pub struct Ssd1680Minimal<'a, B: DisplayBus> {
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

impl<'a, B: DisplayBus> Ssd1680Minimal<'a, B> {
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
    /// * `width`  – Pixels per row, a multiple of 8, 8..=176.
    /// * `height` – Rows, 1..=296 (264 for the 2.7inch e-Paper (B) V2).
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

    /// Enter deep sleep mode 1 (RAM retained).
    ///
    /// Only a hardware reset restores communication; `show` and
    /// [`Ssd1680Full::wake`] do that. The panel keeps its image.
    pub fn sleep(&mut self) -> Result<(), Error<B::Error>> {
        self.deep_sleep(0x01)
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
        self.command(CMD_SOFT_START, &[0x8B, 0x9C, 0x96, 0x0F])?;
        self.set_counters(0, 0)?;
        self.wait_ready(self.timeout_ms)
    }

    fn wake_internal(&mut self) -> Result<(), Error<B::Error>> {
        self.asleep = false;
        self.user_lut = false; // the waveform registers do not survive the reset
        self.init_sequence()
    }

    fn deep_sleep(&mut self, mode: u8) -> Result<(), Error<B::Error>> {
        // BUSY stays high until the next hardware reset, so there is no wait here
        self.command(CMD_DEEP_SLEEP, &[mode])?;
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

    fn ram_x(&self, column_byte: usize) -> u8 {
        if self.flip_h {
            (self.row_bytes() - 1 - column_byte) as u8
        } else {
            column_byte as u8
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
        let x = [self.ram_x(bx0), self.ram_x(bx1)];
        let (ys, ye) = (self.ram_y(y0), self.ram_y(y1));
        let y = [(ys & 0xFF) as u8, (ys >> 8) as u8, (ye & 0xFF) as u8, (ye >> 8) as u8];
        self.command(CMD_RAM_X, &x)?;
        self.command(CMD_RAM_Y, &y)
    }

    fn set_counters(&mut self, column_byte: usize, row: u16) -> Result<(), Error<B::Error>> {
        let x = [self.ram_x(column_byte)];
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
