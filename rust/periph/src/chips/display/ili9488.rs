//! ILI9488 — colour TFT controller (320 x 480, 4-wire SPI).
//!
//! Built on the shared MIPI DCS base ([`mipi_dcs_tft`](super::mipi_dcs_tft)):
//! drawing goes straight to display RAM, there is no framebuffer. Over SPI the
//! chip only takes 18-bit pixels: the API stays RGB565 and the display
//! connection converts to three bytes per pixel. The driver is
//! generic over [`DisplayBus`], implemented by
//! [`DisplayConnection`](crate::connection::display::DisplayConnection); the
//! ILI9488 has no BUSY pin (pass `None::<NoPin>`).
//!
//! [`Ili9488Minimal`] dereferences to [`MipiTftMinimal`] (`width`, `height`,
//! `fill`, `fill_rect`, `draw_pixel`, `blit`, `display_on`, `display_off`,
//! `set_backlight`). [`Ili9488Full`] dereferences to [`Ili9488Minimal`] and
//! implements [`MipiTftFullOps`], so that trait has to be in scope.
//!
//! See `specs/display/ili9488.md`.

use core::ops::{Deref, DerefMut};

pub use super::mipi_dcs_tft::{
    color565, Error, MipiTftFullOps, MipiTftMinimal, BLACK, BLUE, CYAN, GREEN, MAGENTA, RED, WHITE, YELLOW,
};
use super::mipi_dcs_tft::{MipiTftConfig, MipiTftPanel};
use crate::connection::display::{DisplayBus, PixelFormat};

/// Panel columns in rotation 0.
pub const WIDTH: u16 = 320;
/// Panel rows in rotation 0.
pub const HEIGHT: u16 = 480;

const CONFIG: MipiTftConfig = MipiTftConfig {
    ram_width: WIDTH,
    ram_height: HEIGHT,
    format: PixelFormat::Rgb666,
    colmod: 0x66,
    reset_wait_ms: 120,
    swreset_wait_ms: 120,
    slpout_wait_ms: 120,
    slpin_wait_ms: 120, // SLPOUT may not follow SLPIN sooner
};

/// Panel, power and gamma values sent at initialisation, in this order.
const INIT: [(u8, &[u8]); 11] = [
    (0xE0, &[0x00, 0x03, 0x09, 0x08, 0x16, 0x0A, 0x3F, 0x78, 0x4C, 0x09, 0x0A, 0x08, 0x16, 0x1A, 0x0F]), // PGAMCTRL
    (0xE1, &[0x00, 0x16, 0x19, 0x03, 0x0F, 0x05, 0x32, 0x45, 0x46, 0x04, 0x0E, 0x0D, 0x35, 0x37, 0x0F]), // NGAMCTRL
    (0xC0, &[0x17, 0x15]),                                           // PWCTRL1
    (0xC1, &[0x41]),                                                 // PWCTRL2
    (0xC5, &[0x00, 0x12, 0x80]),                                     // VMCTRL
    (0xB0, &[0x00]),                                                 // IFMODE
    (0xB1, &[0xA0]),                                                 // FRMCTR1
    (0xB4, &[0x02]),                                                 // INVTR
    (0xB6, &[0x02, 0x02, 0x3B]),                                     // DISCTRL
    (0xB7, &[0xC6]),                                                 // ETMOD
    (0xF7, &[0xA9, 0x51, 0x2C, 0x82]),                               // Adjust control 3
];

const CMD_WRDISBV: u8 = 0x51;
const CMD_WRCTRLD: u8 = 0x53;
const CMD_WRCABC: u8 = 0x55;
const CMD_FRMCTR1: u8 = 0xB1;
const CMD_INVTR: u8 = 0xB4;
const CMD_PWCTRL1: u8 = 0xC0;
const CMD_PWCTRL2: u8 = 0xC1;
const CMD_VMCTRL: u8 = 0xC5;
const CMD_PGAMCTRL: u8 = 0xE0;
const CMD_NGAMCTRL: u8 = 0xE1;

/// ILI9488 TFT controller — minimal interface.
///
/// See the [module documentation](self). `B` is the display connection
/// ([`DisplayBus`]).
pub struct Ili9488Minimal<B: DisplayBus> {
    tft: MipiTftMinimal<B>,
}

