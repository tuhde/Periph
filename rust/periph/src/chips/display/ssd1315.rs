//! SSD1315 — 128 x 64 OLED/PLED segment/common driver with controller (Solomon Systech), a command-compatible
//! sibling of the SSD1306 with a 0x94 / 0x95 charge pump, internal IREF, column-windowed scrolling, content
//! scroll, fade / blink and zoom.
//!
//! The driver wraps the [`ssd1306`](super::ssd1306) driver (framebuffer, drawing, transports) and replaces the
//! commands that differ: the initialization profile (20 ms wait before the reset, optional `0xAD` IREF selection),
//! contrast range, pre-charge units (units of 2 DCLK), VCOMH mask, charge pump voltage and the two scroll setups.
//! Everything else is reached through `Deref` to the SSD1306 types. Connections, addresses (`0x3C` / `0x3D`) and
//! the 4-wire SPI interface are those of the SSD1306.

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

pub use super::mono_oled::Error;
use super::mono_oled::{I2cBus, SpiBus, Transport};
pub use super::ssd1306::AddressingMode;
use super::ssd1306::{Profile, Ssd1306Full, Ssd1306Minimal};
use crate::connection::display::DisplayBus;

/// Initialization profile of the SSD1315: 20 ms wait before the reset (t0), optional internal IREF selection.
fn profile(internal_iref: Option<u8>) -> Option<Profile> {
    let mut p = Profile::SSD1306;
    p.pre_reset_ms = 20;
    match internal_iref {
        None => {}
        Some(0) => {
            p.extra = [0xAD, 0x10];
            p.extra_len = 2;
        }
        Some(1) => {
            p.extra = [0xAD, 0x30];
            p.extra_len = 2;
        }
        Some(_) => return None,
    }
    Some(p)
}

/// Pre-charge nibble of the SSD1315: units of 2 DCLK, 1..=15.
fn precharge_code(dclk: u8) -> u8 {
    ((dclk as u16 + 1) / 2).clamp(1, 15) as u8
}

/// Charge pump output voltage of [`Ssd1315Full::set_charge_pump`].
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PumpVoltage {
    /// 7.5 V (`0x14`).
    V7_5,
    /// 8.5 V (`0x94`, needs VBAT >= 3.6 V).
    V8_5,
    /// 9.0 V (`0x95`, needs VBAT >= 3.8 V).
    V9_0,
}

/// Fade / blink mode of [`Ssd1315Full::set_fade`].
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum FadeMode {
    /// Disabled; the output follows the RAM again.
    Off,
    /// Fade out to all pixels off.
    Fade,
    /// Fade out, then fade in, repeating.
    Blink,
}

/// SSD1315 minimal driver: the [`Ssd1306Minimal`] driver with the SSD1315 initialization (reachable through `Deref`).
pub struct Ssd1315Minimal<B> {
    inner: Ssd1306Minimal<B>,
}

impl<B> core::ops::Deref for Ssd1315Minimal<B> {
    type Target = Ssd1306Minimal<B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<B> core::ops::DerefMut for Ssd1315Minimal<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<I2C: I2c, D: DelayNs> Ssd1315Minimal<I2cBus<I2C, D>> {
    /// Create the driver on an I²C bus and run the initialisation sequence (about 120 ms).
    ///
    /// Arguments as for [`Ssd1306Minimal::new`], plus `internal_iref`: `None` keeps the external IREF resistor
    /// (reset state), `Some(0)` selects the internal IREF of 19 µA, `Some(1)` the internal IREF of 30 µA.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a bad size or `internal_iref`, [`Error::Bus`] when a transfer fails.
    pub fn new(
        i2c: I2C,
        addr: u8,
        delay: D,
        width: usize,
        height: usize,
        external_vcc: bool,
        internal_iref: Option<u8>,
    ) -> Result<Self, Error<I2C::Error>> {
        let p = profile(internal_iref).ok_or(Error::InvalidArgument)?;
        Ok(Self { inner: Ssd1306Minimal::with_profile(i2c, addr, delay, width, height, external_vcc, p)? })
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }
}

impl<DB: DisplayBus> Ssd1315Minimal<SpiBus<DB>> {
    /// Create the driver on a 4-wire SPI display connection (arguments as for [`Ssd1315Minimal::new`]).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a bad size or `internal_iref`, [`Error::Bus`] when a transfer fails.
    pub fn new_spi(
        connection: DB,
        width: usize,
        height: usize,
        external_vcc: bool,
        internal_iref: Option<u8>,
    ) -> Result<Self, Error<DB::Error>> {
        let p = profile(internal_iref).ok_or(Error::InvalidArgument)?;
        Ok(Self { inner: Ssd1306Minimal::with_profile_spi(connection, width, height, external_vcc, p)? })
    }

