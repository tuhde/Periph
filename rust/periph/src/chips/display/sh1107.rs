//! SH1107 — 128 x 128 OLED/PLED segment/common driver with controller (Sino Wealth), the chip behind the
//! 1.5" 128 x 128 OLED modules.
//!
//! Drives a monochrome SH1107 panel over I²C or 4-wire SPI.
//!
//! ## I²C
//!
//! 7-bit address `0x3C` (SA0 = VSS) or `0x3D` (SA0 = VDD1). Every write starts with a control byte (`0x00` = the
//! rest are commands, `0x40` = the rest is display RAM data); data is sent in writes of at most [`I2C_CHUNK`]
//! bytes including the control byte ([`Sh1107Minimal::new`]).
//!
//! ## 4-wire SPI
//!
//! [`Sh1107Minimal::new_spi`] / [`Sh1107Full::new_spi`] drive the chip through a
//! [`DisplayBus`](crate::connection::display::DisplayBus) (CS, D/C = A0, RES optional): SPI mode 0, up to 2 MHz
//! (4 MHz at VDD1 >= 2.4 V), IM0 = IM1 = IM2 = 0. Every command byte, including arguments, is sent with D/C low;
//! RAM data with D/C high. SPI cannot read: `read_status` / `read_page` return [`Error::Unsupported`].
//! [`Sh1107SpiMinimal`] and [`Sh1107SpiFull`] are the aliases for these types.
//!
//! ## Framebuffer
//!
//! The chip has 128 RAM columns and 16 pages, so there is no column offset. All drawing goes into a framebuffer
//! inside the driver (`width * height / 8` bytes, page-major, bit 0 = top pixel of the page, no heap); `show` sends
//! it page by page (page addressing, reset default) or column by column ([`Sh1107Full::set_addressing_mode`] with
//! [`Addressing::Vertical`]). The initialisation follows the datasheet power-on flow: setup stream with the display
//! off, DC-DC configured, RAM cleared, display on + 100 ms.

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

use crate::connection::display::DisplayBus;

use super::mono_oled::MonoFramebuffer;
pub use super::mono_oled::{Error, I2cBus, SpiBus, Transport};

/// Maximum number of RAM columns.
pub const WIDTH: usize = 128;
/// Maximum number of rows.
pub const HEIGHT: usize = 128;
/// Largest I²C write in bytes including the control byte (the 32-byte limit of some I²C layers).
pub const I2C_CHUNK: usize = 32;
/// Largest data write in bytes on the SPI transport (one page).
pub const SPI_CHUNK: usize = 128;

const CMD_COL_LO: u8 = 0x00; // | A[3:0]
const CMD_COL_HI: u8 = 0x10; // | A[7:4]
const CMD_ADDRESSING: u8 = 0x20; // | mode (0 page, 1 vertical)
const CMD_START_LINE: u8 = 0xDC;
const CMD_CONTRAST: u8 = 0x81;
const CMD_SEG_REMAP: u8 = 0xA0; // | ADC
const CMD_ALL_ON: u8 = 0xA4; // | 1
const CMD_INVERT: u8 = 0xA6; // | 1
const CMD_MULTIPLEX: u8 = 0xA8;
const CMD_DCDC: u8 = 0xAD;
const CMD_DISPLAY: u8 = 0xAE; // | 1
const CMD_PAGE: u8 = 0xB0; // | A[3:0]
const CMD_SCAN: u8 = 0xC0; // | (scan << 3)
const CMD_OFFSET: u8 = 0xD3;
const CMD_CLOCK: u8 = 0xD5;
const CMD_PRECHARGE: u8 = 0xD9;
const CMD_VCOM: u8 = 0xDB;

/// SH1107 minimal driver — a monochrome framebuffer display of up to 128 x 128 pixels.
///
/// See the [module documentation](self).
pub struct Sh1107Minimal<B> {
    bus: B,
    width: usize,
    height: usize,
    pages: u8,
    vertical: bool,
    dcdc: bool,
    adc: u8,
    scan: u8,
    canvas: MonoFramebuffer,
}

