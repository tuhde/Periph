//! ST7565 / ST7567 — 132 x 65 monochrome dot-matrix LCD controller-drivers (Sitronix).
//!
//! Drives a monochrome LCD (typically 128 x 64, e.g. EA DOGM128 or Mini12864) over 4-wire SPI, or over I²C for
//! the ST7567A / ST7567S. One command set; the chips differ in the default [`Config`], the booster levels and two
//! ST7567A-only methods.
//!
//! | Type | Chip | Transport |
//! |------|------|-----------|
//! | [`St7565Minimal`] / [`St7565Full`] | ST7565R | SPI (`new_spi`) |
//! | [`St7567Minimal`] / [`St7567Full`] | ST7567A / ST7567S | I²C `0x3C..=0x3F` (`new`) |
//! | [`St7567SpiMinimal`] / [`St7567SpiFull`] | any ST7567 | SPI (`new_spi`) |
//!
//! SPI: mode 0, up to 4 MHz is safe at every supply voltage, through a
//! [`DisplayBus`](crate::connection::display::DisplayBus) (CS, D/C = A0, RES = RSTB). The chip cannot be read,
//! so initialisation cannot detect a missing display. I²C has no reset line: initialisation starts with a
//! software reset.
//!
//! All drawing goes into a framebuffer inside the driver (`width * height / 8` bytes, page-major, bit 0 = top
//! pixel of the page, no heap); `show` sends it page by page. The LCD drive voltage is
//! `V0 = regulation_ratio * (99 + contrast) / 162 * 2.1 V`; a blank or solid black screen usually means that
//! these two values or the bias do not suit the panel.
//!
//! [`St756xCore`] and [`St756xFull`] hold everything the ST7565 command set family shares; the
//! [`uc1701`](super::uc1701) module builds on them too.

use core::ops::{Deref, DerefMut};

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

use crate::connection::display::DisplayBus;

use super::mono_oled::MonoFramebuffer;
pub use super::mono_oled::{Error, I2cBus, SpiBus, Transport};

/// Maximum number of RAM columns.
pub const WIDTH: usize = 132;
/// Maximum number of rows.
pub const HEIGHT: usize = 64;
/// Largest data write in bytes on the SPI transport (one page).
pub const SPI_CHUNK: usize = 132;
/// RAM page of the icon line.
pub const ICON_PAGE: u8 = 8;

const CMD_COL_LO: u8 = 0x00; // | column[3:0]
const CMD_COL_HI: u8 = 0x10; // | column[7:4]
const CMD_RATIO: u8 = 0x20; // | RR
const CMD_POWER: u8 = 0x28; // | booster << 2 | regulator << 1 | follower
const CMD_START_LINE: u8 = 0x40; // | line
const CMD_VOLUME: u8 = 0x81; // + EV
const CMD_SEG: u8 = 0xA0; // | reversed
const CMD_BIAS: u8 = 0xA2; // | (1 for 1/7)
const CMD_ALL_ON: u8 = 0xA4; // | on
const CMD_INVERT: u8 = 0xA6; // | on
const CMD_DISPLAY: u8 = 0xAE; // | on
const CMD_PAGE: u8 = 0xB0; // | page
const CMD_COM: u8 = 0xC0; // | (reversed << 3)
const CMD_RESET: u8 = 0xE2;
const CMD_BOOSTER: u8 = 0xF8; // + level (ST7565 / ST7567)
const CMD_APC0: u8 = 0xFA; // + TC << 7 | 0x10 | WA (UC1701 only)

/// Constructor settings of the ST7565 / ST7567 drivers.
///
/// Start from [`Config::st7565`] or [`Config::st7567`] and change fields.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Config {
    /// Visible columns, 1..=132.
    pub width: usize,
    /// Rows, a multiple of 8, 8..=64.
    pub height: usize,
    /// First SEG output wired to the panel; `column_offset + width` at most 132.
    pub column_offset: u8,
    /// LCD bias, 7 (1/7) or 9 (1/9).
    pub bias: u8,
    /// Voltage regulator resistor ratio, 3.0..=6.5 in steps of 0.5.
    pub regulation_ratio: f32,
    /// Electronic volume, 0..=63.
    pub contrast: u8,
    /// Booster level: 4, 5 or 6 (ST7565), 4 or 5 (ST7567).
    pub booster: u8,
    /// Reverse the SEG direction.
    pub seg_reverse: bool,
    /// Reverse the COM direction.
    pub com_reverse: bool,
}

impl Config {
    /// Defaults of the ST7565 (DOGM128, top view).
    pub const fn st7565() -> Self {
        Self {
            width: 128,
            height: 64,
            column_offset: 4,
            bias: 9,
            regulation_ratio: 6.5,
            contrast: 22,
            booster: 4,
            seg_reverse: false,
            com_reverse: true,
        }
    }

    /// Defaults of the ST7567.
    pub const fn st7567() -> Self {
        Self { column_offset: 0, regulation_ratio: 5.0, contrast: 32, ..Self::st7565() }
    }
}

