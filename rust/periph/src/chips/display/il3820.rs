//! IL3820 — black/white e-paper controller, up to 240 x 320 pixels.
//!
//! The driver keeps the picture in a caller-supplied framebuffer (no heap:
//! `ceil(width / 8) * height` bytes, 4 736 at 128 x 296, 9 600 at 240 x 320) and
//! sends it on [`Il3820Minimal::show`], which writes the RAM, loads the OTP
//! waveform for 25 °C (the chip has no temperature sensor of its own) and runs a
//! full display update. `show` blocks for the whole refresh (several seconds). If
//! the module's OTP holds no usable waveform, use [`Il3820Full::write_lut`] with
//! the vendor waveform.
//!
//! The driver is generic over [`DisplayBus`], implemented by
//! [`DisplayConnection`](crate::connection::display::DisplayConnection), which
//! owns CS#, D/C#, RES# and BUSY (see `specs/transport_display.md`). RES# and
//! BUSY must be wired; BUSY is active high and the SPI clock must not exceed
//! 4 MHz. Build the connection with a reset pulse of at least 10 000 us
//! (`with_reset_timing(10_000, 10)`). Commands are sent with
//! [`DisplayBus::send_command_hold_cs`]; `DisplayConnection` sits on an
//! `SpiDevice`, which owns CS#, so it releases CS# between command and data.
//!
//! ## Constants
//!
//! Colours: [`BLACK`], [`WHITE`].

use crate::connection::display::DisplayBus;

/// Colour: black.
pub const BLACK: u8 = 0;
/// Colour: white.
pub const WHITE: u8 = 1;

/// Largest panel width in pixels (source outputs).
pub const MAX_WIDTH: u16 = 240;
/// Largest panel height in pixels (gate outputs).
pub const MAX_HEIGHT: u16 = 320;

const CMD_DRIVER_OUTPUT: u8 = 0x01;
const CMD_GATE_VOLTAGE: u8 = 0x03;
const CMD_SOURCE_VOLTAGE: u8 = 0x04;
const CMD_NON_OVERLAP: u8 = 0x0B;
const CMD_SOFT_START: u8 = 0x0C;
const CMD_GATE_START: u8 = 0x0F;
const CMD_DEEP_SLEEP: u8 = 0x10;
const CMD_DATA_ENTRY: u8 = 0x11;
const CMD_WRITE_TEMP: u8 = 0x1A;
const CMD_LOAD_TEMP: u8 = 0x1D;
const CMD_ACTIVATE: u8 = 0x20;
const CMD_UPDATE_CTRL1: u8 = 0x21;
const CMD_UPDATE_CTRL2: u8 = 0x22;
const CMD_RAM: u8 = 0x24;
const CMD_VCOM: u8 = 0x2C;
const CMD_LUT: u8 = 0x32;
const CMD_DUMMY_LINE: u8 = 0x3A;
const CMD_GATE_WIDTH: u8 = 0x3B;
const CMD_BORDER: u8 = 0x3C;
const CMD_RAM_X: u8 = 0x44;
const CMD_RAM_Y: u8 = 0x45;
const CMD_COUNTER_X: u8 = 0x4E;
const CMD_COUNTER_Y: u8 = 0x4F;

/// Error type of the IL3820 driver.
#[derive(Debug)]
pub enum Error<E> {
    /// The display connection reported an error.
    Bus(E),
    /// BUSY did not go low within the timeout.
    BusyTimeout,
    /// Width/height out of range (width 1..=240; height 16..=320),
    /// or the framebuffer is smaller than `buffer_size(width, height)`.
    InvalidSize,
    /// The requested window is empty or lies outside the panel.
    InvalidWindow,
    /// The waveform table is not 30 bytes long.
    InvalidLut,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

/// IL3820 black/white e-paper controller — minimal interface.
///
/// See the [module documentation](self) for the update sequence and buffer
/// ownership. `B` is the display connection ([`DisplayBus`]).
pub struct Il3820Minimal<'a, B: DisplayBus> {
    bus: B,
    fb: &'a mut [u8],
    width: u16,
    height: u16,
    timeout_ms: Option<u32>,
    /// User waveform (30 bytes), `None` = use the OTP waveform.
    lut: Option<[u8; 30]>,
    external: bool,
    initial_display: bool,
    update_ctrl1: Option<u8>,
    temperature: f32,
    gate_start: u16,
    flip_h: bool,
    flip_v: bool,
    gate_scan: u8,
    asleep: bool,
}