impl<I2C: I2c, D: DelayNs> Sh1107Minimal<I2cBus<I2C, D>> {
    /// Create the driver on an I²C bus and run the initialisation sequence (about 150 ms).
    ///
    /// # Arguments
    ///
    /// * `i2c`           – I²C bus.
    /// * `addr`          – 7-bit address, `0x3C` (SA0 = VSS) or `0x3D` (SA0 = VDD1).
    /// * `delay`         – Delay provider.
    /// * `width`         – Visible columns, 1..=128 (typically 128).
    /// * `height`        – Rows, a multiple of 8, 8..=128.
    /// * `internal_dcdc` – `true` for the internal charge pump, `false` for an external VPP.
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
        internal_dcdc: bool,
    ) -> Result<Self, Error<I2C::Error>> {
        Self::with_bus(I2cBus { i2c, delay, addr }, width, height, internal_dcdc)
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        (self.bus.i2c, self.bus.delay)
    }
}

impl<DB: DisplayBus> Sh1107Minimal<SpiBus<DB, SPI_CHUNK>> {
    /// Create the driver on a 4-wire SPI display connection and run the initialisation sequence (about 150 ms).
    ///
    /// # Arguments
    ///
    /// * `connection`    – [`DisplayBus`] (CS, D/C = A0, RES optional, no BUSY).
    /// * `width`         – Visible columns, 1..=128.
    /// * `height`        – Rows, a multiple of 8, 8..=128.
    /// * `internal_dcdc` – `true` for the internal charge pump.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a bad size, [`Error::Bus`] when a transfer fails.
    pub fn new_spi(
        connection: DB,
        width: usize,
        height: usize,
        internal_dcdc: bool,
    ) -> Result<Self, Error<DB::Error>> {
        Self::with_bus(SpiBus { conn: connection }, width, height, internal_dcdc)
    }

    /// Release the display connection.
    pub fn release_spi(self) -> DB {
        self.bus.conn
    }
}