/// Convert a regulation ratio to RR, or `None` if it is not 3.0..=6.5 in steps of 0.5.
fn ratio_code(ratio: f32) -> Option<u8> {
    if !(3.0..=6.5).contains(&ratio) {
        return None;
    }
    let steps = (ratio - 3.0) * 2.0;
    let whole = (steps + 0.5) as u8;
    let error = steps - whole as f32;
    (error < 0.001 && error > -0.001).then_some(whole)
}


fn booster_code(level: u8, variant: Variant) -> Option<u8> {
    match level {
        4 => Some(0x00),
        5 => Some(0x01),
        6 if variant != Variant::St7567 => Some(0x03),
        _ => None,
    }
}

/// Chip of the family; selects the few points where they differ.
#[derive(Debug, Clone, Copy, PartialEq)]
pub(super) enum Variant {
    St7565,
    St7567,
    Uc1701,
    Nt7534,
}

/// Arguments of [`St756xCore::create`].
pub(super) struct Init {
    pub width: usize,
    pub height: usize,
    pub column_offset: u8,
    pub bias: u8,
    /// Regulation ratio code 0..=7.
    pub rr: u8,
    pub contrast: u8,
    pub booster: u8,
    pub seg_reverse: bool,
    pub com_reverse: bool,
}

/// False if the ratio / contrast combination exceeds the UC1701 VLCD limit.
fn drive_ok(variant: Variant, rr: u8, contrast: u8) -> bool {
    match (variant, rr) {
        (Variant::Uc1701, 5) => contrast <= 62,
        (Variant::Uc1701, 6) => contrast <= 48,
        (Variant::Uc1701, 7) => contrast <= 37,
        _ => true,
    }
}

/// Framebuffer, settings cache, column mapping and initialisation of the ST7565 command set family.
///
/// Not constructed directly; the Minimal drivers of this module and of [`uc1701`](super::uc1701)
/// dereference to it.
pub struct St756xCore<B> {
    pub(super) bus: B,
    variant: Variant,
    width: usize,
    height: usize,
    pages: u8,
    offset: u8,
    bias: u8,
    rr: u8,
    contrast: u8,
    booster: u8,
    seg_reverse: bool,
    com_reverse: bool,
    mx: bool,
    my: bool,
    start_line: u8,
    invert: bool,
    all_on: bool,
    display_on: bool,
    sleeping: bool,
    power: u8,
    pub(super) n_line: u8,
    high_power: bool,
    pub(super) apc0: u8,
    canvas: MonoFramebuffer,
}

