//! IL0398 — black/white e-paper controller (up to 400 x 300; candidate
//! module: Waveshare 4.2inch e-Paper V1, unverified). The same silicon as the
//! UC8176; the datasheet is titled IL0389.
//!
//! The driver keeps the picture in a caller-supplied framebuffer (no heap:
//! `width / 8 * height` bytes, 15 000 bytes at 400 x 300; a second buffer of
//! the same size is needed only for the black/white/red mode) and sends it on
//! [`Il0398Minimal::show`]. Every update is the datasheet sequence
//! `DTM1 + DTM2 -> PON -> DRF -> POF`, waiting on BUSY_N (active low) after each
//! power/refresh step; `show` blocks for the whole refresh (no stated duration;
//! not yet measured on a 400 x 300 panel).
//!
//! The driver is generic over [`DisplayBus`], implemented by
//! [`DisplayConnection`](crate::connection::display::DisplayConnection), which
//! owns CS#, D/C#, RES# and BUSY_N (see `specs/transport_display.md`).
//!
//! Pixel polarity: black/white mode (PSR.BWR = 1, CDI.DDX = 01): bit 1 = white,
//! bit 0 = black. The controller drives a pixel only when its NEW and OLD bits
//! differ, so the driver sends OLD = NOT NEW: every pixel is driven to its final
//! state and a refresh does not depend on the previous picture. PSR and CDI are
//! written explicitly at initialisation instead of relying on the OTP defaults.
//!
//! Register layouts follow the IL0389 datasheet; see `specs/display/il0398.md`. The `read_*`
//! methods of [`Il0398Full`] need a half-duplex wire mode.
//!
//! ## Constants
//!
//! Colours: [`BLACK`], [`WHITE`], [`RED`] (drawn as black in [`MODE_KW`]). Pixel modes: [`MODE_KW`], [`MODE_KWR`].
//!
//! This driver is the [UC8176](super::uc8176) driver under the IL0398 names: the types, constants and error
//! type below are re-exports.

#[cfg(test)]
use crate::connection::display::DisplayBus;

pub use super::uc8176::{
    Error, Uc8176Full as Il0398Full, Uc8176Minimal as Il0398Minimal, BLACK, MAX_HEIGHT, MAX_WIDTH, MODE_KW,
    MODE_KWR, RED, WHITE,
};

#[cfg(test)]
mod tests {
    use super::*;
    use crate::connection::display::DisplayError;

    #[derive(Debug, PartialEq)]
    enum Ev {
        Reset,
        Wait(bool, Option<u32>),
        Cmd(u8, Vec<u8>),
        Data(Vec<u8>),
        Read(usize),
    }

    struct MockBus {
        events: Vec<Ev>,
        ready: bool,
        simplex: bool,
        read_queue: Vec<u8>,
    }

    impl MockBus {
        fn new() -> Self {
            Self { events: Vec::new(), ready: true, simplex: false, read_queue: Vec::new() }
        }
        fn commands(&self) -> Vec<(u8, Vec<u8>)> {
            self.events
                .iter()
                .filter_map(|e| match e {
                    Ev::Cmd(c, d) => Some((*c, d.clone())),
                    _ => None,
                })
                .collect()
        }
    }

    impl DisplayBus for MockBus {
        type Error = DisplayError<(), (), (), ()>;
        fn reset(&mut self) -> Result<(), Self::Error> {
            self.events.push(Ev::Reset);
            Ok(())
        }
        fn wait_busy(&mut self, active_high: bool, timeout: Option<u32>) -> Result<bool, Self::Error> {
            self.events.push(Ev::Wait(active_high, timeout));
            Ok(self.ready)
        }
        fn send_command(&mut self, cmd: u8, data: &[u8]) -> Result<(), Self::Error> {
            self.events.push(Ev::Cmd(cmd, data.to_vec()));
            Ok(())
        }
        fn send_data(&mut self, data: &[u8]) -> Result<(), Self::Error> {
            self.events.push(Ev::Data(data.to_vec()));
            Ok(())
        }
        fn read_data(&mut self, buf: &mut [u8]) -> Result<(), Self::Error> {
            if self.simplex {
                return Err(DisplayError::ReadUnavailable);
            }
            self.events.push(Ev::Read(buf.len()));
            for b in buf.iter_mut() {
                *b = if self.read_queue.is_empty() { 0 } else { self.read_queue.remove(0) };
            }
            Ok(())
        }
    }