impl<B: Transport> Sh1107Minimal<B> {
    fn with_bus(
        bus: B,
        width: usize,
        height: usize,
        internal_dcdc: bool,
    ) -> Result<Self, Error<B::Error>> {
        if !(1..=WIDTH).contains(&width)
            || !(8..=HEIGHT).contains(&height)
            || height % 8 != 0
        {
            return Err(Error::InvalidArgument);
        }
        let mut d = Self {
            bus,
            width,
            height,
            pages: (height / 8) as u8,
            vertical: false,
            dcdc: internal_dcdc,
            adc: 0,
            scan: 0,
            canvas: MonoFramebuffer::new(width, height),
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

    /// Zero the framebuffer. Call [`Self::show`] to update the panel.
    pub fn clear(&mut self) {
        self.canvas.clear();
    }

    /// Set or clear one pixel in the framebuffer. Out-of-range coordinates are ignored.
    ///
    /// # Arguments
    ///
    /// * `x`  – Column, 0..width.
    /// * `y`  – Row, 0..height.
    /// * `on` – `true` to set the pixel, `false` to clear it.
    pub fn set_pixel(&mut self, x: i32, y: i32, on: bool) {
        self.canvas.set_pixel(x, y, on);
    }

    /// Write the whole framebuffer to the display RAM (page addressing: page + column command, then `width` data bytes
    /// per page; vertical addressing: a column command per column, then that column's `height / 8` bytes).
    ///
    /// # Errors
    ///
    /// [`Error::Bus`] if a transfer fails.
    pub fn show(&mut self) -> Result<(), Error<B::Error>> {
        if self.vertical {
            return self.show_vertical();
        }
        for page in 0..self.pages {
            self.show_page_inner(page)?;
        }
        Ok(())
    }

    // ---- internals ------------------------------------------------------------------------

    fn command(&mut self, bytes: &[u8]) -> Result<(), Error<B::Error>> {
        self.bus.write_commands(bytes).map_err(Error::Bus)
    }

    fn address_bytes(page: u8, column: u8) -> [u8; 3] {
        [CMD_PAGE | (page & 0x0F), CMD_COL_LO | (column & 0x0F), CMD_COL_HI | ((column >> 4) & 0x0F)]
    }

    fn show_vertical(&mut self) -> Result<(), Error<B::Error>> {
        let mut cols = [0u8; super::mono_oled::FB_SIZE];
        self.canvas.transposed(&mut cols);
        let n = self.pages as usize;
        for column in 0..self.width {
            self.command(&Self::address_bytes(0, column as u8))?;
            self.bus.write_data(&cols[column * n..(column + 1) * n]).map_err(Error::Bus)?;
        }
        Ok(())
    }

    fn show_page_inner(&mut self, page: u8) -> Result<(), Error<B::Error>> {
        let mut buf = [0u8; WIDTH];
        let w = self.width;
        buf[..w].copy_from_slice(self.canvas.page(page as usize));
        self.command(&Self::address_bytes(page, 0))?;
        self.bus.write_data(&buf[..w]).map_err(Error::Bus)
    }

    /// Datasheet power-on flow: setup stream, DC-DC, RAM clear, display on.
    fn init_sequence(&mut self) -> Result<(), Error<B::Error>> {
        self.bus.hardware_reset().map_err(Error::Bus)?;
        self.bus.delay_ms(1);
        let stream = [
            CMD_DISPLAY,
            CMD_CLOCK,
            0x50,
            CMD_MULTIPLEX,
            (self.height - 1) as u8,
            CMD_OFFSET,
            0x00,
            CMD_START_LINE,
            0x00,
            CMD_SEG_REMAP | self.adc,
            CMD_SCAN | (self.scan << 3),
            CMD_CONTRAST,
            0x80,
            CMD_PRECHARGE,
            0x22,
            CMD_VCOM,
            0x35,
            CMD_ADDRESSING,
            CMD_ALL_ON,
            CMD_INVERT,
        ];
        self.command(&stream)?;
        self.command(&[CMD_DCDC, if self.dcdc { 0x81 } else { 0x80 }])?;
        let zeros = [0u8; WIDTH];
        for page in 0..(HEIGHT / 8) as u8 {
            self.command(&Self::address_bytes(page, 0))?;
            self.bus.write_data(&zeros).map_err(Error::Bus)?;
        }
        self.command(&[CMD_DISPLAY | 1])?;
        self.bus.delay_ms(100);
        Ok(())
    }
}

/// Memory addressing mode of the SH1107.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Addressing {
    /// Page addressing (reset default).
    Page,
    /// Vertical addressing: the page pointer auto-increments after every data byte.
    Vertical,
}

/// SH1107 full driver — extends [`Sh1107Minimal`] (reachable through `Deref`) with drawing primitives, contrast,
/// sleep, invert, all-on test, flip, hardware scroll, display offset, multiplex ratio, clock, pre-charge,
/// VCOM level, DC-DC control, addressing mode, status and RAM reads (I²C only) and raw commands.
pub struct Sh1107Full<B> {
    inner: Sh1107Minimal<B>,
}

impl<B> core::ops::Deref for Sh1107Full<B> {
    type Target = Sh1107Minimal<B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<B> core::ops::DerefMut for Sh1107Full<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

/// SH1107 over 4-wire SPI — minimal driver ([`Sh1107Minimal`] on a [`SpiBus`]; create it with `new_spi`).
pub type Sh1107SpiMinimal<DB> = Sh1107Minimal<SpiBus<DB, SPI_CHUNK>>;

/// SH1107 over 4-wire SPI — full driver ([`Sh1107Full`] on a [`SpiBus`]; create it with `new_spi`).
pub type Sh1107SpiFull<DB> = Sh1107Full<SpiBus<DB, SPI_CHUNK>>;

impl<I2C: I2c, D: DelayNs> Sh1107Full<I2cBus<I2C, D>> {
    /// Create the driver on an I²C bus and run the initialisation sequence.
    ///
    /// # Arguments
    ///
    /// * `i2c`           – I²C bus.
    /// * `addr`          – 7-bit address, `0x3C` or `0x3D`.
    /// * `delay`         – Delay provider.
    /// * `width`         – Visible columns, 1..=128.
    /// * `height`        – Rows, a multiple of 8, 8..=128.
    /// * `internal_dcdc` – `true` for the internal charge pump.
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
        internal_dcdc: bool,
    ) -> Result<Self, Error<I2C::Error>> {
        Ok(Self { inner: Sh1107Minimal::new(i2c, addr, delay, width, height, internal_dcdc)? })
    }
}

impl<DB: DisplayBus> Sh1107Full<SpiBus<DB, SPI_CHUNK>> {
    /// Create the driver on a 4-wire SPI display connection and run the initialisation sequence.
    ///
    /// # Arguments
    ///
    /// * `connection`    – [`DisplayBus`] (CS, D/C = A0, RES optional, no BUSY).
    /// * `width`         – Visible columns, 1..=128.
    /// * `height`        – Rows, a multiple of 8, 8..=128.
    /// * `internal_dcdc` – `true` for the internal charge pump.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a bad size, [`Error::Bus`] when a transfer fails.
    pub fn new_spi(
        connection: DB,
        width: usize,
        height: usize,
        internal_dcdc: bool,
    ) -> Result<Self, Error<DB::Error>> {
        Ok(Self { inner: Sh1107Minimal::new_spi(connection, width, height, internal_dcdc)? })
    }
}

impl<B: Transport> Sh1107Full<B> {
    // ---- framebuffer ----------------------------------------------------------------------

