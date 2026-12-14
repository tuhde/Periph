//! ST7789 — colour TFT controller (up to 240 x 320, 4-wire SPI).
//!
//! Built on the shared MIPI DCS base ([`mipi_dcs_tft`](super::mipi_dcs_tft)):
//! drawing goes straight to display RAM, there is no framebuffer. The driver is
//! generic over [`DisplayBus`], implemented by
//! [`DisplayConnection`](crate::connection::display::DisplayConnection); the
//! ST7789 has no BUSY pin (pass `None::<NoPin>`).
//!
//! [`St7789Minimal`] dereferences to [`MipiTftMinimal`] (`width`, `height`,
//! `fill`, `fill_rect`, `draw_pixel`, `blit`, `display_on`, `display_off`,
//! `set_backlight`). [`St7789Full`] dereferences to [`St7789Minimal`] and
//! implements [`MipiTftFullOps`], so that trait has to be in scope.
//!
//! See `specs/display/st7789.md`.

use core::ops::{Deref, DerefMut};

pub use super::mipi_dcs_tft::{
    color565, Error, MipiTftFullOps, MipiTftMinimal, BLACK, BLUE, CYAN, GREEN, MAGENTA, RED, WHITE, YELLOW,
};
use super::mipi_dcs_tft::{MipiTftConfig, MipiTftPanel};
use crate::connection::display::{DisplayBus, PixelFormat};

/// Controller RAM columns, and the default panel width.
pub const WIDTH: u16 = 240;
/// Controller RAM rows, and the default panel height.
pub const HEIGHT: u16 = 320;

const CONFIG: MipiTftConfig = MipiTftConfig {
    ram_width: WIDTH,
    ram_height: HEIGHT,
    format: PixelFormat::Rgb565,
    colmod: 0x55,
    reset_wait_ms: 120,
    swreset_wait_ms: 120,
    slpout_wait_ms: 120,
    slpin_wait_ms: 5,
};

const CMD_WRDISBV: u8 = 0x51;
const CMD_WRCTRLD: u8 = 0x53;
const CMD_WRCACE: u8 = 0x55;
const CMD_PORCTRL: u8 = 0xB2;
const CMD_GCTRL: u8 = 0xB7;
const CMD_VCOMS: u8 = 0xBB;
const CMD_VDVVRHEN: u8 = 0xC2;
const CMD_VRHS: u8 = 0xC3;
const CMD_VDVS: u8 = 0xC4;
const CMD_FRCTRL2: u8 = 0xC6;
const CMD_PWCTRL1: u8 = 0xD0;
const CMD_PVGAMCTRL: u8 = 0xE0;
const CMD_NVGAMCTRL: u8 = 0xE1;

/// ST7789 TFT controller — minimal interface.
///
/// See the [module documentation](self). `B` is the display connection
/// ([`DisplayBus`]).
pub struct St7789Minimal<B: DisplayBus> {
    tft: MipiTftMinimal<B>,
}

impl<B: DisplayBus> St7789Minimal<B> {
    /// Create the driver and run the initialisation sequence.
    ///
    /// # Arguments
    ///
    /// * `bus`      – Display connection (CS#, D/C#, RES#; optional BL; no BUSY).
    /// * `width`    – Panel columns in rotation 0 (240 for the full controller).
    /// * `height`   – Panel rows in rotation 0 (320 for the full controller).
    /// * `x_offset` – RAM column of the first visible pixel; `None` centres the panel.
    /// * `y_offset` – RAM row of the first visible pixel; `None` centres the panel
    ///   (0 for the 240 x 240 panel).
    /// * `rotation` – 0..=3, clockwise quarter turns.
    /// * `invert`   – Display inversion (`true` for the common IPS modules).
    /// * `bgr`      – Panel colour filter is blue-green-red.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidSize`] if the panel does not fit into 240 x 320,
    /// [`Error::InvalidArgument`] for a rotation above 3, [`Error::Bus`] on a
    /// bus error.
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        bus: B,
        width: u16,
        height: u16,
        x_offset: Option<u16>,
        y_offset: Option<u16>,
        rotation: u8,
        invert: bool,
        bgr: bool,
    ) -> Result<Self, Error<B::Error>> {
        let panel = MipiTftPanel {
            width,
            height,
            x_offset: x_offset.unwrap_or(WIDTH.saturating_sub(width) / 2),
            y_offset: y_offset.unwrap_or(if width == 240 && height == 240 { 0 } else { HEIGHT.saturating_sub(height) / 2 }),
            rotation,
            invert,
            bgr,
            mirror_x: false,
        };
        Ok(Self { tft: MipiTftMinimal::new(bus, CONFIG, panel, |_| Ok(()))? })
    }
}