impl<B: DisplayBus> Ili9488Minimal<B> {
    /// Create the driver and run the initialisation sequence.
    ///
    /// # Arguments
    ///
    /// * `bus`      – Display connection (CS#, D/C#, RES#; optional BL; no BUSY).
    /// * `rotation` – 0..=3, clockwise quarter turns.
    /// * `mirror_x` – Flip the column direction (`true` for the common modules).
    /// * `invert`   – Display inversion (`false`; `true` for IPS modules).
    /// * `bgr`      – Panel colour filter is blue-green-red (`true`).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a rotation above 3, [`Error::Bus`] on a
    /// bus error.
    pub fn new(bus: B, rotation: u8, mirror_x: bool, invert: bool, bgr: bool) -> Result<Self, Error<B::Error>> {
        let panel = MipiTftPanel {
            width: WIDTH,
            height: HEIGHT,
            x_offset: 0,
            y_offset: 0,
            rotation,
            invert,
            bgr,
            mirror_x,
        };
        let tft = MipiTftMinimal::new(bus, CONFIG, panel, |bus| {
            INIT.iter().try_for_each(|(cmd, params)| bus.send_command(*cmd, params))
        })?;
        Ok(Self { tft })
    }
}

impl<B: DisplayBus> Deref for Ili9488Minimal<B> {
    type Target = MipiTftMinimal<B>;
    fn deref(&self) -> &Self::Target {
        &self.tft
    }
}

impl<B: DisplayBus> DerefMut for Ili9488Minimal<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.tft
    }
}

/// ILI9488 TFT controller — full interface.
///
/// The generic operations come from [`MipiTftFullOps`]; this type adds the
/// ILI9488 brightness, frame rate, inversion, voltage and gamma settings.
/// `set_gamma_curve` is not supported and returns [`Error::InvalidArgument`].
pub struct Ili9488Full<B: DisplayBus> {
    inner: Ili9488Minimal<B>,
}

impl<B: DisplayBus> Deref for Ili9488Full<B> {
    type Target = Ili9488Minimal<B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<B: DisplayBus> DerefMut for Ili9488Full<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<B: DisplayBus> MipiTftFullOps for Ili9488Full<B> {
    type Bus = B;

    fn tft(&mut self) -> &mut MipiTftMinimal<B> {
        &mut self.inner.tft
    }

    fn set_gamma_curve(&mut self, _curve: u8) -> Result<(), Error<B::Error>> {
        Err(Error::InvalidArgument)
    }
}

impl<B: DisplayBus> Ili9488Full<B> {
    /// Create the driver; same arguments and errors as [`Ili9488Minimal::new`].
    pub fn new(bus: B, rotation: u8, mirror_x: bool, invert: bool, bgr: bool) -> Result<Self, Error<B::Error>> {
        Ok(Self { inner: Ili9488Minimal::new(bus, rotation, mirror_x, invert, bgr)? })
    }

    fn check(ok: bool) -> Result<(), Error<B::Error>> {
        if ok {
            Ok(())
        } else {
            Err(Error::InvalidArgument)
        }
    }

    /// Display brightness 0..=255 on the PWM output, with brightness control enabled.
    ///
    /// Only visible if the module drives its backlight from the chip's PWM output.
    pub fn set_brightness(&mut self, value: u8) -> Result<(), Error<B::Error>> {
        self.send_command(CMD_WRDISBV, &[value])?;
        self.send_command(CMD_WRCTRLD, &[0x24])
    }

    /// Content-adaptive brightness: `mode` 0 off, 1 user interface, 2 still
    /// picture, 3 moving image.
    pub fn set_content_adaptive(&mut self, mode: u8) -> Result<(), Error<B::Error>> {
        Self::check(mode <= 3)?;
        self.send_command(CMD_WRCABC, &[mode])
    }

    /// Frame rate in normal mode: `frs` 0..=15, `diva` 0..=3 and `rtna`
    /// 16..=31. `(10, 0, 17)` is the initialisation rate of 60.76 Hz.
    pub fn set_frame_rate(&mut self, frs: u8, diva: u8, rtna: u8) -> Result<(), Error<B::Error>> {
        Self::check(frs <= 15 && diva <= 3 && (16..=31).contains(&rtna))?;
        self.send_command(CMD_FRMCTR1, &[(frs << 4) | diva, rtna])
    }

