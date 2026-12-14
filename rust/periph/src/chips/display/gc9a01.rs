//! GC9A01 — colour TFT controller (240 x 240 round panel, 4-wire SPI).
//!
//! Built on the shared MIPI DCS base ([`mipi_dcs_tft`](super::mipi_dcs_tft)):
//! drawing goes straight to display RAM, there is no framebuffer. The driver is
//! generic over [`DisplayBus`], implemented by
//! [`DisplayConnection`](crate::connection::display::DisplayConnection); the
//! GC9A01 has no BUSY pin (pass `None::<NoPin>`).
//!
//! [`Gc9a01Minimal`] dereferences to [`MipiTftMinimal`] (`width`, `height`,
//! `fill`, `fill_rect`, `draw_pixel`, `blit`, `display_on`, `display_off`,
//! `set_backlight`). [`Gc9a01Full`] dereferences to [`Gc9a01Minimal`] and
//! implements [`MipiTftFullOps`], so that trait has to be in scope.
//!
//! See `specs/display/gc9a01.md`.

use core::ops::{Deref, DerefMut};

pub use super::mipi_dcs_tft::{
    color565, Error, MipiTftFullOps, MipiTftMinimal, BLACK, BLUE, CYAN, GREEN, MAGENTA, RED, WHITE, YELLOW,
};
use super::mipi_dcs_tft::{MipiTftConfig, MipiTftPanel};
use crate::connection::display::{DisplayBus, PixelFormat};

/// Panel columns in rotation 0.
pub const WIDTH: u16 = 240;
/// Panel rows in rotation 0.
pub const HEIGHT: u16 = 240;

const CONFIG: MipiTftConfig = MipiTftConfig {
    ram_width: WIDTH,
    ram_height: HEIGHT,
    format: PixelFormat::Rgb565,
    colmod: 0x55,
    reset_wait_ms: 120,
    swreset_wait_ms: 150,
    slpout_wait_ms: 120,
    slpin_wait_ms: 120, // SLPOUT may not follow SLPIN sooner
};

/// Inter-register enable, power, timing and gamma values sent at initialisation,
/// in this order. Most registers are undocumented (from Adafruit_GC9A01A).
const INIT: [(u8, &[u8]); 43] = [
    (0xEF, &[]),
    (0xEB, &[0x14]),
    (0xFE, &[]),
    (0xEF, &[]),
    (0xEB, &[0x14]),
    (0x84, &[0x40]),
    (0x85, &[0xFF]),
    (0x86, &[0xFF]),
    (0x87, &[0xFF]),
    (0x88, &[0x0A]),
    (0x89, &[0x21]),
    (0x8A, &[0x00]),
    (0x8B, &[0x80]),
    (0x8C, &[0x01]),
    (0x8D, &[0x01]),
    (0x8E, &[0xFF]),
    (0x8F, &[0xFF]),
    (0xB6, &[0x00, 0x00]),
    (0x90, &[0x08, 0x08, 0x08, 0x08]),
    (0xBD, &[0x06]),
    (0xBC, &[0x00]),
    (0xFF, &[0x60, 0x01, 0x04]),
    (0xC3, &[0x13]),
    (0xC4, &[0x13]),
    (0xC9, &[0x22]),
    (0xBE, &[0x11]),
    (0xE1, &[0x10, 0x0E]),
    (0xDF, &[0x21, 0x0C, 0x02]),
    (0xF0, &[0x45, 0x09, 0x08, 0x08, 0x26, 0x2A]),
    (0xF1, &[0x43, 0x70, 0x72, 0x36, 0x37, 0x6F]),
    (0xF2, &[0x45, 0x09, 0x08, 0x08, 0x26, 0x2A]),
    (0xF3, &[0x43, 0x70, 0x72, 0x36, 0x37, 0x6F]),
    (0xED, &[0x1B, 0x0B]),
    (0xAE, &[0x77]),
    (0xCD, &[0x63]),
    (0xE8, &[0x34]),
    (0x62, &[0x18, 0x0D, 0x71, 0xED, 0x70, 0x70, 0x18, 0x0F, 0x71, 0xEF, 0x70, 0x70]),
    (0x63, &[0x18, 0x11, 0x71, 0xF1, 0x70, 0x70, 0x18, 0x13, 0x71, 0xF3, 0x70, 0x70]),
    (0x64, &[0x28, 0x29, 0xF1, 0x01, 0xF1, 0x00, 0x07]),
    (0x66, &[0x3C, 0x00, 0xCD, 0x67, 0x45, 0x45, 0x10, 0x00, 0x00, 0x00]),
    (0x67, &[0x00, 0x3C, 0x00, 0x00, 0x00, 0x01, 0x54, 0x10, 0x32, 0x98]),
    (0x74, &[0x10, 0x85, 0x80, 0x00, 0x00, 0x4E, 0x00]),
    (0x98, &[0x3E, 0x07]),
];

