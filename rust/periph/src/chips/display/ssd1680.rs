//! SSD1680 — black/white/red e-paper controller, up to 176 x 296 pixels.
//!
//! The driver keeps the picture in caller-supplied framebuffers (no heap:
//! `width / 8 * height` bytes each, 6 512 bytes at 176 x 296) and sends it on
//! [`Ssd1680Minimal::show`], which writes both RAM planes and runs a full update
//! (`0x22` + `0x20`) with the OTP waveform. `show` blocks for the whole refresh
//! (several seconds, about 15 s for three-colour panels).
//!
//! The driver is generic over [`DisplayBus`], implemented by
//! [`DisplayConnection`](crate::connection::display::DisplayConnection), which
//! owns CS#, D/C#, RES# and BUSY (see `specs/transport_display.md`). RES# and
//! BUSY must be wired; BUSY is active high. Build the connection with a reset
//! pulse of at least 10 000 us (`with_reset_timing(10_000, 10)`). Commands are
//! sent with [`DisplayBus::send_command_hold_cs`]; `DisplayConnection` sits on an
//! `SpiDevice`, which owns CS#, so it releases CS# between command and data.
//!
//! ## Constants
//!
//! Colours: [`BLACK`], [`WHITE`], [`RED`]. Update modes: [`MODE_COLOR`], [`MODE_BW`].
//!
//! The command set and register layout are those of the [SSD1681](super::ssd1681); this driver wraps
//! [`Ssd1681Minimal`] and [`Ssd1681Full`] with the SSD1680 panel size limits, and adds the source output range
//! command to the full driver.

use core::ops::{Deref, DerefMut};

use crate::connection::display::DisplayBus;

pub use super::ssd1681::{Error, Ssd1681Full, Ssd1681Minimal, BLACK, MODE_BW, MODE_COLOR, RED, WHITE};

/// Largest panel width in pixels.
pub const MAX_WIDTH: u16 = 176;
/// Largest panel height in pixels.
pub const MAX_HEIGHT: u16 = 296;

const CMD_UPDATE_CTRL1: u8 = 0x21;

/// SSD1680 black/white/red e-paper controller — minimal interface.
///
/// See the [module documentation](self) for the update sequence and buffer
/// ownership. `B` is the display connection ([`DisplayBus`]).
pub struct Ssd1680Minimal<'a, B: DisplayBus> {
    inner: Ssd1681Minimal<'a, B>,
}

impl<'a, B: DisplayBus> Deref for Ssd1680Minimal<'a, B> {
    type Target = Ssd1681Minimal<'a, B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<'a, B: DisplayBus> DerefMut for Ssd1680Minimal<'a, B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<'a, B: DisplayBus> Ssd1680Minimal<'a, B> {
    /// Bytes one framebuffer plane needs for a panel of `width` x `height`.
    pub const fn buffer_size(width: u16, height: u16) -> usize {
        Ssd1681Minimal::<B>::buffer_size(width, height)
    }

    /// Create the driver and run the initialisation sequence (width 8..=176, height 1..=296); see
    /// [`Ssd1681Minimal::new`] for the arguments and errors.
    pub fn new(
        bus: B,
        bw: &'a mut [u8],
        red: Option<&'a mut [u8]>,
        width: u16,
        height: u16,
        busy_timeout_ms: Option<u32>,
    ) -> Result<Self, Error<B::Error>> {
        Ok(Self {
            inner: Ssd1681Minimal::new_sized(bus, bw, red, width, height, busy_timeout_ms, MAX_WIDTH, MAX_HEIGHT)?,
        })
    }

    /// Consume the driver and return the display connection.
    pub fn release(self) -> B {
        self.inner.release()
    }
}

/// SSD1680 black/white/red e-paper controller — full interface.
///
/// Extends [`Ssd1680Minimal`] (reachable through `Deref`) with drawing helpers,
/// RAM-window updates, update mode, mirroring and gate scan order, gate/source/VCOM
/// voltages, border, soft start, temperature sensor, a user waveform and a raw
/// command.
pub struct Ssd1680Full<'a, B: DisplayBus> {
    inner: Ssd1681Full<'a, B>,
}