impl<B: DisplayBus> Deref for St7789Minimal<B> {
    type Target = MipiTftMinimal<B>;
    fn deref(&self) -> &Self::Target {
        &self.tft
    }
}

impl<B: DisplayBus> DerefMut for St7789Minimal<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.tft
    }
}

/// ST7789 TFT controller — full interface.
///
/// The generic operations come from [`MipiTftFullOps`]; this type adds the
/// ST7789 brightness, frame rate, voltage and gamma settings.
pub struct St7789Full<B: DisplayBus> {
    inner: St7789Minimal<B>,
}

impl<B: DisplayBus> Deref for St7789Full<B> {
    type Target = St7789Minimal<B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<B: DisplayBus> DerefMut for St7789Full<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<B: DisplayBus> MipiTftFullOps for St7789Full<B> {
    type Bus = B;

    fn tft(&mut self) -> &mut MipiTftMinimal<B> {
        &mut self.inner.tft
    }
}

impl<B: DisplayBus> St7789Full<B> {
    /// Create the driver; same arguments and errors as [`St7789Minimal::new`].
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        bus: B,
        width: u16,
        height: u16,
        x_offset: Option<u16>,
        y_offset: Option<u16>,
        rotation: u8,
        invert: bool,
        bgr: bool,
    ) -> Result<Self, Error<B::Error>> {
        Ok(Self { inner: St7789Minimal::new(bus, width, height, x_offset, y_offset, rotation, invert, bgr)? })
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

    /// Content-adaptive brightness (`mode` 0 off, 1 user interface, 2 still
    /// picture, 3 moving image) and colour enhancement (0, 1 or 3; `None`
    /// leaves it disabled).
    pub fn set_content_adaptive(&mut self, mode: u8, enhancement: Option<u8>) -> Result<(), Error<B::Error>> {
        Self::check(mode <= 3 && matches!(enhancement, None | Some(0 | 1 | 3)))?;
        let value = mode | enhancement.map_or(0, |e| 0x80 | (e << 4));
        self.send_command(CMD_WRCACE, &[value])
    }

    /// Frame rate in normal mode: 10 MHz / ((320 + front + back) * (250 + 16 * rtn)).
    ///
    /// `rtn` is 0..=31 (0 = 119 Hz, 15 = 60 Hz, 31 = 39 Hz at the default porches).
    pub fn set_frame_rate(&mut self, rtn: u8, column_inversion: bool) -> Result<(), Error<B::Error>> {
        Self::check(rtn <= 31)?;
        self.send_command(CMD_FRCTRL2, &[if column_inversion { 0xE0 | rtn } else { rtn }])
    }

    /// Back and front porch in lines, 1..=127 each.
    pub fn set_porch(&mut self, back: u8, front: u8) -> Result<(), Error<B::Error>> {
        Self::check((1..=127).contains(&back) && (1..=127).contains(&front))?;
        self.send_command(CMD_PORCTRL, &[back, front, 0x00, 0x33, 0x33])
    }

    /// Gate high / low voltage codes, 0..=7 each.
    pub fn set_gate_voltage(&mut self, vgh: u8, vgl: u8) -> Result<(), Error<B::Error>> {
        Self::check(vgh <= 7 && vgl <= 7)?;
        self.send_command(CMD_GCTRL, &[(vgh << 4) | vgl])
    }

    /// VCOM = 0.1 V + 0.025 V * code, code 0..=63.
    pub fn set_vcom(&mut self, code: u8) -> Result<(), Error<B::Error>> {
        Self::check(code <= 63)?;
        self.send_command(CMD_VCOMS, &[code])
    }

    /// Grayscale voltage level VRH from the register, code 0..=39.
    pub fn set_vrh(&mut self, code: u8) -> Result<(), Error<B::Error>> {
        Self::check(code <= 39)?;
        self.send_command(CMD_VDVVRHEN, &[0x01, 0xFF])?;
        self.send_command(CMD_VRHS, &[code])
    }

    /// VDV = 0.025 V * (code - 32) from the register, code 0..=63.
    pub fn set_vdv(&mut self, code: u8) -> Result<(), Error<B::Error>> {
        Self::check(code <= 63)?;
        self.send_command(CMD_VDVVRHEN, &[0x01, 0xFF])?;
        self.send_command(CMD_VDVS, &[code])
    }

    /// Analog supply levels: `avdd` 0..=2, `avcl` 0..=2, `vds` 0..=3.
    pub fn set_power_control(&mut self, avdd: u8, avcl: u8, vds: u8) -> Result<(), Error<B::Error>> {
        Self::check(avdd <= 2 && avcl <= 2 && vds <= 3)?;
        self.send_command(CMD_PWCTRL1, &[0xA4, (avdd << 6) | (avcl << 4) | vds])
    }

    /// Load the positive and negative gamma curves.
    pub fn set_gamma_table(&mut self, positive: &[u8; 14], negative: &[u8; 14]) -> Result<(), Error<B::Error>> {
        self.send_command(CMD_PVGAMCTRL, positive)?;
        self.send_command(CMD_NVGAMCTRL, negative)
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

    fn full(width: u16, height: u16) -> St7789Full<MockBus> {
        St7789Full::new(MockBus::default(), width, height, None, None, 0, true, false).unwrap()
    }

    /// Events recorded while running `f`.
    fn drawn(d: &mut St7789Full<MockBus>, f: impl FnOnce(&mut St7789Full<MockBus>)) -> Vec<Ev> {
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
        let mut d = full(240, 320);
        let ev = std::mem::take(&mut d.tft().bus.events);
        let head = [
            Ev::Backlight(false), Ev::Reset, Ev::Delay(120), cmd(0x01, &[]), Ev::Delay(120), cmd(0x11, &[]),
            Ev::Delay(120), cmd(0x3A, &[0x55]), cmd(0x36, &[0x00]), cmd(0x21, &[]), cmd(0x13, &[]),
        ];
        assert_eq!(&ev[..11], &head);
        assert_eq!(&ev[11..13], &window(0, 239, 0, 319)[..]);
        assert_eq!(data_len(&ev), 240 * 320 * 2);
        assert_eq!(&ev[ev.len() - 3..], &[Ev::End, cmd(0x29, &[]), Ev::Backlight(true)]);
        assert_eq!((d.width(), d.height()), (240, 320));
        let d = St7789Minimal::new(MockBus::default(), 240, 320, None, None, 1, false, true).unwrap();
        assert!(d.tft.bus.events.contains(&cmd(0x36, &[0x68])));
        assert!(d.tft.bus.events.contains(&cmd(0x20, &[])));
    }

    #[test]
    fn offsets_for_all_rotations() {
        fn offsets(w: u16, h: u16) -> Vec<(u16, u16, u16, u16)> {
            let mut d = full(w, h);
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
        assert_eq!(offsets(135, 240), [(135, 240, 52, 40), (240, 135, 40, 53), (135, 240, 53, 40), (240, 135, 40, 52)]);
        assert_eq!(offsets(240, 240), [(240, 240, 0, 0), (240, 240, 0, 0), (240, 240, 0, 80), (240, 240, 80, 0)]);
        assert_eq!(offsets(240, 280)[0], (240, 280, 0, 20));
        assert_eq!(offsets(170, 320)[0], (170, 320, 35, 0));
        assert_eq!(offsets(172, 320)[0], (172, 320, 34, 0));
    }

    #[test]
    fn invalid_geometry_is_rejected() {
        for (w, h, x, rot) in [(241, 320, None, 0), (240, 321, None, 0), (0, 10, None, 0), (240, 320, Some(1), 0)] {
            let r = St7789Minimal::new(MockBus::default(), w, h, x, None, rot, true, false);
            assert!(matches!(r, Err(Error::InvalidSize)));
        }
        let r = St7789Minimal::new(MockBus::default(), 240, 320, None, None, 4, true, false);
        assert!(matches!(r, Err(Error::InvalidArgument)));
    }

    #[test]
    fn fill_and_clip() {
        let mut d = full(135, 240);
        let ev = drawn(&mut d, |d| d.fill_rect(1, 2, 3, 2, 0x1234).unwrap());
        let mut expect = window(53, 55, 42, 43);
        expect.extend([Ev::Begin(0x2C), Ev::Data([0x12, 0x34].repeat(6)), Ev::End]);
        assert_eq!(ev, expect);
        let ev = drawn(&mut d, |d| d.fill_rect(-5, -5, 7, 7, 0).unwrap());
        assert_eq!(&ev[..2], &window(52, 53, 40, 41)[..]);
        assert!(drawn(&mut d, |d| {
            d.fill_rect(135, 0, 5, 5, 0).unwrap();
            d.fill_rect(0, 0, 0, 5, 0).unwrap();
            d.draw_pixel(-1, 0, 1).unwrap();
            d.draw_pixel(0, 240, 1).unwrap();
        })
        .is_empty());
        assert_eq!((color565(255, 0, 0), color565(0, 255, 0), color565(0, 0, 255)), (0xF800, 0x07E0, 0x001F));
    }

    #[test]
    fn blit_wire_bytes() {
        let mut d = full(135, 240);
        let bitmap: Vec<u8> = (0..24).collect();
        let ev = drawn(&mut d, |d| d.blit(10, 20, 4, 3, &bitmap).unwrap());
        let mut expect = window(62, 65, 60, 62);
        expect.extend([Ev::Begin(0x2C), Ev::Data(bitmap.clone()), Ev::End]);
        assert_eq!(ev, expect);
        let ev = drawn(&mut d, |d| d.blit(133, -1, 4, 3, &bitmap).unwrap());
        let mut expect = window(185, 186, 40, 41);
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
        let mut d = full(135, 240);
        let ev = drawn(&mut d, |d| d.draw_line(9, 5, 0, 5, 1).unwrap());
        assert_eq!(ev.len(), 5);
        assert_eq!(&ev[..2], &window(52, 61, 45, 45)[..]);
        assert_eq!(drawn(&mut d, |d| d.draw_line(3, 0, 3, 9, 1).unwrap()).len(), 5);
        let ev = drawn(&mut d, |d| d.draw_line(0, 0, 3, 3, 1).unwrap());
        assert_eq!((ev.len(), data_len(&ev)), (20, 8));
        let ev = drawn(&mut d, |d| d.draw_line(0, 0, 5, 1, 1).unwrap());
        assert_eq!((ev.len(), data_len(&ev)), (10, 12));
        assert_eq!(data_len(&drawn(&mut d, |d| d.draw_rect(0, 0, 4, 3, 1, false).unwrap())), 20);
        assert_eq!(data_len(&drawn(&mut d, |d| d.draw_rect(0, 0, 4, 3, 1, true).unwrap())), 24);
        assert_eq!(&drawn(&mut d, |d| d.draw_hline(0, 0, 10, 0).unwrap())[..2], &window(52, 61, 40, 40)[..]);
        assert_eq!(&drawn(&mut d, |d| d.draw_vline(0, 0, 10, 0).unwrap())[..2], &window(52, 52, 40, 49)[..]);
    }

    #[test]
    fn pixel_stream() {
        let mut d = full(135, 240);
        let ev = drawn(&mut d, |d| {
            d.begin_pixels(1, 1, 2, 2).unwrap();
            d.write_pixels(&[0, 1, 0, 2]).unwrap();
            d.write_pixels_u16(&[3, 4]).unwrap();
            d.end_pixels().unwrap();
        });
        let mut expect = window(53, 54, 41, 42);
        expect.extend([Ev::Begin(0x2C), Ev::Data(vec![0, 1, 0, 2, 0, 3, 0, 4]), Ev::End]);
        assert_eq!(ev, expect);
        for (x, y, w, h) in [(-1, 0, 2, 2), (0, 0, 136, 1), (0, 239, 1, 2), (0, 0, 0, 1)] {
            assert!(matches!(d.begin_pixels(x, y, w, h), Err(Error::InvalidArgument)));
        }
    }

    #[test]
    fn scroll_and_partial() {
        let mut d = full(240, 280);
        assert_eq!(drawn(&mut d, |d| d.set_scroll_area(10, 30).unwrap()), [cmd(0x33, &[0, 30, 0, 240, 0, 50])]);
        assert_eq!(drawn(&mut d, |d| d.scroll(5).unwrap()), [cmd(0x37, &[0, 35])]);
        assert_eq!(
            drawn(&mut d, |d| {
                d.scroll(245).unwrap();
                d.scroll(-1).unwrap();
            }),
            [cmd(0x37, &[0, 35]), cmd(0x37, &[1, 13])]
        );
        assert_eq!(drawn(&mut d, |d| d.scroll_off().unwrap()), [cmd(0x13, &[]), cmd(0x37, &[0, 0])]);
        assert_eq!(drawn(&mut d, |d| d.set_partial_area(0, 99).unwrap()), [cmd(0x30, &[0, 20, 0, 119]), cmd(0x12, &[])]);
        assert_eq!(drawn(&mut d, |d| d.partial_off().unwrap()), [cmd(0x13, &[])]);
        assert!(d.set_scroll_area(200, 80).is_err());
        assert!(d.set_partial_area(0, 280).is_err() && d.set_partial_area(5, 4).is_err());
        d.set_rotation(1).unwrap();
        assert!(d.set_scroll_area(0, 0).is_err() && d.scroll(1).is_err() && d.set_partial_area(0, 1).is_err());
    }

    #[test]
    fn generic_operations() {
        let mut d = full(240, 320);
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
        assert_eq!(drawn(&mut d, |d| d.sleep().unwrap()), [Ev::Backlight(false), cmd(0x28, &[]), cmd(0x10, &[]), Ev::Delay(5)]);
        assert_eq!(drawn(&mut d, |d| d.wake().unwrap()), [cmd(0x11, &[]), Ev::Delay(120), cmd(0x29, &[]), Ev::Backlight(true)]);
        assert!(d.read_id().is_err());
        d.tft().bus.half_duplex = true;
        d.tft().bus.read_queue = vec![0x85, 0x85, 0x52];
        assert_eq!(d.read_id().unwrap(), [0x85, 0x85, 0x52]);
    }

    #[test]
    fn st7789_settings() {
        let mut d = full(240, 320);
        let table: [u8; 14] = core::array::from_fn(|i| i as u8);
        assert_eq!(
            drawn(&mut d, |d| {
                d.set_brightness(200).unwrap();
                d.set_content_adaptive(3, Some(3)).unwrap();
                d.set_content_adaptive(2, None).unwrap();
                d.set_frame_rate(31, true).unwrap();
                d.set_porch(12, 13).unwrap();
                d.set_gate_voltage(3, 5).unwrap();
                d.set_vcom(32).unwrap();
                d.set_vrh(11).unwrap();
                d.set_vdv(32).unwrap();
                d.set_power_control(2, 2, 1).unwrap();
                d.set_gamma_table(&table, &table).unwrap();
            }),
            [cmd(0x51, &[200]), cmd(0x53, &[0x24]), cmd(0x55, &[0xB3]), cmd(0x55, &[0x02]), cmd(0xC6, &[0xFF]),
             cmd(0xB2, &[12, 13, 0, 0x33, 0x33]), cmd(0xB7, &[0x35]), cmd(0xBB, &[32]), cmd(0xC2, &[1, 0xFF]),
             cmd(0xC3, &[11]), cmd(0xC2, &[1, 0xFF]), cmd(0xC4, &[32]), cmd(0xD0, &[0xA4, 0xA1]),
             cmd(0xE0, &table), cmd(0xE1, &table)]
        );
        assert!(drawn(&mut d, |d| {
            assert!(d.set_content_adaptive(4, None).is_err());
            assert!(d.set_content_adaptive(1, Some(2)).is_err());
            assert!(d.set_frame_rate(32, false).is_err());
            assert!(d.set_porch(0, 1).is_err() && d.set_porch(1, 128).is_err());
            assert!(d.set_gate_voltage(8, 0).is_err());
            assert!(d.set_vcom(64).is_err() && d.set_vrh(40).is_err() && d.set_vdv(64).is_err());
            assert!(d.set_power_control(3, 0, 0).is_err());
        })
        .is_empty());
    }
}
