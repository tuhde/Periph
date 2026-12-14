//! PCD8544 — 48 x 84 monochrome dot-matrix LCD controller-driver (Nokia 3310 / 5110 displays).
//!
//! 4-wire SPI only (mode 0, at most 4 MHz), through a
//! [`DisplayBus`](crate::connection::display::DisplayBus) (CS = SCE, D/C, RES). The chip cannot be read, so
//! initialisation cannot detect a missing display.
//!
//! All drawing goes into a framebuffer inside the driver (504 bytes used: 6 banks of 84 columns, bit 0 = top
//! pixel of the bank, no heap); `show` sends it to the display RAM. A blank screen usually means that the
//! contrast (LCD voltage VOP) is too low, a solid black one that it is too high; adjust the contrast first,
//! then the bias. `VLCD = 3.06 V + VOP * 0.06 V`.

use core::ops::{Deref, DerefMut};

use crate::connection::display::DisplayBus;

use super::mono_oled::{MonoFramebuffer, SpiBus, Transport};
pub use super::mono_oled::Error;

/// Display width in pixels.
pub const WIDTH: usize = 84;
/// Display height in pixels.
pub const HEIGHT: usize = 48;
/// Number of 8-pixel banks.
pub const PAGES: u8 = 6;
/// Largest data write in bytes (one bank).
pub const SPI_CHUNK: usize = WIDTH;

const CMD_FUNCTION: u8 = 0x20; // | PD << 2 | V << 1 | H
const CMD_EXTENDED: u8 = 0x21; // function set with H = 1
const CMD_POWER_DOWN: u8 = 0x24; // function set with PD = 1
const CMD_BLANK: u8 = 0x08;
const CMD_ALL_ON: u8 = 0x09;
const CMD_NORMAL: u8 = 0x0C;
const CMD_INVERSE: u8 = 0x0D;
const CMD_TEMP: u8 = 0x04; // | TC (H = 1)
const CMD_BIAS: u8 = 0x10; // | BS (H = 1)
const CMD_VOP: u8 = 0x80; // | VOP (H = 1)
const CMD_Y: u8 = 0x40; // | bank (H = 0)
const CMD_X: u8 = 0x80; // | column (H = 0)

/// Constructor settings of the PCD8544 drivers; the defaults suit common Nokia 5110 modules.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Config {
    /// LCD voltage VOP, 0..=90 (60 is about 6.7 V, common module practice).
    pub contrast: u8,
    /// Bias system BS, 0..=7 (3 = 1/8 bias).
    pub bias: u8,
    /// VLCD temperature coefficient, 0..=3.
    pub temp_coefficient: u8,
}

impl Default for Config {
    fn default() -> Self {
        Self { contrast: 60, bias: 3, temp_coefficient: 0 }
    }
}

/// PCD8544 minimal driver — an 84 x 48 monochrome framebuffer LCD.
///
/// See the [module documentation](self).
pub struct Pcd8544Minimal<DB> {
    bus: SpiBus<DB, SPI_CHUNK>,
    contrast: u8,
    bias: u8,
    tc: u8,
    display_on: bool,
    invert: bool,
    all_on: bool,
    canvas: MonoFramebuffer,
}

impl<DB: DisplayBus> Pcd8544Minimal<DB> {
    /// Create the driver on a 4-wire SPI display connection and initialise the panel.
    ///
    /// # Arguments
    ///
    /// * `connection` – [`DisplayBus`] (CS, D/C, RES, no BUSY).
    /// * `config`     – Settings, usually [`Config::default`].
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a setting out of range, [`Error::Bus`] when a transfer fails.
    pub fn new(connection: DB, config: Config) -> Result<Self, Error<DB::Error>> {
        let Config { contrast, bias, temp_coefficient } = config;
        if contrast > 90 || bias > 7 || temp_coefficient > 3 {
            return Err(Error::InvalidArgument);
        }
        let mut d = Self {
            bus: SpiBus { conn: connection },
            contrast,
            bias,
            tc: temp_coefficient,
            display_on: true,
            invert: false,
            all_on: false,
            canvas: MonoFramebuffer::new(WIDTH, HEIGHT),
        };
        d.bus.hardware_reset().map_err(Error::Bus)?;
        d.send_settings()?;
        d.write_blank()?;
        d.command(&[CMD_NORMAL])?;
        Ok(d)
    }

    /// Release the display connection.
    pub fn release(self) -> DB {
        self.bus.conn
    }

    /// Zero the framebuffer. Call [`Self::show`] to update the panel.
    pub fn clear(&mut self) {
        self.canvas.clear();
    }