const CMD_WRDISBV: u8 = 0x51;
const CMD_WRCTRLD: u8 = 0x53;
const CMD_PWCTR2: u8 = 0xC3;
const CMD_PWCTR3: u8 = 0xC4;
const CMD_PWCTR4: u8 = 0xC9;
const CMD_INVCTR: u8 = 0xE8;
const CMD_GAMMA1: u8 = 0xF0;
const CMD_GAMMA2: u8 = 0xF1;
const CMD_GAMMA3: u8 = 0xF2;
const CMD_GAMMA4: u8 = 0xF3;

/// GC9A01 TFT controller — minimal interface.
///
/// See the [module documentation](self). `B` is the display connection
/// ([`DisplayBus`]).
pub struct Gc9a01Minimal<B: DisplayBus> {
    tft: MipiTftMinimal<B>,
}

impl<B: DisplayBus> Gc9a01Minimal<B> {
    /// Create the driver and run the initialisation sequence.
    ///
    /// # Arguments
    ///
    /// * `bus`      – Display connection (CS#, D/C#, RES#; optional BL; no BUSY).
    /// * `rotation` – 0..=3, clockwise quarter turns.
    /// * `mirror_x` – Flip the column direction (`true` for the common modules).
    /// * `invert`   – Display inversion (`true`, IPS panel).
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

impl<B: DisplayBus> Deref for Gc9a01Minimal<B> {
    type Target = MipiTftMinimal<B>;
    fn deref(&self) -> &Self::Target {
        &self.tft
    }
}

impl<B: DisplayBus> DerefMut for Gc9a01Minimal<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.tft
    }
}

/// GC9A01 TFT controller — full interface.
///
/// The generic operations come from [`MipiTftFullOps`]; this type adds the
/// GC9A01 brightness, dot inversion, voltage and gamma settings.
/// `set_gamma_curve` is not supported and returns [`Error::InvalidArgument`].
pub struct Gc9a01Full<B: DisplayBus> {
    inner: Gc9a01Minimal<B>,
}

impl<B: DisplayBus> Deref for Gc9a01Full<B> {
    type Target = Gc9a01Minimal<B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<B: DisplayBus> DerefMut for Gc9a01Full<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<B: DisplayBus> MipiTftFullOps for Gc9a01Full<B> {
    type Bus = B;

    fn tft(&mut self) -> &mut MipiTftMinimal<B> {
        &mut self.inner.tft
    }

    /// Not supported: the GC9A01 has no predefined gamma curves.
    fn set_gamma_curve(&mut self, _curve: u8) -> Result<(), Error<B::Error>> {
        Err(Error::InvalidArgument)
    }
}

impl<B: DisplayBus> Gc9a01Full<B> {
    /// Create the driver; same arguments and errors as [`Gc9a01Minimal::new`].
    pub fn new(bus: B, rotation: u8, mirror_x: bool, invert: bool, bgr: bool) -> Result<Self, Error<B::Error>> {
        Ok(Self { inner: Gc9a01Minimal::new(bus, rotation, mirror_x, invert, bgr)? })
    }

