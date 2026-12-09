//! SSD1675A / IL3897 — black/white/red e-paper controller, up to 160 x 296 pixels.
//!
//! The driver keeps the picture in caller-supplied framebuffers (no heap:
//! `ceil(width / 8) * height` bytes each, 5 920 bytes at 160 x 296) and sends it
//! on [`Ssd1675aMinimal::show`], which writes both RAM planes, loads the OTP
//! waveform for 25 °C (the chip has no temperature sensor of its own) and runs a
//! full display update. `show` blocks for the whole refresh (several seconds).
//! The SSD1675B is not supported: it uses a different waveform format.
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
//! Colours: [`BLACK`], [`WHITE`], [`RED`].

use crate::connection::display::DisplayBus;

/// Colour: black.
pub const BLACK: u8 = 0;
/// Colour: white.
pub const WHITE: u8 = 1;
/// Colour: red.
pub const RED: u8 = 2;

/// Largest panel width in pixels (source outputs).
pub const MAX_WIDTH: u16 = 160;
/// Largest panel height in pixels (gate outputs).
pub const MAX_HEIGHT: u16 = 296;

const CMD_DRIVER_OUTPUT: u8 = 0x01;
const CMD_GATE_VOLTAGE: u8 = 0x03;
const CMD_SOURCE_VOLTAGE: u8 = 0x04;
const CMD_SOFT_START: u8 = 0x0C;
const CMD_GATE_START: u8 = 0x0F;
const CMD_DEEP_SLEEP: u8 = 0x10;
const CMD_DATA_ENTRY: u8 = 0x11;
const CMD_SW_RESET: u8 = 0x12;
const CMD_WRITE_TEMP: u8 = 0x1A;
const CMD_ACTIVATE: u8 = 0x20;
const CMD_UPDATE_CTRL1: u8 = 0x21;
const CMD_UPDATE_CTRL2: u8 = 0x22;
const CMD_RAM_BW: u8 = 0x24;
const CMD_RAM_RED: u8 = 0x26;
const CMD_VCOM: u8 = 0x2C;
const CMD_LUT: u8 = 0x32;
const CMD_DUMMY_LINE: u8 = 0x3A;
const CMD_GATE_WIDTH: u8 = 0x3B;
const CMD_BORDER: u8 = 0x3C;
const CMD_RAM_X: u8 = 0x44;
const CMD_RAM_Y: u8 = 0x45;
const CMD_COUNTER_X: u8 = 0x4E;
const CMD_COUNTER_Y: u8 = 0x4F;
const CMD_ANALOG_BLOCK: u8 = 0x74;
const CMD_DIGITAL_BLOCK: u8 = 0x7E;

// VCOM register codes for -0.2 V (index 0) to -3.0 V (index 28) in 0.1 V steps
const VCOM_CODES: [u8; 29] = [
    0x08, 0x0B, 0x10, 0x14, 0x17, 0x1B, 0x20, 0x24, 0x28, 0x2C, 0x2F, 0x34, 0x37, 0x3C, 0x40, 0x44,
    0x48, 0x4B, 0x50, 0x54, 0x58, 0x5B, 0x5F, 0x64, 0x68, 0x6C, 0x6F, 0x73, 0x78,
];
/// Error type of the SSD1675A driver.
#[derive(Debug)]
pub enum Error<E> {
    /// The display connection reported an error.
    Bus(E),
    /// BUSY did not go low within the timeout.
    BusyTimeout,
    /// Width/height out of range (width 1..=160; height 16..=296),
    /// or a framebuffer is smaller than `buffer_size(width, height)`.
    InvalidSize,
    /// The requested window is empty or lies outside the panel.
    InvalidWindow,
    /// The waveform table is not 70 or 76 bytes long.
    InvalidLut,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

/// SSD1675A / IL3897 black/white/red e-paper controller — minimal interface.
///
/// See the [module documentation](self) for the update sequence and buffer
/// ownership. `B` is the display connection ([`DisplayBus`]).
pub struct Ssd1675aMinimal<'a, B: DisplayBus> {
    bus: B,
    bw: &'a mut [u8],
    red: Option<&'a mut [u8]>,
    width: u16,
    height: u16,
    timeout_ms: Option<u32>,
    /// User waveform (70 or 76 bytes) and its length, 0 = use the OTP waveform.
    lut: [u8; 76],
    lut_len: usize,
    external: bool,
    temperature: f32,
    gate_start: u16,
    flip_h: bool,
    flip_v: bool,
    gate_scan: u8,
    asleep: bool,
}