impl<'a, B: DisplayBus> Deref for Ssd1680Full<'a, B> {
    type Target = Ssd1681Full<'a, B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<'a, B: DisplayBus> DerefMut for Ssd1680Full<'a, B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<'a, B: DisplayBus> Ssd1680Full<'a, B> {
    /// Create the driver and run the initialisation sequence; see [`Ssd1680Minimal::new`].
    pub fn new(
        bus: B,
        bw: &'a mut [u8],
        red: Option<&'a mut [u8]>,
        width: u16,
        height: u16,
        busy_timeout_ms: Option<u32>,
    ) -> Result<Self, Error<B::Error>> {
        Ok(Self {
            inner: Ssd1681Full::new_sized(bus, bw, red, width, height, busy_timeout_ms, MAX_WIDTH, MAX_HEIGHT)?,
        })
    }

    /// Consume the driver and return the display connection.
    pub fn release(self) -> B {
        self.inner.release()
    }

    /// Select the source output range (display update control 1): `false` for S0..S175, `true` for S8..S167.
    ///
    /// # Errors
    ///
    /// [`Error::Bus`] if the transfer fails.
    pub fn set_source_output_mode(&mut self, narrow: bool) -> Result<(), Error<B::Error>> {
        self.inner.command(CMD_UPDATE_CTRL1, &[0x00, if narrow { 0x80 } else { 0x00 }])
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[derive(Default)]
    struct MockBus {
        // commands with their parameters; data streamed afterwards is appended
        commands: Vec<(u8, Vec<u8>)>,
        waits: Vec<(bool, Option<u32>)>,
        delays: Vec<u32>,
        resets: usize,
        busy_stuck: bool,
        unheld: usize,
    }

    impl DisplayBus for MockBus {
        type Error = ();
        fn reset(&mut self) -> Result<(), ()> {
            self.resets += 1;
            Ok(())
        }
        fn delay_ms(&mut self, ms: u32) -> Result<(), ()> {
            self.delays.push(ms);
            Ok(())
        }
        fn wait_busy(&mut self, active_high: bool, timeout: Option<u32>) -> Result<bool, ()> {
            self.waits.push((active_high, timeout));
            Ok(!self.busy_stuck)
        }
        fn send_command(&mut self, cmd: u8, data: &[u8]) -> Result<(), ()> {
            self.unheld += 1;
            self.commands.push((cmd, data.to_vec()));
            Ok(())
        }
        fn send_command_hold_cs(&mut self, cmd: u8, data: &[u8]) -> Result<(), ()> {
            self.commands.push((cmd, data.to_vec()));
            Ok(())
        }
        fn send_data(&mut self, data: &[u8]) -> Result<(), ()> {
            self.commands.last_mut().unwrap().1.extend_from_slice(data);
            Ok(())
        }
        fn read_data(&mut self, _buf: &mut [u8]) -> Result<(), ()> {
            Err(())
        }
    }

    fn trace(commands: &[(u8, Vec<u8>)]) -> String {
        let one = |(c, d): &(u8, Vec<u8>)| {
            format!("{:02X}:{}", c, d.iter().map(|b| format!("{:02X}", b)).collect::<String>())
        };
        commands.iter().map(one).collect::<Vec<_>>().join(" ")
    }

    fn since(d: &mut Ssd1680Full<'_, MockBus>, f: impl FnOnce(&mut Ssd1680Full<'_, MockBus>)) -> String {
        let n = d.inner.bus.commands.len();
        f(d);
        trace(&d.inner.bus.commands[n..])
    }

    fn full<'a>(bw: &'a mut [u8], red: &'a mut [u8], w: u16, h: u16) -> Ssd1680Full<'a, MockBus> {
        Ssd1680Full::new(MockBus::default(), bw, Some(red), w, h, Some(30000)).unwrap()
    }

    #[test]
    fn init_sequence_default_size() {
        let mut bw = vec![0u8; 6512];
        let d = Ssd1680Minimal::new(MockBus::default(), &mut bw, None, 176, 296, Some(30000)).unwrap();
        let bus = d.release();
        assert_eq!(
            trace(&bus.commands),
            "12: 01:270100 11:03 44:0015 45:00002701 3C:05 18:80 0C:8B9C960F 4E:00 4F:0000"
        );
        assert_eq!((bus.resets, bus.unheld), (1, 0));
        assert_eq!(bus.delays, vec![10, 10]);
        assert_eq!(bus.waits, vec![(true, Some(30000)); 3]);
    }

