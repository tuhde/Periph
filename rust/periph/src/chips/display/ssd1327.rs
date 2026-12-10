//! SSD1327 — 128 x 128 16-gray (4 bits per pixel) OLED/PLED segment/common driver with controller (Solomon Systech).
//!
//! Drives a gray-scale SSD1327 panel (e.g. a 1.5" 128 x 128 module) over I²C or 4-wire SPI. The OLED supply VCC
//! (8–18 V) is external.
//!
//! ## I²C
//!
//! 7-bit address `0x3C` (SA0 = VSS) or `0x3D` (SA0 = VCI). Every write starts with a control byte (`0x00` = the
//! rest are commands, `0x40` = the rest is display RAM data); data is sent in writes of at most [`I2C_CHUNK`]
//! bytes including the control byte ([`Ssd1327Minimal::new`]).
//!
//! ## 4-wire SPI
//!
//! [`Ssd1327Minimal::new_spi`] / [`Ssd1327Full::new_spi`] drive the chip through a
//! [`DisplayBus`](crate::connection::display::DisplayBus) (CS, D/C, RES optional, no BUSY): SPI mode 0, up to 4 MHz,
//! BS[2:0] = `000`. Every command byte, including its parameters, is sent with D/C low; RAM data with D/C high.
//! [`Ssd1327SpiMinimal`] and [`Ssd1327SpiFull`] are the aliases for these types.
//!
//! ## Framebuffer
//!
//! All drawing goes into a framebuffer inside the driver (`width / 2 * height` bytes in RAM order, no heap):
//! row-major, one byte holds two horizontally adjacent pixels and the LOW nibble is the left pixel. A pixel value
//! 0..=15 is the gray-scale table index. `show` sends it to the display RAM. The initialisation follows the
//! datasheet power-on flow: reset, 300 ms wait, setup stream, RAM cleared, display on + 200 ms.

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

use crate::connection::display::DisplayBus;

pub use super::mono_oled::{Error, I2cBus, SpiBus, Transport};

/// Maximum number of columns.
pub const WIDTH: usize = 128;
/// Maximum number of rows.
pub const HEIGHT: usize = 128;
/// Lowest gray level.
pub const GRAY_MIN: u8 = 0;
/// Highest gray level.
pub const GRAY_MAX: u8 = 15;
/// Largest I²C write in bytes including the control byte (the 32-byte limit of some I²C layers).
pub const I2C_CHUNK: usize = 32;
/// Largest data write in bytes on the SPI transport.
pub const SPI_CHUNK: usize = 128;
/// Framebuffer size in bytes at 128 x 128 (`128 / 2 * 128`).
pub const FB_SIZE: usize = WIDTH / 2 * HEIGHT;

const CMD_COLUMN: u8 = 0x15;
const CMD_ROW: u8 = 0x75;
const CMD_CONTRAST: u8 = 0x81;
const CMD_REMAP: u8 = 0xA0;
const CMD_START_LINE: u8 = 0xA1;
const CMD_OFFSET: u8 = 0xA2;
const CMD_MODE_NORMAL: u8 = 0xA4;
const CMD_MULTIPLEX: u8 = 0xA8;
const CMD_FUNCTION_A: u8 = 0xAB;
const CMD_DISPLAY_OFF: u8 = 0xAE;
const CMD_DISPLAY_ON: u8 = 0xAF;
const CMD_PHASE: u8 = 0xB1;
const CMD_CLOCK: u8 = 0xB3;
const CMD_GPIO: u8 = 0xB5;
const CMD_PRECHARGE2: u8 = 0xB6;
const CMD_GRAY_TABLE: u8 = 0xB8;
const CMD_GRAY_LINEAR: u8 = 0xB9;
const CMD_PRECHARGE_V: u8 = 0xBC;
const CMD_VCOMH: u8 = 0xBE;
const CMD_FUNCTION_B: u8 = 0xD5;
const CMD_LOCK: u8 = 0xFD;

/// SSD1327 minimal driver — a 16-gray framebuffer display of up to 128 x 128 pixels.
///
/// See the [module documentation](self).
pub struct Ssd1327Minimal<B> {
    bus: B,
    width: usize,
    height: usize,
    row_bytes: usize,
    remap: u8,
    deep: bool,
    second_precharge: bool,
    ext_vsl: bool,
    fb: [u8; FB_SIZE],
}

impl<I2C: I2c, D: DelayNs> Ssd1327Minimal<I2cBus<I2C, D>> {
    /// Create the driver on an I²C bus and run the initialisation sequence (about 500 ms).
    ///
    /// # Arguments
    ///
    /// * `i2c`    – I²C bus.
    /// * `addr`   – 7-bit address, `0x3C` (SA0 = VSS) or `0x3D` (SA0 = VCI).
    /// * `delay`  – Delay provider.
    /// * `width`  – Visible columns, even, 2..=128 (typically 128).
    /// * `height` – Rows, 16..=128.
    /// * `remap`  – Value for the `0xA0` re-map command (`0x00` is the chip's reset value).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a bad size, [`Error::Bus`] when a transfer fails.
    pub fn new(
        i2c: I2C,
        addr: u8,
        delay: D,
        width: usize,
        height: usize,
        remap: u8,
    ) -> Result<Self, Error<I2C::Error>> {
        Self::with_bus(I2cBus { i2c, delay, addr }, width, height, remap)
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        (self.bus.i2c, self.bus.delay)
    }
}

