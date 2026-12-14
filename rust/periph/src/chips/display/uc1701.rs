//! UC1701x (UltraChip) / NT7534 (Novatek) — 132 x 65 monochrome dot-matrix LCD controller-drivers, 4-wire SPI.
//!
//! Both use the ST7565 command set, so the framebuffer, display RAM handling and most methods come from the
//! [`st7565`](super::st7565) module. The chips differ in the regulation ratios, the reset wait, the temperature
//! compensation command (UC1701x only) and N-line inversion (NT7534 only).
//!
//! | Type | Chip | Default panel |
//! |------|------|---------------|
//! | [`Uc1701Minimal`] / [`Uc1701Full`] | UC1701x | 102 x 64 (EA DOGS102) |
//! | [`Nt7534Minimal`] / [`Nt7534Full`] | NT7534 | 128 x 64 (not verified on a module) |
//!
//! SPI: mode 0, up to 4 MHz, through a [`DisplayBus`](crate::connection::display::DisplayBus) (CS, D/C, RES).
//! The chip cannot be read, so initialisation cannot detect a missing display.
//!
//! LCD drive voltage: `V = K[ratio] * (1 - (63 - contrast) / 162) * Vref` with K = 3.77..8.14 and Vref = 1.68 V
//! (UC1701x), K = 3.0..6.4 and Vref = 2.1 V (NT7534). The UC1701x voltage must stay under 11.5 V, so ratio 5
//! allows contrast up to 62, ratio 6 up to 48 and ratio 7 up to 37.

use core::ops::{Deref, DerefMut};

use crate::connection::display::DisplayBus;

use super::st7565::{Init, St756xCore, St756xFull, Variant, SPI_CHUNK};
pub use super::st7565::{Error, SpiBus, Transport};

const CMD_APC0: u8 = 0xFA; // + TC << 7 | 0x10 | WA

/// Constructor settings of the UC1701 / NT7534 drivers.
///
/// Start from [`Config::uc1701`] or [`Config::nt7534`] and change fields. A 128 x 64 UC1701 module needs at least
/// `width: 128` and a matching `column_offset` (commonly 0, unverified).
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
    /// Voltage regulator resistor ratio code, 0..=7.
    pub resistor_ratio: u8,
    /// Electronic volume, 0..=63 (UC1701: within the VLCD limit).
    pub contrast: u8,
    /// Reverse the SEG direction.
    pub seg_reverse: bool,
    /// Reverse the COM direction.
    pub com_reverse: bool,
}

impl Config {
    /// Defaults of the UC1701 (EA DOGS102, 6 o'clock view).
    pub const fn uc1701() -> Self {
        Self {
            width: 102,
            height: 64,
            column_offset: 30,
            bias: 9,
            resistor_ratio: 7,
            contrast: 16,
            seg_reverse: true,
            com_reverse: false,
        }
    }

    /// Defaults of the NT7534.
    pub const fn nt7534() -> Self {
        Self {
            width: 128,
            height: 64,
            column_offset: 0,
            bias: 9,
            resistor_ratio: 4,
            contrast: 32,
            seg_reverse: false,
            com_reverse: true,
        }
    }

    fn init(self) -> Init {
        Init {
            width: self.width,
            height: self.height,
            column_offset: self.column_offset,
            bias: self.bias,
            rr: self.resistor_ratio,
            contrast: self.contrast,
            booster: 4, // unused: neither chip has a booster command
            seg_reverse: self.seg_reverse,
            com_reverse: self.com_reverse,
        }
    }
}

macro_rules! deref_to {
    ($name:ident, $target:ident) => {
        impl<B> Deref for $name<B> {
            type Target = $target<B>;
            fn deref(&self) -> &Self::Target {
                &self.inner
            }
        }

        impl<B> DerefMut for $name<B> {
            fn deref_mut(&mut self) -> &mut Self::Target {
                &mut self.inner
            }
        }
    };
}

/// UC1701x minimal driver — a monochrome framebuffer LCD. The drawing methods are those of
/// [`St756xCore`] (reachable through `Deref`).
pub struct Uc1701Minimal<B> {
    inner: St756xCore<B>,
}
deref_to!(Uc1701Minimal, St756xCore);

impl<DB: DisplayBus> Uc1701Minimal<SpiBus<DB, SPI_CHUNK>> {
    /// Create a UC1701 driver on a 4-wire SPI display connection and initialise the panel (about 220 ms).
    ///
    /// # Arguments
    ///
    /// * `connection` – [`DisplayBus`] (CS, D/C = CD, RES = RST, no BUSY).
    /// * `config`     – Settings, usually [`Config::uc1701`].
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a setting out of range or above the VLCD limit, [`Error::Bus`] when a
    /// transfer fails.
    pub fn new_spi(connection: DB, config: Config) -> Result<Self, Error<DB::Error>> {
        Ok(Self { inner: St756xCore::create(SpiBus { conn: connection }, Variant::Uc1701, config.init())? })
    }
}