    fn full<'a>(
        bw: &'a mut [u8],
        red: Option<&'a mut [u8]>,
        w: u16,
        h: u16,
    ) -> Il0398Full<'a, MockBus> {
        Il0398Full::new(MockBus::new(), bw, red, w, h, Some(30000)).unwrap()
    }

    #[test]
    fn init_sequence_default_size() {
        let mut bw = vec![0u8; 15000];
        let d = Il0398Minimal::new(MockBus::new(), &mut bw, None, 400, 300, Some(30000)).unwrap();
        let bus = d.release();
        assert_eq!(bus.events[0], Ev::Reset);
        assert_eq!(bus.events[1], Ev::Wait(false, Some(30000)));
        assert_eq!(
            bus.commands(),
            vec![(0x00, vec![0x1F]), (0x61, vec![0x01, 0x90, 0x01, 0x2C]), (0x50, vec![0x97])]
        );
    }

    #[test]
    fn init_sends_tres_for_smaller_panel() {
        let mut bw = vec![0u8; 2500];
        let d = Il0398Minimal::new(MockBus::new(), &mut bw, None, 200, 100, None).unwrap();
        let bus = d.release();
        assert_eq!(bus.events[1], Ev::Wait(false, None));
        assert!(bus.commands().contains(&(0x61, vec![0x00, 0xC8, 0x00, 0x64])));
    }

    #[test]
    fn invalid_sizes_are_rejected() {
        let mut bw = vec![0u8; 15000];
        assert!(matches!(
            Il0398Minimal::new(MockBus::new(), &mut bw, None, 401, 300, None),
            Err(Error::InvalidSize)
        ));
        assert!(matches!(
            Il0398Minimal::new(MockBus::new(), &mut bw, None, 408, 300, None),
            Err(Error::InvalidSize)
        ));
        assert!(matches!(
            Il0398Minimal::new(MockBus::new(), &mut bw, None, 400, 301, None),
            Err(Error::InvalidSize)
        ));
        let mut small = vec![0u8; 10];
        assert!(matches!(
            Il0398Minimal::new(MockBus::new(), &mut small, None, 400, 300, None),
            Err(Error::InvalidSize)
        ));
    }

    #[test]
    fn init_timeout() {
        let mut bw = vec![0u8; 4];
        let mut bus = MockBus::new();
        bus.ready = false;
        assert!(matches!(
            Il0398Minimal::new(bus, &mut bw, None, 16, 2, Some(10)),
            Err(Error::BusyTimeout)
        ));
    }

    #[test]
    fn framebuffer_mapping() {
        let mut bw = [0u8; 4];
        let mut red = [0u8; 4];
        let mut d = full(&mut bw, Some(&mut red), 16, 2);
        assert_eq!(d.get_pixel(0, 0), WHITE);
        d.set_pixel(0, 0, BLACK);
        assert_eq!(d.get_pixel(0, 0), BLACK);
        d.set_pixel(9, 1, RED);
        assert_eq!(d.get_pixel(9, 1), BLACK); // RED is drawn as BLACK in MODE_KW
        d.set_pixel(-1, 0, BLACK);
        d.set_pixel(16, 0, BLACK);
        d.set_pixel(0, 2, BLACK);
        d.set_pixel(0, 0, WHITE);
        assert_eq!(d.get_pixel(0, 0), WHITE);
        d.set_mode(MODE_KWR).unwrap();
        d.set_pixel(9, 1, RED);
        assert_eq!(d.get_pixel(9, 1), RED);
        let _ = d.release();
        assert_eq!(bw[3], 0xBF);
        assert_eq!(red[3], 0x40);
    }

    #[test]
    fn show_sequence_kw() {
        let mut bw = [0u8; 4];
        let mut d = Il0398Minimal::new(MockBus::new(), &mut bw, None, 16, 2, Some(1)).unwrap();
        d.set_pixel(0, 0, BLACK);
        let n = 5; // reset, wait, PSR, TRES (16 x 2), CDI
        d.show().unwrap();
        let bus = d.release();
        let tail = &bus.events[n..];
        assert_eq!(tail[0], Ev::Cmd(0x10, vec![]));
        assert_eq!(tail[1], Ev::Data(vec![0x80, 0, 0, 0])); // OLD = NOT NEW
        assert_eq!(tail[2], Ev::Cmd(0x13, vec![]));
        assert_eq!(tail[3], Ev::Data(vec![0x7F, 0xFF, 0xFF, 0xFF])); // NEW
        assert_eq!(tail[4], Ev::Cmd(0x04, vec![]));
        assert_eq!(tail[5], Ev::Wait(false, Some(1)));
        assert_eq!(tail[6], Ev::Cmd(0x12, vec![]));
        assert_eq!(tail[8], Ev::Cmd(0x02, vec![]));
        assert_eq!(tail.len(), 10);
    }

    #[test]
    fn show_sequence_kwr() {
        let mut bw = [0u8; 4];
        let mut red = [0u8; 4];
        let mut d = full(&mut bw, Some(&mut red), 16, 2);
        d.set_mode(MODE_KWR).unwrap();
        d.set_pixel(0, 0, RED);
        let n = d.bus.events.len();
        d.show().unwrap();
        let tail = &d.bus.events[n..];
        assert_eq!(tail[1], Ev::Data(vec![0x7F, 0xFF, 0xFF, 0xFF])); // B/W plane
        assert_eq!(tail[3], Ev::Data(vec![0x80, 0, 0, 0])); // red plane
    }

    #[test]
    fn kwr_needs_a_red_buffer() {
        let mut bw = [0u8; 4];
        let mut d = full(&mut bw, None, 16, 2);
        assert!(matches!(d.set_mode(MODE_KWR), Err(Error::NoRedBuffer)));
    }

    #[test]
    fn show_timeout_errors() {
        let mut bw = [0u8; 4];
        let mut d = Il0398Minimal::new(MockBus::new(), &mut bw, None, 16, 2, None).unwrap();
        d.bus.ready = false;
        assert!(matches!(d.show(), Err(Error::BusyTimeout)));
    }

    #[test]
    fn sleep_without_power_sends_no_pof() {
        let mut bw = [0u8; 4];
        let mut d = Il0398Minimal::new(MockBus::new(), &mut bw, None, 16, 2, None).unwrap();
        d.sleep().unwrap();
        let bus = d.release();
        assert!(!bus.commands().iter().any(|c| c.0 == 0x02));
        assert_eq!(bus.commands().last().unwrap(), &(0x07, vec![0xA5]));
    }

    #[test]
    fn sleep_then_show_wakes() {
        let mut bw = [0u8; 4];
        let mut d = Il0398Minimal::new(MockBus::new(), &mut bw, None, 16, 2, None).unwrap();
        d.sleep().unwrap();
        d.show().unwrap();
        let bus = d.release();
        assert!(bus.commands().contains(&(0x07, vec![0xA5])));
        assert_eq!(bus.events.iter().filter(|e| **e == Ev::Reset).count(), 2);
    }

    #[test]
    fn settings_encodings() {
        let mut bw = [0u8; 4];
        let mut red = [0u8; 4];
        let mut d = full(&mut bw, Some(&mut red), 16, 2);
        let base = d.bus.commands().len();
        d.set_mode(MODE_KWR).unwrap();
        d.set_mode(MODE_KW).unwrap();
        d.set_flip(true, false).unwrap();
        d.set_power(10.0, 10.0, 3.0, 16.0).unwrap();
        d.set_power(2.4, 15.0, 5.0, 13.0).unwrap();
        d.set_vcom_dc(-1.0).unwrap();
        d.set_frame_rate(50).unwrap();
        d.set_frame_rate(200).unwrap();
        d.set_frame_rate(30).unwrap();
        d.set_soft_start(0x17, 0x17, 0x17).unwrap();
        d.set_interval(7, 2, 1).unwrap();
        d.set_temperature_sensor(true, -3).unwrap();
        let c = d.bus.commands();
        let c = &c[base..];
        assert_eq!(c[0], (0x00, vec![0x0F]));
        assert_eq!(c[1], (0x50, vec![0xD7]));
        assert_eq!(c[2], (0x00, vec![0x1F]));
        assert_eq!(c[3], (0x50, vec![0x97]));
        assert_eq!(c[4], (0x00, vec![0x1B]));
        assert_eq!(c[5], (0x01, vec![0x03, 0x00, 0x26, 0x26, 0x03]));
        assert_eq!(c[6], (0x01, vec![0x03, 0x03, 0x00, 0x2B, 0x0D]));
        assert_eq!(c[7], (0x82, vec![0x12]));
        assert_eq!(c[8], (0x30, vec![0x3C]));
        assert_eq!(c[9], (0x30, vec![0x39]));
        assert_eq!(c[10], (0x30, vec![0x09]));
        assert_eq!(c[11], (0x06, vec![0x17, 0x17, 0x17]));
        assert_eq!(c[12], (0x50, vec![0x97]));
        assert_eq!(c[13], (0x41, vec![0x8D]));
    }

    #[test]
    fn write_lut_sends_table_then_psr() {
        let mut bw = [0u8; 4];
        let mut d = full(&mut bw, None, 16, 2);
        let base = d.bus.commands().len();
        let t = [0u8; 42];
        d.write_lut(2, &t).unwrap();
        let c = d.bus.commands();
        assert_eq!(c[base].0, 0x22);
        assert_eq!(c[base].1.len(), 42);
        assert_eq!(c[base + 1], (0x00, vec![0x3F]));
        assert!(matches!(d.write_lut(5, &t), Err(Error::InvalidSize)));
    }

    #[test]
    fn drawing_primitives() {
        let mut bw = [0u8; 4];
        let mut red = [0u8; 4];
        let mut d = full(&mut bw, Some(&mut red), 16, 2);
        d.set_mode(MODE_KWR).unwrap();
        d.draw_line(0, 0, 1, 1, BLACK);
        assert_eq!(d.get_pixel(0, 0), BLACK);
        assert_eq!(d.get_pixel(1, 1), BLACK);
        d.draw_rect(4, 0, 4, 2, RED, true);
        assert_eq!(d.get_pixel(4, 0), RED);
        assert_eq!(d.get_pixel(7, 1), RED);
        d.clear(WHITE);
        d.draw_rect(0, 0, 4, 2, BLACK, false);
        assert_eq!(d.get_pixel(3, 1), BLACK);
        assert_eq!(d.get_pixel(4, 0), WHITE);
        d.clear(WHITE);
        d.blit(8, 0, &[0xA0], 4, 1, BLACK);
        assert_eq!(
            [d.get_pixel(8, 0), d.get_pixel(9, 0), d.get_pixel(10, 0), d.get_pixel(11, 0)],
            [BLACK, WHITE, BLACK, WHITE]
        );
        d.clear(RED);
        assert_eq!(d.get_pixel(5, 1), RED);
    }

    #[test]
    fn partial_window() {
        let mut bw = [0u8; 16];
        let mut d = full(&mut bw, None, 32, 4);
        let n = d.bus.events.len();
        d.show_region(9, 1, 6, 2).unwrap();
        let tail = &d.bus.events[n..];
        assert_eq!(tail[0], Ev::Cmd(0x91, vec![]));
        assert_eq!(tail[1], Ev::Cmd(0x90, vec![0, 8, 0, 15, 0, 1, 0, 2, 0]));
        assert_eq!(tail[2], Ev::Cmd(0x10, vec![]));
        assert_eq!(tail[3], Ev::Data(vec![0x00])); // OLD = NOT NEW of white
        assert_eq!(tail[4], Ev::Data(vec![0x00]));
        assert_eq!(tail[tail.len() - 1], Ev::Cmd(0x92, vec![]));
        assert!(matches!(d.show_region(0, 0, 0, 1), Err(Error::InvalidWindow)));
        assert!(matches!(d.show_region(40, 0, 4, 4), Err(Error::InvalidWindow)));
    }

    #[test]
    fn wait_busy_delegates() {
        let mut bw = [0u8; 4];
        let mut d = full(&mut bw, None, 16, 2);
        assert!(d.wait_busy(Some(10)).unwrap());
        assert_eq!(d.bus.events.last().unwrap(), &Ev::Wait(false, Some(10)));
    }

    #[test]
    fn reads() {
        let mut bw = [0u8; 4];
        let mut d = full(&mut bw, None, 16, 2);
        d.bus.read_queue = vec![0x05];
        assert_eq!(d.read_status().unwrap(), 5);
        d.bus.read_queue = vec![0xE7, 0x00];
        assert_eq!(d.read_temperature().unwrap(), -25);
        d.bus.read_queue = vec![0x2A];
        assert_eq!(d.read_revision().unwrap(), 0x2A);
        d.bus.read_queue = vec![0x0A];
        assert!((d.read_vcom().unwrap() - (-0.60)).abs() < 1e-6);
        d.bus.read_queue = vec![0x00];
        assert!(d.read_low_power().unwrap());
        d.bus.read_queue = vec![0xFF, 0x11, 0x22];
        let mut otp = [0u8; 2];
        d.read_otp(&mut otp).unwrap();
        assert_eq!(otp, [0x11, 0x22]);
        d.bus.simplex = true;
        assert!(matches!(d.read_status(), Err(Error::Bus(DisplayError::ReadUnavailable))));
    }
}