    /// Release the display connection.
    pub fn release_spi(self) -> DB {
        self.inner.release_spi()
    }
}

/// SSD1315 full driver — [`Ssd1306Full`] (reachable through `Deref`) with the SSD1315 differences: contrast
/// range, pre-charge units, VCOMH mask, charge pump voltages, column-windowed scroll setups, and the new
/// internal IREF, content scroll, fade / blink and zoom.
pub struct Ssd1315Full<B> {
    inner: Ssd1306Full<B>,
    com_alternative: bool,
}

impl<B> core::ops::Deref for Ssd1315Full<B> {
    type Target = Ssd1306Full<B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<B> core::ops::DerefMut for Ssd1315Full<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

/// SSD1315 over 4-wire SPI — minimal driver (create it with `new_spi`).
pub type Ssd1315SpiMinimal<DB> = Ssd1315Minimal<SpiBus<DB>>;
/// SSD1315 over 4-wire SPI — full driver (create it with `new_spi`).
pub type Ssd1315SpiFull<DB> = Ssd1315Full<SpiBus<DB>>;

impl<I2C: I2c, D: DelayNs> Ssd1315Full<I2cBus<I2C, D>> {
    /// Create the driver on an I²C bus and run the initialisation sequence (arguments as for
    /// [`Ssd1315Minimal::new`]).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a bad size or `internal_iref`, [`Error::Bus`] when a transfer fails.
    pub fn new(
        i2c: I2C,
        addr: u8,
        delay: D,
        width: usize,
        height: usize,
        external_vcc: bool,
        internal_iref: Option<u8>,
    ) -> Result<Self, Error<I2C::Error>> {
        let p = profile(internal_iref).ok_or(Error::InvalidArgument)?;
        let inner = Ssd1306Full::with_profile(i2c, addr, delay, width, height, external_vcc, p)?;
        Ok(Self { inner, com_alternative: height > 32 })
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }
}

impl<DB: DisplayBus> Ssd1315Full<SpiBus<DB>> {
    /// Create the driver on a 4-wire SPI display connection (arguments as for [`Ssd1315Minimal::new_spi`]).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a bad size or `internal_iref`, [`Error::Bus`] when a transfer fails.
    pub fn new_spi(
        connection: DB,
        width: usize,
        height: usize,
        external_vcc: bool,
        internal_iref: Option<u8>,
    ) -> Result<Self, Error<DB::Error>> {
        let p = profile(internal_iref).ok_or(Error::InvalidArgument)?;
        let inner = Ssd1306Full::with_profile_spi(connection, width, height, external_vcc, p)?;
        Ok(Self { inner, com_alternative: height > 32 })
    }

    /// Release the display connection.
    pub fn release_spi(self) -> DB {
        self.inner.release_spi()
    }
}

impl<B: Transport> Ssd1315Full<B> {
    /// Set the segment output current; `0x00` is invalid on this chip and is raised to 1 (1..=255, reset `0x7F`).
    pub fn set_contrast(&mut self, value: u8) -> Result<(), Error<B::Error>> {
        self.inner.command(&[0x81, value.max(1)])
    }

    /// Set the pre-charge phase periods in DCLK (the chip counts units of 2 DCLK; odd values round up), 2..=30
    /// each (reset 4 + 4).
    pub fn set_precharge(&mut self, phase1: u8, phase2: u8) -> Result<(), Error<B::Error>> {
        self.inner.command(&[0xD9, (precharge_code(phase2) << 4) | precharge_code(phase1)])
    }

    /// Set the VCOMH deselect level (only bits 5:4 used; reset `0x20`).
    pub fn set_vcomh(&mut self, value: u8) -> Result<(), Error<B::Error>> {
        self.inner.command(&[0xDB, value & 0x30])
    }