/// UC1701x full driver — the methods of [`St756xFull`] and [`St756xCore`] plus the resistor ratio and temperature
/// compensation.
///
/// `sleep` enters power save; before cutting power call `send_command(&[0xE2])` and wait 3 ms so the LCD
/// capacitors discharge.
pub struct Uc1701Full<B> {
    inner: St756xFull<B>,
}
deref_to!(Uc1701Full, St756xFull);

impl<DB: DisplayBus> Uc1701Full<SpiBus<DB, SPI_CHUNK>> {
    /// Create a UC1701 driver on a 4-wire SPI display connection; see [`Uc1701Minimal::new_spi`].
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a setting out of range, [`Error::Bus`] when a transfer fails.
    pub fn new_spi(connection: DB, config: Config) -> Result<Self, Error<DB::Error>> {
        Ok(Self { inner: St756xFull::new(Uc1701Minimal::new_spi(connection, config)?.inner) })
    }
}

impl<B: Transport> Uc1701Full<B> {
    /// Set the regulator resistor ratio code 0..=7 (coarse contrast).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] if out of range or the current contrast exceeds the VLCD limit of the ratio.
    pub fn set_resistor_ratio(&mut self, ratio: u8) -> Result<(), Error<B::Error>> {
        self.inner.set_ratio_code(ratio)
    }

    /// Set the temperature compensation of the LCD voltage, -0.05 or -0.11 %/°C.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for any other value.
    pub fn set_temp_compensation(&mut self, percent_per_c: f32) -> Result<(), Error<B::Error>> {
        let apc0 = if percent_per_c > -0.111 && percent_per_c < -0.109 {
            0x90
        } else if percent_per_c > -0.051 && percent_per_c < -0.049 {
            0x10
        } else {
            return Err(Error::InvalidArgument);
        };
        self.apc0 = apc0;
        self.command(&[CMD_APC0, apc0])
    }
}

/// NT7534 minimal driver — a monochrome framebuffer LCD. The drawing methods are those of
/// [`St756xCore`] (reachable through `Deref`).
pub struct Nt7534Minimal<B> {
    inner: St756xCore<B>,
}
deref_to!(Nt7534Minimal, St756xCore);

impl<DB: DisplayBus> Nt7534Minimal<SpiBus<DB, SPI_CHUNK>> {
    /// Create an NT7534 driver on a 4-wire SPI display connection and initialise the panel (about 100 ms).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a setting out of range, [`Error::Bus`] when a transfer fails.
    pub fn new_spi(connection: DB, config: Config) -> Result<Self, Error<DB::Error>> {
        Ok(Self { inner: St756xCore::create(SpiBus { conn: connection }, Variant::Nt7534, config.init())? })
    }
}

/// NT7534 full driver — the methods of [`St756xFull`] and [`St756xCore`] plus the resistor ratio and N-line
/// inversion.
pub struct Nt7534Full<B> {
    inner: St756xFull<B>,
}
deref_to!(Nt7534Full, St756xFull);

impl<DB: DisplayBus> Nt7534Full<SpiBus<DB, SPI_CHUNK>> {
    /// Create an NT7534 driver on a 4-wire SPI display connection; see [`Nt7534Minimal::new_spi`].
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a setting out of range, [`Error::Bus`] when a transfer fails.
    pub fn new_spi(connection: DB, config: Config) -> Result<Self, Error<DB::Error>> {
        Ok(Self { inner: St756xFull::new(Nt7534Minimal::new_spi(connection, config)?.inner) })
    }
}

impl<B: Transport> Nt7534Full<B> {
    /// Set the regulator resistor ratio code 0..=7 (coarse contrast).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] if out of range.
    pub fn set_resistor_ratio(&mut self, ratio: u8) -> Result<(), Error<B::Error>> {
        self.inner.set_ratio_code(ratio)
    }