    fn check(ok: bool) -> Result<(), Error<B::Error>> {
        if ok {
            Ok(())
        } else {
            Err(Error::InvalidArgument)
        }
    }

    /// Display brightness 0..=255 on the LEDPWM pin, with brightness control enabled.
    ///
    /// Only visible if the module drives its backlight from LEDPWM.
    pub fn set_brightness(&mut self, value: u8) -> Result<(), Error<B::Error>> {
        self.send_command(CMD_WRDISBV, &[value])?;
        self.send_command(CMD_WRCTRLD, &[0x24])
    }

    /// Panel drive inversion: `dots` 0 column inversion, or 1, 2, 4 or 8 dot
    /// inversion.
    ///
    /// This is the drive scheme, not the picture inversion of `set_inversion`.
    pub fn set_dot_inversion(&mut self, dots: u8) -> Result<(), Error<B::Error>> {
        let dinv: u8 = match dots {
            0 => 0,
            1 => 1,
            2 => 2,
            4 => 3,
            8 => 4,
            _ => return Err(Error::InvalidArgument),
        };
        self.send_command(CMD_INVCTR, &[(dinv << 4) | 0x04])
    }

    /// Grayscale reference voltages: `vreg1a` and `vreg1b` 0..=127, `vrh` 0..=63.
    pub fn set_power_control(&mut self, vreg1a: u8, vreg1b: u8, vrh: u8) -> Result<(), Error<B::Error>> {
        Self::check(vreg1a <= 127 && vreg1b <= 127 && vrh <= 63)?;
        self.send_command(CMD_PWCTR2, &[vreg1a])?;
        self.send_command(CMD_PWCTR3, &[vreg1b])?;
        self.send_command(CMD_PWCTR4, &[vrh])
    }

    /// Load the positive (SET_GAMMA3 and 4) and negative (SET_GAMMA1 and 2) gamma
    /// curves.
    pub fn set_gamma_table(&mut self, positive: &[u8; 12], negative: &[u8; 12]) -> Result<(), Error<B::Error>> {
        self.send_command(CMD_GAMMA3, &positive[..6])?;
        self.send_command(CMD_GAMMA4, &positive[6..])?;
        self.send_command(CMD_GAMMA1, &negative[..6])?;
        self.send_command(CMD_GAMMA2, &negative[6..])
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::connection::display::DisplayError;

    #[derive(Debug, PartialEq)]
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

    fn full() -> Gc9a01Full<MockBus> {
        Gc9a01Full::new(MockBus::default(), 0, true, true, true).unwrap()
    }

    /// Events recorded while running `f`.
    fn drawn(d: &mut Gc9a01Full<MockBus>, f: impl FnOnce(&mut Gc9a01Full<MockBus>)) -> Vec<Ev> {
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
            Ev::Backlight(false), Ev::Reset, Ev::Delay(120), cmd(0x01, &[]), Ev::Delay(150), cmd(0x11, &[]),
            Ev::Delay(120), cmd(0x3A, &[0x55]), cmd(0x36, &[0x48]), cmd(0x21, &[]),
        ];
        assert_eq!(&ev[..10], &head);
        for (i, (c, p)) in INIT.iter().enumerate() {
            assert_eq!(ev[10 + i], cmd(*c, p));
        }
        assert_eq!(ev[53], cmd(0x13, &[]));
        assert_eq!(&ev[54..56], &window(0, 239, 0, 239)[..]);
        assert_eq!(data_len(&ev), 240 * 240 * 2);
        assert_eq!(&ev[ev.len() - 3..], &[Ev::End, cmd(0x29, &[]), Ev::Backlight(true)]);
        assert_eq!((d.width(), d.height()), (240, 240));
        let d = Gc9a01Minimal::new(MockBus::default(), 1, false, false, false).unwrap();
        assert!(d.tft.bus.events.contains(&cmd(0x36, &[0x60])));
        assert!(d.tft.bus.events.contains(&cmd(0x20, &[])));
        let r = Gc9a01Minimal::new(MockBus::default(), 4, true, false, true);
        assert!(matches!(r, Err(Error::InvalidArgument)));
    }

