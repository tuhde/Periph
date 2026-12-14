//! ST7735 — colour TFT controller (up to 132 x 162, 4-wire SPI).
//!
//! Built on the shared MIPI DCS base ([`mipi_dcs_tft`](super::mipi_dcs_tft)):
//! drawing goes straight to display RAM, there is no framebuffer. The driver is
//! generic over [`DisplayBus`], implemented by
//! [`DisplayConnection`](crate::connection::display::DisplayConnection); the
//! ST7735 has no BUSY pin (pass `None::<NoPin>`).
//!
//! [`St7735Minimal`] dereferences to [`MipiTftMinimal`] (`width`, `height`,
//! `fill`, `fill_rect`, `draw_pixel`, `blit`, `display_on`, `display_off`,
//! `set_backlight`). [`St7735Full`] dereferences to [`St7735Minimal`] and
//! implements [`MipiTftFullOps`], so that trait has to be in scope.
//!
//! See `specs/display/st7735.md`.

use core::ops::{Deref, DerefMut};

pub use super::mipi_dcs_tft::{
    color565, Error, MipiTftFullOps, MipiTftMinimal, BLACK, BLUE, CYAN, GREEN, MAGENTA, RED, WHITE, YELLOW,
};
use super::mipi_dcs_tft::{MipiTftConfig, MipiTftPanel};
use crate::connection::display::{DisplayBus, PixelFormat};

/// Panel preset of a module: size, controller RAM, offsets, colour order, inversion.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Panel {
    /// 1.8" green tab (default).
    #[default]
    Green128x160,
    /// 1.8" red tab.
    Red128x160,
    /// 1.8" black tab.
    Black128x160,
    /// 1.44" green tab.
    Green128x128,
    /// Older 0.96" module.
    Mini80x160,
    /// 0.96" IPS module.
    Mini80x160Ips,
}

struct Preset {
    size: (u16, u16),
    ram: (u16, u16),
    offset: (u16, u16),
    bgr: bool,
    invert: bool,
}

impl Panel {
    fn preset(self) -> Preset {
        let p = |size, ram, offset, bgr, invert| Preset { size, ram, offset, bgr, invert };
        match self {
            Panel::Green128x160 => p((128, 160), (132, 162), (2, 1), true, false),
            Panel::Red128x160 => p((128, 160), (128, 160), (0, 0), true, false),
            Panel::Black128x160 => p((128, 160), (128, 160), (0, 0), false, false),
            Panel::Green128x128 => p((128, 128), (132, 132), (2, 1), true, false),
            Panel::Mini80x160 => p((80, 160), (128, 160), (24, 0), false, false),
            Panel::Mini80x160Ips => p((80, 160), (132, 162), (26, 1), true, true),
        }
    }
}

// Vendor initialisation: (command, parameters).
const INIT: [(u8, &[u8]); 12] = [
    (0xB1, &[0x01, 0x2C, 0x2D]),
    (0xB2, &[0x01, 0x2C, 0x2D]),
    (0xB3, &[0x01, 0x2C, 0x2D, 0x01, 0x2C, 0x2D]),
    (0xB4, &[0x07]),
    (0xC0, &[0xA2, 0x02, 0x84]),
    (0xC1, &[0xC5]),
    (0xC2, &[0x0A, 0x00]),
    (0xC3, &[0x8A, 0x2A]),
    (0xC4, &[0x8A, 0xEE]),
    (0xC5, &[0x0E]),
    (0xE0, &[0x02, 0x1C, 0x07, 0x12, 0x37, 0x32, 0x29, 0x2D, 0x29, 0x25, 0x2B, 0x39, 0x00, 0x01, 0x03, 0x10]),
    (0xE1, &[0x03, 0x1D, 0x07, 0x06, 0x2E, 0x2C, 0x29, 0x2D, 0x2E, 0x2E, 0x37, 0x3F, 0x00, 0x00, 0x02, 0x10]),
];

const CMD_FRMCTR1: u8 = 0xB1;
const CMD_INVCTR: u8 = 0xB4;
const CMD_PWCTR1: u8 = 0xC0;
const CMD_PWCTR2: u8 = 0xC1;
const CMD_VMCTR1: u8 = 0xC5;
const CMD_GMCTRP1: u8 = 0xE0;
const CMD_GMCTRN1: u8 = 0xE1;