impl<B: Transport> St756xCore<B> {
    /// Validate the settings and run the initialisation sequence.
    pub(super) fn create(bus: B, variant: Variant, init: Init) -> Result<Self, Error<B::Error>> {
        let Init { width, height, column_offset, bias, rr, contrast, booster, seg_reverse, com_reverse } = init;
        if !(1..=WIDTH).contains(&width)
            || !(8..=HEIGHT).contains(&height)
            || height % 8 != 0
            || column_offset as usize + width > WIDTH
            || (bias != 7 && bias != 9)
            || rr > 7
            || contrast > 63
            || !drive_ok(variant, rr, contrast)
            || booster_code(booster, variant).is_none()
        {
            return Err(Error::InvalidArgument);
        }
        let mut d = Self {
            bus,
            variant,
            width,
            height,
            pages: (height / 8) as u8,
            offset: column_offset,
            bias,
            rr,
            contrast,
            booster,
            seg_reverse,
            com_reverse,
            mx: seg_reverse,
            my: com_reverse,
            start_line: 0,
            invert: false,
            all_on: false,
            display_on: false,
            sleeping: false,
            power: 0x07,
            n_line: 0,
            high_power: false,
            apc0: 0x90,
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

    /// Write the whole framebuffer to the display RAM (page + column command, then `width` data bytes per page).
    ///
    /// # Errors
    ///
    /// [`Error::Bus`] if a transfer fails.
    pub fn show(&mut self) -> Result<(), Error<B::Error>> {
        for page in 0..self.pages {
            self.show_page_inner(page)?;
        }
        Ok(())
    }

    // ---- internals ------------------------------------------------------------------------

    pub(super) fn command(&mut self, bytes: &[u8]) -> Result<(), Error<B::Error>> {
        self.bus.write_commands(bytes).map_err(Error::Bus)
    }

    fn ram_column(&self) -> u8 {
        if self.mx {
            (WIDTH - self.width) as u8 - self.offset
        } else {
            self.offset
        }
    }

    fn write_page(&mut self, page: u8, column: u8, data: &[u8]) -> Result<(), Error<B::Error>> {
        self.command(&[CMD_PAGE | page, CMD_COL_HI | (column >> 4), CMD_COL_LO | (column & 0x0F)])?;
        self.bus.write_data(data).map_err(Error::Bus)
    }

    fn show_page_inner(&mut self, page: u8) -> Result<(), Error<B::Error>> {
        let mut buf = [0u8; WIDTH];
        let w = self.width;
        buf[..w].copy_from_slice(self.canvas.page(page as usize));
        let column = self.ram_column();
        self.write_page(page, column, &buf[..w])
    }

    /// Append the LCD drive settings (booster, ratio, volume, APC0) of the chip; returns the length.
    fn drive_stream(&self, out: &mut [u8]) -> usize {
        let mut n = 0;
        let mut push = |b: u8| {
            out[n] = b;
            n += 1;
        };
        if matches!(self.variant, Variant::St7565 | Variant::St7567) {
            push(CMD_BOOSTER);
            push(booster_code(self.booster, self.variant).unwrap_or(0));
        }
        push(CMD_RATIO | self.rr);
        push(CMD_VOLUME);
        push(self.contrast);
        if self.variant == Variant::Uc1701 {
            push(CMD_APC0);
            push(self.apc0);
        }
        n
    }

    /// The cached settings as one command stream, without display on/off and power control, and its length.
    fn settings(&self) -> ([u8; 13], usize) {
        let mut out = [0u8; 13];
        out[..6].copy_from_slice(&[
            CMD_BIAS | (self.bias == 7) as u8,
            CMD_SEG | self.mx as u8,
            CMD_COM | ((self.my as u8) << 3),
            CMD_START_LINE | self.start_line,
            CMD_INVERT | self.invert as u8,
            CMD_ALL_ON | (self.all_on || self.sleeping) as u8,
        ]);
        let n = self.drive_stream(&mut out[6..]);
        (out, 6 + n)
    }

    /// Reset, setup stream, power circuits, 100 ms, RAM clear, display on.
    fn init_sequence(&mut self) -> Result<(), Error<B::Error>> {
        if B::CAN_READ {
            // I²C: no reset line
            self.command(&[CMD_RESET])?;
        } else {
            self.bus.hardware_reset().map_err(Error::Bus)?;
            self.bus.delay_ms(if self.variant == Variant::Uc1701 { 120 } else { 1 });
        }
        let (settings, n) = self.settings();
        let mut setup = [CMD_DISPLAY; 14];
        setup[1..=n].copy_from_slice(&settings[..n]);
        self.command(&setup[..=n])?;
        self.command(&[CMD_POWER | 0x04, CMD_POWER | 0x06, CMD_POWER | 0x07])?;
        self.bus.delay_ms(100);
        let zeros = [0u8; WIDTH];
        for page in 0..=ICON_PAGE {
            self.write_page(page, 0, &zeros)?;
        }
        self.display_on = true;
        self.command(&[CMD_DISPLAY | 1])
    }
}

/// ST7565 minimal driver — a monochrome framebuffer LCD of up to 132 x 64 pixels. The drawing methods are those
/// of [`St756xCore`] (reachable through `Deref`).
///
/// See the [module documentation](self).
pub struct St7565Minimal<B> {
    inner: St756xCore<B>,
}

impl<B> Deref for St7565Minimal<B> {
    type Target = St756xCore<B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<B> DerefMut for St7565Minimal<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<DB: DisplayBus> St7565Minimal<SpiBus<DB, SPI_CHUNK>> {
    /// Create an ST7565 driver on a 4-wire SPI display connection and initialise the panel (about 100 ms).
    ///
    /// # Arguments
    ///
    /// * `connection` – [`DisplayBus`] (CS, D/C = A0, RES = RSTB, no BUSY).
    /// * `config`     – Settings, usually [`Config::st7565`].
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a setting out of range, [`Error::Bus`] when a transfer fails.
    pub fn new_spi(connection: DB, config: Config) -> Result<Self, Error<DB::Error>> {
        Self::with_bus(SpiBus { conn: connection }, config, Variant::St7565)
    }

    /// Release the display connection.
    pub fn release_spi(self) -> DB {
        self.inner.bus.conn
    }
}

impl<B: Transport> St7565Minimal<B> {
    fn with_bus(bus: B, config: Config, variant: Variant) -> Result<Self, Error<B::Error>> {
        let Config { width, height, column_offset, bias, regulation_ratio, contrast, booster, seg_reverse, com_reverse } =
            config;
        let rr = ratio_code(regulation_ratio).ok_or(Error::InvalidArgument)?;
        let init = Init { width, height, column_offset, bias, rr, contrast, booster, seg_reverse, com_reverse };
        Ok(Self { inner: St756xCore::create(bus, variant, init)? })
    }
}

/// The Full methods shared by the family: drawing primitives, the icon line, contrast and bias, power control,
/// sleep, invert, all-on test, flip, hardware scroll, periodic refresh and raw commands. Every setting sent is
/// cached, because nothing can be read back.
pub struct St756xFull<B> {
    inner: St756xCore<B>,
}

impl<B> Deref for St756xFull<B> {
    type Target = St756xCore<B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<B> DerefMut for St756xFull<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<B: Transport> St756xFull<B> {
    pub(super) fn new(inner: St756xCore<B>) -> Self {
        Self { inner }
    }

    /// Cache and send ratio code 0..=7; rejected if the contrast exceeds the VLCD limit of the ratio.
    pub(super) fn set_ratio_code(&mut self, rr: u8) -> Result<(), Error<B::Error>> {
        if rr > 7 || !drive_ok(self.variant, rr, self.contrast) {
            return Err(Error::InvalidArgument);
        }
        self.inner.rr = rr;
        self.command(&[CMD_RATIO | rr])
    }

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

    /// Copy a column-major bitmap (8 pixels per byte, bit 0 = top) into the framebuffer, page row by page row.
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
        if page < self.pages {
            self.show_page_inner(page)?;
        }
        Ok(())
    }

    /// Write the icon line (RAM page 8) at the same column mapping as `show`; bit 0 of each byte is used.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] if `columns` does not hold `width` bytes.
    pub fn write_icons(&mut self, columns: &[u8]) -> Result<(), Error<B::Error>> {
        if columns.len() != self.width {
            return Err(Error::InvalidArgument);
        }
        let mut line = [0u8; WIDTH];
        for (out, &b) in line.iter_mut().zip(columns) {
            *out = b & 0x01;
        }
        let (column, width) = (self.ram_column(), self.width);
        self.write_page(ICON_PAGE, column, &line[..width])
    }

    // ---- LCD drive ------------------------------------------------------------------------

    /// Set the electronic volume (fine contrast), 0..=63. Note that the OLED drivers use 0..=255.
    pub fn set_contrast(&mut self, value: u8) -> Result<(), Error<B::Error>> {
        if value > 63 || !drive_ok(self.variant, self.rr, value) {
            return Err(Error::InvalidArgument);
        }
        self.inner.contrast = value;
        self.command(&[CMD_VOLUME, value])
    }

    /// Set the LCD bias, 7 (1/7) or 9 (1/9).
    pub fn set_bias(&mut self, bias: u8) -> Result<(), Error<B::Error>> {
        if bias != 7 && bias != 9 {
            return Err(Error::InvalidArgument);
        }
        self.inner.bias = bias;
        self.command(&[CMD_BIAS | (bias == 7) as u8])
    }

    /// Switch the internal booster, regulator and follower, for external LCD supplies.
    pub fn set_power(&mut self, booster: bool, regulator: bool, follower: bool) -> Result<(), Error<B::Error>> {
        self.inner.power = (booster as u8) << 2 | (regulator as u8) << 1 | follower as u8;
        let power = self.power;
        self.command(&[CMD_POWER | power])
    }

    // ---- display control ------------------------------------------------------------------

    /// Switch the display on or off (RAM and settings are kept).
    pub fn set_display(&mut self, on: bool) -> Result<(), Error<B::Error>> {
        self.inner.display_on = on;
        self.command(&[CMD_DISPLAY | on as u8])
    }

    /// Enter power save (display off, then all pixels on). Allow 250 ms before removing power.
    pub fn sleep(&mut self) -> Result<(), Error<B::Error>> {
        self.inner.display_on = false;
        self.inner.sleeping = true;
        self.command(&[CMD_DISPLAY, CMD_ALL_ON | 1])
    }

    /// Leave power save, switch the display on and wait 100 ms for the LCD voltage.
    pub fn wake(&mut self) -> Result<(), Error<B::Error>> {
        self.inner.display_on = true;
        self.inner.sleeping = false;
        let all_on = self.all_on as u8;
        self.command(&[CMD_ALL_ON | all_on, CMD_DISPLAY | 1])?;
        self.inner.bus.delay_ms(100);
        Ok(())
    }

    /// Invert the displayed image without changing RAM.
    pub fn set_invert(&mut self, on: bool) -> Result<(), Error<B::Error>> {
        self.inner.invert = on;
        self.command(&[CMD_INVERT | on as u8])
    }

    /// Force all pixels on (RAM unchanged).
    pub fn set_all_on(&mut self, on: bool) -> Result<(), Error<B::Error>> {
        self.inner.all_on = on;
        self.command(&[CMD_ALL_ON | on as u8])
    }

    /// Mirror columns and/or rows relative to the constructor orientation, then rewrite the picture (changing the
    /// SEG direction only affects data written afterwards). The icon line is not rewritten.
    pub fn set_flip(&mut self, horizontal: bool, vertical: bool) -> Result<(), Error<B::Error>> {
        self.inner.mx = self.seg_reverse != horizontal;
        self.inner.my = self.com_reverse != vertical;
        let stream = [CMD_SEG | self.mx as u8, CMD_COM | ((self.my as u8) << 3)];
        self.command(&stream)?;
        self.show()
    }

    /// Set the RAM line shown at COM0 (hardware vertical scroll), 0..=63.
    pub fn set_start_line(&mut self, line: u8) -> Result<(), Error<B::Error>> {
        self.inner.start_line = line & 0x3F;
        self.command(&[CMD_START_LINE | (line & 0x3F)])
    }

    /// Datasheet-recommended periodic refresh: software reset, every cached setting and power control, the picture.
    pub fn refresh(&mut self) -> Result<(), Error<B::Error>> {
        self.command(&[CMD_RESET])?;
        if matches!(self.variant, Variant::Uc1701 | Variant::Nt7534) {
            self.inner.bus.delay_ms(10);
        }
        let (settings, n) = self.settings();
        self.command(&settings[..n])?;
        if self.n_line != 0 {
            let lines = self.n_line;
            self.command(&[0x85, lines - 1])?;
        }
        if self.high_power {
            self.command(&[0xFF, 0x6B, 0xFE])?;
        }
        let power = self.power;
        self.command(&[CMD_POWER | power])?;
        self.show()?;
        let on = self.display_on as u8;
        self.command(&[CMD_DISPLAY | on])
    }

    /// Send raw bytes as one command stream.
    pub fn send_command(&mut self, bytes: &[u8]) -> Result<(), Error<B::Error>> {
        self.command(bytes)
    }
}

/// ST7565 full driver — the methods of [`St756xFull`] and of [`St756xCore`] (both reachable through `Deref`),
/// plus the float regulation ratio and the booster level.
pub struct St7565Full<B> {
    inner: St756xFull<B>,
}

impl<B> Deref for St7565Full<B> {
    type Target = St756xFull<B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<B> DerefMut for St7565Full<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<DB: DisplayBus> St7565Full<SpiBus<DB, SPI_CHUNK>> {
    /// Create an ST7565 driver on a 4-wire SPI display connection; see [`St7565Minimal::new_spi`].
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a setting out of range, [`Error::Bus`] when a transfer fails.
    pub fn new_spi(connection: DB, config: Config) -> Result<Self, Error<DB::Error>> {
        Ok(Self { inner: St756xFull::new(St7565Minimal::new_spi(connection, config)?.inner) })
    }
}

impl<B: Transport> St7565Full<B> {
    /// Set the regulator resistor ratio (coarse contrast), 3.0..=6.5 in steps of 0.5.
    pub fn set_regulation_ratio(&mut self, ratio: f32) -> Result<(), Error<B::Error>> {
        let rr = ratio_code(ratio).ok_or(Error::InvalidArgument)?;
        self.inner.set_ratio_code(rr)
    }

    /// Set the booster level: ST7565 4, 5 or 6 (must match the capacitor wiring), ST7567 4 or 5.
    pub fn set_booster(&mut self, level: u8) -> Result<(), Error<B::Error>> {
        let code = booster_code(level, self.variant).ok_or(Error::InvalidArgument)?;
        self.inner.inner.booster = level;
        self.command(&[CMD_BOOSTER, code])
    }
}

/// ST7567 minimal driver: [`St7565Minimal`] (reachable through `Deref`) with the ST7567 booster levels; I²C
/// (`new`, ST7567A / ST7567S only) or SPI (`new_spi`).
pub struct St7567Minimal<B> {
    inner: St7565Minimal<B>,
}

impl<B> Deref for St7567Minimal<B> {
    type Target = St7565Minimal<B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<B> DerefMut for St7567Minimal<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<I2C: I2c, D: DelayNs> St7567Minimal<I2cBus<I2C, D>> {
    /// Create the driver on an I²C bus and initialise the panel (about 100 ms).
    ///
    /// # Arguments
    ///
    /// * `i2c`    – I²C bus.
    /// * `addr`   – 7-bit address `0x3C..=0x3F` (modules usually use `0x3F`).
    /// * `delay`  – Delay provider.
    /// * `config` – Settings, usually [`Config::st7567`].
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a setting out of range, [`Error::Bus`] when a transfer fails.
    pub fn new(i2c: I2C, addr: u8, delay: D, config: Config) -> Result<Self, Error<I2C::Error>> {
        Self::with_bus(I2cBus { i2c, delay, addr }, config)
    }
}

impl<DB: DisplayBus> St7567Minimal<SpiBus<DB, SPI_CHUNK>> {
    /// Create the driver on a 4-wire SPI display connection and initialise the panel (about 100 ms).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a setting out of range, [`Error::Bus`] when a transfer fails.
    pub fn new_spi(connection: DB, config: Config) -> Result<Self, Error<DB::Error>> {
        Self::with_bus(SpiBus { conn: connection }, config)
    }
}

impl<B: Transport> St7567Minimal<B> {
    fn with_bus(bus: B, config: Config) -> Result<Self, Error<B::Error>> {
        Ok(Self { inner: St7565Minimal::with_bus(bus, config, Variant::St7567)? })
    }
}

/// ST7567 full driver: every [`St7565Full`] method (through `Deref`) plus `set_n_line` and `set_high_power`, which
/// only the ST7567A silicon has; I²C (`new`) or SPI (`new_spi`).
pub struct St7567Full<B> {
    inner: St7565Full<B>,
}

impl<B> Deref for St7567Full<B> {
    type Target = St7565Full<B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<B> DerefMut for St7567Full<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<I2C: I2c, D: DelayNs> St7567Full<I2cBus<I2C, D>> {
    /// Create the driver on an I²C bus and initialise the panel (about 100 ms).
    ///
    /// # Arguments
    ///
    /// * `i2c`    – I²C bus.
    /// * `addr`   – 7-bit address `0x3C..=0x3F` (modules usually use `0x3F`).
    /// * `delay`  – Delay provider.
    /// * `config` – Settings, usually [`Config::st7567`].
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a setting out of range, [`Error::Bus`] when a transfer fails.
    pub fn new(i2c: I2C, addr: u8, delay: D, config: Config) -> Result<Self, Error<I2C::Error>> {
        Self::with_bus(I2cBus { i2c, delay, addr }, config)
    }
}

impl<DB: DisplayBus> St7567Full<SpiBus<DB, SPI_CHUNK>> {
    /// Create the driver on a 4-wire SPI display connection and initialise the panel (about 100 ms).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a setting out of range, [`Error::Bus`] when a transfer fails.
    pub fn new_spi(connection: DB, config: Config) -> Result<Self, Error<DB::Error>> {
        Self::with_bus(SpiBus { conn: connection }, config)
    }
}

impl<B: Transport> St7567Full<B> {
    fn with_bus(bus: B, config: Config) -> Result<Self, Error<B::Error>> {
        let core = St7565Minimal::with_bus(bus, config, Variant::St7567)?.inner;
        Ok(Self { inner: St7565Full { inner: St756xFull::new(core) } })
    }

    /// Set N-line inversion over 1..=32 lines, 0 = frame inversion (ST7567A only).
    pub fn set_n_line(&mut self, lines: u8) -> Result<(), Error<B::Error>> {
        if lines > 32 {
            return Err(Error::InvalidArgument);
        }
        self.inner.inner.inner.n_line = lines;
        if lines > 0 {
            self.command(&[0x85, lines - 1])
        } else {
            self.command(&[0x84])
        }
    }

    /// Switch the high-power mode through the extension command set (ST7567A only).
    pub fn set_high_power(&mut self, on: bool) -> Result<(), Error<B::Error>> {
        self.inner.inner.inner.high_power = on;
        self.command(&[0xFF, if on { 0x6B } else { 0x64 }, 0xFE])
    }
}

/// ST7567 over 4-wire SPI — minimal driver (create it with `new_spi`).
pub type St7567SpiMinimal<DB> = St7567Minimal<SpiBus<DB, SPI_CHUNK>>;

/// ST7567 over 4-wire SPI — full driver (create it with `new_spi`).
pub type St7567SpiFull<DB> = St7567Full<SpiBus<DB, SPI_CHUNK>>;

#[cfg(test)]
mod tests {
    use super::*;
    use crate::connection::display::DisplayError;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as Tx};

    #[derive(Debug, Clone, PartialEq)]
    enum Ev {
        Reset,
        Cmd(u8),
        Data(Vec<u8>),
    }

    #[derive(Default)]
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
        fn send_command(&mut self, cmd: u8, _: &[u8]) -> Result<(), Self::Error> {
            self.events.push(Ev::Cmd(cmd));
            Ok(())
        }
        fn send_data(&mut self, data: &[u8]) -> Result<(), Self::Error> {
            self.events.push(Ev::Data(data.to_vec()));
            Ok(())
        }
        fn begin_write(&mut self, _: u8) -> Result<(), Self::Error> {
            Ok(())
        }
        fn end_write(&mut self) -> Result<(), Self::Error> {
            Ok(())
        }
        fn set_backlight(&mut self, _: bool) -> Result<(), Self::Error> {
            Ok(())
        }
        fn read_data(&mut self, _: &mut [u8]) -> Result<(), Self::Error> {
            Err(DisplayError::ReadUnavailable)
        }
    }

    type Full = St7565Full<SpiBus<MockBus, SPI_CHUNK>>;

    fn full() -> Full {
        St7565Full::new_spi(MockBus::default(), Config::st7565()).unwrap()
    }

    /// Command bytes recorded while running `f`.
    fn sent(d: &mut Full, f: impl FnOnce(&mut Full)) -> Vec<u8> {
        d.inner.bus.conn.events.clear();
        f(d);
        commands(&d.inner.bus.conn.events)
    }

    fn commands(events: &[Ev]) -> Vec<u8> {
        events.iter().filter_map(|e| if let Ev::Cmd(c) = e { Some(*c) } else { None }).collect()
    }

    fn data(events: &[Ev]) -> Vec<&Vec<u8>> {
        events.iter().filter_map(|e| if let Ev::Data(d) = e { Some(d) } else { None }).collect()
    }

    #[test]
    fn initialisation_over_spi() {
        let d = St7565Minimal::new_spi(MockBus::default(), Config::st7565()).unwrap();
        assert_eq!((d.width(), d.height()), (128, 64));
        let events = d.release_spi().events;
        assert_eq!(events[0], Ev::Reset);
        let c = commands(&events);
        assert_eq!(c[..12], [0xAE, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0xF8, 0x00, 0x27, 0x81, 22]);
        assert_eq!(c[12..18], [0x2C, 0x2E, 0x2F, 0xB0, 0x10, 0x00]);
        assert_eq!(c[c.len() - 4..], [0xB8, 0x10, 0x00, 0xAF]);
        let blocks = data(&events);
        assert_eq!(blocks.len(), 9);
        assert!(blocks.iter().all(|b| b.len() == 132 && b.iter().all(|&v| v == 0)));
    }

    #[test]
    fn show_uses_the_column_mapping() {
        let mut d = full();
        d.set_pixel(3, 10, true);
        d.set_pixel(127, 63, true);
        d.set_pixel(128, 0, true); // out of range, ignored
        d.inner.bus.conn.events.clear();
        d.show().unwrap();
        let events = d.inner.bus.conn.events.clone();
        assert_eq!(commands(&events)[..3], [0xB0, 0x10, 0x04]);
        let blocks = data(&events);
        assert_eq!(blocks.len(), 8);
        assert_eq!(blocks[1][3], 0x04);
        assert_eq!(blocks[7][127], 0x80);
    }

    #[test]
    fn options_and_validation() {
        let config = Config {
            bias: 7,
            regulation_ratio: 3.0,
            contrast: 0,
            booster: 6,
            seg_reverse: true,
            com_reverse: false,
            ..Config::st7565()
        };
        let mut d = St7565Full::new_spi(MockBus::default(), config).unwrap();
        let c = commands(&d.inner.bus.conn.events);
        assert_eq!(c[..12], [0xAE, 0xA3, 0xA1, 0xC0, 0x40, 0xA6, 0xA4, 0xF8, 0x03, 0x20, 0x81, 0x00]);
        assert_eq!(sent(&mut d, |d| d.show().unwrap())[..3], [0xB0, 0x10, 0x00]);

        let base = Config::st7565();
        for bad in [
            Config { width: 133, ..base },
            Config { height: 60, ..base },
            Config { column_offset: 5, ..base },
            Config { bias: 8, ..base },
            Config { regulation_ratio: 4.2, ..base },
            Config { contrast: 64, ..base },
            Config { booster: 3, ..base },
        ] {
            let r = St7565Minimal::new_spi(MockBus::default(), bad);
            assert!(matches!(r, Err(Error::InvalidArgument)), "{bad:?}");
        }
        let bad = Config { booster: 6, ..Config::st7567() };
        assert!(matches!(St7567SpiMinimal::new_spi(MockBus::default(), bad), Err(Error::InvalidArgument)));
    }

    #[test]
    fn i2c_initialisation() {
        const A: u8 = 0x3F;
        let mut tx = vec![
            Tx::write(A, vec![0x00, 0xE2]),
            Tx::write(A, vec![0x00, 0xAE, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0xF8, 0x00, 0x24, 0x81, 32]),
            Tx::write(A, vec![0x00, 0x2C, 0x2E, 0x2F]),
        ];
        for p in 0..9u8 {
            tx.push(Tx::write(A, vec![0x00, 0xB0 | p, 0x10, 0x00]));
            for n in [31, 31, 31, 31, 8] {
                let mut chunk = vec![0u8; n + 1];
                chunk[0] = 0x40;
                tx.push(Tx::write(A, chunk));
            }
        }
        tx.push(Tx::write(A, vec![0x00, 0xAF]));
        let chip = St7567Minimal::new(I2cMock::new(&tx), A, NoopDelay::new(), Config::st7567()).unwrap();
        let mut i2c = chip.inner.inner.bus.i2c;
        i2c.done();
    }

    #[test]
    fn drive_and_mode_commands() {
        let mut d = full();
        assert_eq!(sent(&mut d, |d| d.set_contrast(63).unwrap()), [0x81, 63]);
        assert!(matches!(d.set_contrast(64), Err(Error::InvalidArgument)));
        assert_eq!(sent(&mut d, |d| d.set_regulation_ratio(5.5).unwrap()), [0x25]);
        assert!(matches!(d.set_regulation_ratio(5.25), Err(Error::InvalidArgument)));
        assert_eq!(sent(&mut d, |d| d.set_bias(7).unwrap()), [0xA3]);
        assert_eq!(sent(&mut d, |d| d.set_bias(9).unwrap()), [0xA2]);
        assert_eq!(sent(&mut d, |d| d.set_booster(6).unwrap()), [0xF8, 0x03]);
        assert!(matches!(d.set_booster(7), Err(Error::InvalidArgument)));
        assert_eq!(sent(&mut d, |d| d.set_power(true, false, true).unwrap()), [0x2D]);
        assert_eq!(sent(&mut d, |d| d.set_display(false).unwrap()), [0xAE]);
        assert_eq!(sent(&mut d, |d| d.set_display(true).unwrap()), [0xAF]);
        assert_eq!(sent(&mut d, |d| d.sleep().unwrap()), [0xAE, 0xA5]);
        assert_eq!(sent(&mut d, |d| d.wake().unwrap()), [0xA4, 0xAF]);
        d.set_all_on(true).unwrap();
        d.sleep().unwrap();
        assert_eq!(sent(&mut d, |d| d.wake().unwrap()), [0xA5, 0xAF]);
        assert_eq!(sent(&mut d, |d| d.set_all_on(false).unwrap()), [0xA4]);
        assert_eq!(sent(&mut d, |d| d.set_invert(true).unwrap()), [0xA7]);
        assert_eq!(sent(&mut d, |d| d.set_invert(false).unwrap()), [0xA6]);
        assert_eq!(sent(&mut d, |d| d.set_start_line(40).unwrap()), [0x68]);
        d.set_start_line(0).unwrap();
        assert_eq!(sent(&mut d, |d| d.set_flip(true, true).unwrap())[..5], [0xA1, 0xC0, 0xB0, 0x10, 0x00]);
        assert_eq!(sent(&mut d, |d| d.set_flip(false, false).unwrap())[..5], [0xA0, 0xC8, 0xB0, 0x10, 0x04]);
        assert_eq!(sent(&mut d, |d| d.send_command(&[0xE3, 0xE3]).unwrap()), [0xE3, 0xE3]);
        assert_eq!(sent(&mut d, |d| d.show_page(2).unwrap()), [0xB2, 0x10, 0x04]);
        assert!(sent(&mut d, |d| d.show_page(8).unwrap()).is_empty());
        let icons: Vec<u8> = (0..128).map(|i| if i % 2 == 1 { 0x02 } else { 0xFF }).collect();
        assert_eq!(sent(&mut d, |d| d.write_icons(&icons).unwrap()), [0xB8, 0x10, 0x04]);
        assert_eq!(data(&d.inner.bus.conn.events)[0][..2], [1, 0]);
        assert!(matches!(d.write_icons(&icons[..10]), Err(Error::InvalidArgument)));
    }

    #[test]
    fn refresh_resends_the_cached_settings() {
        let mut d = full();
        d.set_booster(6).unwrap();
        d.set_regulation_ratio(5.5).unwrap();
        d.set_contrast(10).unwrap();
        d.set_invert(true).unwrap();
        d.set_start_line(3).unwrap();
        d.set_display(false).unwrap();
        let c = sent(&mut d, |d| d.refresh().unwrap());
        assert_eq!(c[..13], [0xE2, 0xA2, 0xA0, 0xC8, 0x43, 0xA7, 0xA4, 0xF8, 0x03, 0x25, 0x81, 10, 0x2F]);
        assert_eq!(c.last(), Some(&0xAE));
        d.sleep().unwrap();
        let c = sent(&mut d, |d| d.refresh().unwrap());
        assert_eq!((c[6], c.last()), (0xA5, Some(&0xAE)));
    }

    #[test]
    fn framebuffer_drawing() {
        let mut d = full();
        d.fill(true);
        assert!(d.get_pixel(0, 0) && d.get_pixel(127, 63));
        d.fill(false);
        d.draw_line(0, 0, 9, 9, true);
        assert!(d.get_pixel(5, 5) && !d.get_pixel(5, 6));
        d.fill(false);
        d.draw_rect(10, 20, 3, 3, true, true);
        assert!(d.get_pixel(12, 22) && !d.get_pixel(13, 22));
        d.fill(false);
        d.blit(4, 8, &[0xFF, 0x01], 1).unwrap();
        assert!(d.get_pixel(4, 15) && d.get_pixel(5, 8) && !d.get_pixel(5, 9));
        assert!(matches!(d.blit(4, 3, &[1], 1), Err(Error::InvalidArgument)));
    }

    #[test]
    fn st7567a_methods() {
        let mut d = St7567SpiFull::new_spi(MockBus::default(), Config::st7567()).unwrap();
        let c = commands(&d.inner.inner.bus.conn.events);
        assert_eq!(c[..12], [0xAE, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0xF8, 0x00, 0x24, 0x81, 32]);
        d.inner.inner.bus.conn.events.clear();
        d.set_n_line(13).unwrap();
        d.set_high_power(true).unwrap();
        d.set_high_power(false).unwrap();
        d.set_n_line(0).unwrap();
        assert_eq!(commands(&d.inner.inner.bus.conn.events), [0x85, 12, 0xFF, 0x6B, 0xFE, 0xFF, 0x64, 0xFE, 0x84]);
        assert!(matches!(d.set_n_line(33), Err(Error::InvalidArgument)));
        assert!(matches!(d.set_booster(6), Err(Error::InvalidArgument)));
    }
}