    /// Enable or disable the internal charge pump; takes effect with the display on (send before `set_display(true)`).
    /// 8.5 V needs VBAT >= 3.6 V, 9.0 V needs VBAT >= 3.8 V.
    pub fn set_charge_pump(&mut self, enabled: bool, voltage: PumpVoltage) -> Result<(), Error<B::Error>> {
        let code = if !enabled {
            0x10
        } else {
            match voltage {
                PumpVoltage::V7_5 => 0x14,
                PumpVoltage::V8_5 => 0x94,
                PumpVoltage::V9_0 => 0x95,
            }
        };
        self.inner.command(&[0x8D, code])
    }

    /// Select the COM pin configuration: alternative (`true`, reset) or sequential; `remap` enables the COM left /
    /// right remap. Zoom needs the alternative configuration; the choice is remembered.
    pub fn set_com_config(&mut self, alternative: bool, remap: bool) -> Result<(), Error<B::Error>> {
        self.com_alternative = alternative;
        self.inner.set_com_config(alternative, remap)
    }

    /// Set up a horizontal scroll, one column per step (start with `scroll_start`); `interval` is a table index
    /// 0..=7 = 6, 32, 64, 128, 3, 4, 5, 2 frames; the scrolled columns are `start_col..=end_col`.
    pub fn set_scroll_horizontal(
        &mut self,
        right: bool,
        start_page: u8,
        end_page: u8,
        interval: u8,
        start_col: u8,
        end_col: u8,
    ) -> Result<(), Error<B::Error>> {
        self.inner.command(&[
            if right { 0x26 } else { 0x27 },
            0x00,
            start_page & 7,
            interval & 7,
            end_page & 7,
            start_col & 0x7F,
            end_col & 0x7F,
        ])
    }

    /// Set up a vertical + horizontal scroll: `rows` 0..=63 per step (0 = pure horizontal), `columns` 1 = also one
    /// column per step, the scrolled columns are `start_col..=end_col`.
    #[allow(clippy::too_many_arguments)]
    pub fn set_scroll_vertical(
        &mut self,
        right: bool,
        start_page: u8,
        end_page: u8,
        interval: u8,
        rows: u8,
        columns: u8,
        start_col: u8,
        end_col: u8,
    ) -> Result<(), Error<B::Error>> {
        self.inner.command(&[
            if right { 0x29 } else { 0x2A },
            u8::from(columns != 0),
            start_page & 7,
            interval & 7,
            end_page & 7,
            rows & 0x3F,
            start_col & 0x7F,
            end_col & 0x7F,
        ])
    }

    /// Select the internal (`enabled`) or the external IREF; `microamps` 19 or 30. Send with the display off.
    pub fn set_internal_iref(&mut self, enabled: bool, microamps: u8) -> Result<(), Error<B::Error>> {
        self.inner.command(&[0xAD, if enabled { 0x10 } else { 0x00 } | if microamps == 30 { 0x20 } else { 0x00 }])
    }

    /// Scroll the RAM content of a window by exactly one column; the host then writes the new column at the window
    /// edge. Waits 20 ms (two frame periods) before returning, so consecutive calls are safe.
    pub fn scroll_content(
        &mut self,
        right: bool,
        start_page: u8,
        end_page: u8,
        start_col: u8,
        end_col: u8,
    ) -> Result<(), Error<B::Error>> {
        self.inner.command(&[
            if right { 0x2C } else { 0x2D },
            0x00,
            start_page & 7,
            0x01,
            end_page & 7,
            start_col & 0x7F,
            end_col & 0x7F,
        ])?;
        self.inner.delay_ms(20);
        Ok(())
    }

    /// Fade out / blink the whole display; `interval` 0..=15 (one step takes `8 * (interval + 1)` frames).
    pub fn set_fade(&mut self, mode: FadeMode, interval: u8) -> Result<(), Error<B::Error>> {
        let code = match mode {
            FadeMode::Off => 0x00,
            FadeMode::Fade => 0x20,
            FadeMode::Blink => 0x30,
        };
        self.inner.command(&[0x23, code | (interval & 0x0F)])
    }

    /// Zoom in: rows 0..=31 are shown on two display rows each.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] when zooming in while the sequential COM configuration is active.
    pub fn set_zoom(&mut self, on: bool) -> Result<(), Error<B::Error>> {
        if on && !self.com_alternative {
            return Err(Error::InvalidArgument);
        }
        self.inner.command(&[0xD6, u8::from(on)])
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use super::super::mono_oled::I2C_CHUNK;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as Tx};

    const A: u8 = 0x3C;

    fn addr(page: u8) -> Vec<u8> {
        vec![0x00, 0xB0 | page, 0x00, 0x10]
    }