/// ST7735 TFT controller — minimal interface.
///
/// See the [module documentation](self). `B` is the display connection
/// ([`DisplayBus`]).
pub struct St7735Minimal<B: DisplayBus> {
    tft: MipiTftMinimal<B>,
}

impl<B: DisplayBus> St7735Minimal<B> {
    /// Create the driver and run the initialisation sequence.
    ///
    /// # Arguments
    ///
    /// * `bus`      – Display connection (CS#, D/C#, RES#; optional BL; no BUSY).
    /// * `panel`    – Panel preset.
    /// * `rotation` – 0..=3, clockwise quarter turns.
    /// * `size`     – `(width, height)` in rotation 0; `None` takes the preset's.
    /// * `x_offset` – RAM column of the first visible pixel; `None` takes the
    ///   preset's, or centres a panel of a custom size.
    /// * `y_offset` – RAM row of the first visible pixel; `None` as for `x_offset`.
    /// * `invert`   – Display inversion; `None` takes the preset's.
    /// * `bgr`      – Blue-green-red colour filter; `None` takes the preset's.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidSize`] if the panel does not fit into the controller RAM,
    /// [`Error::InvalidArgument`] for a rotation above 3, [`Error::Bus`] on a
    /// bus error.
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        bus: B,
        panel: Panel,
        rotation: u8,
        size: Option<(u16, u16)>,
        x_offset: Option<u16>,
        y_offset: Option<u16>,
        invert: Option<bool>,
        bgr: Option<bool>,
    ) -> Result<Self, Error<B::Error>> {
        let preset = panel.preset();
        let (width, height) = size.unwrap_or(preset.size);
        let preset_size = (width, height) == preset.size;
        let centred = (preset.ram.0.saturating_sub(width) / 2, preset.ram.1.saturating_sub(height) / 2);
        let default = if preset_size { preset.offset } else { centred };
        let config = MipiTftConfig {
            ram_width: preset.ram.0,
            ram_height: preset.ram.1,
            format: PixelFormat::Rgb565,
            colmod: 0x55,
            reset_wait_ms: 120,
            swreset_wait_ms: 120,
            slpout_wait_ms: 120,
            slpin_wait_ms: 120,
        };
        let geometry = MipiTftPanel {
            width,
            height,
            x_offset: x_offset.unwrap_or(default.0),
            y_offset: y_offset.unwrap_or(default.1),
            rotation,
            invert: invert.unwrap_or(preset.invert),
            bgr: bgr.unwrap_or(preset.bgr),
            mirror_x: false,
        };
        let tft = MipiTftMinimal::new(bus, config, geometry, |bus| {
            for (command, params) in INIT {
                bus.send_command(command, params)?;
            }
            Ok(())
        })?;
        Ok(Self { tft })
    }
}

impl<B: DisplayBus> Deref for St7735Minimal<B> {
    type Target = MipiTftMinimal<B>;
    fn deref(&self) -> &Self::Target {
        &self.tft
    }
}

impl<B: DisplayBus> DerefMut for St7735Minimal<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.tft
    }
}

/// ST7735 TFT controller — full interface.
///
/// The generic operations come from [`MipiTftFullOps`]; this type adds the
/// x.
pub struct St7735Full<B: DisplayBus> {
    inner: St7735Minimal<B>,
}

impl<B: DisplayBus> Deref for St7735Full<B> {
    type Target = St7735Minimal<B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<B: DisplayBus> DerefMut for St7735Full<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<B: DisplayBus> MipiTftFullOps for St7735Full<B> {
    type Bus = B;

    fn tft(&mut self) -> &mut MipiTftMinimal<B> {
        &mut self.inner.tft
    }
}

impl<B: DisplayBus> St7735Full<B> {
    /// Create the driver; same arguments and errors as [`St7735Minimal::new`].
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        bus: B,
        panel: Panel,
        rotation: u8,
        size: Option<(u16, u16)>,
        x_offset: Option<u16>,
        y_offset: Option<u16>,
        invert: Option<bool>,
        bgr: Option<bool>,
    ) -> Result<Self, Error<B::Error>> {
        Ok(Self { inner: St7735Minimal::new(bus, panel, rotation, size, x_offset, y_offset, invert, bgr)? })
    }

    fn check(ok: bool) -> Result<(), Error<B::Error>> {
        if ok {
            Ok(())
        } else {
            Err(Error::InvalidArgument)
        }
    }

