//! ILI9341 — colour TFT controller (240 x 320, 4-wire SPI).
//!
//! Built on the shared MIPI DCS base ([`mipi_dcs_tft`](super::mipi_dcs_tft)):
//! drawing goes straight to display RAM, there is no framebuffer. The driver is
//! generic over [`DisplayBus`], implemented by
//! [`DisplayConnection`](crate::connection::display::DisplayConnection); the
//! ILI9341 has no BUSY pin (pass `None::<NoPin>`).
//!
//! [`Ili9341Minimal`] dereferences to [`MipiTftMinimal`] (`width`, `height`,
//! `fill`, `fill_rect`, `draw_pixel`, `blit`, `display_on`, `display_off`,
//! `set_backlight`). [`Ili9341Full`] dereferences to [`Ili9341Minimal`] and
//! implements [`MipiTftFullOps`], so that trait has to be in scope.
//!
//! See `specs/display/ili9341.md`.

use core::ops::{Deref, DerefMut};

pub use super::mipi_dcs_tft::{
    color565, Error, MipiTftFullOps, MipiTftMinimal, BLACK, BLUE, CYAN, GREEN, MAGENTA, RED, WHITE, YELLOW,
};
use super::mipi_dcs_tft::{MipiTftConfig, MipiTftPanel};
use crate::connection::display::{DisplayBus, PixelFormat};

/// Panel columns in rotation 0.
pub const WIDTH: u16 = 240;
/// Panel rows in rotation 0.
pub const HEIGHT: u16 = 320;

const CONFIG: MipiTftConfig = MipiTftConfig {
    ram_width: WIDTH,
    ram_height: HEIGHT,
    format: PixelFormat::Rgb565,
    colmod: 0x55,
    reset_wait_ms: 120,
    swreset_wait_ms: 120,
    slpout_wait_ms: 120,
    slpin_wait_ms: 120, // SLPOUT may not follow SLPIN sooner
};

/// Power, timing, pump and gamma values sent at initialisation, in this order.
const INIT: [(u8, &[u8]); 16] = [
    (0xCF, &[0x00, 0xC1, 0x30]),                   // power control B
    (0xED, &[0x64, 0x03, 0x12, 0x81]),             // power-on sequence
    (0xE8, &[0x85, 0x00, 0x78]),                   // driver timing A
    (0xCB, &[0x39, 0x2C, 0x00, 0x34, 0x02]),       // power control A
    (0xF7, &[0x20]),                               // pump ratio
    (0xEA, &[0x00, 0x00]),                         // driver timing B
    (0xC0, &[0x23]),                               // PWCTR1
    (0xC1, &[0x10]),                               // PWCTR2
    (0xC5, &[0x3E, 0x28]),                         // VMCTR1
    (0xC7, &[0x86]),                               // VMCTR2
    (0xB1, &[0x00, 0x18]),                         // FRMCTR1
    (0xB6, &[0x08, 0x82, 0x27]),                   // DFUNCTR
    (0xF2, &[0x00]),                               // 3GAMMA off
    (0x26, &[0x01]),                               // GAMSET
    (0xE0, &[0x0F, 0x31, 0x2B, 0x0C, 0x0E, 0x08, 0x4E, 0xF1, 0x37, 0x07, 0x10, 0x03, 0x0E, 0x09, 0x00]), // PGAMCTRL
    (0xE1, &[0x00, 0x0E, 0x14, 0x03, 0x11, 0x07, 0x31, 0xC1, 0x48, 0x08, 0x0F, 0x0C, 0x31, 0x36, 0x0F]), // NGAMCTRL
];

const CMD_WRDISBV: u8 = 0x51;
const CMD_WRCTRLD: u8 = 0x53;
const CMD_WRCABC: u8 = 0x55;
const CMD_FRMCTR1: u8 = 0xB1;
const CMD_INVTR: u8 = 0xB4;
const CMD_PWCTR1: u8 = 0xC0;
const CMD_PWCTR2: u8 = 0xC1;
const CMD_VMCTR1: u8 = 0xC5;
const CMD_VMCTR2: u8 = 0xC7;
const CMD_PGAMCTRL: u8 = 0xE0;
const CMD_NGAMCTRL: u8 = 0xE1;

/// ILI9341 TFT controller — minimal interface.
///
/// See the [module documentation](self). `B` is the display connection
/// ([`DisplayBus`]).
pub struct Ili9341Minimal<B: DisplayBus> {
    tft: MipiTftMinimal<B>,
}