    fn data_tx(data: &[u8]) -> Vec<Tx> {
        data.chunks(I2C_CHUNK - 1)
            .map(|c| {
                let mut v = vec![0x40];
                v.extend_from_slice(c);
                Tx::write(A, v)
            })
            .collect()
    }

    /// Transactions of a complete initialisation with the given setup stream (128 x 64).
    fn init_tx(setup: Vec<u8>) -> Vec<Tx> {
        let mut v = vec![Tx::write(A, setup)];
        for p in 0..8 {
            v.push(Tx::write(A, addr(p)));
            v.extend(data_tx(&[0u8; 128]));
        }
        v.push(Tx::write(A, vec![0x00, 0xAF]));
        v
    }

    fn cmd(bytes: &[u8]) -> Tx {
        let mut v = vec![0x00];
        v.extend_from_slice(bytes);
        Tx::write(A, v)
    }

    fn full(setup: Vec<u8>, extra: Vec<Tx>) -> Ssd1315Full<I2cBus<I2cMock, NoopDelay>> {
        let mut tx = init_tx(setup);
        tx.extend(extra);
        Ssd1315Full::new(I2cMock::new(&tx), A, NoopDelay::new(), 128, 64, false, None).unwrap()
    }

    fn finish(chip: Ssd1315Full<I2cBus<I2cMock, NoopDelay>>) {
        let (mut i2c, _) = chip.release();
        i2c.done();
    }

    fn setup_default() -> Vec<u8> {
        vec![
            0x00, 0xAE, 0xD5, 0x80, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x8D, 0x14, 0x20, 0x02, 0xA0, 0xC0, 0xDA, 0x12, 0x81,
            0x7F, 0xD9, 0x22, 0xDB, 0x20, 0xA4, 0xA6,
        ]
    }

    #[test]
    fn init_sequence_default_and_iref() {
        let chip = Ssd1315Minimal::new(I2cMock::new(&init_tx(setup_default())), A, NoopDelay::new(), 128, 64, false, None).unwrap();
        assert_eq!((chip.width(), chip.height()), (128, 64));
        let (mut i2c, _) = chip.release();
        i2c.done();
        for (iref, byte) in [(0u8, 0x10u8), (1, 0x30)] {
            let mut s = setup_default();
            s.splice(23..23, [0xAD, byte]);
            let chip = Ssd1315Minimal::new(I2cMock::new(&init_tx(s)), A, NoopDelay::new(), 128, 64, false, Some(iref)).unwrap();
            let (mut i2c, _) = chip.release();
            i2c.done();
        }
        let r = Ssd1315SpiMinimal::new_spi(MockBus { events: vec![] }, 128, 64, false, Some(2));
        assert!(matches!(r, Err(Error::InvalidArgument)));
    }

    #[test]
    fn external_vcc_turns_the_pump_off() {
        let mut s = setup_default();
        s[10] = 0x10;
        let chip = Ssd1315Minimal::new(I2cMock::new(&init_tx(s)), A, NoopDelay::new(), 128, 64, true, None).unwrap();
        let (mut i2c, _) = chip.release();
        i2c.done();
    }

    #[test]
    fn overridden_commands() {
        let mut chip = full(setup_default(), vec![
            cmd(&[0x81, 0x55]),
            cmd(&[0x81, 0x01]),
            cmd(&[0xD9, 0x52]),
            cmd(&[0xD9, 0x32]),
            cmd(&[0xD9, 0xFF]),
            cmd(&[0xDB, 0x30]),
            cmd(&[0x8D, 0x14]),
            cmd(&[0x8D, 0x94]),
            cmd(&[0x8D, 0x95]),
            cmd(&[0x8D, 0x10]),
            cmd(&[0x26, 0x00, 0, 7, 7, 0x00, 0x7F]),
            cmd(&[0x27, 0x00, 1, 4, 3, 8, 120]),
            cmd(&[0x29, 0x01, 0, 6, 7, 5, 0x00, 0x7F]),
            cmd(&[0x2A, 0x00, 2, 0, 4, 1, 4, 100]),
        ]);
        chip.set_contrast(0x55).unwrap();
        chip.set_contrast(0).unwrap();
        chip.set_precharge(4, 10).unwrap();
        chip.set_precharge(3, 5).unwrap();
        chip.set_precharge(30, 30).unwrap();
        chip.set_vcomh(0xFF).unwrap();
        chip.set_charge_pump(true, PumpVoltage::V7_5).unwrap();
        chip.set_charge_pump(true, PumpVoltage::V8_5).unwrap();
        chip.set_charge_pump(true, PumpVoltage::V9_0).unwrap();
        chip.set_charge_pump(false, PumpVoltage::V9_0).unwrap();
        chip.set_scroll_horizontal(true, 0, 7, 7, 0, 127).unwrap();
        chip.set_scroll_horizontal(false, 1, 3, 4, 8, 120).unwrap();
        chip.set_scroll_vertical(true, 0, 7, 6, 5, 1, 0, 127).unwrap();
        chip.set_scroll_vertical(false, 2, 4, 0, 1, 0, 4, 100).unwrap();
        finish(chip);
    }