impl<'a, B: DisplayBus> Ssd1675aMinimal<'a, B> {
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
    /// * `width`  – Pixels per row, 1..=160 (the row stride is `ceil(width / 8)`).
    /// * `height` – Rows, 16..=296.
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
        if width < 1 || width > MAX_WIDTH || height < 16 || height > MAX_HEIGHT {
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
            lut: [0; 76],
            lut_len: 0,
            external: false,
            temperature: 25.0,
            gate_start: 0,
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
        let index = y as usize * self.row_bytes() + (x as usize >> 3);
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
    /// Blocks until BUSY is low again. The red plane is always written (zeros
    /// without a red buffer). A sleeping controller is woken (hardware reset +
    /// initialisation) first.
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
    /// [`Ssd1675aFull::wake`] do that. The panel keeps its image.
    pub fn sleep(&mut self) -> Result<(), Error<B::Error>> {
        self.deep_sleep(0x01)
    }

    // ---- internals ---------------------------------------------------------------------

    fn row_bytes(&self) -> usize {
        (self.width as usize + 7) / 8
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
        self.command(CMD_ANALOG_BLOCK, &[0x54])?;
        self.command(CMD_DIGITAL_BLOCK, &[0x3B])?;
        self.write_driver_output()?;
        self.command(CMD_DUMMY_LINE, &[0x30])?;
        self.command(CMD_GATE_WIDTH, &[0x0A])?;
        self.command(CMD_BORDER, &[0x05])?;
        self.write_data_entry()?;
        self.set_window(0, self.row_bytes() - 1, 0, self.height - 1)?;
        self.set_counters(0, 0)?;
        if self.lut_len != 0 {
            self.send_lut()?;
        }
        self.wait_ready(self.timeout_ms)
    }

    fn wake_internal(&mut self) -> Result<(), Error<B::Error>> {
        self.asleep = false;
        // a user waveform is sent again: the waveform registers do not survive the reset
        self.init_sequence()
    }

    /// 70 bytes to `0x32`; with 76 the trailing six set VGH, VSH1/VSH2/VSL, dummy
    /// line period and gate line width.
    fn send_lut(&mut self) -> Result<(), Error<B::Error>> {
        let lut = self.lut;
        self.command(CMD_LUT, &lut[..70])?;
        if self.lut_len == 76 {
            self.command(CMD_GATE_VOLTAGE, &lut[70..71])?;
            self.command(CMD_SOURCE_VOLTAGE, &lut[71..74])?;
            self.command(CMD_DUMMY_LINE, &lut[74..75])?;
            self.command(CMD_GATE_WIDTH, &lut[75..76])?;
        }
        Ok(())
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
        self.command(CMD_DRIVER_OUTPUT, &data)?;
        if self.gate_start != 0 {
            let start = [(self.gate_start & 0xFF) as u8, (self.gate_start >> 8) as u8];
            self.command(CMD_GATE_START, &start)?;
        }
        Ok(())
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
        if self.lut_len == 0 {
            // the OTP waveform is selected by the temperature register (the chip has no
            // sensor of its own); 0xC7 alone does not load a waveform
            if self.external {
                self.command(CMD_UPDATE_CTRL2, &[0xB0])?;
            } else {
                let raw = (self.temperature * 16.0 + 2048.5) as i32 - 2048;
                let value = (raw & 0xFFF) as u16;
                self.command(CMD_WRITE_TEMP, &[(value >> 4) as u8, ((value & 0x0F) << 4) as u8])?;
                self.command(CMD_UPDATE_CTRL2, &[0x90])?;
            }
            self.command(CMD_ACTIVATE, &[])?;
            self.wait_ready(self.timeout_ms)?;
        }
        self.command(CMD_UPDATE_CTRL2, &[0xC7])?;
        self.command(CMD_ACTIVATE, &[])?;
        self.wait_ready(self.timeout_ms)
    }
}

/// SSD1675A / IL3897 black/white/red e-paper controller — full interface.
///
/// Extends [`Ssd1675aMinimal`] (reachable through `Deref`) with drawing helpers,
/// RAM-window updates, temperature (host value or external I2C sensor), mirroring
/// and gate scan order, gate/source/VCOM voltages, frame timing, border, soft
/// start, a user waveform and a raw command.
pub struct Ssd1675aFull<'a, B: DisplayBus> {
    inner: Ssd1675aMinimal<'a, B>,
}

