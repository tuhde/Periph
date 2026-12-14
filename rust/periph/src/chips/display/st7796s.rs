//! ST7796S — colour TFT controller (320 x 480, 4-wire SPI).
//!
//! Built on the shared MIPI DCS base ([`mipi_dcs_tft`](super::mipi_dcs_tft)):
//! drawing goes straight to display RAM, there is no framebuffer. The driver is
//! generic over [`DisplayBus`], implemented by
//! [`DisplayConnection`](crate::connection::display::DisplayConnection); the
//! ST7796S has no BUSY pin (pass `None::<NoPin>`).
//!
//! [`St7796sMinimal`] dereferences to [`MipiTftMinimal`] (`width`, `height`,
//! `fill`, `fill_rect`, `draw_pixel`, `blit`, `display_on`, `display_off`,
//! `set_backlight`). [`St7796sFull`] dereferences to [`St7796sMinimal`] and
//! implements [`MipiTftFullOps`], so that trait has to be in scope.
//!
//! See `specs/display/st7796s.md`.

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
    format: PixelFormat::Rgb565,
    colmod: 0x55,
    reset_wait_ms: 120,
    swreset_wait_ms: 120,
    slpout_wait_ms: 120,
    slpin_wait_ms: 120, // SLPOUT may not follow SLPIN sooner
};

/// Command set control: unlocks and locks the commands from 0xB0 upwards.
const CMD_CSCON: u8 = 0xF0;

/// Panel, power and gamma values sent at initialisation, in this order.
const INIT: [(u8, &[u8]); 8] = [
    (0xB4, &[0x01]),                                                 // DIC
    (0xB6, &[0x80, 0x02, 0x3B]),                                     // DFC
    (0xE8, &[0x40, 0x8A, 0x00, 0x00, 0x29, 0x19, 0xA5, 0x33]),       // DOCA
    (0xC1, &[0x06]),                                                 // PWR2
    (0xC2, &[0xA7]),                                                 // PWR3
    (0xC5, &[0x18]),                                                 // VCMPCTL
    (0xE0, &[0xF0, 0x09, 0x0B, 0x06, 0x04, 0x15, 0x2F, 0x54, 0x42, 0x3C, 0x17, 0x14, 0x18, 0x1B]), // PGC
    (0xE1, &[0xE0, 0x09, 0x0B, 0x06, 0x04, 0x03, 0x2B, 0x43, 0x42, 0x3B, 0x16, 0x14, 0x17, 0x1B]), // NGC
];

/// Send `(command, parameters)` pairs with the command set lock open.
fn send_locked<B: DisplayBus>(bus: &mut B, commands: &[(u8, &[u8])]) -> Result<(), B::Error> {
    bus.send_command(CMD_CSCON, &[0xC3])?;
    bus.send_command(CMD_CSCON, &[0x96])?;
    for (cmd, params) in commands {
        bus.send_command(*cmd, params)?;
    }
    bus.send_command(CMD_CSCON, &[0x3C])?;
    bus.send_command(CMD_CSCON, &[0x69])
}

const CMD_WRDISBV: u8 = 0x51;
const CMD_WRCTRLD: u8 = 0x53;
const CMD_WRCABC: u8 = 0x55;
const CMD_FRMCTR1: u8 = 0xB1;
const CMD_DIC: u8 = 0xB4;
const CMD_PWR1: u8 = 0xC0;
const CMD_PWR2: u8 = 0xC1;
const CMD_VCMPCTL: u8 = 0xC5;
const CMD_VCMOFFSET: u8 = 0xC6;
const CMD_PGC: u8 = 0xE0;
const CMD_NGC: u8 = 0xE1;

/// ST7796S TFT controller — minimal interface.
///
/// See the [module documentation](self). `B` is the display connection
/// ([`DisplayBus`]).
pub struct St7796sMinimal<B: DisplayBus> {
    tft: MipiTftMinimal<B>,
}

impl<B: DisplayBus> St7796sMinimal<B> {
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
        let tft = MipiTftMinimal::new(bus, CONFIG, panel, |bus| send_locked(bus, &INIT))?;
        Ok(Self { tft })
    }
}

impl<B: DisplayBus> Deref for St7796sMinimal<B> {
    type Target = MipiTftMinimal<B>;
    fn deref(&self) -> &Self::Target {
        &self.tft
    }
}

impl<B: DisplayBus> DerefMut for St7796sMinimal<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.tft
    }
}

/// ST7796S TFT controller — full interface.
///
/// The generic operations come from [`MipiTftFullOps`]; this type adds the
/// ST7796S brightness, frame rate, inversion, voltage and gamma settings.
/// `set_gamma_curve` is not supported and returns [`Error::InvalidArgument`].
pub struct St7796sFull<B: DisplayBus> {
    inner: St7796sMinimal<B>,
}