    /// Set or clear one pixel in the framebuffer. Out-of-range coordinates are ignored.
    ///
    /// # Arguments
    ///
    /// * `x`  – Column, 0..84.
    /// * `y`  – Row, 0..48.
    /// * `on` – `true` to set the pixel, `false` to clear it.
    pub fn set_pixel(&mut self, x: i32, y: i32, on: bool) {
        self.canvas.set_pixel(x, y, on);
    }

    /// Write the whole framebuffer to the display RAM (address 0, 0, then 504 data bytes).
    ///
    /// # Errors
    ///
    /// [`Error::Bus`] if a transfer fails.
    pub fn show(&mut self) -> Result<(), Error<DB::Error>> {
        self.set_address(0)?;
        self.bus.write_data(self.canvas.bytes()).map_err(Error::Bus)
    }

    // ---- internals ------------------------------------------------------------------------

    fn command(&mut self, bytes: &[u8]) -> Result<(), Error<DB::Error>> {
        self.bus.write_commands(bytes).map_err(Error::Bus)
    }

    fn send_settings(&mut self) -> Result<(), Error<DB::Error>> {
        let stream = [CMD_EXTENDED, CMD_TEMP | self.tc, CMD_BIAS | self.bias, CMD_VOP | self.contrast, CMD_FUNCTION];
        self.command(&stream)
    }

    fn set_address(&mut self, page: u8) -> Result<(), Error<DB::Error>> {
        self.command(&[CMD_Y | page, CMD_X])
    }

    fn write_blank(&mut self) -> Result<(), Error<DB::Error>> {
        self.set_address(0)?;
        self.bus.write_data(&[0u8; WIDTH * PAGES as usize]).map_err(Error::Bus)
    }

    /// Display control byte of the cached state: blank wins over all-on, which wins over inverse.
    fn mode(&self) -> u8 {
        if !self.display_on {
            CMD_BLANK
        } else if self.all_on {
            CMD_ALL_ON
        } else if self.invert {
            CMD_INVERSE
        } else {
            CMD_NORMAL
        }
    }
}

/// PCD8544 full driver — extends [`Pcd8544Minimal`] (reachable through `Deref`) with drawing primitives,
/// contrast and drive settings, display modes, power-down, refresh and raw commands. Every setting sent is
/// cached, because nothing can be read back.
pub struct Pcd8544Full<DB> {
    inner: Pcd8544Minimal<DB>,
}