impl<DB: DisplayBus> Ssd1327Minimal<SpiBus<DB, SPI_CHUNK>> {
    /// Create the driver on a 4-wire SPI display connection and run the initialisation sequence (about 500 ms).
    ///
    /// # Arguments
    ///
    /// * `connection` – [`DisplayBus`] (CS, D/C, RES optional, no BUSY).
    /// * `width`      – Visible columns, even, 2..=128.
    /// * `height`     – Rows, 16..=128.
    /// * `remap`      – Value for the `0xA0` re-map command.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a bad size, [`Error::Bus`] when a transfer fails.
    pub fn new_spi(
        connection: DB,
        width: usize,
        height: usize,
        remap: u8,
    ) -> Result<Self, Error<DB::Error>> {
        Self::with_bus(SpiBus { conn: connection }, width, height, remap)
    }

    /// Release the display connection.
    pub fn release_spi(self) -> DB {
        self.bus.conn
    }
}

impl<B: Transport> Ssd1327Minimal<B> {
    fn with_bus(bus: B, width: usize, height: usize, remap: u8) -> Result<Self, Error<B::Error>> {
        if !(2..=WIDTH).contains(&width) || width % 2 != 0 || !(16..=HEIGHT).contains(&height) {
            return Err(Error::InvalidArgument);
        }
        let mut d = Self {
            bus,
            width,
            height,
            row_bytes: width / 2,
            remap,
            deep: false,
            second_precharge: false,
            ext_vsl: false,
            fb: [0; FB_SIZE],
        };
        d.init_sequence()?;
        Ok(d)
    }

    /// Visible columns of the framebuffer.
    pub fn width(&self) -> usize {
        self.width
    }

    /// Rows of the framebuffer.
    pub fn height(&self) -> usize {
        self.height
    }

    /// Fill the framebuffer with a gray level 0..=15. Call [`Self::show`] to update the panel.
    pub fn clear(&mut self, gray: u8) {
        let g = gray & 0x0F;
        let n = self.row_bytes * self.height;
        self.fb[..n].fill(g | (g << 4));
    }

    /// Set one pixel in the framebuffer. Out-of-range coordinates are ignored.
    ///
    /// # Arguments
    ///
    /// * `x`    – Column, 0..width.
    /// * `y`    – Row, 0..height.
    /// * `gray` – Gray level 0..=15.
    pub fn set_pixel(&mut self, x: i32, y: i32, gray: u8) {
        if x < 0 || y < 0 || x as usize >= self.width || y as usize >= self.height {
            return;
        }
        let i = y as usize * self.row_bytes + (x as usize >> 1);
        let g = gray & 0x0F;
        self.fb[i] = if x & 1 == 1 { (self.fb[i] & 0x0F) | (g << 4) } else { (self.fb[i] & 0xF0) | g };
    }

    /// Write the whole framebuffer to the display RAM (column and row window, then `width / 2 * height` data bytes).
    ///
    /// # Errors
    ///
    /// [`Error::Bus`] if a transfer fails.
    pub fn show(&mut self) -> Result<(), Error<B::Error>> {
        let n = self.row_bytes * self.height;
        self.set_window(0, self.row_bytes - 1, 0, self.height - 1)?;
        self.bus.write_data(&self.fb[..n]).map_err(Error::Bus)
    }

    // ---- internals ------------------------------------------------------------------------

    fn command(&mut self, bytes: &[u8]) -> Result<(), Error<B::Error>> {
        self.bus.write_commands(bytes).map_err(Error::Bus)
    }

    fn set_window(&mut self, c0: usize, c1: usize, r0: usize, r1: usize) -> Result<(), Error<B::Error>> {
        self.command(&[CMD_COLUMN, c0 as u8, c1 as u8, CMD_ROW, r0 as u8, r1 as u8])
    }

    /// Datasheet power-on flow: reset, wait, setup stream, RAM clear, display on.
    fn init_sequence(&mut self) -> Result<(), Error<B::Error>> {
        self.bus.hardware_reset().map_err(Error::Bus)?;
        self.bus.delay_ms(300);
        let stream = [
            CMD_LOCK,
            0x12,
            CMD_DISPLAY_OFF,
            CMD_MULTIPLEX,
            (self.height - 1) as u8,
            CMD_START_LINE,
            0x00,
            CMD_OFFSET,
            0x00,
            CMD_REMAP,
            self.remap,
            CMD_FUNCTION_A,
            0x01,
            CMD_CONTRAST,
            0x7F,
            CMD_PHASE,
            0x74,
            CMD_CLOCK,
            0x00,
            CMD_GRAY_LINEAR,
            CMD_PRECHARGE_V,
            0x05,
            CMD_VCOMH,
            0x05,
            CMD_MODE_NORMAL,
        ];
        self.command(&stream)?;
        // The framebuffer is still zero: send it as the RAM clear.
        self.show()?;
        self.command(&[CMD_DISPLAY_ON])?;
        self.bus.delay_ms(200);
        Ok(())
    }
}