    /// Set N-line inversion over 1..=32 lines, 0 = frame inversion.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] if `lines` exceeds 32.
    pub fn set_n_line(&mut self, lines: u8) -> Result<(), Error<B::Error>> {
        if lines > 32 {
            return Err(Error::InvalidArgument);
        }
        self.n_line = lines;
        if lines > 0 {
            self.command(&[0x85, lines - 1])
        } else {
            self.command(&[0x84])
        }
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

    type Uc = Uc1701Full<SpiBus<MockBus, SPI_CHUNK>>;

    fn commands(events: &[Ev]) -> Vec<u8> {
        events.iter().filter_map(|e| if let Ev::Cmd(c) = e { Some(*c) } else { None }).collect()
    }

    fn data(events: &[Ev]) -> Vec<&Vec<u8>> {
        events.iter().filter_map(|e| if let Ev::Data(d) = e { Some(d) } else { None }).collect()
    }

    fn uc() -> Uc {
        Uc1701Full::new_spi(MockBus::default(), Config::uc1701()).unwrap()
    }

    /// Command bytes recorded while running `f`.
    fn sent(d: &mut Uc, f: impl FnOnce(&mut Uc)) -> Vec<u8> {
        d.bus.conn.events.clear();
        f(d);
        commands(&d.bus.conn.events)
    }

    #[test]
    fn uc1701_initialisation_and_show() {
        let mut d = uc();
        assert_eq!((d.width(), d.height()), (102, 64));
        assert_eq!(d.bus.conn.events[0], Ev::Reset);
        let c = commands(&d.bus.conn.events);
        assert_eq!(c[..12], [0xAE, 0xA2, 0xA1, 0xC0, 0x40, 0xA6, 0xA4, 0x27, 0x81, 16, 0xFA, 0x90]);
        assert_eq!(c[12..15], [0x2C, 0x2E, 0x2F]);
        assert_eq!(c.last(), Some(&0xAF));
        assert_eq!(data(&d.bus.conn.events).len(), 9);
        d.set_pixel(101, 63, true);
        assert_eq!(sent(&mut d, |d| d.show().unwrap())[..3], [0xB0, 0x10, 0x00]);
        let blocks = data(&d.bus.conn.events);
        assert_eq!((blocks.len(), blocks[0].len(), blocks[7][101]), (8, 102, 0x80));
    }

    #[test]
    fn uc1701_validation_and_vlcd_limit() {
        let base = Config::uc1701();
        for bad in [
            Config { resistor_ratio: 8, ..base },
            Config { column_offset: 31, ..base },
            Config { contrast: 38, ..base },
            Config { resistor_ratio: 6, contrast: 49, ..base },
            Config { resistor_ratio: 5, contrast: 63, ..base },
        ] {
            let r = Uc1701Minimal::new_spi(MockBus::default(), bad);
            assert!(matches!(r, Err(Error::InvalidArgument)), "{bad:?}");
        }
        let ok = Config { resistor_ratio: 4, contrast: 63, ..base };
        assert!(Uc1701Minimal::new_spi(MockBus::default(), ok).is_ok());

        let mut d = uc();
        assert_eq!(sent(&mut d, |d| d.set_contrast(37).unwrap()), [0x81, 37]);
        assert!(matches!(d.set_contrast(38), Err(Error::InvalidArgument)));
        assert_eq!(sent(&mut d, |d| d.set_resistor_ratio(6).unwrap()), [0x26]);
        d.set_contrast(48).unwrap();
        assert!(matches!(d.set_resistor_ratio(7), Err(Error::InvalidArgument)));
    }

    #[test]
    fn uc1701_full_commands() {
        let mut d = uc();
        assert_eq!(sent(&mut d, |d| d.set_temp_compensation(-0.05).unwrap()), [0xFA, 0x10]);
        assert!(matches!(d.set_temp_compensation(-0.1), Err(Error::InvalidArgument)));
        assert_eq!(sent(&mut d, |d| d.sleep().unwrap()), [0xAE, 0xA5]);
        assert_eq!(sent(&mut d, |d| d.wake().unwrap()), [0xA4, 0xAF]);
        let c = sent(&mut d, |d| d.refresh().unwrap());
        assert_eq!(c[..13], [0xE2, 0xA2, 0xA1, 0xC0, 0x40, 0xA6, 0xA4, 0x27, 0x81, 16, 0xFA, 0x10, 0x2F]);
        assert_eq!(c.last(), Some(&0xAF));
        assert_eq!(sent(&mut d, |d| d.set_flip(true, true).unwrap())[..5], [0xA0, 0xC8, 0xB0, 0x11, 0x0E]);
    }

    #[test]
    fn nt7534_commands() {
        let mut d = Nt7534Full::new_spi(MockBus::default(), Config::nt7534()).unwrap();
        let c = commands(&d.bus.conn.events);
        assert_eq!(c[..13], [0xAE, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0x24, 0x81, 32, 0x2C, 0x2E, 0x2F]);
        d.bus.conn.events.clear();
        d.set_n_line(13).unwrap();
        d.set_resistor_ratio(5).unwrap();
        assert_eq!(commands(&d.bus.conn.events), [0x85, 12, 0x25]);
        assert!(matches!(d.set_n_line(33), Err(Error::InvalidArgument)));
        d.bus.conn.events.clear();
        d.refresh().unwrap();
        let c = commands(&d.bus.conn.events);
        assert_eq!(c[..13], [0xE2, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0x25, 0x81, 32, 0x85, 12, 0x2F]);
        d.bus.conn.events.clear();
        d.set_n_line(0).unwrap();
        assert_eq!(commands(&d.bus.conn.events), [0x84]);
        let bad = Config { resistor_ratio: 7, contrast: 63, ..Config::nt7534() };
        assert!(Nt7534Minimal::new_spi(MockBus::default(), bad).is_ok());
    }
}