    #[test]
    fn new_commands_and_zoom_rule() {
        let mut chip = full(setup_default(), vec![
            cmd(&[0xAD, 0x10]),
            cmd(&[0xAD, 0x30]),
            cmd(&[0xAD, 0x00]),
            cmd(&[0x2D, 0x00, 2, 0x01, 5, 8, 120]),
            cmd(&[0x2C, 0x00, 0, 0x01, 7, 0, 127]),
            cmd(&[0x23, 0x23]),
            cmd(&[0x23, 0x3F]),
            cmd(&[0x23, 0x00]),
            cmd(&[0xD6, 0x01]),
            cmd(&[0xD6, 0x00]),
            cmd(&[0xDA, 0x02]),
            cmd(&[0xDA, 0x12]),
            cmd(&[0xD6, 0x01]),
        ]);
        chip.set_internal_iref(true, 19).unwrap();
        chip.set_internal_iref(true, 30).unwrap();
        chip.set_internal_iref(false, 19).unwrap();
        chip.scroll_content(false, 2, 5, 8, 120).unwrap();
        chip.scroll_content(true, 0, 7, 0, 127).unwrap();
        chip.set_fade(FadeMode::Fade, 3).unwrap();
        chip.set_fade(FadeMode::Blink, 15).unwrap();
        chip.set_fade(FadeMode::Off, 0).unwrap();
        chip.set_zoom(true).unwrap();
        chip.set_zoom(false).unwrap();
        chip.set_com_config(false, false).unwrap();
        assert!(matches!(chip.set_zoom(true), Err(Error::InvalidArgument)));
        chip.set_com_config(true, false).unwrap();
        chip.set_zoom(true).unwrap();
        finish(chip);
    }

    #[test]
    fn inherited_commands_work() {
        let mut chip = full(setup_default(), vec![cmd(&[0xAF]), cmd(&[0xA7]), cmd(&[0xE3, 0xE3])]);
        chip.set_display(true).unwrap();
        chip.set_invert(true).unwrap();
        chip.send_command(&[0xE3, 0xE3]).unwrap();
        chip.set_pixel(3, 10, true);
        assert!(chip.get_pixel(3, 10));
        finish(chip);
    }

    // ---- SPI (4-wire) via a display bus ---------------------------------------------------

    use crate::connection::display::{DisplayBus, DisplayError};

    #[derive(Debug, PartialEq)]
    enum Ev {
        Reset,
        Cmd(u8),
        Data(usize),
    }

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
        fn send_command(&mut self, cmd: u8, data: &[u8]) -> Result<(), Self::Error> {
            assert!(data.is_empty());
            self.events.push(Ev::Cmd(cmd));
            Ok(())
        }
        fn send_data(&mut self, data: &[u8]) -> Result<(), Self::Error> {
            self.events.push(Ev::Data(data.len()));
            Ok(())
        }
        fn read_data(&mut self, _: &mut [u8]) -> Result<(), Self::Error> {
            Err(DisplayError::ReadUnavailable)
        }
    }

    #[test]
    fn spi_init_stream_and_commands() {
        let chip = Ssd1315SpiFull::new_spi(MockBus { events: vec![] }, 128, 64, false, None).unwrap();
        let ev = chip.release_spi().events;
        assert_eq!(ev[0], Ev::Reset);
        let cmds: Vec<u8> = ev.iter().filter_map(|e| if let Ev::Cmd(c) = e { Some(*c) } else { None }).collect();
        assert_eq!(&cmds[..24], &setup_default()[1..]);
        assert_eq!(*cmds.last().unwrap(), 0xAF);
        let data = ev.iter().filter(|e| matches!(e, Ev::Data(128))).count();
        assert_eq!(data, 8);
    }
}