impl<B: DisplayBus> Ili9341Minimal<B> {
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

impl<B: DisplayBus> Deref for Ili9341Minimal<B> {
    type Target = MipiTftMinimal<B>;
    fn deref(&self) -> &Self::Target {
        &self.tft
    }
}

impl<B: DisplayBus> DerefMut for Ili9341Minimal<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.tft
    }
}

/// ILI9341 TFT controller — full interface.
///
/// The generic operations come from [`MipiTftFullOps`]; this type adds the
/// ILI9341 brightness, frame rate, inversion control, voltage and gamma
/// settings.
pub struct Ili9341Full<B: DisplayBus> {
    inner: Ili9341Minimal<B>,
}

impl<B: DisplayBus> Deref for Ili9341Full<B> {
    type Target = Ili9341Minimal<B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<B: DisplayBus> DerefMut for Ili9341Full<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<B: DisplayBus> MipiTftFullOps for Ili9341Full<B> {
    type Bus = B;

    fn tft(&mut self) -> &mut MipiTftMinimal<B> {
        &mut self.inner.tft
    }
}

impl<B: DisplayBus> Ili9341Full<B> {
    /// Create the driver; same arguments and errors as [`Ili9341Minimal::new`].
    pub fn new(bus: B, rotation: u8, mirror_x: bool, invert: bool, bgr: bool) -> Result<Self, Error<B::Error>> {
        Ok(Self { inner: Ili9341Minimal::new(bus, rotation, mirror_x, invert, bgr)? })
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

    /// Content-adaptive brightness: `mode` 0 off, 1 user interface, 2 still
    /// picture, 3 moving image.
    pub fn set_content_adaptive(&mut self, mode: u8) -> Result<(), Error<B::Error>> {
        Self::check(mode <= 3)?;
        self.send_command(CMD_WRCABC, &[mode])
    }

    /// Frame rate in normal mode: 615 kHz / (rtna * 2^diva * 324), with `rtna`
    /// 16..=31 clocks per line and `diva` 0..=3.
    pub fn set_frame_rate(&mut self, rtna: u8, diva: u8) -> Result<(), Error<B::Error>> {
        Self::check((16..=31).contains(&rtna) && diva <= 3)?;
        self.send_command(CMD_FRMCTR1, &[diva, rtna])
    }

    /// Line/column or frame inversion of the panel drive per mode (INVTR).
    ///
    /// This is the drive scheme, not the picture inversion of `set_inversion`.
    pub fn set_inversion_control(&mut self, normal: bool, idle: bool, partial: bool) -> Result<(), Error<B::Error>> {
        let value = ((normal as u8) << 2) | ((idle as u8) << 1) | partial as u8;
        self.send_command(CMD_INVTR, &[value])
    }

    /// Grayscale voltage `vrh` 3..=63 (GVDD = 3.00 V + 0.05 V * (vrh - 3)) and
    /// step-up factors `bt` 0..=3.
    pub fn set_power_control(&mut self, vrh: u8, bt: u8) -> Result<(), Error<B::Error>> {
        Self::check((3..=63).contains(&vrh) && bt <= 3)?;
        self.send_command(CMD_PWCTR1, &[vrh])?;
        self.send_command(CMD_PWCTR2, &[0x10 | bt])
    }

    /// VCOM levels: VCOMH = 2.700 V + 0.025 V * `vmh` (0..=127),
    /// VCOML = -2.500 V + 0.025 V * `vml` (0..=100).
    pub fn set_vcom(&mut self, vmh: u8, vml: u8) -> Result<(), Error<B::Error>> {
        Self::check(vmh <= 127 && vml <= 100)?;
        self.send_command(CMD_VMCTR1, &[vmh, vml])
    }

    /// Shift VCOMH and VCOML by -63..=63 steps of 25 mV.
    pub fn set_vcom_offset(&mut self, offset: i8) -> Result<(), Error<B::Error>> {
        Self::check((-63..=63).contains(&offset))?;
        self.send_command(CMD_VMCTR2, &[0x80 | (offset as i16 + 64) as u8])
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

    fn full() -> Ili9341Full<MockBus> {
        Ili9341Full::new(MockBus::default(), 0, true, false, true).unwrap()
    }

    /// Events recorded while running `f`.
    fn drawn(d: &mut Ili9341Full<MockBus>, f: impl FnOnce(&mut Ili9341Full<MockBus>)) -> Vec<Ev> {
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
            Ev::Delay(120), cmd(0x3A, &[0x55]), cmd(0x36, &[0x48]), cmd(0x20, &[]),
        ];
        assert_eq!(&ev[..10], &head);
        for (i, (c, p)) in INIT.iter().enumerate() {
            assert_eq!(ev[10 + i], cmd(*c, p));
        }
        assert_eq!(ev[26], cmd(0x13, &[]));
        assert_eq!(&ev[27..29], &window(0, 239, 0, 319)[..]);
        assert_eq!(data_len(&ev), 240 * 320 * 2);
        assert_eq!(&ev[ev.len() - 3..], &[Ev::End, cmd(0x29, &[]), Ev::Backlight(true)]);
        assert_eq!((d.width(), d.height()), (240, 320));
        let d = Ili9341Minimal::new(MockBus::default(), 1, false, true, false).unwrap();
        assert!(d.tft.bus.events.contains(&cmd(0x36, &[0x60])));
        assert!(d.tft.bus.events.contains(&cmd(0x21, &[])));
        let r = Ili9341Minimal::new(MockBus::default(), 4, true, false, true);
        assert!(matches!(r, Err(Error::InvalidArgument)));
    }

    #[test]
    fn madctl_with_and_without_mirror() {
        for (mirror_x, bgr, expect) in [
            (true, true, [0x48, 0x28, 0x88, 0xE8]),
            (false, false, [0x00, 0x60, 0xC0, 0xA0]),
            (true, false, [0x40, 0x20, 0x80, 0xE0]),
        ] {
            let mut d = Ili9341Full::new(MockBus::default(), 0, mirror_x, false, bgr).unwrap();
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
        let ev = drawn(&mut d, |d| d.fill_rect(319, 239, 5, 5, 0).unwrap());
        assert_eq!(&ev[..2], &window(319, 319, 239, 239)[..]);
        d.set_rotation(0).unwrap();
        assert_eq!(drawn(&mut d, |d| d.set_scroll_area(10, 30).unwrap()), [cmd(0x33, &[0, 10, 1, 24, 0, 30])]);
        assert_eq!(drawn(&mut d, |d| d.sleep().unwrap()), [Ev::Backlight(false), cmd(0x28, &[]), cmd(0x10, &[]), Ev::Delay(120)]);
        assert_eq!(drawn(&mut d, |d| d.wake().unwrap()), [cmd(0x11, &[]), Ev::Delay(120), cmd(0x29, &[]), Ev::Backlight(true)]);
        d.tft().bus.half_duplex = true;
        d.tft().bus.read_queue = vec![0x00, 0x93, 0x41];
        assert_eq!(d.read_id().unwrap(), [0x00, 0x93, 0x41]);
    }

    #[test]
    fn ili9341_settings() {
        let mut d = full();
        let table: [u8; 15] = core::array::from_fn(|i| i as u8);
        assert_eq!(
            drawn(&mut d, |d| {
                d.set_brightness(200).unwrap();
                d.set_content_adaptive(2).unwrap();
                d.set_frame_rate(31, 3).unwrap();
                d.set_inversion_control(true, false, false).unwrap();
                d.set_inversion_control(false, true, true).unwrap();
                d.set_power_control(35, 2).unwrap();
                d.set_vcom(62, 40).unwrap();
                d.set_vcom_offset(-58).unwrap();
                d.set_vcom_offset(63).unwrap();
                d.set_gamma_table(&table, &table).unwrap();
            }),
            [cmd(0x51, &[200]), cmd(0x53, &[0x24]), cmd(0x55, &[2]), cmd(0xB1, &[3, 31]), cmd(0xB4, &[4]),
             cmd(0xB4, &[3]), cmd(0xC0, &[35]), cmd(0xC1, &[0x12]), cmd(0xC5, &[62, 40]), cmd(0xC7, &[0x86]),
             cmd(0xC7, &[0xFF]), cmd(0xE0, &table), cmd(0xE1, &table)]
        );
        assert!(drawn(&mut d, |d| {
            assert!(d.set_content_adaptive(4).is_err());
            assert!(d.set_frame_rate(15, 0).is_err() && d.set_frame_rate(32, 0).is_err());
            assert!(d.set_frame_rate(24, 4).is_err());
            assert!(d.set_power_control(2, 0).is_err() && d.set_power_control(35, 4).is_err());
            assert!(d.set_vcom(128, 0).is_err() && d.set_vcom(0, 101).is_err());
            assert!(d.set_vcom_offset(64).is_err() && d.set_vcom_offset(-64).is_err());
        })
        .is_empty());
    }
}