    /// Return a framebuffer pixel; out-of-range coordinates read as `false`.
    pub fn get_pixel(&self, x: i32, y: i32) -> bool {
        self.canvas.get_pixel(x, y)
    }

    /// Set (or clear) the whole framebuffer.
    pub fn fill(&mut self, on: bool) {
        self.canvas.fill(on);
    }

    /// Draw a Bresenham line into the framebuffer.
    pub fn draw_line(&mut self, x0: i32, y0: i32, x1: i32, y1: i32, on: bool) {
        self.canvas.draw_line(x0, y0, x1, y1, on);
    }

    /// Draw a rectangle outline or a filled rectangle into the framebuffer.
    pub fn draw_rect(&mut self, x: i32, y: i32, w: i32, h: i32, on: bool, fill: bool) {
        self.canvas.draw_rect(x, y, w, h, on, fill);
    }

    /// Copy a column-major bitmap (8 pixels per byte, bit 0 = top) into the framebuffer.
    ///
    /// `columns` holds `height_pages` groups of columns, page by page: byte `p * n + c` is column `c` of page row
    /// `p` (n = `columns.len() / height_pages`). The bitmap is clipped to the framebuffer.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] if `y` is not a multiple of 8 or `height_pages` is 0.
    pub fn blit(&mut self, x: i32, y: i32, columns: &[u8], height_pages: usize) -> Result<(), Error<B::Error>> {
        if self.canvas.blit(x, y, columns, height_pages) {
            Ok(())
        } else {
            Err(Error::InvalidArgument)
        }
    }

    /// Write one framebuffer page to the display RAM (cheaper partial update); out-of-range pages are ignored.
    pub fn show_page(&mut self, page: u8) -> Result<(), Error<B::Error>> {
        if page < self.pages && !self.vertical {
            self.show_page_inner(page)?;
        }
        Ok(())
    }

    // ---- display control ------------------------------------------------------------------

    /// Set the segment output current (contrast), 0..=255 (reset `0x80`).
    pub fn set_contrast(&mut self, value: u8) -> Result<(), Error<B::Error>> {
        self.command(&[CMD_CONTRAST, value])
    }

    /// Switch the display on or off (RAM and settings are kept).
    pub fn set_display(&mut self, on: bool) -> Result<(), Error<B::Error>> {
        self.command(&[CMD_DISPLAY | on as u8])
    }

    /// Display off; the DC-DC stops, RAM and settings are kept and stay writable.
    pub fn sleep(&mut self) -> Result<(), Error<B::Error>> {
        self.set_display(false)
    }

    /// Display on, then wait 100 ms for VPP when the internal DC-DC is used.
    pub fn wake(&mut self) -> Result<(), Error<B::Error>> {
        self.set_display(true)?;
        let ms = if self.dcdc { 100 } else { 50 };
        self.bus.delay_ms(ms);
        Ok(())
    }

    /// Invert the displayed image without changing RAM.
    pub fn set_invert(&mut self, on: bool) -> Result<(), Error<B::Error>> {
        self.command(&[CMD_INVERT | on as u8])
    }

    /// Force all pixels on (test mode, RAM unchanged).
    pub fn set_all_on(&mut self, on: bool) -> Result<(), Error<B::Error>> {
        self.command(&[CMD_ALL_ON | on as u8])
    }