    /// Panel drive inversion: 0 column, 1 or 2 dot inversion.
    ///
    /// This is the drive scheme, not the picture inversion of `set_inversion`.
    pub fn set_dot_inversion(&mut self, dots: u8) -> Result<(), Error<B::Error>> {
        Self::check(dots <= 2)?;
        self.send_command(CMD_INVTR, &[dots])
    }

    /// Gamma reference voltages `vrh1` and `vrh2` (1..=31 each) and step-up
    /// factor setting `bt` (0, 1 or 3..=7).
    pub fn set_power_control(&mut self, vrh1: u8, vrh2: u8, bt: u8) -> Result<(), Error<B::Error>> {
        Self::check((1..=31).contains(&vrh1) && (1..=31).contains(&vrh2) && bt != 2 && bt <= 7)?;
        self.send_command(CMD_PWCTRL1, &[vrh1, vrh2])?;
        self.send_command(CMD_PWCTRL2, &[0x40 | bt])
    }

    /// VCOM level `vcm` 0..=128: VCOM = -2 V + 0.015625 V * vcm.
    pub fn set_vcom(&mut self, vcm: u8) -> Result<(), Error<B::Error>> {
        Self::check(vcm <= 128)?;
        self.send_command(CMD_VMCTRL, &[0x00, vcm, 0x80])
    }