impl<B: DisplayBus> Deref for St7796sFull<B> {
    type Target = St7796sMinimal<B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<B: DisplayBus> DerefMut for St7796sFull<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<B: DisplayBus> MipiTftFullOps for St7796sFull<B> {
    type Bus = B;

    fn tft(&mut self) -> &mut MipiTftMinimal<B> {
        &mut self.inner.tft
    }

    fn set_gamma_curve(&mut self, _curve: u8) -> Result<(), Error<B::Error>> {
        Err(Error::InvalidArgument)
    }
}

impl<B: DisplayBus> St7796sFull<B> {
    /// Create the driver; same arguments and errors as [`St7796sMinimal::new`].
    pub fn new(bus: B, rotation: u8, mirror_x: bool, invert: bool, bgr: bool) -> Result<Self, Error<B::Error>> {
        Ok(Self { inner: St7796sMinimal::new(bus, rotation, mirror_x, invert, bgr)? })
    }

    fn check(ok: bool) -> Result<(), Error<B::Error>> {
        if ok {
            Ok(())
        } else {
            Err(Error::InvalidArgument)
        }
    }

    /// Send one locked register.
    fn send_protected(&mut self, cmd: u8, params: &[u8]) -> Result<(), Error<B::Error>> {
        send_locked(&mut self.tft().bus, &[(cmd, params)]).map_err(Error::Bus)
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

    /// Frame rate in normal mode:
    /// 10 MHz / ((168 + rtna + 32 * (15 - frs)) * 484) / 2^diva, with `frs`
    /// 0..=15, `rtna` 0..=31 and `diva` 0..=3. `(10, 16, 0)` gives 60 Hz.
    pub fn set_frame_rate(&mut self, frs: u8, rtna: u8, diva: u8) -> Result<(), Error<B::Error>> {
        Self::check(frs <= 15 && rtna <= 31 && diva <= 3)?;
        self.send_protected(CMD_FRMCTR1, &[(frs << 4) | diva, rtna])
    }

    /// Panel drive inversion: 0 column, 1 or 2 dot inversion.
    ///
    /// This is the drive scheme, not the picture inversion of `set_inversion`.
    pub fn set_dot_inversion(&mut self, dots: u8) -> Result<(), Error<B::Error>> {
        Self::check(dots <= 2)?;
        self.send_protected(CMD_DIC, &[dots])
    }

    /// Grayscale reference voltage `vrh` 0..=39:
    /// VAP = 3.55 V + 0.05 V * vrh + VCOM.
    pub fn set_power_control(&mut self, vrh: u8) -> Result<(), Error<B::Error>> {
        Self::check(vrh <= 39)?;
        self.send_protected(CMD_PWR2, &[vrh])
    }

    /// Gate driver voltages `vghs` and `vgls`, 0..=7 each.
    pub fn set_gate_voltages(&mut self, vghs: u8, vgls: u8) -> Result<(), Error<B::Error>> {
        Self::check(vghs <= 7 && vgls <= 7)?;
        self.send_protected(CMD_PWR1, &[0x80, (vghs << 4) | vgls])
    }

    /// VCOM level `vcmp` 0..=63: VCOM = 0.300 V + 0.025 V * vcmp.
    pub fn set_vcom(&mut self, vcmp: u8) -> Result<(), Error<B::Error>> {
        Self::check(vcmp <= 63)?;
        self.send_protected(CMD_VCMPCTL, &[vcmp])
    }

    /// Shift VCOM by -32..=31 steps of 25 mV, replacing the stored NV value.
    pub fn set_vcom_offset(&mut self, offset: i8) -> Result<(), Error<B::Error>> {
        Self::check((-32..=31).contains(&offset))?;
        self.send_protected(CMD_VCMOFFSET, &[0x80 | (offset as u8 & 0x3F)])
    }

    /// Load the positive and negative gamma curves.
    pub fn set_gamma_table(&mut self, positive: &[u8; 14], negative: &[u8; 14]) -> Result<(), Error<B::Error>> {
        send_locked(&mut self.tft().bus, &[(CMD_PGC, positive), (CMD_NGC, negative)]).map_err(Error::Bus)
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

    fn unlock() -> [Ev; 2] {
        [cmd(0xF0, &[0xC3]), cmd(0xF0, &[0x96])]
    }

    fn lock() -> [Ev; 2] {
        [cmd(0xF0, &[0x3C]), cmd(0xF0, &[0x69])]
    }

    fn locked(commands: &[Ev]) -> Vec<Ev>
    {
        let mut out = unlock().to_vec();
        out.extend_from_slice(commands);
        out.extend(lock());
        out
    }

    fn full() -> St7796sFull<MockBus> {
        St7796sFull::new(MockBus::default(), 0, true, false, true).unwrap()
    }

    /// Events recorded while running `f`.
    fn drawn(d: &mut St7796sFull<MockBus>, f: impl FnOnce(&mut St7796sFull<MockBus>)) -> Vec<Ev> {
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
        let mut init = unlock().to_vec();
        init.extend(INIT.iter().map(|(c, p)| cmd(*c, p)));
        init.extend(lock());
        assert_eq!(&ev[10..22], &init[..]);
        assert_eq!(ev[22], cmd(0x13, &[]));
        assert_eq!(&ev[23..25], &window(0, 319, 0, 479)[..]);
        assert_eq!(data_len(&ev), 320 * 480 * 2);
        assert_eq!(&ev[ev.len() - 3..], &[Ev::End, cmd(0x29, &[]), Ev::Backlight(true)]);
        assert_eq!((d.width(), d.height()), (320, 480));
        let d = St7796sMinimal::new(MockBus::default(), 1, false, true, false).unwrap();
        assert!(d.tft.bus.events.contains(&cmd(0x36, &[0x60])));
        assert!(d.tft.bus.events.contains(&cmd(0x21, &[])));
        let r = St7796sMinimal::new(MockBus::default(), 4, true, false, true);
        assert!(matches!(r, Err(Error::InvalidArgument)));
    }

    #[test]
    fn madctl_with_and_without_mirror() {
        for (mirror_x, bgr, expect) in [
            (true, true, [0x48, 0x28, 0x88, 0xE8]),
            (false, false, [0x00, 0x60, 0xC0, 0xA0]),
            (true, false, [0x40, 0x20, 0x80, 0xE0]),
        ] {
            let mut d = St7796sFull::new(MockBus::default(), 0, mirror_x, false, bgr).unwrap();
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
    fn st7796s_settings() {
        let mut d = full();
        let table: [u8; 14] = core::array::from_fn(|i| i as u8);
        assert_eq!(
            drawn(&mut d, |d| {
                d.set_brightness(200).unwrap();
                d.set_content_adaptive(2).unwrap();
            }),
            [cmd(0x51, &[200]), cmd(0x53, &[0x24]), cmd(0x55, &[2])]
        );
        let ev = drawn(&mut d, |d| d.set_frame_rate(10, 16, 0).unwrap());
        assert_eq!(ev, locked(&[cmd(0xB1, &[0xA0, 0x10])]));
        let ev = drawn(&mut d, |d| d.set_frame_rate(15, 31, 3).unwrap());
        assert_eq!(ev, locked(&[cmd(0xB1, &[0xF3, 0x1F])]));
        assert_eq!(drawn(&mut d, |d| d.set_dot_inversion(2).unwrap()), locked(&[cmd(0xB4, &[2])]));
        assert_eq!(drawn(&mut d, |d| d.set_power_control(39).unwrap()), locked(&[cmd(0xC1, &[39])]));
        assert_eq!(drawn(&mut d, |d| d.set_gate_voltages(2, 5).unwrap()), locked(&[cmd(0xC0, &[0x80, 0x25])]));
        assert_eq!(drawn(&mut d, |d| d.set_vcom(63).unwrap()), locked(&[cmd(0xC5, &[63])]));
        assert_eq!(drawn(&mut d, |d| d.set_vcom_offset(-32).unwrap()), locked(&[cmd(0xC6, &[0xA0])]));
        assert_eq!(drawn(&mut d, |d| d.set_vcom_offset(31).unwrap()), locked(&[cmd(0xC6, &[0x9F])]));
        let ev = drawn(&mut d, |d| d.set_gamma_table(&table, &table).unwrap());
        assert_eq!(ev, locked(&[cmd(0xE0, &table), cmd(0xE1, &table)]));
        assert!(drawn(&mut d, |d| {
            assert!(d.set_gamma_curve(1).is_err());
            assert!(d.set_content_adaptive(4).is_err());
            assert!(d.set_frame_rate(16, 0, 0).is_err() && d.set_frame_rate(10, 32, 0).is_err());
            assert!(d.set_frame_rate(10, 16, 4).is_err());
            assert!(d.set_dot_inversion(3).is_err() && d.set_power_control(40).is_err());
            assert!(d.set_gate_voltages(8, 0).is_err() && d.set_gate_voltages(0, 8).is_err());
            assert!(d.set_vcom(64).is_err());
            assert!(d.set_vcom_offset(32).is_err() && d.set_vcom_offset(-33).is_err());
        })
        .is_empty());
    }
}