/// SSD1327 full driver — extends [`Ssd1327Minimal`] (reachable through `Deref`) with drawing primitives, bitmaps,
/// partial updates, contrast, sleep, invert / all-on tests, flip and remap, start line, offset, multiplex ratio,
/// clock, phase length, second pre-charge, pre-charge voltage, VCOMH, gray table, VDD regulator, external VSL, GPIO,
/// command lock, hardware horizontal scroll and raw commands.
pub struct Ssd1327Full<B> {
    inner: Ssd1327Minimal<B>,
}

impl<B> core::ops::Deref for Ssd1327Full<B> {
    type Target = Ssd1327Minimal<B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<B> core::ops::DerefMut for Ssd1327Full<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

/// SSD1327 over 4-wire SPI — minimal driver ([`Ssd1327Minimal`] on a [`SpiBus`]; create it with `new_spi`).
pub type Ssd1327SpiMinimal<DB> = Ssd1327Minimal<SpiBus<DB, SPI_CHUNK>>;

/// SSD1327 over 4-wire SPI — full driver ([`Ssd1327Full`] on a [`SpiBus`]; create it with `new_spi`).
pub type Ssd1327SpiFull<DB> = Ssd1327Full<SpiBus<DB, SPI_CHUNK>>;

impl<I2C: I2c, D: DelayNs> Ssd1327Full<I2cBus<I2C, D>> {
    /// Create the driver on an I²C bus and run the initialisation sequence.
    ///
    /// # Arguments
    ///
    /// * `i2c`    – I²C bus.
    /// * `addr`   – 7-bit address, `0x3C` or `0x3D`.
    /// * `delay`  – Delay provider.
    /// * `width`  – Visible columns, even, 2..=128.
    /// * `height` – Rows, 16..=128.
    /// * `remap`  – Value for the `0xA0` re-map command.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a bad size, [`Error::Bus`] when a transfer fails.
    pub fn new(
        i2c: I2C,
        addr: u8,
        delay: D,
        width: usize,
        height: usize,
        remap: u8,
    ) -> Result<Self, Error<I2C::Error>> {
        Ok(Self { inner: Ssd1327Minimal::new(i2c, addr, delay, width, height, remap)? })
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }
}

impl<DB: DisplayBus> Ssd1327Full<SpiBus<DB, SPI_CHUNK>> {
    /// Create the driver on a 4-wire SPI display connection and run the initialisation sequence.
    ///
    /// # Arguments
    ///
    /// * `connection` – [`DisplayBus`] (CS, D/C, RES optional, no BUSY).
    /// * `width`      – Visible columns, even, 2..=128.
    /// * `height`     – Rows, 16..=128.
    /// * `remap`      – Value for the `0xA0` re-map command.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a bad size, [`Error::Bus`] when a transfer fails.
    pub fn new_spi(
        connection: DB,
        width: usize,
        height: usize,
        remap: u8,
    ) -> Result<Self, Error<DB::Error>> {
        Ok(Self { inner: Ssd1327Minimal::new_spi(connection, width, height, remap)? })
    }

    /// Release the display connection.
    pub fn release_spi(self) -> DB {
        self.inner.release_spi()
    }
}

impl<B: Transport> Ssd1327Full<B> {
    // ---- framebuffer -----------------------------------------------------------------------

    /// Return a framebuffer pixel as a gray level 0..=15; out-of-range coordinates read as 0.
    pub fn get_pixel(&self, x: i32, y: i32) -> u8 {
        if x < 0 || y < 0 || x as usize >= self.width || y as usize >= self.height {
            return 0;
        }
        (self.fb[y as usize * self.row_bytes + (x as usize >> 1)] >> (4 * (x & 1))) & 0x0F
    }

    /// Set the whole framebuffer to a gray level 0..=15.
    pub fn fill(&mut self, gray: u8) {
        self.inner.clear(gray);
    }