    /// Load the positive and negative gamma curves.
    pub fn set_gamma_table(&mut self, positive: &[u8; 15], negative: &[u8; 15]) -> Result<(), Error<B::Error>> {
        self.send_command(CMD_PGAMCTRL, positive)?;
        self.send_command(CMD_NGAMCTRL, negative)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::connection::display::DisplayError;

    #[derive(Clone, Debug, PartialEq)]
    enum Ev {
        Reset,
        Delay(u32),
        Cmd(u8, Vec<u8>),
        Begin(u8),
        Data(Vec<u8>),
        End,
        Backlight(bool),
    }

    #[derive(Default)]
    struct MockBus {
        events: Vec<Ev>,
        half_duplex: bool,
        read_queue: Vec<u8>,
    }

    impl DisplayBus for MockBus {
        type Error = DisplayError<(), (), (), ()>;
        fn reset(&mut self) -> Result<(), Self::Error> {
            self.events.push(Ev::Reset);
            Ok(())
        }
        fn delay_ms(&mut self, ms: u32) -> Result<(), Self::Error> {
            self.events.push(Ev::Delay(ms));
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
            // Pieces of one block are merged, so tests see the wire bytes.
            match self.events.last_mut() {
                Some(Ev::Data(d)) => d.extend_from_slice(data),
                _ => self.events.push(Ev::Data(data.to_vec())),
            }
            Ok(())
        }
        fn begin_write(&mut self, cmd: u8) -> Result<(), Self::Error> {
            self.events.push(Ev::Begin(cmd));
            Ok(())
        }
        fn end_write(&mut self) -> Result<(), Self::Error> {
            self.events.push(Ev::End);
            Ok(())
        }
        fn set_backlight(&mut self, on: bool) -> Result<(), Self::Error> {
            self.events.push(Ev::Backlight(on));
            Ok(())
        }
        fn read_data(&mut self, buf: &mut [u8]) -> Result<(), Self::Error> {
            if !self.half_duplex {
                return Err(DisplayError::ReadUnavailable);
            }
            for b in buf {
                *b = self.read_queue.remove(0);
            }
            Ok(())
        }
    }

    fn full() -> Ili9488Full<MockBus> {
        Ili9488Full::new(MockBus::default(), 0, true, false, true).unwrap()
    }

    /// Events recorded while running `f`.
    fn drawn(d: &mut Ili9488Full<MockBus>, f: impl FnOnce(&mut Ili9488Full<MockBus>)) -> Vec<Ev> {
        d.tft().bus.events.clear();
        f(d);
        std::mem::take(&mut d.tft().bus.events)
    }

    fn cmd(c: u8, data: &[u8]) -> Ev {
        Ev::Cmd(c, data.to_vec())
    }

    fn window(x0: u16, x1: u16, y0: u16, y1: u16) -> Vec<Ev> {
        let be = |a: u16, b: u16| [a.to_be_bytes(), b.to_be_bytes()].concat();
        vec![Ev::Cmd(0x2A, be(x0, x1)), Ev::Cmd(0x2B, be(y0, y1))]
    }

    fn data_len(events: &[Ev]) -> usize {
        events.iter().map(|e| if let Ev::Data(d) = e { d.len() } else { 0 }).sum()
    }

    #[test]
    fn init_sequence() {
        let mut d = full();
        let ev = std::mem::take(&mut d.tft().bus.events);
        let head = [
            Ev::Backlight(false), Ev::Reset, Ev::Delay(120), cmd(0x01, &[]), Ev::Delay(120), cmd(0x11, &[]),
            Ev::Delay(120), cmd(0x3A, &[0x66]), cmd(0x36, &[0x48]), cmd(0x20, &[]),
        ];
        assert_eq!(&ev[..10], &head);
        let init: Vec<Ev> = INIT.iter().map(|(c, p)| cmd(*c, p)).collect();
        assert_eq!(&ev[10..21], &init[..]);
        assert_eq!(ev[21], cmd(0x13, &[]));
        assert_eq!(&ev[22..24], &window(0, 319, 0, 479)[..]);
        assert_eq!(data_len(&ev), 320 * 480 * 3);
        assert_eq!(&ev[ev.len() - 3..], &[Ev::End, cmd(0x29, &[]), Ev::Backlight(true)]);
        assert_eq!((d.width(), d.height()), (320, 480));
        let d = Ili9488Minimal::new(MockBus::default(), 1, false, true, false).unwrap();
        assert!(d.tft.bus.events.contains(&cmd(0x36, &[0x60])));
        assert!(d.tft.bus.events.contains(&cmd(0x21, &[])));
        let r = Ili9488Minimal::new(MockBus::default(), 4, true, false, true);
        assert!(matches!(r, Err(Error::InvalidArgument)));
    }

    #[test]
    fn madctl_with_and_without_mirror() {
        for (mirror_x, bgr, expect) in [
            (true, true, [0x48, 0x28, 0x88, 0xE8]),
            (false, false, [0x00, 0x60, 0xC0, 0xA0]),
            (true, false, [0x40, 0x20, 0x80, 0xE0]),
        ] {
            let mut d = Ili9488Full::new(MockBus::default(), 0, mirror_x, false, bgr).unwrap();
            let ev = drawn(&mut d, |d| (0..4).for_each(|r| d.set_rotation(r).unwrap()));
            assert_eq!(ev, expect.map(|v| cmd(0x36, &[v])));
        }
    }

    #[test]
    fn mirror_x_needs_a_centred_panel() {
        let panel = MipiTftPanel {
            width: 128,
            height: 160,
            x_offset: 2,
            y_offset: 1,
            rotation: 0,
            invert: false,
            bgr: false,
            mirror_x: true,
        };
        let r = MipiTftMinimal::new(MockBus::default(), CONFIG, panel, |_| Ok(()));
        assert!(matches!(r, Err(Error::InvalidSize)));
    }

    #[test]
    fn drawing_and_generic_operations() {
        let mut d = full();
        // Full-scale RGB565 channels become FC on the wire (6 bits, top bit replicated).
        let ev = drawn(&mut d, |d| d.fill_rect(1, 2, 2, 1, 0xF800).unwrap());
        let mut expect = window(1, 2, 2, 2);
        expect.extend([Ev::Begin(0x2C), Ev::Data([0xFC, 0, 0].repeat(2)), Ev::End]);
        assert_eq!(ev, expect);
        d.set_rotation(1).unwrap();
        let ev = drawn(&mut d, |d| d.fill_rect(479, 319, 5, 5, 0).unwrap());
        assert_eq!(&ev[..2], &window(479, 479, 319, 319)[..]);
        d.set_rotation(0).unwrap();
        assert_eq!(drawn(&mut d, |d| d.set_scroll_area(10, 30).unwrap()), [cmd(0x33, &[0, 10, 1, 184, 0, 30])]);
        assert_eq!(drawn(&mut d, |d| d.sleep().unwrap()), [Ev::Backlight(false), cmd(0x28, &[]), cmd(0x10, &[]), Ev::Delay(120)]);
        assert_eq!(drawn(&mut d, |d| d.wake().unwrap()), [cmd(0x11, &[]), Ev::Delay(120), cmd(0x29, &[]), Ev::Backlight(true)]);
        d.tft().bus.half_duplex = true;
        d.tft().bus.read_queue = vec![0x01, 0x02, 0x03];
        assert_eq!(d.read_id().unwrap(), [0x01, 0x02, 0x03]);
    }

    #[test]
    fn pixels_are_cut_in_source_units() {
        let mut d = full();
        // A 3 x 2 bitmap clipped on the left: columns 1 and 2 of each row.
        let words: [u16; 6] = [0xF800, 0x07E0, 0x001F, 0x001F, 0xF800, 0x07E0];
        let bytes: Vec<u8> = words.iter().flat_map(|w| w.to_be_bytes()).collect();
        let (red, green, blue) = ([0xFC, 0, 0], [0, 0xFC, 0], [0, 0, 0xFC]);
        let mut clipped = window(0, 1, 0, 1);
        clipped.extend([Ev::Begin(0x2C), Ev::Data([green, blue, red, green].concat()), Ev::End]);
        assert_eq!(drawn(&mut d, |d| d.blit(-1, 0, 3, 2, &bytes).unwrap()), clipped);
        assert_eq!(drawn(&mut d, |d| d.blit_u16(-1, 0, 3, 2, &words).unwrap()), clipped);
        let row = [Ev::Data([red, green, blue].concat())];
        d.begin_pixels(0, 0, 3, 1).unwrap();
        assert_eq!(drawn(&mut d, |d| d.write_pixels(&bytes[..6]).unwrap()), row);
        assert_eq!(drawn(&mut d, |d| d.write_pixels_u16(&words[..3]).unwrap()), row);
        d.end_pixels().unwrap();
    }

    #[test]
    fn ili9488_settings() {
        let mut d = full();
        let table: [u8; 15] = core::array::from_fn(|i| i as u8);
        assert_eq!(
            drawn(&mut d, |d| {
                d.set_brightness(200).unwrap();
                d.set_content_adaptive(2).unwrap();
            }),
            [cmd(0x51, &[200]), cmd(0x53, &[0x24]), cmd(0x55, &[2])]
        );
        assert_eq!(drawn(&mut d, |d| d.set_frame_rate(10, 0, 17).unwrap()), [cmd(0xB1, &[0xA0, 0x11])]);
        assert_eq!(drawn(&mut d, |d| d.set_frame_rate(15, 3, 31).unwrap()), [cmd(0xB1, &[0xF3, 0x1F])]);
        assert_eq!(drawn(&mut d, |d| d.set_dot_inversion(2).unwrap()), [cmd(0xB4, &[2])]);
        assert_eq!(drawn(&mut d, |d| d.set_power_control(31, 1, 7).unwrap()), [cmd(0xC0, &[31, 1]), cmd(0xC1, &[0x47])]);
        assert_eq!(drawn(&mut d, |d| d.set_vcom(128).unwrap()), [cmd(0xC5, &[0, 128, 0x80])]);
        let ev = drawn(&mut d, |d| d.set_gamma_table(&table, &table).unwrap());
        assert_eq!(ev, [cmd(0xE0, &table), cmd(0xE1, &table)]);
        assert!(drawn(&mut d, |d| {
            assert!(d.set_gamma_curve(1).is_err());
            assert!(d.set_content_adaptive(4).is_err());
            assert!(d.set_frame_rate(16, 0, 17).is_err() && d.set_frame_rate(10, 4, 17).is_err());
            assert!(d.set_frame_rate(10, 0, 15).is_err() && d.set_frame_rate(10, 0, 32).is_err());
            assert!(d.set_dot_inversion(3).is_err());
            assert!(d.set_power_control(0, 1, 0).is_err() && d.set_power_control(1, 32, 0).is_err());
            assert!(d.set_power_control(1, 1, 2).is_err() && d.set_power_control(1, 1, 8).is_err());
            assert!(d.set_vcom(129).is_err());
        })
        .is_empty());
    }
}