impl<DB> Deref for Pcd8544Full<DB> {
    type Target = Pcd8544Minimal<DB>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<DB> DerefMut for Pcd8544Full<DB> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<DB: DisplayBus> Pcd8544Full<DB> {
    /// Create the driver; see [`Pcd8544Minimal::new`].
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a setting out of range, [`Error::Bus`] when a transfer fails.
    pub fn new(connection: DB, config: Config) -> Result<Self, Error<DB::Error>> {
        Ok(Self { inner: Pcd8544Minimal::new(connection, config)? })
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

    /// Copy a column-major bitmap (8 pixels per byte, bit 0 = top) into the framebuffer, bank row by bank row.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] if `y` is not a multiple of 8 or `height_pages` is 0.
    pub fn blit(&mut self, x: i32, y: i32, columns: &[u8], height_pages: usize) -> Result<(), Error<DB::Error>> {
        if self.canvas.blit(x, y, columns, height_pages) {
            Ok(())
        } else {
            Err(Error::InvalidArgument)
        }
    }

    /// Write one framebuffer bank to the display RAM (cheaper partial update); banks above 5 are ignored.
    pub fn show_page(&mut self, page: u8) -> Result<(), Error<DB::Error>> {
        if page >= PAGES {
            return Ok(());
        }
        self.set_address(page)?;
        let inner = &mut self.inner;
        inner.bus.write_data(inner.canvas.page(page as usize)).map_err(Error::Bus)
    }

    // ---- LCD drive ------------------------------------------------------------------------

    fn extended(&mut self, value: u8) -> Result<(), Error<DB::Error>> {
        self.command(&[CMD_EXTENDED, value, CMD_FUNCTION])
    }

    /// Set the LCD voltage VOP, 0..=90 (90 gives 8.46 V; 0 switches the generator off).
    pub fn set_contrast(&mut self, value: u8) -> Result<(), Error<DB::Error>> {
        if value > 90 {
            return Err(Error::InvalidArgument);
        }
        self.contrast = value;
        self.extended(CMD_VOP | value)
    }

    /// Set the bias system BS, 0..=7, giving 1/(11 - BS) bias.
    pub fn set_bias(&mut self, bias: u8) -> Result<(), Error<DB::Error>> {
        if bias > 7 {
            return Err(Error::InvalidArgument);
        }
        self.bias = bias;
        self.extended(CMD_BIAS | bias)
    }

    /// Set the VLCD temperature coefficient, 0..=3 (about 1, 9, 17 and 24 mV/K).
    pub fn set_temp_coefficient(&mut self, tc: u8) -> Result<(), Error<DB::Error>> {
        if tc > 3 {
            return Err(Error::InvalidArgument);
        }
        self.tc = tc;
        self.extended(CMD_TEMP | tc)
    }

    // ---- display control ------------------------------------------------------------------

    /// Blank the display, or restore the normal, inverse or all-on mode (RAM is kept).
    pub fn set_display(&mut self, on: bool) -> Result<(), Error<DB::Error>> {
        self.display_on = on;
        let mode = self.mode();
        self.command(&[mode])
    }

    /// Invert the image without changing RAM. While off or all-on only the cached state changes.
    pub fn set_invert(&mut self, on: bool) -> Result<(), Error<DB::Error>> {
        self.invert = on;
        if self.display_on && !self.all_on {
            let mode = self.mode();
            self.command(&[mode])?;
        }
        Ok(())
    }

    /// Force all segments on (RAM unchanged). While the display is off only the cached state changes.
    pub fn set_all_on(&mut self, on: bool) -> Result<(), Error<DB::Error>> {
        self.all_on = on;
        if self.display_on {
            let mode = self.mode();
            self.command(&[mode])?;
        }
        Ok(())
    }

    // ---- power, maintenance and raw commands ----------------------------------------------

    /// Blank the display, zero the RAM (the framebuffer is kept) and enter power-down.
    pub fn sleep(&mut self) -> Result<(), Error<DB::Error>> {
        self.command(&[CMD_BLANK])?;
        self.write_blank()?;
        self.command(&[CMD_POWER_DOWN])
    }

    /// Leave power-down, rewrite the RAM from the framebuffer and restore the display mode.
    pub fn wake(&mut self) -> Result<(), Error<DB::Error>> {
        self.command(&[CMD_FUNCTION])?;
        self.show()?;
        let mode = self.mode();
        self.command(&[mode])
    }

    /// Hardware reset, every cached setting, the picture and the display mode.
    pub fn refresh(&mut self) -> Result<(), Error<DB::Error>> {
        self.bus.hardware_reset().map_err(Error::Bus)?;
        self.send_settings()?;
        self.show()?;
        let mode = self.mode();
        self.command(&[mode])
    }

    /// Send raw command bytes. The caller must leave the basic instruction set (H = 0) selected.
    pub fn send_command(&mut self, bytes: &[u8]) -> Result<(), Error<DB::Error>> {
        self.command(bytes)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::connection::display::DisplayError;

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

    type Full = Pcd8544Full<MockBus>;

    fn full() -> Full {
        Pcd8544Full::new(MockBus::default(), Config::default()).unwrap()
    }

    fn commands(events: &[Ev]) -> Vec<u8> {
        events.iter().filter_map(|e| if let Ev::Cmd(c) = e { Some(*c) } else { None }).collect()
    }

    fn data(events: &[Ev]) -> Vec<u8> {
        events.iter().filter_map(|e| if let Ev::Data(d) = e { Some(d.clone()) } else { None }).flatten().collect()
    }

    /// Events recorded while running `f`.
    fn record(d: &mut Full, f: impl FnOnce(&mut Full)) -> Vec<Ev> {
        d.inner.bus.conn.events.clear();
        f(d);
        d.inner.bus.conn.events.clone()
    }

    fn sent(d: &mut Full, f: impl FnOnce(&mut Full)) -> Vec<u8> {
        commands(&record(d, f))
    }

    #[test]
    fn initialisation() {
        let events = Pcd8544Minimal::new(MockBus::default(), Config::default()).unwrap().release().events;
        assert_eq!(events[0], Ev::Reset);
        assert_eq!(commands(&events), [0x21, 0x04, 0x13, 0xBC, 0x20, 0x40, 0x80, 0x0C]);
        assert_eq!(data(&events), vec![0; 504]);
        assert_eq!(events.last(), Some(&Ev::Cmd(0x0C)));
    }

    #[test]
    fn show_and_pixels() {
        let mut d = full();
        d.set_pixel(3, 10, true);
        d.set_pixel(83, 47, true);
        d.set_pixel(84, 0, true);
        d.set_pixel(-1, 5, true);
        let events = record(&mut d, |d| d.show().unwrap());
        assert_eq!(commands(&events), [0x40, 0x80]);
        let frame = data(&events);
        assert_eq!((frame.len(), frame[87], frame[503]), (504, 0x04, 0x80));
        assert_eq!(frame.iter().filter(|&&b| b != 0).count(), 2);
    }

    #[test]
    fn arguments_are_checked() {
        for config in [
            Config { contrast: 91, ..Config::default() },
            Config { bias: 8, ..Config::default() },
            Config { temp_coefficient: 4, ..Config::default() },
        ] {
            assert!(matches!(Pcd8544Minimal::new(MockBus::default(), config), Err(Error::InvalidArgument)));
        }
        let mut d = full();
        assert!(d.set_contrast(91).is_err());
        assert!(d.set_bias(8).is_err());
        assert!(d.set_temp_coefficient(4).is_err());
        assert!(d.blit(0, 3, &[1], 1).is_err());
    }

    #[test]
    fn drive_settings_use_the_extended_set() {
        let mut d = full();
        assert_eq!(sent(&mut d, |d| d.set_contrast(90).unwrap()), [0x21, 0xDA, 0x20]);
        assert_eq!(sent(&mut d, |d| d.set_bias(4).unwrap()), [0x21, 0x14, 0x20]);
        assert_eq!(sent(&mut d, |d| d.set_temp_coefficient(2).unwrap()), [0x21, 0x06, 0x20]);
    }

    #[test]
    fn display_mode_priority() {
        let mut d = full();
        assert_eq!(sent(&mut d, |d| d.set_invert(true).unwrap()), [0x0D]);
        assert_eq!(sent(&mut d, |d| d.set_all_on(true).unwrap()), [0x09]);
        assert_eq!(sent(&mut d, |d| d.set_invert(true).unwrap()), []);
        assert_eq!(sent(&mut d, |d| d.set_display(false).unwrap()), [0x08]);
        assert_eq!(sent(&mut d, |d| d.set_invert(false).unwrap()), []);
        assert_eq!(sent(&mut d, |d| d.set_all_on(true).unwrap()), []);
        assert_eq!(sent(&mut d, |d| d.set_display(true).unwrap()), [0x09]);
        d.set_invert(true).unwrap();
        assert_eq!(sent(&mut d, |d| d.set_all_on(false).unwrap()), [0x0D]);
        assert_eq!(sent(&mut d, |d| d.set_invert(false).unwrap()), [0x0C]);
    }

    #[test]
    fn sleep_wake_refresh() {
        let mut d = full();
        d.fill(true);
        let events = record(&mut d, |d| d.sleep().unwrap());
        assert_eq!(commands(&events), [0x08, 0x40, 0x80, 0x24]);
        assert_eq!(data(&events), vec![0; 504]);
        assert!(d.get_pixel(0, 0));
        let events = record(&mut d, |d| d.wake().unwrap());
        assert_eq!(commands(&events), [0x20, 0x40, 0x80, 0x0C]);
        assert_eq!(data(&events), vec![0xFF; 504]);
        d.set_contrast(10).unwrap();
        d.set_invert(true).unwrap();
        let events = record(&mut d, |d| d.refresh().unwrap());
        assert_eq!(events[0], Ev::Reset);
        assert_eq!(commands(&events), [0x21, 0x04, 0x13, 0x8A, 0x20, 0x40, 0x80, 0x0D]);
        assert_eq!(sent(&mut d, |d| d.send_command(&[0, 0]).unwrap()), [0x00, 0x00]);
    }

    #[test]
    fn partial_update_and_drawing() {
        let mut d = full();
        let events = record(&mut d, |d| d.show_page(2).unwrap());
        assert_eq!(commands(&events), [0x42, 0x80]);
        assert_eq!(data(&events).len(), 84);
        assert!(record(&mut d, |d| d.show_page(6).unwrap()).is_empty());
        d.draw_line(0, 0, 9, 9, true);
        assert!(d.get_pixel(5, 5) && !d.get_pixel(5, 6));
        d.fill(false);
        d.draw_rect(10, 20, 3, 3, true, true);
        assert!(d.get_pixel(12, 22) && !d.get_pixel(13, 22));
        d.fill(false);
        d.blit(4, 8, &[0xFF, 0x01], 1).unwrap();
        assert!(d.get_pixel(4, 15) && d.get_pixel(5, 8) && !d.get_pixel(5, 9));
    }
}