    /// Draw a Bresenham line into the framebuffer.
    pub fn draw_line(&mut self, mut x0: i32, mut y0: i32, x1: i32, y1: i32, gray: u8) {
        let dx = (x1 - x0).abs();
        let dy = -(y1 - y0).abs();
        let sx = if x0 < x1 { 1 } else { -1 };
        let sy = if y0 < y1 { 1 } else { -1 };
        let mut err = dx + dy;
        loop {
            self.set_pixel(x0, y0, gray);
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

    /// Draw a rectangle outline or a filled rectangle into the framebuffer.
    pub fn draw_rect(&mut self, x: i32, y: i32, w: i32, h: i32, gray: u8, fill: bool) {
        if w <= 0 || h <= 0 {
            return;
        }
        if fill {
            for yy in y..y + h {
                for xx in x..x + w {
                    self.set_pixel(xx, yy, gray);
                }
            }
            return;
        }
        self.draw_line(x, y, x + w - 1, y, gray);
        self.draw_line(x, y + h - 1, x + w - 1, y + h - 1, gray);
        self.draw_line(x, y, x, y + h - 1, gray);
        self.draw_line(x + w - 1, y, x + w - 1, y + h - 1, gray);
    }

    /// Copy a 1-bit-per-pixel bitmap (row-major, MSB first, rows padded to whole bytes): 1 bits are drawn at `gray`,
    /// 0 bits are left unchanged.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] if `data` is shorter than the bitmap.
    pub fn blit(&mut self, x: i32, y: i32, data: &[u8], w: usize, h: usize, gray: u8) -> Result<(), Error<B::Error>> {
        let stride = w.div_ceil(8);
        if data.len() < stride * h {
            return Err(Error::InvalidArgument);
        }
        for j in 0..h {
            for i in 0..w {
                if data[j * stride + (i >> 3)] & (0x80 >> (i & 7)) != 0 {
                    self.set_pixel(x + i as i32, y + j as i32, gray);
                }
            }
        }
        Ok(())
    }

    /// Copy a 4-bit-per-pixel bitmap in RAM layout (two pixels per byte, low nibble first, rows padded to bytes).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] if `data` is shorter than the bitmap.
    pub fn blit_gray(&mut self, x: i32, y: i32, data: &[u8], w: usize, h: usize) -> Result<(), Error<B::Error>> {
        let stride = w.div_ceil(2);
        if data.len() < stride * h {
            return Err(Error::InvalidArgument);
        }
        for j in 0..h {
            for i in 0..w {
                self.set_pixel(x + i as i32, y + j as i32, (data[j * stride + (i >> 1)] >> (4 * (i & 1))) & 0x0F);
            }
        }
        Ok(())
    }

    /// Write only a window of the framebuffer (x and w are widened to even values). The window's rows are sent one
    /// write per row.
    ///
    /// # Errors
    ///
    /// [`Error::Bus`] if a transfer fails.
    pub fn show_region(&mut self, x: i32, y: i32, w: i32, h: i32) -> Result<(), Error<B::Error>> {
        let x0 = (x.max(0) as usize) & !1;
        let x1 = ((((x + w).max(0)) as usize).min(self.width) + 1) & !1;
        let y0 = y.max(0) as usize;
        let y1 = (((y + h).max(0)) as usize).min(self.height);
        if x1 <= x0 || y1 <= y0 {
            return Ok(());
        }
        self.inner.set_window(x0 >> 1, (x1 >> 1) - 1, y0, y1 - 1)?;
        for r in y0..y1 {
            let s = r * self.inner.row_bytes + (x0 >> 1);
            let e = r * self.inner.row_bytes + (x1 >> 1);
            self.inner.bus.write_data(&self.inner.fb[s..e]).map_err(Error::Bus)?;
        }
        Ok(())
    }

    // ---- chip settings ---------------------------------------------------------------------

    /// Set the segment current, 0..=255.
    pub fn set_contrast(&mut self, value: u8) -> Result<(), Error<B::Error>> {
        self.command(&[CMD_CONTRAST, value])
    }

    /// Switch the display on or off (RAM kept).
    pub fn set_display(&mut self, on: bool) -> Result<(), Error<B::Error>> {
        self.command(&[if on { CMD_DISPLAY_ON } else { CMD_DISPLAY_OFF }])
    }

    /// Display off and, when `deep`, the internal VDD regulator off (RAM kept but not accessible).
    pub fn sleep(&mut self, deep: bool) -> Result<(), Error<B::Error>> {
        self.command(&[CMD_DISPLAY_OFF])?;
        if deep {
            self.command(&[CMD_FUNCTION_A, 0x00])?;
            self.inner.deep = true;
        }
        Ok(())
    }

    /// Leave sleep: re-enable the VDD regulator if needed, display on, wait 200 ms.
    pub fn wake(&mut self) -> Result<(), Error<B::Error>> {
        if self.inner.deep {
            self.command(&[CMD_FUNCTION_A, 0x01])?;
            self.inner.deep = false;
            self.bus.delay_ms(1);
        }
        self.command(&[CMD_DISPLAY_ON])?;
        self.bus.delay_ms(200);
        Ok(())
    }

    /// Invert the gray levels (GS0 <-> GS15).
    pub fn set_invert(&mut self, on: bool) -> Result<(), Error<B::Error>> {
        self.command(&[if on { 0xA7 } else { CMD_MODE_NORMAL }])
    }

    /// Test modes with the RAM kept: 0 normal, 1 all pixels GS15, 2 all pixels GS0.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] if `mode` is above 2.
    pub fn set_all_on(&mut self, mode: u8) -> Result<(), Error<B::Error>> {
        if mode > 2 {
            return Err(Error::InvalidArgument);
        }
        self.command(&[CMD_MODE_NORMAL + mode])
    }

    /// Mirror the picture through the re-map register (the framebuffer is unchanged): horizontal sets the column and
    /// nibble remap bits together (`A[1:0] = 11`), vertical sets the COM remap bit `A[4]`.
    pub fn set_flip(&mut self, horizontal: bool, vertical: bool) -> Result<(), Error<B::Error>> {
        let mut r = self.inner.remap & !0x13;
        if horizontal {
            r |= 0x03;
        }
        if vertical {
            r |= 0x10;
        }
        self.set_remap(r)
    }

    /// Write the raw re-map byte (`0xA0`); the framebuffer layout assumes horizontal address increment (`A[2] = 0`).
    pub fn set_remap(&mut self, value: u8) -> Result<(), Error<B::Error>> {
        self.inner.remap = value;
        self.command(&[CMD_REMAP, value])
    }

    /// Set the display start line (hardware vertical scroll), 0..=127.
    pub fn set_start_line(&mut self, line: u8) -> Result<(), Error<B::Error>> {
        self.command(&[CMD_START_LINE, line & 0x7F])
    }

    /// Set the vertical display offset, 0..=127.
    pub fn set_display_offset(&mut self, offset: u8) -> Result<(), Error<B::Error>> {
        self.command(&[CMD_OFFSET, offset & 0x7F])
    }

    /// Set the multiplex ratio, 16..=128.
    pub fn set_multiplex(&mut self, ratio: u8) -> Result<(), Error<B::Error>> {
        if !(16..=128).contains(&ratio) {
            return Err(Error::InvalidArgument);
        }
        self.command(&[CMD_MULTIPLEX, ratio - 1])
    }

    /// Set the front clock divider (1..=16) and oscillator frequency (0..=15).
    pub fn set_clock(&mut self, divide: u8, osc: u8) -> Result<(), Error<B::Error>> {
        if !(1..=16).contains(&divide) || osc > 15 {
            return Err(Error::InvalidArgument);
        }
        self.command(&[CMD_CLOCK, (osc << 4) | (divide - 1)])
    }

    /// Set the phase 1 and phase 2 lengths in DCLKs, 1..=15 each.
    pub fn set_phase_length(&mut self, phase1: u8, phase2: u8) -> Result<(), Error<B::Error>> {
        if !(1..=15).contains(&phase1) || !(1..=15).contains(&phase2) {
            return Err(Error::InvalidArgument);
        }
        self.command(&[CMD_PHASE, (phase2 << 4) | phase1])
    }

    fn function_b(&mut self) -> Result<(), Error<B::Error>> {
        let v = 0x60 | if self.inner.second_precharge { 0x02 } else { 0 } | if self.inner.ext_vsl { 0x01 } else { 0 };
        self.command(&[CMD_FUNCTION_B, v])
    }

    /// Enable or disable the second pre-charge and set its period, 1..=15 DCLKs.
    pub fn set_second_precharge(&mut self, enable: bool, period: u8) -> Result<(), Error<B::Error>> {
        if !(1..=15).contains(&period) {
            return Err(Error::InvalidArgument);
        }
        self.inner.second_precharge = enable;
        self.function_b()?;
        self.command(&[CMD_PRECHARGE2, period])
    }

    /// Set the pre-charge voltage level, 0..=8.
    pub fn set_precharge_voltage(&mut self, value: u8) -> Result<(), Error<B::Error>> {
        if value > 8 {
            return Err(Error::InvalidArgument);
        }
        self.command(&[CMD_PRECHARGE_V, value])
    }

    /// Set the VCOMH deselect level, 0..=7.
    pub fn set_vcomh(&mut self, value: u8) -> Result<(), Error<B::Error>> {
        if value > 7 {
            return Err(Error::InvalidArgument);
        }
        self.command(&[CMD_VCOMH, value])
    }

    /// Set the gray-scale table (GS1..GS15 pulse widths, 1..=63, strictly increasing) or restore the linear table
    /// with `None`.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] if the widths are not strictly increasing within 1..=63.
    pub fn set_gray_table(&mut self, widths: Option<&[u8; 15]>) -> Result<(), Error<B::Error>> {
        match widths {
            None => self.command(&[CMD_GRAY_LINEAR]),
            Some(w) => {
                let mut prev = 0u8;
                for &v in w.iter() {
                    if v <= prev || v > 63 {
                        return Err(Error::InvalidArgument);
                    }
                    prev = v;
                }
                let mut stream = [0u8; 16];
                stream[0] = CMD_GRAY_TABLE;
                stream[1..].copy_from_slice(w);
                self.command(&stream)
            }
        }
    }

    /// Select the internal VDD regulator (needs VCI > 2.6 V) or an external VDD.
    pub fn set_vdd_regulator(&mut self, internal: bool) -> Result<(), Error<B::Error>> {
        self.command(&[CMD_FUNCTION_A, internal as u8])
    }

    /// Select an external VSL.
    pub fn set_external_vsl(&mut self, external: bool) -> Result<(), Error<B::Error>> {
        self.inner.ext_vsl = external;
        self.function_b()
    }

    /// Set the GPIO pins: 0 input disabled, 1 input enabled, 2 output low, 3 output high.
    pub fn set_gpio(&mut self, mode: u8) -> Result<(), Error<B::Error>> {
        if mode > 3 {
            return Err(Error::InvalidArgument);
        }
        self.command(&[CMD_GPIO, mode])
    }

    /// Lock (`0x16`) or unlock (`0x12`) the command interface.
    pub fn set_command_lock(&mut self, lock: bool) -> Result<(), Error<B::Error>> {
        self.command(&[CMD_LOCK, if lock { 0x16 } else { 0x12 }])
    }

    /// Configure the continuous horizontal scroll (one column per step); start it with [`Self::scroll_start`].
    ///
    /// `interval` is the step interval code 0..=7 (0 = 6 frames, 1 = 32, 2 = 64, 3 = 256, 4 = 3, 5 = 4, 6 = 5,
    /// 7 = 2 frames); rows 0..=127, column bytes 0..=63.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] if `interval` is above 7.
    pub fn set_scroll_horizontal(
        &mut self,
        right: bool,
        start_row: u8,
        end_row: u8,
        interval: u8,
        start_col: u8,
        end_col: u8,
    ) -> Result<(), Error<B::Error>> {
        if interval > 7 {
            return Err(Error::InvalidArgument);
        }
        self.command(&[if right { 0x26 } else { 0x27 }, 0x00, start_row, interval, end_row, start_col, end_col, 0x00])
    }

    /// Activate the scroll (`0x2F`).
    pub fn scroll_start(&mut self) -> Result<(), Error<B::Error>> {
        self.command(&[0x2F])
    }

    /// Deactivate the scroll (`0x2E`) and rewrite the RAM from the framebuffer.
    pub fn scroll_stop(&mut self) -> Result<(), Error<B::Error>> {
        self.command(&[0x2E])?;
        self.show()
    }

    /// Send raw bytes as one command stream.
    pub fn send_command(&mut self, bytes: &[u8]) -> Result<(), Error<B::Error>> {
        self.command(bytes)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as Tx};

    const A: u8 = 0x3C;
    const WINDOW: [u8; 7] = [0x00, 0x15, 0x00, 0x3F, 0x75, 0x00, 0x7F];

    fn setup(height: u8, remap: u8) -> Vec<u8> {
        vec![
            0x00, 0xFD, 0x12, 0xAE, 0xA8, height - 1, 0xA1, 0x00, 0xA2, 0x00, 0xA0, remap, 0xAB, 0x01, 0x81, 0x7F,
            0xB1, 0x74, 0xB3, 0x00, 0xB9, 0xBC, 0x05, 0xBE, 0x05, 0xA4,
        ]
    }

    fn data_tx(data: &[u8]) -> Vec<Tx> {
        data.chunks(I2C_CHUNK - 1)
            .map(|c| {
                let mut v = vec![0x40];
                v.extend_from_slice(c);
                Tx::write(A, v)
            })
            .collect()
    }

    /// Transactions of a complete initialisation (128 x 128).
    fn init_tx() -> Vec<Tx> {
        let mut v = vec![Tx::write(A, setup(128, 0)), Tx::write(A, WINDOW.to_vec())];
        v.extend(data_tx(&[0u8; 8192]));
        v.push(Tx::write(A, vec![0x00, 0xAF]));
        v
    }

    type I2cChip = Ssd1327Full<I2cBus<I2cMock, NoopDelay>>;

    fn full(extra: Vec<Tx>) -> I2cChip {
        let mut tx = init_tx();
        tx.extend(extra);
        Ssd1327Full::new(I2cMock::new(&tx), A, NoopDelay::new(), 128, 128, 0).unwrap()
    }

    fn finish(chip: I2cChip) {
        let (mut i2c, _) = chip.release();
        i2c.done();
    }

    fn cmd(bytes: &[u8]) -> Vec<Tx> {
        let mut v = vec![0x00];
        v.extend_from_slice(bytes);
        vec![Tx::write(A, v)]
    }

    #[test]
    fn init_sequence_and_geometry() {
        let tx = init_tx();
        let chip = Ssd1327Minimal::new(I2cMock::new(&tx), A, NoopDelay::new(), 128, 128, 0).unwrap();
        assert_eq!((chip.width(), chip.height()), (128, 128));
        let (mut i2c, _) = chip.release();
        i2c.done();
    }

    #[test]
    fn custom_height_and_remap() {
        let mut tx = vec![Tx::write(A, setup(96, 0x51)), Tx::write(A, vec![0x00, 0x15, 0x00, 0x3F, 0x75, 0x00, 0x5F])];
        tx.extend(data_tx(&[0u8; 6144]));
        tx.push(Tx::write(A, vec![0x00, 0xAF]));
        let chip = Ssd1327Minimal::new(I2cMock::new(&tx), A, NoopDelay::new(), 128, 96, 0x51).unwrap();
        let (mut i2c, _) = chip.release();
        i2c.done();
    }

    #[test]
    fn invalid_arguments_are_rejected_without_bus_traffic() {
        for (w, h) in [(127, 128), (130, 128), (0, 128), (128, 8), (128, 129)] {
            let mut i2c = I2cMock::new(&[]);
            let r = Ssd1327Minimal::new(i2c.clone(), A, NoopDelay::new(), w, h, 0);
            assert!(matches!(r, Err(Error::InvalidArgument)), "{w}x{h}");
            i2c.done();
        }
    }

    #[test]
    fn show_writes_window_and_packed_nibbles() {
        let mut fb = vec![0u8; 8192];
        fb[0] = 0x95;
        fb[8191] = 0xF0;
        let mut extra = vec![Tx::write(A, WINDOW.to_vec())];
        extra.extend(data_tx(&fb));
        let mut chip = full(extra);
        chip.set_pixel(0, 0, 5);
        chip.set_pixel(1, 0, 9);
        chip.set_pixel(127, 127, 15);
        chip.set_pixel(128, 0, 15);
        chip.set_pixel(-1, 5, 15);
        chip.show().unwrap();
        finish(chip);
    }

    #[test]
    fn pixel_drawing_in_the_framebuffer() {
        let mut chip = full(vec![]);
        chip.set_pixel(10, 4, 7);
        assert_eq!((chip.get_pixel(10, 4), chip.get_pixel(11, 4), chip.get_pixel(-1, 0)), (7, 0, 0));
        chip.set_pixel(11, 4, 3);
        assert_eq!(chip.get_pixel(10, 4), 7);
        chip.fill(15);
        assert_eq!(chip.get_pixel(127, 127), 15);
        chip.clear(0);
        chip.draw_line(0, 0, 3, 3, 9);
        assert!((0..4).all(|i| chip.get_pixel(i, i) == 9));
        chip.clear(0);
        chip.draw_rect(2, 2, 4, 3, 8, false);
        assert_eq!((chip.get_pixel(2, 2), chip.get_pixel(5, 4), chip.get_pixel(3, 3)), (8, 8, 0));
        chip.draw_rect(10, 10, 3, 3, 6, true);
        assert_eq!(chip.get_pixel(11, 11), 6);
        chip.clear(0);
        chip.blit(0, 0, &[0b1010_0000], 3, 1, 12).unwrap();
        assert_eq!((chip.get_pixel(0, 0), chip.get_pixel(1, 0), chip.get_pixel(2, 0)), (12, 0, 12));
        chip.blit_gray(4, 0, &[0x21, 0x03], 3, 1).unwrap();
        assert_eq!((chip.get_pixel(4, 0), chip.get_pixel(5, 0), chip.get_pixel(6, 0)), (1, 2, 3));
        assert!(matches!(chip.blit(0, 0, &[], 8, 1, 1), Err(Error::InvalidArgument)));
        finish(chip);
    }

    #[test]
    fn show_region_widens_x_and_sends_rows() {
        let mut extra = cmd(&[0x15, 0x02, 0x03, 0x75, 0x02, 0x02]);
        extra.push(Tx::write(A, vec![0x40, 0xF0, 0x00]));
        let mut chip = full(extra);
        chip.set_pixel(5, 2, 15);
        chip.show_region(5, 2, 2, 1).unwrap();
        finish(chip);
    }

    #[test]
    fn settings_commands() {
        let mut extra = vec![];
        extra.extend(cmd(&[0x81, 0x40]));
        extra.extend(cmd(&[0xAE]));
        extra.extend(cmd(&[0xAF]));
        extra.extend(cmd(&[0xA7]));
        extra.extend(cmd(&[0xA4]));
        extra.extend(cmd(&[0xA5]));
        extra.extend(cmd(&[0xA6]));
        extra.extend(cmd(&[0xA0, 0x03]));
        extra.extend(cmd(&[0xA0, 0x10]));
        extra.extend(cmd(&[0xA0, 0x13]));
        extra.extend(cmd(&[0xA0, 0x51]));
        extra.extend(cmd(&[0xA0, 0x40]));
        extra.extend(cmd(&[0xA1, 20]));
        extra.extend(cmd(&[0xA2, 16]));
        extra.extend(cmd(&[0xA8, 95]));
        extra.extend(cmd(&[0xB3, 0x91]));
        extra.extend(cmd(&[0xB1, 0x53]));
        extra.extend(cmd(&[0xD5, 0x62]));
        extra.extend(cmd(&[0xB6, 6]));
        extra.extend(cmd(&[0xD5, 0x63]));
        extra.extend(cmd(&[0xBC, 7]));
        extra.extend(cmd(&[0xBE, 4]));
        extra.extend(cmd(&[0xB8, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15]));
        extra.extend(cmd(&[0xB9]));
        extra.extend(cmd(&[0xAB, 0x00]));
        extra.extend(cmd(&[0xAB, 0x01]));
        extra.extend(cmd(&[0xB5, 3]));
        extra.extend(cmd(&[0xFD, 0x16]));
        extra.extend(cmd(&[0xFD, 0x12]));
        extra.extend(cmd(&[0x84, 0x85]));
        let mut c = full(extra);
        c.set_contrast(0x40).unwrap();
        c.set_display(false).unwrap();
        c.set_display(true).unwrap();
        c.set_invert(true).unwrap();
        c.set_invert(false).unwrap();
        c.set_all_on(1).unwrap();
        c.set_all_on(2).unwrap();
        c.set_flip(true, false).unwrap();
        c.set_flip(false, true).unwrap();
        c.set_flip(true, true).unwrap();
        c.set_remap(0x51).unwrap();
        c.set_flip(false, false).unwrap();
        c.set_start_line(20).unwrap();
        c.set_display_offset(16).unwrap();
        c.set_multiplex(96).unwrap();
        c.set_clock(2, 9).unwrap();
        c.set_phase_length(3, 5).unwrap();
        c.set_second_precharge(true, 6).unwrap();
        c.set_external_vsl(true).unwrap();
        c.set_precharge_voltage(7).unwrap();
        c.set_vcomh(4).unwrap();
        c.set_gray_table(Some(&[1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15])).unwrap();
        c.set_gray_table(None).unwrap();
        c.set_vdd_regulator(false).unwrap();
        c.set_vdd_regulator(true).unwrap();
        c.set_gpio(3).unwrap();
        c.set_command_lock(true).unwrap();
        c.set_command_lock(false).unwrap();
        c.send_command(&[0x84, 0x85]).unwrap();
        finish(c);
    }

    #[test]
    fn set_all_on_zero_is_normal_and_validation_has_no_traffic() {
        let mut c = full(cmd(&[0xA4]));
        c.set_all_on(0).unwrap();
        assert!(matches!(c.set_all_on(3), Err(Error::InvalidArgument)));
        assert!(matches!(c.set_multiplex(8), Err(Error::InvalidArgument)));
        assert!(matches!(c.set_clock(17, 0), Err(Error::InvalidArgument)));
        assert!(matches!(c.set_phase_length(0, 1), Err(Error::InvalidArgument)));
        assert!(matches!(c.set_second_precharge(true, 16), Err(Error::InvalidArgument)));
        assert!(matches!(c.set_precharge_voltage(9), Err(Error::InvalidArgument)));
        assert!(matches!(c.set_vcomh(8), Err(Error::InvalidArgument)));
        assert!(matches!(c.set_gpio(4), Err(Error::InvalidArgument)));
        assert!(matches!(c.set_scroll_horizontal(true, 0, 1, 8, 0, 63), Err(Error::InvalidArgument)));
        assert!(matches!(c.set_gray_table(Some(&[1; 15])), Err(Error::InvalidArgument)));
        assert!(matches!(
            c.set_gray_table(Some(&[50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63, 64])),
            Err(Error::InvalidArgument)
        ));
        finish(c);
    }

    #[test]
    fn scroll_and_sleep_wake() {
        let mut extra = vec![];
        extra.extend(cmd(&[0x26, 0, 0, 2, 127, 0, 63, 0]));
        extra.extend(cmd(&[0x27, 0, 8, 4, 40, 2, 30, 0]));
        extra.extend(cmd(&[0x2F]));
        extra.extend(cmd(&[0x2E]));
        extra.push(Tx::write(A, WINDOW.to_vec()));
        extra.extend(data_tx(&[0u8; 8192]));
        extra.extend(cmd(&[0xAE]));
        extra.extend(cmd(&[0xAB, 0x00]));
        extra.extend(cmd(&[0xAB, 0x01]));
        extra.extend(cmd(&[0xAF]));
        extra.extend(cmd(&[0xAE]));
        extra.extend(cmd(&[0xAF]));
        let mut c = full(extra);
        c.set_scroll_horizontal(true, 0, 127, 2, 0, 63).unwrap();
        c.set_scroll_horizontal(false, 8, 40, 4, 2, 30).unwrap();
        c.scroll_start().unwrap();
        c.scroll_stop().unwrap();
        c.sleep(true).unwrap();
        c.wake().unwrap();
        c.sleep(false).unwrap();
        c.wake().unwrap();
        finish(c);
    }

    // ---- SPI (4-wire) via a display bus ---------------------------------------------------

    use crate::connection::display::{DisplayBus, DisplayError};

    #[derive(Debug, PartialEq)]
    enum Ev {
        Reset,
        Cmd(u8, Vec<u8>),
        Data(Vec<u8>),
    }

    struct MockBus {
        events: Vec<Ev>,
    }

    impl DisplayBus for MockBus {
        type Error = DisplayError<(), (), (), ()>;
        fn reset(&mut self) -> Result<(), Self::Error> {
            self.events.push(Ev::Reset);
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

    #[test]
    fn spi_init_stream_and_clear() {
        let chip = Ssd1327SpiMinimal::new_spi(MockBus { events: vec![] }, 128, 128, 0).unwrap();
        let ev = &chip.bus.conn.events;
        assert_eq!(ev[0], Ev::Reset);
        let cmds: Vec<u8> =
            ev.iter().filter_map(|e| if let Ev::Cmd(c, d) = e { assert!(d.is_empty()); Some(*c) } else { None }).collect();
        assert_eq!(&cmds[..25], &setup(128, 0)[1..]);
        assert_eq!(&cmds[25..31], &WINDOW[1..]);
        assert_eq!(*cmds.last().unwrap(), 0xAF);
        let total: usize = ev.iter().filter_map(|e| if let Ev::Data(d) = e { Some(d.len()) } else { None }).sum();
        assert_eq!(total, 8192);
    }

    #[test]
    fn spi_show_and_scroll() {
        let mut chip = Ssd1327SpiFull::new_spi(MockBus { events: vec![] }, 128, 128, 0).unwrap();
        let n = chip.bus.conn.events.len();
        chip.set_pixel(0, 0, 4);
        chip.show().unwrap();
        let ev = &chip.bus.conn.events[n..];
        let cmds: Vec<u8> = ev.iter().filter_map(|e| if let Ev::Cmd(c, _) = e { Some(*c) } else { None }).collect();
        assert_eq!(cmds, vec![0x15, 0x00, 0x3F, 0x75, 0x00, 0x7F]);
        if let Ev::Data(d) = &ev[6] {
            assert_eq!(d.len(), 128);
            assert_eq!(d[0], 0x04);
        } else {
            panic!("data expected");
        }
        let n = chip.bus.conn.events.len();
        chip.set_scroll_horizontal(true, 0, 127, 0, 0, 63).unwrap();
        let cmds: Vec<u8> =
            chip.bus.conn.events[n..].iter().filter_map(|e| if let Ev::Cmd(c, _) = e { Some(*c) } else { None }).collect();
        assert_eq!(cmds, vec![0x26, 0, 0, 0, 127, 0, 63, 0]);
    }
}