    /// Frame rate in normal mode: 850 kHz / ((2 * rtna + 40) * (lines + front + back + 2)).
    ///
    /// `rtna` is 0..=15, the porches `front` and `back` are 1..=63 lines
    /// (the initialisation uses 1, 44, 45).
    pub fn set_frame_rate(&mut self, rtna: u8, front: u8, back: u8) -> Result<(), Error<B::Error>> {
        Self::check(rtna <= 15 && (1..=63).contains(&front) && (1..=63).contains(&back))?;
        self.send_command(CMD_FRMCTR1, &[rtna, front, back])
    }

    /// Column (`true`) or dot (`false`) inversion in normal, idle and partial mode.
    pub fn set_inversion_control(&mut self, normal: bool, idle: bool, partial: bool) -> Result<(), Error<B::Error>> {
        self.send_command(CMD_INVCTR, &[(u8::from(normal) << 2) | (u8::from(idle) << 1) | u8::from(partial)])
    }

    /// Analog supply and grayscale reference levels: `avdd` 0..=7
    /// (4.5 V + 0.1 V per step), `vrhp` and `vrhn` 0..=31 (GVDD / GVCL,
    /// 4.7 V - 0.05 V per step).
    pub fn set_power_control(&mut self, avdd: u8, vrhp: u8, vrhn: u8) -> Result<(), Error<B::Error>> {
        Self::check(avdd <= 7 && vrhp <= 31 && vrhn <= 31)?;
        self.send_command(CMD_PWCTR1, &[(avdd << 5) | vrhp, vrhn, 0x84])
    }

    /// Gate supply levels: `vgh25` 0..=3, `vgl` 0..=3, `vgh` 0..=2.
    pub fn set_gate_voltage(&mut self, vgh25: u8, vgl: u8, vgh: u8) -> Result<(), Error<B::Error>> {
        Self::check(vgh25 <= 3 && vgl <= 3 && vgh <= 2)?;
        self.send_command(CMD_PWCTR2, &[(vgh25 << 6) | (vgl << 2) | vgh])
    }

    /// VCOM = -(0.425 V + 0.025 V * code), code 0..=63.
    pub fn set_vcom(&mut self, code: u8) -> Result<(), Error<B::Error>> {
        Self::check(code <= 63)?;
        self.send_command(CMD_VMCTR1, &[code])
    }