    #[test]
    fn madctl_with_and_without_mirror() {
        for (mirror_x, bgr, expect) in [
            (true, true, [0x48, 0x28, 0x88, 0xE8]),
            (false, false, [0x00, 0x60, 0xC0, 0xA0]),
            (true, false, [0x40, 0x20, 0x80, 0xE0]),
        ] {
            let mut d = Gc9a01Full::new(MockBus::default(), 0, mirror_x, false, bgr).unwrap();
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
        let ev = drawn(&mut d, |d| d.fill_rect(1, 2, 3, 2, 0x1234).unwrap());
        let mut expect = window(1, 3, 2, 3);
        expect.extend([Ev::Begin(0x2C), Ev::Data([0x12, 0x34].repeat(6)), Ev::End]);
        assert_eq!(ev, expect);
        d.set_rotation(1).unwrap();
        let ev = drawn(&mut d, |d| d.fill_rect(239, 239, 5, 5, 0).unwrap());
        assert_eq!(&ev[..2], &window(239, 239, 239, 239)[..]);
        d.set_rotation(0).unwrap();
        assert_eq!(drawn(&mut d, |d| d.set_scroll_area(10, 30).unwrap()), [cmd(0x33, &[0, 10, 0, 200, 0, 30])]);
        assert_eq!(drawn(&mut d, |d| d.sleep().unwrap()), [Ev::Backlight(false), cmd(0x28, &[]), cmd(0x10, &[]), Ev::Delay(120)]);
        assert_eq!(drawn(&mut d, |d| d.wake().unwrap()), [cmd(0x11, &[]), Ev::Delay(120), cmd(0x29, &[]), Ev::Backlight(true)]);
        d.tft().bus.half_duplex = true;
        d.tft().bus.read_queue = vec![0x00, 0x9A, 0x01];
        assert_eq!(d.read_id().unwrap(), [0x00, 0x9A, 0x01]);
    }

    #[test]
    fn gc9a01_settings() {
        let mut d = full();
        let pos: [u8; 12] = core::array::from_fn(|i| i as u8);
        let neg: [u8; 12] = core::array::from_fn(|i| 20 + i as u8);
        assert_eq!(
            drawn(&mut d, |d| {
                d.set_brightness(200).unwrap();
                for dots in [0, 1, 2, 4, 8] {
                    d.set_dot_inversion(dots).unwrap();
                }
                d.set_power_control(19, 18, 34).unwrap();
                d.set_gamma_table(&pos, &neg).unwrap();
            }),
            [cmd(0x51, &[200]), cmd(0x53, &[0x24]), cmd(0xE8, &[0x04]), cmd(0xE8, &[0x14]), cmd(0xE8, &[0x24]),
             cmd(0xE8, &[0x34]), cmd(0xE8, &[0x44]), cmd(0xC3, &[19]), cmd(0xC4, &[18]), cmd(0xC9, &[34]),
             cmd(0xF2, &pos[..6]), cmd(0xF3, &pos[6..]), cmd(0xF0, &neg[..6]), cmd(0xF1, &neg[6..])]
        );
        assert!(drawn(&mut d, |d| {
            assert!(d.set_gamma_curve(1).is_err());
            assert!(d.set_dot_inversion(3).is_err());
            assert!(d.set_power_control(128, 0, 0).is_err() && d.set_power_control(0, 128, 0).is_err());
            assert!(d.set_power_control(0, 0, 64).is_err());
        })
        .is_empty());
    }
}