    /// Mirror columns (segment re-map, ADC) and/or rows (COM scan direction); the framebuffer is unchanged.
    pub fn set_flip(&mut self, horizontal: bool, vertical: bool) -> Result<(), Error<B::Error>> {
        self.adc = horizontal as u8;
        self.scan = vertical as u8;
        let stream = [CMD_SEG_REMAP | self.adc, CMD_SCAN | (self.scan << 3)];
        self.command(&stream)
    }

    /// Set the RAM line shown at COM0 (hardware vertical scroll), 0..=127.
    pub fn set_start_line(&mut self, line: u8) -> Result<(), Error<B::Error>> {
        self.command(&[CMD_START_LINE, line & 0x7F])
    }

    /// Shift the COM mapping, 0..=127.
    pub fn set_display_offset(&mut self, offset: u8) -> Result<(), Error<B::Error>> {
        self.command(&[CMD_OFFSET, offset & 0x7F])
    }

    /// Set the multiplex ratio, 1..=128.
    pub fn set_multiplex(&mut self, ratio: u8) -> Result<(), Error<B::Error>> {
        self.command(&[CMD_MULTIPLEX, ratio.wrapping_sub(1) & 0x7F])
    }

    /// Set the clock divide ratio (1..=16) and oscillator setting (0..=15, 5 = nominal).
    pub fn set_clock(&mut self, divide: u8, osc: u8) -> Result<(), Error<B::Error>> {
        self.command(&[CMD_CLOCK, ((osc & 0x0F) << 4) | (divide.wrapping_sub(1) & 0x0F)])
    }

    /// Set the pre-charge (0..=15, 0 = none) and discharge (1..=15) periods in display clocks.
    pub fn set_precharge(&mut self, precharge: u8, discharge: u8) -> Result<(), Error<B::Error>> {
        self.command(&[CMD_PRECHARGE, ((discharge & 0x0F) << 4) | (precharge & 0x0F)])
    }

    /// Set the VCOM deselect level, 0..=255 (reset `0x35`; beta = 0.430 + 0.006415 x value up to `0x3F`).
    pub fn set_vcom_deselect(&mut self, value: u8) -> Result<(), Error<B::Error>> {
        self.command(&[CMD_VCOM, value])
    }

    /// Switch the internal DC-DC on or off (external VPP) and set its switching frequency (`freq` 0..=7,
    /// 0.6 .. 1.3 x SF); call with the display off.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] if `freq` is above 7.
    pub fn set_dcdc(&mut self, on: bool, freq: u8) -> Result<(), Error<B::Error>> {
        if freq > 7 {
            return Err(Error::InvalidArgument);
        }
        self.dcdc = on;
        self.command(&[CMD_DCDC, 0x80 | (freq << 1) | on as u8])
    }

    /// Select page or vertical addressing; [`Self::show`] then uses the matching write procedure.
    pub fn set_addressing_mode(&mut self, mode: Addressing) -> Result<(), Error<B::Error>> {
        self.vertical = mode == Addressing::Vertical;
        let cmd = CMD_ADDRESSING | self.vertical as u8;
        self.command(&[cmd])
    }

    // ---- reads and raw access -------------------------------------------------------------

    /// Read the status byte (I²C only): bit 7 BUSY, bit 6 = 1 when the display is off, bits 5..0 the chip ID `0x07`.
    ///
    /// # Errors
    ///
    /// [`Error::Unsupported`] on SPI, [`Error::Bus`] if the read fails.
    pub fn read_status(&mut self) -> Result<u8, Error<B::Error>> {
        if !B::CAN_READ {
            return Err(Error::Unsupported);
        }
        self.bus.read_status().map_err(Error::Bus)
    }