    #[test]
    fn invalid_sizes_and_timeout_are_rejected() {
        let mut bw = vec![0u8; 8000];
        for (w, h) in [(122u16, 296u16), (184, 296), (176, 297), (176, 0)] {
            assert!(matches!(
                Ssd1680Minimal::new(MockBus::default(), &mut bw, None, w, h, None),
                Err(Error::InvalidSize)
            ));
        }
        let mut small = vec![0u8; 10];
        assert!(matches!(
            Ssd1680Minimal::new(MockBus::default(), &mut small, None, 176, 296, None),
            Err(Error::InvalidSize)
        ));
        let stuck = MockBus { busy_stuck: true, ..MockBus::default() };
        assert!(matches!(
            Ssd1680Minimal::new(stuck, &mut bw, None, 176, 296, Some(5)),
            Err(Error::BusyTimeout)
        ));
    }

    #[test]
    fn show_writes_planes_and_updates() {
        let (mut bw, mut red) = (vec![0u8; 4], vec![0u8; 4]);
        let mut d = full(&mut bw, &mut red, 16, 2);
        assert_eq!(d.get_pixel(0, 0), WHITE);
        d.set_pixel(0, 0, BLACK);
        d.set_pixel(9, 1, RED);
        d.set_pixel(16, 0, BLACK);
        d.set_pixel(0, -1, BLACK);
        assert_eq!((d.get_pixel(0, 0), d.get_pixel(9, 1)), (BLACK, RED));
        assert_eq!(
            since(&mut d, |d| d.show().unwrap()),
            "4E:00 4F:0000 24:7FFFFFBF 4E:00 4F:0000 26:00000040 22:F7 20:"
        );
        d.set_update_mode(MODE_BW);
        assert_eq!(since(&mut d, |d| d.refresh().unwrap()), "22:FF 20:");
    }

    #[test]
    fn missing_red_plane_sends_zeros_and_draws_black() {
        let mut bw = vec![0u8; 88];
        let mut d = Ssd1680Full::new(MockBus::default(), &mut bw, None, 176, 4, None).unwrap();
        d.set_pixel(0, 0, RED);
        assert_eq!(d.get_pixel(0, 0), BLACK);
        let out = since(&mut d, |d| d.show().unwrap());
        assert!(out.contains(&format!("26:{} ", "00".repeat(88))));
    }

    #[test]
    fn show_region_uses_a_byte_aligned_window() {
        let (mut bw, mut red) = (vec![0u8; 16], vec![0u8; 16]);
        let mut d = full(&mut bw, &mut red, 32, 4);
        d.set_pixel(8, 1, BLACK);
        assert_eq!(
            since(&mut d, |d| d.show_region(9, 1, 3, 2).unwrap()),
            "44:0101 45:01000200 4E:01 4F:0100 24:7FFF 4E:01 4F:0100 26:0000 44:0003 45:00000300 22:F7 20:"
        );
        assert!(matches!(d.show_region(0, 0, 0, 1), Err(Error::InvalidWindow)));
        assert!(matches!(d.show_region(32, 0, 8, 1), Err(Error::InvalidWindow)));
    }

    #[test]
    fn flip_mirrors_addresses_and_bits() {
        let (mut bw, mut red) = (vec![0u8; 4], vec![0u8; 4]);
        let mut d = full(&mut bw, &mut red, 16, 2);
        assert_eq!(
            since(&mut d, |d| d.set_flip(true, true).unwrap()),
            "11:00 44:0100 45:01000000 4E:01 4F:0100"
        );
        d.set_pixel(0, 0, BLACK);
        assert!(since(&mut d, |d| d.show().unwrap()).contains("24:FEFFFFFF"));
        assert_eq!(d.get_pixel(0, 0), BLACK);
    }

    #[test]
    fn sleep_and_wake() {
        let (mut bw, mut red) = (vec![0u8; 4], vec![0u8; 4]);
        let mut d = full(&mut bw, &mut red, 16, 2);
        assert_eq!(since(&mut d, |d| d.sleep(true).unwrap()), "10:01");
        assert_eq!(since(&mut d, |d| d.sleep(false).unwrap()), "10:03");
        d.show().unwrap();
        assert_eq!(d.inner.bus.resets, 2);
        d.wake().unwrap();
        assert_eq!(d.inner.bus.resets, 3);
    }