impl<'a, B: DisplayBus> Il3820Minimal<'a, B> {
    /// Bytes the framebuffer needs for a panel of `width` x `height`.
    pub const fn buffer_size(width: u16, height: u16) -> usize {
        ((width as usize + 7) / 8) * height as usize
    }

    /// Create the driver and run the initialisation sequence.
    ///
    /// The picture on the panel is left unchanged until [`show`](Self::show).
    /// The framebuffer is cleared to white.
    ///
    /// # Arguments
    ///
    /// * `bus`    – Display connection (CS#, D/C#, RES#, BUSY).
    /// * `fb`     – Framebuffer, at least `buffer_size(width, height)` bytes.
    /// * `width`  – Pixels per row, 1..=240 (the row stride is `ceil(width / 8)`).
    /// * `height` – Rows, 16..=320.
    /// * `busy_timeout_ms` – Limit for every BUSY wait in milliseconds, `None` for
    ///   no limit (30 000 is a good default).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidSize`] for a bad size or a too-small buffer,
    /// [`Error::BusyTimeout`] when BUSY never goes low.
    pub fn new(
        bus: B,
        fb: &'a mut [u8],
        width: u16,
        height: u16,
        busy_timeout_ms: Option<u32>,
    ) -> Result<Self, Error<B::Error>> {
        if width < 1 || width > MAX_WIDTH || height < 16 || height > MAX_HEIGHT {
            return Err(Error::InvalidSize);
        }
        let size = Self::buffer_size(width, height);
        if fb.len() < size {
            return Err(Error::InvalidSize);
        }
        let mut d = Self {
            bus,
            fb,
            width,
            height,
            timeout_ms: busy_timeout_ms,
            lut: None,
            external: false,
            initial_display: true,
            update_ctrl1: None,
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

    /// Fill the framebuffer with one colour. The panel is unchanged until `show`.
    ///
    /// `color` is [`WHITE`] or [`BLACK`].
    pub fn clear(&mut self, color: u8) {
        let size = self.size();
        let v = if color == WHITE { 0xFF } else { 0x00 };
        self.fb[..size].iter_mut().for_each(|b| *b = v);
    }

    /// Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
    ///
    /// `color` is [`BLACK`] or [`WHITE`].
    pub fn set_pixel(&mut self, x: i32, y: i32, color: u8) {
        if x < 0 || y < 0 || x >= self.width as i32 || y >= self.height as i32 {
            return;
        }
        let index = y as usize * self.row_bytes() + (x as usize >> 3);
        let mask = 0x80u8 >> (x & 7);
        if color == WHITE {
            self.fb[index] |= mask;
        } else {
            self.fb[index] &= !mask;
        }
    }

    /// Write the framebuffer to the controller RAM and run a full display update.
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

    /// Enter deep sleep (the RAM is not retained).
    ///
    /// Only a hardware reset restores communication; `show` and
    /// [`Il3820Full::wake`] do that. The panel keeps its image.
    pub fn sleep(&mut self) -> Result<(), Error<B::Error>> {
        self.deep_sleep()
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
        self.write_driver_output()?;
        self.command(CMD_GATE_VOLTAGE, &[0xEA])?;
        self.command(CMD_SOURCE_VOLTAGE, &[0x0A])?;
        self.command(CMD_DUMMY_LINE, &[0x02])?;
        self.command(CMD_GATE_WIDTH, &[0x08])?;
        self.command(CMD_BORDER, &[0x33])?;
        self.write_data_entry()?;
        self.set_window(0, self.row_bytes() - 1, 0, self.height - 1)?;
        self.set_counters(0, 0)?;
        if let Some(ctrl1) = self.update_ctrl1 {
            self.command(CMD_UPDATE_CTRL1, &[ctrl1])?;
        }
        if let Some(lut) = self.lut {
            self.command(CMD_LUT, &lut)?;
        }
        Ok(())
    }

    fn wake_internal(&mut self) -> Result<(), Error<B::Error>> {
        self.asleep = false;
        // a user waveform is sent again: the waveform registers do not survive the reset
        self.init_sequence()
    }

    fn deep_sleep(&mut self) -> Result<(), Error<B::Error>> {
        // BUSY stays high until the next hardware reset, so there is no wait here
        self.command(CMD_DEEP_SLEEP, &[0x01])?;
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

    /// Write the window's bytes of the framebuffer to the RAM.
    fn write_window(&mut self, bx0: usize, bx1: usize, y0: u16, y1: u16) -> Result<(), Error<B::Error>> {
        self.set_counters(bx0, y0)?;
        let row_bytes = self.row_bytes();
        let count = bx1 - bx0 + 1;
        let rows = y0 as usize..y1 as usize + 1;
        let flip = self.flip_h;
        if count == row_bytes && !flip {
            let data = &self.fb[rows.start * row_bytes..rows.end * row_bytes];
            self.bus.send_command_hold_cs(CMD_RAM, data)?;
            return Ok(());
        }
        self.bus.send_command_hold_cs(CMD_RAM, &[])?;
        let mut chunk = [0u8; 32];
        let mut used = 0;
        for row in rows {
            for column in bx0..=bx1 {
                let mut value = self.fb[row * row_bytes + column];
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

    fn run(&mut self, stages: u8) -> Result<(), Error<B::Error>> {
        self.command(CMD_UPDATE_CTRL2, &[stages])?;
        self.command(CMD_ACTIVATE, &[])?;
        self.wait_ready(self.timeout_ms)
    }

    fn update(&mut self) -> Result<(), Error<B::Error>> {
        if self.lut.is_none() {
            // 0xFF: clock, charge pump, load temperature, load LUT, initial display, pattern
            // display, charge pump off, clock off; 0xF7 skips the initial display
            if self.external {
                self.command(CMD_LOAD_TEMP, &[])?;
                self.wait_ready(self.timeout_ms)?;
            } else {
                let raw = (self.temperature * 16.0 + 2048.5) as i32 - 2048;
                let value = (raw & 0xFFF) as u16;
                self.command(CMD_WRITE_TEMP, &[(value >> 4) as u8, ((value & 0x0F) << 4) as u8])?;
            }
            self.run(if self.initial_display { 0xFF } else { 0xF7 })?;
        } else {
            self.run(0xC0)?;
            self.run(if self.initial_display { 0x0C } else { 0x04 })?;
            self.run(0x03)?;
        }
        // history buffer sync (assumed, see the spec): write the frame a second time
        self.write_window(0, self.row_bytes() - 1, 0, self.height - 1)
    }
}

/// IL3820 black/white e-paper controller — full interface.
///
/// Extends [`Il3820Minimal`] (reachable through `Deref`) with drawing helpers,
/// RAM-window updates, temperature (host value or external I2C sensor), the
/// initial display stage, mirroring and gate scan order, gate/source/VCOM
/// voltages, frame timing, non-overlap, border, soft start, a user waveform and a
/// raw command.
pub struct Il3820Full<'a, B: DisplayBus> {
    inner: Il3820Minimal<'a, B>,
}

impl<'a, B: DisplayBus> core::ops::Deref for Il3820Full<'a, B> {
    type Target = Il3820Minimal<'a, B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<'a, B: DisplayBus> core::ops::DerefMut for Il3820Full<'a, B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<'a, B: DisplayBus> Il3820Full<'a, B> {
    /// Create the driver and run the initialisation sequence; see
    /// [`Il3820Minimal::new`] for the arguments.
    pub fn new(
        bus: B,
        fb: &'a mut [u8],
        width: u16,
        height: u16,
        busy_timeout_ms: Option<u32>,
    ) -> Result<Self, Error<B::Error>> {
        Ok(Self {
            inner: Il3820Minimal::new(bus, fb, width, height, busy_timeout_ms)?,
        })
    }

    /// Consume the driver and return the display connection.
    pub fn release(self) -> B {
        self.inner.release()
    }

    // ---- framebuffer -------------------------------------------------------------------

    /// Colour of one framebuffer pixel: [`BLACK`] or [`WHITE`] ([`BLACK`] when out of range).
    pub fn get_pixel(&self, x: i32, y: i32) -> u8 {
        let d = &self.inner;
        if x < 0 || y < 0 || x >= d.width as i32 || y >= d.height as i32 {
            return BLACK;
        }
        let index = y as usize * d.row_bytes() + (x as usize >> 3);
        let mask = 0x80u8 >> (x & 7);
        if d.fb[index] & mask != 0 {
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

    /// Run the display update again from the current RAM.
    ///
    /// The RAM is not rewritten for the update itself (the history buffer is
    /// synchronised afterwards, as in `show`). After `sleep` the RAM content is
    /// undefined: use `show`.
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

    /// Load the temperature from an I2C sensor on TSCL/TSDA (`true`: send `0x1D`
    /// instead of writing the temperature register).
    pub fn use_external_sensor(&mut self, enabled: bool) {
        self.inner.external = enabled;
    }

    /// Include (default) or skip the initial display stage of the update.
    ///
    /// The stage drives every pixel to a fixed grey state first (a full-screen
    /// flash on most panels). Skipping it gives a faster, differential update and
    /// needs a correct history buffer (never after deep sleep or a power cycle).
    pub fn set_initial_display(&mut self, enabled: bool) {
        self.inner.initial_display = enabled;
    }

    /// Display update control 1 (`0x21`): initial update option `0..=3` (`1` = GS0
    /// to GS1 is the power-on value) and the OLD-RAM bypass with its constant `0`/`1`.
    pub fn set_initial_update(&mut self, option: u8, bypass: bool, bypass_value: u8) -> Result<(), Error<B::Error>> {
        let ctrl1 = ((bypass as u8) << 7) | ((bypass_value & 1) << 4) | (option & 0x03);
        self.inner.update_ctrl1 = Some(ctrl1);
        self.inner.command(CMD_UPDATE_CTRL1, &[ctrl1])
    }

    /// Hardware reset and initialisation (exit from deep sleep).
    ///
    /// The framebuffer, temperature, flip, gate scan, initial update control and a
    /// user waveform are kept (the waveform is sent again); other settings return to
    /// the initialisation values. The RAM is undefined afterwards: the next `show`
    /// rewrites it.
    pub fn wake(&mut self) -> Result<(), Error<B::Error>> {
        self.inner.wake_internal()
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

    /// Gate driving voltages VGH 15.0..=22.0 V and VGL -15.0..=-20.0 V in 0.5 V
    /// steps (command `0x03`, clamped).
    pub fn set_gate_voltage(&mut self, vgh: f32, vgl: f32) -> Result<(), Error<B::Error>> {
        let code = (nearest((vgh.clamp(15.0, 22.0) - 15.0) / 0.5) << 4)
            | nearest((-vgl.clamp(-20.0, -15.0) - 15.0) / 0.5);
        self.inner.command(CMD_GATE_VOLTAGE, &[code])
    }

    /// Source driving voltage VSH = -VSL, 10.0..=17.0 V in 0.5 V steps (command
    /// `0x04`, clamped).
    pub fn set_source_voltage(&mut self, volts: f32) -> Result<(), Error<B::Error>> {
        self.inner.command(CMD_SOURCE_VOLTAGE, &[nearest((volts.clamp(10.0, 17.0) - 10.0) / 0.5)])
    }

    /// VCOM register (command `0x2C`), raw value; the datasheet gives no code table.
    pub fn set_vcom(&mut self, code: u8) -> Result<(), Error<B::Error>> {
        self.inner.command(CMD_VCOM, &[code])
    }

    /// Frame rate: dummy line period (`0x3A`, 0..=127, default 2) and gate line
    /// width (`0x3B`, 0..=15, default 8 = 62 us).
    pub fn set_frame_timing(&mut self, dummy_lines: u8, gate_width: u8) -> Result<(), Error<B::Error>> {
        self.inner.command(CMD_DUMMY_LINE, &[dummy_lines & 0x7F])?;
        self.inner.command(CMD_GATE_WIDTH, &[gate_width & 0x0F])
    }

    /// Gate/source non-overlap period (command `0x0B`): even 4..=28 oscillator
    /// clocks (clamped, default 10).
    pub fn set_non_overlap(&mut self, clocks: u8) -> Result<(), Error<B::Error>> {
        self.inner.command(CMD_NON_OVERLAP, &[clocks.clamp(4, 28) / 2])
    }

    /// Border waveform control (command `0x3C`, `0x33` after initialisation).
    pub fn set_border(&mut self, value: u8) -> Result<(), Error<B::Error>> {
        self.inner.command(CMD_BORDER, &[value])
    }

    /// Booster soft start (command `0x0C`): phase 1, 2 and 3 settings (bit 7 = 1).
    pub fn set_soft_start(&mut self, a: u8, b: u8, c: u8) -> Result<(), Error<B::Error>> {
        self.inner.command(CMD_SOFT_START, &[a, b, c])
    }

    /// Load a user waveform: 30 bytes (waveform setting bytes 0..29, command
    /// `0x32`): 20 voltage-select bytes followed by 10 phase-length bytes.
    ///
    /// Subsequent updates skip the temperature and LUT load stages and run the
    /// clock / charge-pump / display sequence only;
    /// [`use_otp_waveform`](Self::use_otp_waveform) returns to the OTP waveform.
    /// The waveform is sent again after `wake`.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidLut`] for any other length.
    pub fn write_lut(&mut self, lut: &[u8]) -> Result<(), Error<B::Error>> {
        if lut.len() != 30 {
            return Err(Error::InvalidLut);
        }
        let mut copy = [0u8; 30];
        copy.copy_from_slice(lut);
        self.inner.lut = Some(copy);
        self.inner.command(CMD_LUT, &copy)
    }

    /// Return to the OTP waveform selected by the temperature.
    pub fn use_otp_waveform(&mut self) {
        self.inner.lut = None;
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

    fn since(d: &mut Il3820Full<'_, MockBus>, f: impl FnOnce(&mut Il3820Full<'_, MockBus>)) -> String {
        let n = d.inner.bus.commands.len();
        f(d);
        trace(&d.inner.bus.commands[n..])
    }

    fn full<'a>(fb: &'a mut [u8], w: u16, h: u16) -> Il3820Full<'a, MockBus> {
        Il3820Full::new(MockBus::default(), fb, w, h, Some(30000)).unwrap()
    }

    const OTP: &str = "1A:1900 22:FF 20:";

    fn sync(frame: &str) -> String {
        format!("4E:00 4F:0000 24:{}", frame)
    }

    #[test]
    fn init_sequence_default_size() {
        let mut fb = vec![0u8; 9600];
        let d = Il3820Minimal::new(MockBus::default(), &mut fb, 240, 320, Some(30000)).unwrap();
        let bus = d.release();
        assert_eq!(
            trace(&bus.commands),
            "01:3F0100 03:EA 04:0A 3A:02 3B:08 3C:33 11:03 44:001D 45:00003F01 4E:00 4F:0000"
        );
        assert_eq!((bus.resets, bus.unheld), (1, 0));
        assert_eq!(bus.delays, vec![10]);
        assert_eq!(bus.waits, vec![(true, Some(30000))]);
    }

    #[test]
    fn partial_byte_width_uses_ceiling_stride() {
        let mut fb = vec![0u8; 16 * 296];
        let d = Il3820Minimal::new(MockBus::default(), &mut fb, 122, 296, None).unwrap();
        assert!(trace(&d.release().commands).contains("44:000F 45:00002701"));
    }

    #[test]
    fn invalid_sizes_and_timeout_are_rejected() {
        let mut fb = vec![0u8; 10000];
        for (w, h) in [(0u16, 320u16), (241, 320), (240, 15), (240, 321)] {
            assert!(matches!(
                Il3820Minimal::new(MockBus::default(), &mut fb, w, h, None),
                Err(Error::InvalidSize)
            ));
        }
        let mut small = vec![0u8; 10];
        assert!(matches!(
            Il3820Minimal::new(MockBus::default(), &mut small, 240, 320, None),
            Err(Error::InvalidSize)
        ));
        let stuck = MockBus { busy_stuck: true, ..MockBus::default() };
        assert!(matches!(
            Il3820Minimal::new(stuck, &mut fb, 240, 320, Some(5)),
            Err(Error::BusyTimeout)
        ));
    }

    #[test]
    fn show_writes_ram_updates_and_syncs_history() {
        let mut fb = vec![0u8; 32];
        let mut d = full(&mut fb, 16, 16);
        assert_eq!(d.get_pixel(0, 0), WHITE);
        d.set_pixel(0, 0, BLACK);
        d.set_pixel(9, 1, BLACK);
        d.set_pixel(16, 0, BLACK);
        d.set_pixel(0, -1, BLACK);
        assert_eq!((d.get_pixel(0, 0), d.get_pixel(9, 1)), (BLACK, BLACK));
        let frame = format!("7FFFFFBF{}", "FF".repeat(28));
        assert_eq!(
            since(&mut d, |d| d.show().unwrap()),
            format!("{} {} {}", sync(&frame), OTP, sync(&frame))
        );
        assert_eq!(since(&mut d, |d| d.refresh().unwrap()), format!("{} {}", OTP, sync(&frame)));
    }

    #[test]
    fn show_region_uses_a_byte_aligned_window() {
        let mut fb = vec![0u8; 64];
        let mut d = full(&mut fb, 32, 16);
        d.set_pixel(8, 1, BLACK);
        let frame = format!("{}7F{}", "FF".repeat(5), "FF".repeat(58));
        assert_eq!(
            since(&mut d, |d| d.show_region(9, 1, 3, 2).unwrap()),
            format!(
                "44:0101 45:01000200 4E:01 4F:0100 24:7FFF 44:0003 45:00000F00 {} {}",
                OTP,
                sync(&frame)
            )
        );
        assert!(matches!(d.show_region(0, 0, 0, 1), Err(Error::InvalidWindow)));
        assert!(matches!(d.show_region(32, 0, 8, 1), Err(Error::InvalidWindow)));
    }

    #[test]
    fn flip_mirrors_addresses_and_bits() {
        let mut fb = vec![0u8; 32];
        let mut d = full(&mut fb, 16, 16);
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
        let mut fb = vec![0u8; 32];
        let mut d = full(&mut fb, 16, 16);
        assert_eq!(since(&mut d, |d| d.sleep().unwrap()), "10:01");
        d.show().unwrap();
        assert_eq!(d.inner.bus.resets, 2);
        d.sleep().unwrap();
        d.wake().unwrap();
        assert_eq!(d.inner.bus.resets, 3);
    }

    #[test]
    fn settings_encode_registers() {
        let mut fb = vec![0u8; 32];
        let mut d = full(&mut fb, 16, 16);
        assert_eq!(since(&mut d, |d| d.set_gate_scan(true, false, true, 0).unwrap()), "01:0F0005 0F:0000");
        assert_eq!(since(&mut d, |d| d.set_gate_scan(false, false, false, 5).unwrap()), "01:0F0000 0F:0500");
        assert_eq!(since(&mut d, |d| d.set_gate_voltage(22.0, -20.0).unwrap()), "03:EA");
        assert_eq!(since(&mut d, |d| d.set_gate_voltage(15.0, -15.0).unwrap()), "03:00");
        assert_eq!(since(&mut d, |d| d.set_gate_voltage(21.0, -18.0).unwrap()), "03:C6");
        assert_eq!(since(&mut d, |d| d.set_gate_voltage(30.0, -30.0).unwrap()), "03:EA");
        assert_eq!(since(&mut d, |d| d.set_source_voltage(15.0).unwrap()), "04:0A");
        assert_eq!(since(&mut d, |d| d.set_source_voltage(10.0).unwrap()), "04:00");
        assert_eq!(since(&mut d, |d| d.set_source_voltage(17.0).unwrap()), "04:0E");
        assert_eq!(since(&mut d, |d| d.set_source_voltage(20.0).unwrap()), "04:0E");
        assert_eq!(since(&mut d, |d| d.set_vcom(0x55).unwrap()), "2C:55");
        assert_eq!(since(&mut d, |d| d.set_border(0xC0).unwrap()), "3C:C0");
        assert_eq!(since(&mut d, |d| d.set_soft_start(0xCF, 0xCE, 0x8D).unwrap()), "0C:CFCE8D");
        assert_eq!(since(&mut d, |d| d.set_non_overlap(10).unwrap()), "0B:05");
        assert_eq!(since(&mut d, |d| d.set_non_overlap(4).unwrap()), "0B:02");
        assert_eq!(since(&mut d, |d| d.set_non_overlap(40).unwrap()), "0B:0E");
        assert_eq!(since(&mut d, |d| d.set_frame_timing(22, 8).unwrap()), "3A:16 3B:08");
        assert_eq!(since(&mut d, |d| d.set_initial_update(2, true, 1).unwrap()), "21:92");
        assert_eq!(since(&mut d, |d| d.set_initial_update(1, false, 0).unwrap()), "21:01");
        assert_eq!(since(&mut d, |d| d.send_command(0xFF, &[]).unwrap()), "FF:");
    }

    #[test]
    fn temperature_and_waveform_selection() {
        let mut fb = vec![0u8; 32];
        let mut d = full(&mut fb, 16, 16);
        let white = sync(&"FF".repeat(32));
        assert_eq!(since(&mut d, |d| d.set_temperature(-25.0)), "");
        assert_eq!(since(&mut d, |d| d.refresh().unwrap()), format!("1A:E700 22:FF 20: {}", white));
        d.set_temperature(0.5);
        assert_eq!(since(&mut d, |d| d.refresh().unwrap()), format!("1A:0080 22:FF 20: {}", white));
        d.set_temperature(25.0);
        d.use_external_sensor(true);
        assert_eq!(since(&mut d, |d| d.refresh().unwrap()), format!("1D: 22:FF 20: {}", white));
        d.use_external_sensor(false);
        d.set_initial_display(false);
        assert_eq!(since(&mut d, |d| d.refresh().unwrap()), format!("1A:1900 22:F7 20: {}", white));
        d.set_initial_display(true);
        assert!(matches!(d.write_lut(&[0u8; 70]), Err(Error::InvalidLut)));
        assert_eq!(since(&mut d, |d| d.write_lut(&[0u8; 30]).unwrap()), format!("32:{}", "00".repeat(30)));
        assert_eq!(
            since(&mut d, |d| d.refresh().unwrap()),
            format!("22:C0 20: 22:0C 20: 22:03 20: {}", white)
        );
        d.set_initial_display(false);
        assert!(since(&mut d, |d| d.refresh().unwrap()).contains("22:04"));
        d.set_initial_display(true);
        d.set_initial_update(1, false, 0).unwrap();
        let woke = since(&mut d, |d| d.wake().unwrap());
        assert!(woke.contains(&format!("32:{}", "00".repeat(30))) && woke.contains("21:01"));
        d.use_otp_waveform();
        assert_eq!(since(&mut d, |d| d.refresh().unwrap()), format!("{} {}", OTP, white));
    }

    #[test]
    fn drawing_and_busy_timeout() {
        let mut fb = vec![0u8; 32];
        let mut d = full(&mut fb, 16, 16);
        d.clear(BLACK);
        assert_eq!(d.get_pixel(5, 5), BLACK);
        d.clear(WHITE);
        d.draw_line(0, 0, 7, 7, BLACK);
        assert_eq!((d.get_pixel(3, 3), d.get_pixel(3, 4)), (BLACK, WHITE));
        d.clear(WHITE);
        d.draw_rect(1, 1, 4, 4, BLACK, false);
        assert_eq!((d.get_pixel(1, 1), d.get_pixel(2, 2)), (BLACK, WHITE));
        d.draw_rect(1, 1, 4, 4, BLACK, true);
        assert_eq!(d.get_pixel(2, 2), BLACK);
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