    /// Read `buf.len()` bytes (at most `I2C_CHUNK - 1`) of display RAM (I²C only); the dummy byte is discarded.
    ///
    /// # Errors
    ///
    /// [`Error::Unsupported`] on SPI, [`Error::InvalidArgument`] if `buf` is too long, [`Error::Bus`] on failure.
    pub fn read_page(&mut self, page: u8, column: u8, buf: &mut [u8]) -> Result<(), Error<B::Error>> {
        if !B::CAN_READ {
            return Err(Error::Unsupported);
        }
        if buf.len() >= I2C_CHUNK {
            return Err(Error::InvalidArgument);
        }
        self.command(&Sh1107Minimal::<B>::address_bytes(page, column))?;
        self.bus.read_ram(buf).map_err(Error::Bus)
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

    fn setup(height: u8) -> Vec<u8> {
        vec![
            0x00, 0xAE, 0xD5, 0x50, 0xA8, height - 1, 0xD3, 0x00, 0xDC, 0x00, 0xA0, 0xC0, 0x81, 0x80, 0xD9, 0x22,
            0xDB, 0x35, 0x20, 0xA4, 0xA6,
        ]
    }

    fn addr(page: u8, col: u8) -> Vec<u8> {
        vec![0x00, 0xB0 | page, col & 0x0F, 0x10 | (col >> 4)]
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

    /// Transactions of a complete initialisation (128 x 128, internal DC-DC).
    fn init_tx() -> Vec<Tx> {
        let mut v = vec![Tx::write(A, setup(128)), Tx::write(A, vec![0x00, 0xAD, 0x81])];
        for p in 0..16 {
            v.push(Tx::write(A, addr(p, 0)));
            v.extend(data_tx(&[0u8; 128]));
        }
        v.push(Tx::write(A, vec![0x00, 0xAF]));
        v
    }

    fn full(extra: Vec<Tx>) -> Sh1107Full<I2cBus<I2cMock, NoopDelay>> {
        let mut tx = init_tx();
        tx.extend(extra);
        Sh1107Full::new(I2cMock::new(&tx), A, NoopDelay::new(), 128, 128, true).unwrap()
    }

    fn finish(chip: Sh1107Full<I2cBus<I2cMock, NoopDelay>>) {
        let (mut i2c, _) = chip.inner.release();
        i2c.done();
    }

    #[test]
    fn init_sequence_and_geometry() {
        let tx = init_tx();
        let chip = Sh1107Minimal::new(I2cMock::new(&tx), A, NoopDelay::new(), 128, 128, true).unwrap();
        assert_eq!((chip.width(), chip.height()), (128, 128));
        let (mut i2c, _) = chip.release();
        i2c.done();
    }

    #[test]
    fn external_dcdc_and_half_height() {
        let mut tx = vec![Tx::write(A, setup(64)), Tx::write(A, vec![0x00, 0xAD, 0x80])];
        for p in 0..16 {
            tx.push(Tx::write(A, addr(p, 0)));
            tx.extend(data_tx(&[0u8; 128]));
        }
        tx.push(Tx::write(A, vec![0x00, 0xAF]));
        let chip = Sh1107Minimal::new(I2cMock::new(&tx), A, NoopDelay::new(), 128, 64, false).unwrap();
        let (mut i2c, _) = chip.release();
        i2c.done();
    }

    #[test]
    fn invalid_arguments_are_rejected_without_bus_traffic() {
        for (w, h) in [(129, 128), (0, 128), (128, 60), (128, 136), (128, 0)] {
            let mut i2c = I2cMock::new(&[]);
            let r = Sh1107Minimal::new(i2c.clone(), A, NoopDelay::new(), w, h, true);
            assert!(matches!(r, Err(Error::InvalidArgument)), "{w}x{h}");
            i2c.done();
        }
    }

    #[test]
    fn pixels_and_show() {
        let mut p1 = vec![0u8; 128];
        p1[3] = 0x04; // pixel (3, 10)
        let mut p15 = vec![0u8; 128];
        p15[127] = 0x80; // pixel (127, 127)
        let mut tx = init_tx();
        for p in 0..16u8 {
            tx.push(Tx::write(A, addr(p, 0)));
            let page = match p {
                1 => p1.clone(),
                15 => p15.clone(),
                _ => vec![0u8; 128],
            };
            tx.extend(data_tx(&page));
        }
        let mut chip = Sh1107Minimal::new(I2cMock::new(&tx), A, NoopDelay::new(), 128, 128, true).unwrap();
        chip.set_pixel(3, 10, true);
        chip.set_pixel(127, 127, true);
        chip.set_pixel(128, 0, true); // out of range, ignored
        chip.set_pixel(-1, 5, true);
        chip.show().unwrap();
        let (mut i2c, _) = chip.release();
        i2c.done();
    }

    #[test]
    fn commands() {
        let c = |v: &[u8]| {
            let mut x = vec![0x00];
            x.extend_from_slice(v);
            Tx::write(A, x)
        };
        let extra = vec![
            c(&[0x81, 0x55]),
            c(&[0xAE]),
            c(&[0xAF]),
            c(&[0xAE]),
            c(&[0xAF]),
            c(&[0xA7]),
            c(&[0xA6]),
            c(&[0xA5]),
            c(&[0xA4]),
            c(&[0xA1, 0xC8]),
            c(&[0xA0, 0xC8]),
            c(&[0xA0, 0xC0]),
            c(&[0xDC, 100]),
            c(&[0xD3, 90]),
            c(&[0xA8, 127]),
            c(&[0xD5, 0x82]),
            c(&[0xD9, 0x52]),
            c(&[0xDB, 0x40]),
            c(&[0xAD, 0x80]),
            c(&[0xAD, 0x81]),
            c(&[0xAD, 0x8B]),
            c(&[0x21]),
            c(&[0x20]),
            c(&[0xE3, 0xE3]),
        ];
        let mut chip = full(extra);
        chip.set_contrast(0x55).unwrap();
        chip.set_display(false).unwrap();
        chip.set_display(true).unwrap();
        chip.sleep().unwrap();
        chip.wake().unwrap();
        chip.set_invert(true).unwrap();
        chip.set_invert(false).unwrap();
        chip.set_all_on(true).unwrap();
        chip.set_all_on(false).unwrap();
        chip.set_flip(true, true).unwrap();
        chip.set_flip(false, true).unwrap();
        chip.set_flip(false, false).unwrap();
        chip.set_start_line(100).unwrap();
        chip.set_display_offset(90).unwrap();
        chip.set_multiplex(128).unwrap();
        chip.set_clock(3, 8).unwrap();
        chip.set_precharge(2, 5).unwrap();
        chip.set_vcom_deselect(0x40).unwrap();
        chip.set_dcdc(false, 0).unwrap();
        chip.set_dcdc(true, 0).unwrap();
        chip.set_dcdc(true, 5).unwrap();
        assert!(matches!(chip.set_dcdc(true, 8), Err(Error::InvalidArgument)));
        chip.set_addressing_mode(Addressing::Vertical).unwrap();
        chip.set_addressing_mode(Addressing::Page).unwrap();
        chip.send_command(&[0xE3, 0xE3]).unwrap();
        finish(chip);
    }

    #[test]
    fn show_page_and_out_of_range() {
        let mut extra = vec![Tx::write(A, addr(2, 0))];
        extra.extend(data_tx(&[0u8; 128]));
        let mut chip = full(extra);
        chip.show_page(2).unwrap();
        chip.show_page(16).unwrap(); // ignored
        finish(chip);
    }

    #[test]
    fn framebuffer_drawing() {
        let mut chip = full(vec![]);
        chip.fill(true);
        assert!(chip.get_pixel(0, 0) && chip.get_pixel(127, 127));
        chip.fill(false);
        assert!(!chip.get_pixel(0, 0) && !chip.get_pixel(-1, 0) && !chip.get_pixel(0, 128));
        chip.draw_line(0, 0, 9, 9, true);
        assert!(chip.get_pixel(0, 0) && chip.get_pixel(5, 5) && chip.get_pixel(9, 9) && !chip.get_pixel(5, 6));
        chip.fill(false);
        chip.draw_rect(10, 20, 5, 4, true, false);
        assert!(chip.get_pixel(10, 20) && chip.get_pixel(14, 23) && chip.get_pixel(12, 20) && !chip.get_pixel(12, 21));
        chip.fill(false);
        chip.draw_rect(10, 20, 3, 3, true, true);
        assert!(chip.get_pixel(11, 21) && chip.get_pixel(12, 22) && !chip.get_pixel(13, 22));
        chip.fill(false);
        chip.blit(4, 8, &[0xFF, 0x0F, 0x01, 0x80], 2).unwrap();
        assert!(chip.get_pixel(4, 8) && chip.get_pixel(4, 15) && chip.get_pixel(5, 8) && !chip.get_pixel(5, 12));
        assert!(chip.get_pixel(5, 11) && chip.get_pixel(4, 16) && chip.get_pixel(5, 23) && !chip.get_pixel(4, 17));
        assert!(matches!(chip.blit(4, 3, &[1, 2], 1), Err(Error::InvalidArgument)));
        finish(chip);
    }

    #[test]
    fn reads() {
        let extra = vec![
            Tx::write(A, vec![0x00]),
            Tx::read(A, vec![0x47]),
            Tx::write(A, addr(2, 5)),
            Tx::write(A, vec![0x40]),
            Tx::read(A, vec![0xEE, 0x11, 0x22, 0x33]),
        ];
        let mut chip = full(extra);
        assert_eq!(chip.read_status().unwrap(), 0x47);
        let mut ram = [0u8; 3];
        chip.read_page(2, 5, &mut ram).unwrap();
        assert_eq!(ram, [0x11, 0x22, 0x33]);
        finish(chip);
    }

    #[test]
    fn vertical_show_sends_one_column_per_write() {
        let mut extra = vec![Tx::write(A, vec![0x00, 0x21])];
        for c in 0..128u8 {
            extra.push(Tx::write(A, addr(0, c)));
            let mut col = vec![0u8; 16];
            if c == 2 {
                col[1] = 0x02; // pixel (2, 9)
            }
            let mut v = vec![0x40];
            v.extend_from_slice(&col);
            extra.push(Tx::write(A, v));
        }
        let mut chip = full(extra);
        chip.set_addressing_mode(Addressing::Vertical).unwrap();
        chip.set_pixel(2, 9, true);
        chip.show().unwrap();
        finish(chip);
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
        let chip = Sh1107SpiMinimal::new_spi(MockBus { events: vec![] }, 128, 128, true).unwrap();
        let ev = &chip.bus.conn.events;
        assert_eq!(ev[0], Ev::Reset);
        let cmds: Vec<u8> =
            ev.iter().filter_map(|e| if let Ev::Cmd(c, d) = e { assert!(d.is_empty()); Some(*c) } else { None }).collect();
        assert_eq!(&cmds[..20], &setup(128)[1..]);
        assert_eq!(&cmds[20..22], &[0xAD, 0x81]);
        assert_eq!(*cmds.last().unwrap(), 0xAF);
        let data: Vec<&Vec<u8>> = ev.iter().filter_map(|e| if let Ev::Data(d) = e { Some(d) } else { None }).collect();
        assert_eq!(data.len(), 16);
        assert!(data.iter().all(|d| d.len() == 128 && d.iter().all(|&b| b == 0)));
    }

    #[test]
    fn spi_show_sends_16_pages_of_128() {
        let mut chip = Sh1107SpiMinimal::new_spi(MockBus { events: vec![] }, 128, 128, true).unwrap();
        let n = chip.bus.conn.events.len();
        chip.set_pixel(5, 0, true);
        chip.show().unwrap();
        let ev = &chip.bus.conn.events[n..];
        assert_eq!(&ev[..3], &[Ev::Cmd(0xB0, vec![]), Ev::Cmd(0x00, vec![]), Ev::Cmd(0x10, vec![])]);
        let shown: Vec<&Vec<u8>> = ev.iter().filter_map(|e| if let Ev::Data(d) = e { Some(d) } else { None }).collect();
        assert_eq!(shown.len(), 16);
        assert!(shown.iter().all(|d| d.len() == 128));
        assert_eq!(shown[0][5], 1);
    }

    #[test]
    fn spi_reads_are_unsupported_and_commands_work() {
        let mut chip = Sh1107SpiFull::new_spi(MockBus { events: vec![] }, 128, 128, true).unwrap();
        assert!(matches!(chip.read_status(), Err(Error::Unsupported)));
        let mut buf = [0u8; 4];
        assert!(matches!(chip.read_page(0, 0, &mut buf), Err(Error::Unsupported)));
        let n = chip.bus.conn.events.len();
        chip.set_contrast(0x50).unwrap();
        assert_eq!(&chip.bus.conn.events[n..], &[Ev::Cmd(0x81, vec![]), Ev::Cmd(0x50, vec![])]);
    }
}