    #[test]
    fn settings_encode_registers() {
        let (mut bw, mut red) = (vec![0u8; 4], vec![0u8; 4]);
        let mut d = full(&mut bw, &mut red, 16, 2);
        assert_eq!(since(&mut d, |d| d.set_gate_scan(true, false, true).unwrap()), "01:010005");
        assert_eq!(since(&mut d, |d| d.set_gate_voltage(20.0).unwrap()), "03:17");
        assert_eq!(since(&mut d, |d| d.set_gate_voltage(10.0).unwrap()), "03:03");
        assert_eq!(since(&mut d, |d| d.set_source_voltage(15.0, 5.0, -15.0).unwrap()), "04:41A832");
        assert_eq!(since(&mut d, |d| d.set_source_voltage(17.0, 2.4, -17.0).unwrap()), "04:4B8E3A");
        assert_eq!(since(&mut d, |d| d.set_source_voltage(9.0, 8.8, -5.0).unwrap()), "04:23CE0A");
        assert_eq!(since(&mut d, |d| d.set_source_voltage(8.95, 8.85, -5.0).unwrap()), "04:23CE0A");
        assert!(matches!(d.set_source_voltage(5.0, 6.0, -15.0), Err(Error::InvalidVoltage)));
        assert_eq!(since(&mut d, |d| d.set_vcom(-0.2).unwrap()), "2C:08");
        assert_eq!(since(&mut d, |d| d.set_vcom(-3.0).unwrap()), "2C:78");
        assert_eq!(since(&mut d, |d| d.set_border(0xC0).unwrap()), "3C:C0");
        assert_eq!(since(&mut d, |d| d.set_soft_start(1, 2, 3, 4).unwrap()), "0C:01020304");
        assert_eq!(since(&mut d, |d| d.set_temperature_sensor(false).unwrap()), "18:48");
        assert_eq!(since(&mut d, |d| d.write_temperature(25.0).unwrap()), "1A:1900");
        assert_eq!(since(&mut d, |d| d.write_temperature(-25.0).unwrap()), "1A:E700");
        assert_eq!(since(&mut d, |d| d.write_temperature(0.5).unwrap()), "1A:0080");
        assert_eq!(since(&mut d, |d| d.set_source_output_mode(true).unwrap()), "21:0080");
        assert_eq!(since(&mut d, |d| d.send_command(0x7F, &[]).unwrap()), "7F:");
    }

    #[test]
    fn user_lut_selects_display_only_updates() {
        let (mut bw, mut red) = (vec![0u8; 4], vec![0u8; 4]);
        let mut d = full(&mut bw, &mut red, 16, 2);
        let mut lut = [0u8; 159];
        lut[153..].copy_from_slice(&[0x22, 0x17, 0x41, 0xA8, 0x32, 0x36]);
        assert!(matches!(d.write_lut(&lut[..100]), Err(Error::InvalidLut)));
        assert_eq!(since(&mut d, |d| d.write_lut(&lut[..153]).unwrap()), format!("32:{}", "00".repeat(153)));
        assert_eq!(since(&mut d, |d| d.refresh().unwrap()), "22:C7 20:");
        assert!(since(&mut d, |d| d.write_lut(&lut).unwrap()).ends_with(" 3F:22 03:17 04:41A832 2C:36"));
        d.set_update_mode(MODE_BW);
        assert_eq!(since(&mut d, |d| d.refresh().unwrap()), "22:CF 20:");
        d.wake().unwrap();
        assert_eq!(since(&mut d, |d| d.refresh().unwrap()), "22:FF 20:");
    }

    #[test]
    fn drawing_and_busy_timeout() {
        let (mut bw, mut red) = (vec![0u8; 16], vec![0u8; 16]);
        let mut d = full(&mut bw, &mut red, 16, 8);
        d.clear(RED);
        assert_eq!(d.get_pixel(5, 5), RED);
        d.clear(WHITE);
        d.draw_line(0, 0, 7, 7, BLACK);
        assert_eq!((d.get_pixel(3, 3), d.get_pixel(3, 4)), (BLACK, WHITE));
        d.clear(WHITE);
        d.draw_rect(1, 1, 4, 4, BLACK, false);
        assert_eq!((d.get_pixel(1, 1), d.get_pixel(2, 2)), (BLACK, WHITE));
        d.draw_rect(1, 1, 4, 4, RED, true);
        assert_eq!(d.get_pixel(2, 2), RED);
        d.clear(WHITE);
        d.blit(8, 0, &[0xA0], 4, 1, BLACK);
        assert_eq!((d.get_pixel(8, 0), d.get_pixel(9, 0), d.get_pixel(10, 0)), (BLACK, WHITE, BLACK));
        d.inner.bus.busy_stuck = true;
        assert!(matches!(d.wait_busy(Some(5)), Err(Error::BusyTimeout)));
        assert!(matches!(d.show(), Err(Error::BusyTimeout)));
        d.inner.bus.busy_stuck = false;
        d.show().unwrap();
    }
}