impl<'a, B: DisplayBus> core::ops::Deref for Ssd1675aFull<'a, B> {
    type Target = Ssd1675aMinimal<'a, B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<'a, B: DisplayBus> core::ops::DerefMut for Ssd1675aFull<'a, B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<'a, B: DisplayBus> Ssd1675aFull<'a, B> {
    /// Create the driver and run the initialisation sequence; see
    /// [`Ssd1675aMinimal::new`] for the arguments.
    pub fn new(
        bus: B,
        bw: &'a mut [u8],
        red: Option<&'a mut [u8]>,
        width: u16,
        height: u16,
        busy_timeout_ms: Option<u32>,
    ) -> Result<Self, Error<B::Error>> {
        Ok(Self {
            inner: Ssd1675aMinimal::new(bus, bw, red, width, height, busy_timeout_ms)?,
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
        let index = y as usize * d.row_bytes() + (x as usize >> 3);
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

    /// Set the temperature that selects the OTP waveform, -128.0..=127.9375 °C
    /// (clamped, default 25.0).
    ///
    /// The chip has no temperature sensor: the value is written to the temperature
    /// register (`0x1A`) before every OTP-waveform update. Nothing is sent now.
    pub fn set_temperature(&mut self, celsius: f32) {
        self.inner.temperature = celsius.clamp(-128.0, 127.9375);
    }

    /// Load the temperature from an I2C sensor on TSCL/TSDA (`true`: update
    /// sequence `0xB0` instead of the temperature register).
    pub fn use_external_sensor(&mut self, enabled: bool) {
        self.inner.external = enabled;
    }

    /// Hardware reset and initialisation (exit from deep sleep).
    ///
    /// The framebuffers, temperature, flip, gate scan and a user waveform are kept
    /// (the waveform is sent again); other settings return to the initialisation values.
    pub fn wake(&mut self) -> Result<(), Error<B::Error>> {
        self.inner.wake_internal()
    }

    /// Enter deep sleep: `retain_ram` selects mode 1 (RAM retained), otherwise mode 2.
    pub fn sleep(&mut self, retain_ram: bool) -> Result<(), Error<B::Error>> {
        self.inner.deep_sleep(if retain_ram { 0x01 } else { 0x03 })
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

    /// Gate scan order and direction (driver output control B[2:0]): `gd` first
    /// output gate line, `sm` interlaced order, `tb` scan from the last gate line;
    /// `start` is the first scanned gate line (command `0x0F`).
    pub fn set_gate_scan(&mut self, gd: bool, sm: bool, tb: bool, start: u16) -> Result<(), Error<B::Error>> {
        self.inner.gate_scan = ((gd as u8) << 2) | ((sm as u8) << 1) | tb as u8;
        self.inner.gate_start = start.min(self.inner.height - 1);
        self.inner.write_driver_output()?;
        if self.inner.gate_start == 0 {
            self.inner.command(CMD_GATE_START, &[0, 0])?;
        }
        Ok(())
    }

    /// Gate driving voltage VGH, 10.0..=21.0 V in 0.5 V steps (clamped).
    pub fn set_gate_voltage(&mut self, volts: f32) -> Result<(), Error<B::Error>> {
        let code = 3 + nearest((volts.clamp(10.0, 21.0) - 10.0) / 0.5);
        self.inner.command(CMD_GATE_VOLTAGE, &[code])
    }

    /// Source driving voltages.
    ///
    /// `vsh1` and `vsh2`: 2.4..=18.0 V (0.1 V steps up to 8.8 V, 0.2 V from 9.0 V);
    /// `vsl`: -9.0..=-18.0 V in 0.5 V steps (clamped).
    pub fn set_source_voltage(&mut self, vsh1: f32, vsh2: f32, vsl: f32) -> Result<(), Error<B::Error>> {
        let vsl_code = 0x1A + 2 * nearest((-9.0 - vsl.clamp(-18.0, -9.0)) / 0.5);
        self.inner.command(CMD_SOURCE_VOLTAGE, &[vsh_code(vsh1), vsh_code(vsh2), vsl_code])
    }

    /// VCOM voltage, -0.2..=-3.0 V; the nearest entry of the datasheet table is used.
    pub fn set_vcom(&mut self, volts: f32) -> Result<(), Error<B::Error>> {
        let index = nearest((-0.2 - volts.clamp(-3.0, -0.2)) / 0.1) as usize;
        self.inner.command(CMD_VCOM, &[VCOM_CODES[index]])
    }

    /// Frame rate: dummy line period (`0x3A`, 0..=127, default 48) and gate line
    /// width (`0x3B`, 0..=15, default 10; 50 Hz at 296 lines).
    pub fn set_frame_timing(&mut self, dummy_lines: u8, gate_width: u8) -> Result<(), Error<B::Error>> {
        self.inner.command(CMD_DUMMY_LINE, &[dummy_lines & 0x7F])?;
        self.inner.command(CMD_GATE_WIDTH, &[gate_width & 0x0F])
    }

    /// Border waveform control (command `0x3C`, `0x05` after initialisation).
    pub fn set_border(&mut self, value: u8) -> Result<(), Error<B::Error>> {
        self.inner.command(CMD_BORDER, &[value])
    }

    /// Booster soft start (command `0x0C`): phase 1..3 settings and durations.
    pub fn set_soft_start(&mut self, a: u8, b: u8, c: u8, d: u8) -> Result<(), Error<B::Error>> {
        self.inner.command(CMD_SOFT_START, &[a, b, c, d])
    }

    /// Load a user waveform: 70 bytes (waveform setting bytes 0..69, command
    /// `0x32`), or 76 where the last six set VGH (`0x03`), VSH1, VSH2 and VSL
    /// (`0x04`), the dummy line period (`0x3A`) and the gate line width (`0x3B`).
    ///
    /// Subsequent updates skip the OTP waveform load and run the display sequence
    /// only; [`use_otp_waveform`](Self::use_otp_waveform) returns to the OTP
    /// waveform. The waveform is sent again after `wake`.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidLut`] for any other length.
    pub fn write_lut(&mut self, lut: &[u8]) -> Result<(), Error<B::Error>> {
        if lut.len() != 70 && lut.len() != 76 {
            return Err(Error::InvalidLut);
        }
        self.inner.lut = [0; 76];
        self.inner.lut[..lut.len()].copy_from_slice(lut);
        self.inner.lut_len = lut.len();
        self.inner.send_lut()
    }

    /// Return to the OTP waveform selected by the temperature.
    pub fn use_otp_waveform(&mut self) {
        self.inner.lut_len = 0;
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
    let v = volts.clamp(2.4, 18.0);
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

    fn since(d: &mut Ssd1675aFull<'_, MockBus>, f: impl FnOnce(&mut Ssd1675aFull<'_, MockBus>)) -> String {
        let n = d.inner.bus.commands.len();
        f(d);
        trace(&d.inner.bus.commands[n..])
    }

    fn full<'a>(bw: &'a mut [u8], red: &'a mut [u8], w: u16, h: u16) -> Ssd1675aFull<'a, MockBus> {
        Ssd1675aFull::new(MockBus::default(), bw, Some(red), w, h, Some(30000)).unwrap()
    }

    const OTP: &str = "1A:1900 22:90 20: 22:C7 20:";

    #[test]
    fn init_sequence_default_size() {
        let mut bw = vec![0u8; 5920];
        let d = Ssd1675aMinimal::new(MockBus::default(), &mut bw, None, 160, 296, Some(30000)).unwrap();
        let bus = d.release();
        assert_eq!(
            trace(&bus.commands),
            "12: 74:54 7E:3B 01:270100 3A:30 3B:0A 3C:05 11:03 44:0013 45:00002701 4E:00 4F:0000"
        );
        assert_eq!((bus.resets, bus.unheld), (1, 0));
        assert_eq!(bus.delays, vec![10]);
        assert_eq!(bus.waits, vec![(true, Some(30000)); 3]);
    }

    #[test]
    fn partial_byte_width_uses_ceiling_stride() {
        let mut bw = vec![0u8; 16 * 250];
        let d = Ssd1675aMinimal::new(MockBus::default(), &mut bw, None, 122, 250, None).unwrap();
        assert!(trace(&d.release().commands).contains("44:000F 45:0000F900"));
    }

    #[test]
    fn invalid_sizes_and_timeout_are_rejected() {
        let mut bw = vec![0u8; 8000];
        for (w, h) in [(0u16, 296u16), (161, 296), (160, 15), (160, 297)] {
            assert!(matches!(
                Ssd1675aMinimal::new(MockBus::default(), &mut bw, None, w, h, None),
                Err(Error::InvalidSize)
            ));
        }
        let mut small = vec![0u8; 10];
        assert!(matches!(
            Ssd1675aMinimal::new(MockBus::default(), &mut small, None, 160, 296, None),
            Err(Error::InvalidSize)
        ));
        let stuck = MockBus { busy_stuck: true, ..MockBus::default() };
        assert!(matches!(
            Ssd1675aMinimal::new(stuck, &mut bw, None, 160, 296, Some(5)),
            Err(Error::BusyTimeout)
        ));
    }

    #[test]
    fn show_writes_planes_and_updates() {
        let (mut bw, mut red) = (vec![0u8; 32], vec![0u8; 32]);
        let mut d = full(&mut bw, &mut red, 16, 16);
        assert_eq!(d.get_pixel(0, 0), WHITE);
        d.set_pixel(0, 0, BLACK);
        d.set_pixel(9, 1, RED);
        d.set_pixel(16, 0, BLACK);
        d.set_pixel(0, -1, BLACK);
        assert_eq!((d.get_pixel(0, 0), d.get_pixel(9, 1)), (BLACK, RED));
        assert_eq!(
            since(&mut d, |d| d.show().unwrap()),
            format!(
                "4E:00 4F:0000 24:7FFFFFBF{} 4E:00 4F:0000 26:00000040{} {}",
                "FF".repeat(28),
                "00".repeat(28),
                OTP
            )
        );
        assert_eq!(since(&mut d, |d| d.refresh().unwrap()), OTP);
    }

    #[test]
    fn missing_red_plane_sends_zeros_and_draws_black() {
        let mut bw = vec![0u8; 320];
        let mut d = Ssd1675aFull::new(MockBus::default(), &mut bw, None, 160, 16, None).unwrap();
        d.set_pixel(0, 0, RED);
        assert_eq!(d.get_pixel(0, 0), BLACK);
        let out = since(&mut d, |d| d.show().unwrap());
        assert!(out.contains(&format!("26:{} ", "00".repeat(320))));
    }

    #[test]
    fn show_region_uses_a_byte_aligned_window() {
        let (mut bw, mut red) = (vec![0u8; 64], vec![0u8; 64]);
        let mut d = full(&mut bw, &mut red, 32, 16);
        d.set_pixel(8, 1, BLACK);
        assert_eq!(
            since(&mut d, |d| d.show_region(9, 1, 3, 2).unwrap()),
            format!("44:0101 45:01000200 4E:01 4F:0100 24:7FFF 4E:01 4F:0100 26:0000 44:0003 45:00000F00 {}", OTP)
        );
        assert!(matches!(d.show_region(0, 0, 0, 1), Err(Error::InvalidWindow)));
        assert!(matches!(d.show_region(32, 0, 8, 1), Err(Error::InvalidWindow)));
    }

    #[test]
    fn flip_mirrors_addresses_and_bits() {
        let (mut bw, mut red) = (vec![0u8; 32], vec![0u8; 32]);
        let mut d = full(&mut bw, &mut red, 16, 16);
        assert_eq!(
            since(&mut d, |d| d.set_flip(true, true).unwrap()),
            "11:00 44:0100 45:0F000000 4E:01 4F:0F00"
        );
        d.set_pixel(0, 0, BLACK);
        assert!(since(&mut d, |d| d.show().unwrap()).contains(&format!("24:FE{}", "FF".repeat(31))));
        assert_eq!(d.get_pixel(0, 0), BLACK);
    }

    #[test]
    fn sleep_and_wake() {
        let (mut bw, mut red) = (vec![0u8; 32], vec![0u8; 32]);
        let mut d = full(&mut bw, &mut red, 16, 16);
        assert_eq!(since(&mut d, |d| d.sleep(true).unwrap()), "10:01");
        assert_eq!(since(&mut d, |d| d.sleep(false).unwrap()), "10:03");
        d.show().unwrap();
        assert_eq!(d.inner.bus.resets, 2);
        d.wake().unwrap();
        assert_eq!(d.inner.bus.resets, 3);
    }

    #[test]
    fn settings_encode_registers() {
        let (mut bw, mut red) = (vec![0u8; 32], vec![0u8; 32]);
        let mut d = full(&mut bw, &mut red, 16, 16);
        assert_eq!(since(&mut d, |d| d.set_gate_scan(true, false, true, 0).unwrap()), "01:0F0005 0F:0000");
        assert_eq!(since(&mut d, |d| d.set_gate_scan(false, false, false, 5).unwrap()), "01:0F0000 0F:0500");
        assert_eq!(since(&mut d, |d| d.set_gate_voltage(21.0).unwrap()), "03:19");
        assert_eq!(since(&mut d, |d| d.set_gate_voltage(10.0).unwrap()), "03:03");
        assert_eq!(since(&mut d, |d| d.set_gate_voltage(30.0).unwrap()), "03:19");
        assert_eq!(since(&mut d, |d| d.set_source_voltage(15.0, 5.0, -15.0).unwrap()), "04:41A832");
        assert_eq!(since(&mut d, |d| d.set_source_voltage(18.0, 2.4, -18.0).unwrap()), "04:508E3E");
        assert_eq!(since(&mut d, |d| d.set_source_voltage(9.0, 8.8, -9.0).unwrap()), "04:23CE1A");
        assert_eq!(since(&mut d, |d| d.set_source_voltage(8.95, 8.85, -9.0).unwrap()), "04:23CE1A");
        assert_eq!(since(&mut d, |d| d.set_vcom(-0.2).unwrap()), "2C:08");
        assert_eq!(since(&mut d, |d| d.set_vcom(-1.0).unwrap()), "2C:28");
        assert_eq!(since(&mut d, |d| d.set_vcom(-3.0).unwrap()), "2C:78");
        assert_eq!(since(&mut d, |d| d.set_border(0xC0).unwrap()), "3C:C0");
        assert_eq!(since(&mut d, |d| d.set_soft_start(1, 2, 3, 4).unwrap()), "0C:01020304");
        assert_eq!(since(&mut d, |d| d.set_frame_timing(48, 10).unwrap()), "3A:30 3B:0A");
        assert_eq!(since(&mut d, |d| d.send_command(0x7F, &[]).unwrap()), "7F:");
    }

    #[test]
    fn temperature_and_waveform_selection() {
        let (mut bw, mut red) = (vec![0u8; 32], vec![0u8; 32]);
        let mut d = full(&mut bw, &mut red, 16, 16);
        assert_eq!(since(&mut d, |d| d.set_temperature(-25.0)), "");
        assert_eq!(since(&mut d, |d| d.refresh().unwrap()), "1A:E700 22:90 20: 22:C7 20:");
        d.set_temperature(0.5);
        assert_eq!(since(&mut d, |d| d.refresh().unwrap()), "1A:0080 22:90 20: 22:C7 20:");
        d.set_temperature(25.0);
        d.use_external_sensor(true);
        assert_eq!(since(&mut d, |d| d.refresh().unwrap()), "22:B0 20: 22:C7 20:");
        d.use_external_sensor(false);
        let mut lut = [0u8; 76];
        lut[70..].copy_from_slice(&[0x17, 0x41, 0xAC, 0x32, 0x1B, 0x07]);
        assert!(matches!(d.write_lut(&lut[..71]), Err(Error::InvalidLut)));
        assert_eq!(since(&mut d, |d| d.write_lut(&lut[..70]).unwrap()), format!("32:{}", "00".repeat(70)));
        assert_eq!(since(&mut d, |d| d.refresh().unwrap()), "22:C7 20:");
        assert_eq!(
            since(&mut d, |d| d.write_lut(&lut).unwrap()),
            format!("32:{} 03:17 04:41AC32 3A:1B 3B:07", "00".repeat(70))
        );
        assert!(since(&mut d, |d| d.wake().unwrap()).contains(&format!("32:{}", "00".repeat(70))));
        d.use_otp_waveform();
        assert_eq!(since(&mut d, |d| d.refresh().unwrap()), OTP);
    }

    #[test]
    fn drawing_and_busy_timeout() {
        let (mut bw, mut red) = (vec![0u8; 32], vec![0u8; 32]);
        let mut d = full(&mut bw, &mut red, 16, 16);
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