    /// Load the positive and negative gamma correction curves.
    pub fn set_gamma_table(&mut self, positive: &[u8; 16], negative: &[u8; 16]) -> Result<(), Error<B::Error>> {
        self.send_command(CMD_GMCTRP1, positive)?;
        self.send_command(CMD_GMCTRN1, negative)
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

    fn full(panel: Panel) -> St7735Full<MockBus> {
        St7735Full::new(MockBus::default(), panel, 0, None, None, None, None, None).unwrap()
    }

    /// Events recorded while running `f`.
    fn drawn(d: &mut St7735Full<MockBus>, f: impl FnOnce(&mut St7735Full<MockBus>)) -> Vec<Ev> {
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
        let mut d = full(Panel::Green128x160);
        let ev = std::mem::take(&mut d.tft().bus.events);
        let head = [
            Ev::Backlight(false), Ev::Reset, Ev::Delay(120), cmd(0x01, &[]), Ev::Delay(120), cmd(0x11, &[]),
            Ev::Delay(120), cmd(0x3A, &[0x55]), cmd(0x36, &[0x08]), cmd(0x20, &[]),
        ];
        assert_eq!(&ev[..10], &head);
        for (i, (command, params)) in INIT.iter().enumerate() {
            assert_eq!(ev[10 + i], cmd(*command, params));
        }
        assert_eq!(ev[22], cmd(0x13, &[]));
        assert_eq!(&ev[23..25], &window(2, 129, 1, 160)[..]);
        assert_eq!(data_len(&ev[23..]), 128 * 160 * 2);
        assert_eq!(&ev[ev.len() - 3..], &[Ev::End, cmd(0x29, &[]), Ev::Backlight(true)]);
        assert_eq!((d.width(), d.height()), (128, 160));
        let d = St7735Minimal::new(MockBus::default(), Panel::Green128x160, 1, None, None, None, Some(true), Some(false))
            .unwrap();
        assert!(d.tft.bus.events.contains(&cmd(0x36, &[0x60])));
        assert!(d.tft.bus.events.contains(&cmd(0x21, &[])));
    }

    #[test]
    fn presets_and_offsets() {
        fn offsets(panel: Panel, size: Option<(u16, u16)>, x: Option<u16>, y: Option<u16>) -> Vec<(u16, u16, u16, u16)> {
            let mut d = St7735Full::new(MockBus::default(), panel, 0, size, x, y, None, None).unwrap();
            (0..4)
                .map(|r| {
                    d.set_rotation(r).unwrap();
                    let ev = drawn(&mut d, |d| d.draw_pixel(0, 0, 0).unwrap());
                    let first = |e: &Ev| match e {
                        Ev::Cmd(_, p) => u16::from_be_bytes([p[0], p[1]]),
                        _ => unreachable!(),
                    };
                    (d.width(), d.height(), first(&ev[0]), first(&ev[1]))
                })
                .collect()
        }
        let of = |panel| offsets(panel, None, None, None);
        assert_eq!(of(Panel::Green128x160), [(128, 160, 2, 1), (160, 128, 1, 2), (128, 160, 2, 1), (160, 128, 1, 2)]);
        assert_eq!(of(Panel::Red128x160)[0], (128, 160, 0, 0));
        assert_eq!(of(Panel::Black128x160)[2], (128, 160, 0, 0));
        assert_eq!(of(Panel::Green128x128), [(128, 128, 2, 1), (128, 128, 1, 2), (128, 128, 2, 3), (128, 128, 3, 2)]);
        assert_eq!(of(Panel::Mini80x160)[0], (80, 160, 24, 0));
        assert_eq!(of(Panel::Mini80x160Ips), [(80, 160, 26, 1), (160, 80, 1, 26), (80, 160, 26, 1), (160, 80, 1, 26)]);
        assert_eq!(offsets(Panel::Green128x160, Some((100, 100)), None, None)[0], (100, 100, 16, 31));
        assert_eq!(offsets(Panel::Green128x160, None, Some(0), Some(0))[2], (128, 160, 4, 2));
        for (panel, madctl, inversion) in [(Panel::Red128x160, 0x08, 0x20), (Panel::Black128x160, 0x00, 0x20),
                                          (Panel::Mini80x160Ips, 0x08, 0x21), (Panel::Mini80x160, 0x00, 0x20)] {
            let d = full(panel);
            assert!(d.inner.tft.bus.events.contains(&cmd(0x36, &[madctl])));
            assert!(d.inner.tft.bus.events.contains(&cmd(inversion, &[])));
        }
    }

    #[test]
    fn invalid_geometry_is_rejected() {
        for (size, x, rot) in [(Some((133, 160)), None, 0), (Some((128, 163)), None, 0), (Some((0, 10)), None, 0),
                               (None, Some(5), 0)] {
            let r = St7735Minimal::new(MockBus::default(), Panel::Green128x160, rot, size, x, None, None, None);
            assert!(matches!(r, Err(Error::InvalidSize)));
        }
        let r = St7735Minimal::new(MockBus::default(), Panel::Green128x160, 4, None, None, None, None, None);
        assert!(matches!(r, Err(Error::InvalidArgument)));
    }

    #[test]
    fn fill_and_clip() {
        let mut d = full(Panel::Mini80x160Ips);
        let ev = drawn(&mut d, |d| d.fill_rect(1, 2, 3, 2, 0x1234).unwrap());
        let mut expect = window(27, 29, 3, 4);
        expect.extend([Ev::Begin(0x2C), Ev::Data([0x12, 0x34].repeat(6)), Ev::End]);
        assert_eq!(ev, expect);
        let ev = drawn(&mut d, |d| d.fill_rect(-5, -5, 7, 7, 0).unwrap());
        assert_eq!(&ev[..2], &window(26, 27, 1, 2)[..]);
        assert!(drawn(&mut d, |d| {
            d.fill_rect(80, 0, 5, 5, 0).unwrap();
            d.fill_rect(0, 0, 0, 5, 0).unwrap();
            d.draw_pixel(-1, 0, 1).unwrap();
            d.draw_pixel(0, 160, 1).unwrap();
        })
        .is_empty());
        assert_eq!((color565(255, 0, 0), color565(0, 255, 0), color565(0, 0, 255)), (0xF800, 0x07E0, 0x001F));
    }

    #[test]
    fn blit_wire_bytes() {
        let mut d = full(Panel::Mini80x160Ips);
        let bitmap: Vec<u8> = (0..24).collect();
        let ev = drawn(&mut d, |d| d.blit(10, 20, 4, 3, &bitmap).unwrap());
        let mut expect = window(36, 39, 21, 23);
        expect.extend([Ev::Begin(0x2C), Ev::Data(bitmap.clone()), Ev::End]);
        assert_eq!(ev, expect);
        let ev = drawn(&mut d, |d| d.blit(78, -1, 4, 3, &bitmap).unwrap());
        let mut expect = window(104, 105, 1, 2);
        expect.extend([Ev::Begin(0x2C), Ev::Data(vec![8, 9, 10, 11, 16, 17, 18, 19]), Ev::End]);
        assert_eq!(ev, expect);
        let ev = drawn(&mut d, |d| d.blit_u16(0, 0, 2, 2, &[0x0102, 0x0304, 0x0506, 0x0708]).unwrap());
        assert!(ev.contains(&Ev::Data((1..=8).collect())));
        assert!(drawn(&mut d, |d| {
            assert!(matches!(d.blit(0, 0, 4, 3, &bitmap[..22]), Err(Error::InvalidArgument)));
            d.blit(200, 0, 4, 3, &bitmap).unwrap();
        })
        .is_empty());
    }

    #[test]
    fn lines_and_rectangles() {
        let mut d = full(Panel::Mini80x160Ips);
        let ev = drawn(&mut d, |d| d.draw_line(9, 5, 0, 5, 1).unwrap());
        assert_eq!(ev.len(), 5);
        assert_eq!(&ev[..2], &window(26, 35, 6, 6)[..]);
        assert_eq!(drawn(&mut d, |d| d.draw_line(3, 0, 3, 9, 1).unwrap()).len(), 5);
        let ev = drawn(&mut d, |d| d.draw_line(0, 0, 3, 3, 1).unwrap());
        assert_eq!((ev.len(), data_len(&ev)), (20, 8));
        let ev = drawn(&mut d, |d| d.draw_line(0, 0, 5, 1, 1).unwrap());
        assert_eq!((ev.len(), data_len(&ev)), (10, 12));
        assert_eq!(data_len(&drawn(&mut d, |d| d.draw_rect(0, 0, 4, 3, 1, false).unwrap())), 20);
        assert_eq!(data_len(&drawn(&mut d, |d| d.draw_rect(0, 0, 4, 3, 1, true).unwrap())), 24);
        assert_eq!(&drawn(&mut d, |d| d.draw_hline(0, 0, 10, 0).unwrap())[..2], &window(26, 35, 1, 1)[..]);
        assert_eq!(&drawn(&mut d, |d| d.draw_vline(0, 0, 10, 0).unwrap())[..2], &window(26, 26, 1, 10)[..]);
    }

    #[test]
    fn pixel_stream() {
        let mut d = full(Panel::Mini80x160Ips);
        let ev = drawn(&mut d, |d| {
            d.begin_pixels(1, 1, 2, 2).unwrap();
            d.write_pixels(&[0, 1, 0, 2]).unwrap();
            d.write_pixels_u16(&[3, 4]).unwrap();
            d.end_pixels().unwrap();
        });
        let mut expect = window(27, 28, 2, 3);
        expect.extend([Ev::Begin(0x2C), Ev::Data(vec![0, 1, 0, 2, 0, 3, 0, 4]), Ev::End]);
        assert_eq!(ev, expect);
        for (x, y, w, h) in [(-1, 0, 2, 2), (0, 0, 81, 1), (0, 159, 1, 2), (0, 0, 0, 1)] {
            assert!(matches!(d.begin_pixels(x, y, w, h), Err(Error::InvalidArgument)));
        }
    }

    #[test]
    fn scroll_and_partial() {
        let mut d = full(Panel::Green128x160);
        assert_eq!(drawn(&mut d, |d| d.set_scroll_area(10, 30).unwrap()), [cmd(0x33, &[0, 11, 0, 120, 0, 31])]);
        assert_eq!(drawn(&mut d, |d| d.scroll(5).unwrap()), [cmd(0x37, &[0, 16])]);
        assert_eq!(
            drawn(&mut d, |d| {
                d.scroll(125).unwrap();
                d.scroll(-1).unwrap();
            }),
            [cmd(0x37, &[0, 16]), cmd(0x37, &[0, 130])]
        );
        assert_eq!(drawn(&mut d, |d| d.scroll_off().unwrap()), [cmd(0x13, &[]), cmd(0x37, &[0, 0])]);
        assert_eq!(drawn(&mut d, |d| d.set_partial_area(0, 99).unwrap()), [cmd(0x30, &[0, 1, 0, 100]), cmd(0x12, &[])]);
        assert_eq!(drawn(&mut d, |d| d.partial_off().unwrap()), [cmd(0x13, &[])]);
        assert!(d.set_scroll_area(100, 60).is_err());
        assert!(d.set_partial_area(0, 160).is_err() && d.set_partial_area(5, 4).is_err());
        d.set_rotation(1).unwrap();
        assert!(d.set_scroll_area(0, 0).is_err() && d.scroll(1).is_err() && d.set_partial_area(0, 1).is_err());
    }

    #[test]
    fn generic_operations() {
        let mut d = full(Panel::Black128x160);
        assert_eq!(drawn(&mut d, |d| d.set_rotation(2).unwrap()), [cmd(0x36, &[0xC0])]);
        assert_eq!(drawn(&mut d, |d| d.set_color_order(true).unwrap()), [cmd(0x36, &[0xC8])]);
        assert_eq!(drawn(&mut d, |d| d.set_rotation(3).unwrap()), [cmd(0x36, &[0xA8])]);
        assert!(d.set_rotation(4).is_err());
        assert_eq!(
            drawn(&mut d, |d| {
                d.set_inversion(false).unwrap();
                d.set_idle(true).unwrap();
                d.set_idle(false).unwrap();
                d.set_tearing(true, true).unwrap();
                d.set_tearing(false, false).unwrap();
                d.set_gamma_curve(4).unwrap();
                d.display_off().unwrap();
                d.display_on().unwrap();
                d.send_command(0xAB, &[1, 2]).unwrap();
            }),
            [cmd(0x20, &[]), cmd(0x39, &[]), cmd(0x38, &[]), cmd(0x35, &[1]), cmd(0x34, &[]), cmd(0x26, &[8]),
             cmd(0x28, &[]), cmd(0x29, &[]), cmd(0xAB, &[1, 2])]
        );
        assert!(d.set_gamma_curve(0).is_err() && d.set_gamma_curve(5).is_err());
        assert_eq!(drawn(&mut d, |d| d.sleep().unwrap()), [Ev::Backlight(false), cmd(0x28, &[]), cmd(0x10, &[]), Ev::Delay(120)]);
        assert_eq!(drawn(&mut d, |d| d.wake().unwrap()), [cmd(0x11, &[]), Ev::Delay(120), cmd(0x29, &[]), Ev::Backlight(true)]);
        assert!(d.read_id().is_err());
        d.tft().bus.half_duplex = true;
        d.tft().bus.read_queue = vec![0x7C, 0x89, 0xF0];
        assert_eq!(d.read_id().unwrap(), [0x7C, 0x89, 0xF0]);
    }

    #[test]
    fn st7735_settings() {
        let mut d = full(Panel::Green128x160);
        let table: [u8; 16] = core::array::from_fn(|i| i as u8);
        assert_eq!(
            drawn(&mut d, |d| {
                d.set_frame_rate(1, 44, 45).unwrap();
                d.set_inversion_control(true, true, true).unwrap();
                d.set_inversion_control(false, true, false).unwrap();
                d.set_power_control(5, 2, 2).unwrap();
                d.set_gate_voltage(3, 1, 1).unwrap();
                d.set_vcom(14).unwrap();
                d.set_gamma_table(&table, &table).unwrap();
            }),
            [cmd(0xB1, &[1, 44, 45]), cmd(0xB4, &[7]), cmd(0xB4, &[2]), cmd(0xC0, &[0xA2, 0x02, 0x84]),
             cmd(0xC1, &[0xC5]), cmd(0xC5, &[14]), cmd(0xE0, &table), cmd(0xE1, &table)]
        );
        assert!(drawn(&mut d, |d| {
            assert!(d.set_frame_rate(16, 1, 1).is_err());
            assert!(d.set_frame_rate(1, 0, 1).is_err() && d.set_frame_rate(1, 1, 64).is_err());
            assert!(d.set_power_control(8, 0, 0).is_err() && d.set_power_control(0, 32, 0).is_err());
            assert!(d.set_gate_voltage(0, 0, 3).is_err() && d.set_gate_voltage(0, 4, 0).is_err());
            assert!(d.set_vcom(64).is_err());
        })
        .is_empty());
    }
}
