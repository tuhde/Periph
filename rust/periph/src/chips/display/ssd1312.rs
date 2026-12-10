//! SSD1312 — 128 x 64 OLED/PLED segment/common driver with controller (Solomon Systech), a largely
//! command-compatible sibling of the SSD1306 (used on transparent OLED modules) with its own charge pump codes
//! (`0x12` / `0x52` / `0x72` / `0x92`), COM-Page and SEG-Page addressing modes and no documented scroll commands.
//!
//! The driver wraps the [`ssd1306`](super::ssd1306) driver (framebuffer, drawing, transports) and replaces the
//! commands that differ: the initialization profile (20 ms wait before the reset, pump byte `0x12`, optional
//! `0xAD` IREF selection), contrast range, pre-charge units, VCOMH mask, charge pump voltage, the SEG pin
//! configuration (`set_com_config`) and the addressing modes. The scroll methods return [`Error::Unsupported`].
//! Everything else is reached through `Deref` to the SSD1306 types. Addresses (`0x3C` / `0x3D`) and the 4-wire
//! SPI interface are those of the SSD1306.

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

pub use super::mono_oled::Error;
use super::mono_oled::{I2cBus, SpiBus, Transport};
use super::ssd1306::{AddressingMode, Profile, Ssd1306Full, Ssd1306Minimal};
use crate::connection::display::DisplayBus;

/// Initialization profile of the SSD1312: charge pump byte `0x12`, 20 ms wait before the reset (t0), optional internal IREF.
fn profile(internal_iref: bool) -> Profile {
    let mut p = Profile::SSD1306;
    p.pump_on = Some(0x12);
    p.pre_reset_ms = 20;
    if internal_iref {
        p.extra = [0xAD, 0x50];
        p.extra_len = 2;
    }
    p
}

/// Pre-charge nibble of the SSD1312: units of 2 DCLK, 1..=15.
fn precharge_code(dclk: u8) -> u8 {
    ((dclk as u16 + 1) / 2).clamp(1, 15) as u8
}

/// Charge pump output voltage of [`Ssd1312Full::set_charge_pump`].
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PumpVoltage {
    /// 7.5 V (`0x12`).
    V7_5,
    /// 8.0 V (`0x52`).
    V8_0,
    /// 9.0 V (`0x72`).
    V9_0,
    /// 10.0 V (`0x92`).
    V10_0,
}

/// RAM addressing mode of the SSD1312 (there is no horizontal mode).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Addressing {
    /// Page addressing (`0x20 0x02`, reset default, used by `show`).
    Page,
    /// COM-Page H-mode (`0x20 0x01`), the SSD1306's vertical addressing; `show` uses the vertical procedure.
    Vertical,
    /// SEG-Page H-mode (`0x20 0x09`): raw data only, `show` is refused until another mode is selected.
    SegPage,
}

/// SSD1312 minimal driver: the [`Ssd1306Minimal`] driver with the SSD1312 initialization (reachable through `Deref`).
pub struct Ssd1312Minimal<B> {
    inner: Ssd1306Minimal<B>,
}

impl<B> core::ops::Deref for Ssd1312Minimal<B> {
    type Target = Ssd1306Minimal<B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<B> core::ops::DerefMut for Ssd1312Minimal<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<I2C: I2c, D: DelayNs> Ssd1312Minimal<I2cBus<I2C, D>> {
    /// Create the driver on an I²C bus and run the initialisation sequence (about 120 ms).
    ///
    /// Arguments as for [`Ssd1306Minimal::new`], plus `internal_iref` (`true` selects the internal IREF, `0xAD 0x50`).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a bad size, [`Error::Bus`] when a transfer fails.
    pub fn new(
        i2c: I2C,
        addr: u8,
        delay: D,
        width: usize,
        height: usize,
        external_vcc: bool,
        internal_iref: bool,
    ) -> Result<Self, Error<I2C::Error>> {
        Ok(Self {
            inner: Ssd1306Minimal::with_profile(i2c, addr, delay, width, height, external_vcc, profile(internal_iref))?,
        })
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }
}

impl<DB: DisplayBus> Ssd1312Minimal<SpiBus<DB>> {
    /// Create the driver on a 4-wire SPI display connection (arguments as for [`Ssd1312Minimal::new`]).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a bad size, [`Error::Bus`] when a transfer fails.
    pub fn new_spi(
        connection: DB,
        width: usize,
        height: usize,
        external_vcc: bool,
        internal_iref: bool,
    ) -> Result<Self, Error<DB::Error>> {
        Ok(Self {
            inner: Ssd1306Minimal::with_profile_spi(connection, width, height, external_vcc, profile(internal_iref))?,
        })
    }

    /// Release the display connection.
    pub fn release_spi(self) -> DB {
        self.inner.release_spi()
    }
}

/// SSD1312 full driver — [`Ssd1306Full`] (reachable through `Deref`) with the SSD1312 differences: contrast
/// range, pre-charge units, VCOMH mask, charge pump voltages, SEG pin configuration, addressing modes, no
/// scrolling, and the new internal IREF and command lock.
pub struct Ssd1312Full<B> {
    inner: Ssd1306Full<B>,
    seg_page: bool,
}

impl<B> core::ops::Deref for Ssd1312Full<B> {
    type Target = Ssd1306Full<B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<B> core::ops::DerefMut for Ssd1312Full<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

/// SSD1312 over 4-wire SPI — minimal driver (create it with `new_spi`).
pub type Ssd1312SpiMinimal<DB> = Ssd1312Minimal<SpiBus<DB>>;
/// SSD1312 over 4-wire SPI — full driver (create it with `new_spi`).
pub type Ssd1312SpiFull<DB> = Ssd1312Full<SpiBus<DB>>;

impl<I2C: I2c, D: DelayNs> Ssd1312Full<I2cBus<I2C, D>> {
    /// Create the driver on an I²C bus and run the initialisation sequence (arguments as for
    /// [`Ssd1312Minimal::new`]).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a bad size, [`Error::Bus`] when a transfer fails.
    pub fn new(
        i2c: I2C,
        addr: u8,
        delay: D,
        width: usize,
        height: usize,
        external_vcc: bool,
        internal_iref: bool,
    ) -> Result<Self, Error<I2C::Error>> {
        let inner = Ssd1306Full::with_profile(i2c, addr, delay, width, height, external_vcc, profile(internal_iref))?;
        Ok(Self { inner, seg_page: false })
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }
}

impl<DB: DisplayBus> Ssd1312Full<SpiBus<DB>> {
    /// Create the driver on a 4-wire SPI display connection (arguments as for [`Ssd1312Minimal::new_spi`]).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a bad size, [`Error::Bus`] when a transfer fails.
    pub fn new_spi(
        connection: DB,
        width: usize,
        height: usize,
        external_vcc: bool,
        internal_iref: bool,
    ) -> Result<Self, Error<DB::Error>> {
        let inner = Ssd1306Full::with_profile_spi(connection, width, height, external_vcc, profile(internal_iref))?;
        Ok(Self { inner, seg_page: false })
    }

    /// Release the display connection.
    pub fn release_spi(self) -> DB {
        self.inner.release_spi()
    }
}

impl<B: Transport> Ssd1312Full<B> {
    /// Write the whole framebuffer to the display RAM (page or COM-Page H addressing).
    ///
    /// # Errors
    ///
    /// [`Error::Unsupported`] in SEG-Page mode (raw data only), [`Error::ScrollActive`] is not possible (no scrolling),
    /// [`Error::Bus`] if a transfer fails.
    pub fn show(&mut self) -> Result<(), Error<B::Error>> {
        if self.seg_page {
            return Err(Error::Unsupported);
        }
        self.inner.show()
    }

    /// Write one framebuffer page to the display RAM.
    ///
    /// # Errors
    ///
    /// [`Error::Unsupported`] in SEG-Page mode, [`Error::Bus`] if a transfer fails.
    pub fn show_page(&mut self, page: u8) -> Result<(), Error<B::Error>> {
        if self.seg_page {
            return Err(Error::Unsupported);
        }
        self.inner.show_page(page)
    }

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
    pub fn set_charge_pump(&mut self, enabled: bool, voltage: PumpVoltage) -> Result<(), Error<B::Error>> {
        let code = if !enabled {
            0x10
        } else {
            match voltage {
                PumpVoltage::V7_5 => 0x12,
                PumpVoltage::V8_0 => 0x52,
                PumpVoltage::V9_0 => 0x72,
                PumpVoltage::V10_0 => 0x92,
            }
        };
        self.inner.command(&[0x8D, code])
    }

    /// Select the SEG pin configuration (`0xDA`; the name is kept for API compatibility): `alternative` = odd / even
    /// (reset), otherwise sequential; `swap` swaps SEG left / right.
    pub fn set_com_config(&mut self, alternative: bool, swap: bool) -> Result<(), Error<B::Error>> {
        self.inner.command(&[0xDA, if alternative { 0x10 } else { 0 } | if swap { 0x20 } else { 0 }])
    }

    /// Select the RAM addressing mode: page (reset), COM-Page H-mode (`Vertical`) or SEG-Page H-mode (raw data only).
    pub fn set_addressing_mode(&mut self, mode: Addressing) -> Result<(), Error<B::Error>> {
        let (inner_mode, code) = match mode {
            Addressing::Page => (AddressingMode::Page, 0x02),
            Addressing::Vertical => (AddressingMode::Vertical, 0x01),
            Addressing::SegPage => (AddressingMode::Vertical, 0x09),
        };
        self.inner.command(&[0x20, code])?;
        self.seg_page = mode == Addressing::SegPage;
        self.inner.set_mode(inner_mode);
        Ok(())
    }

    /// Not supported: the scrolling commands are not documented for the SSD1312.
    ///
    /// # Errors
    ///
    /// Always [`Error::Unsupported`]; nothing is sent.
    pub fn set_scroll_horizontal(&mut self, _right: bool, _start_page: u8, _end_page: u8, _interval: u8) -> Result<(), Error<B::Error>> {
        Err(Error::Unsupported)
    }

    /// Not supported (see [`set_scroll_horizontal`](Self::set_scroll_horizontal)).
    ///
    /// # Errors
    ///
    /// Always [`Error::Unsupported`]; nothing is sent.
    pub fn set_scroll_vertical(
        &mut self,
        _right: bool,
        _start_page: u8,
        _end_page: u8,
        _interval: u8,
        _rows: u8,
    ) -> Result<(), Error<B::Error>> {
        Err(Error::Unsupported)
    }

    /// Not supported (see [`set_scroll_horizontal`](Self::set_scroll_horizontal)).
    ///
    /// # Errors
    ///
    /// Always [`Error::Unsupported`]; nothing is sent.
    pub fn set_scroll_area(&mut self, _top_fixed: u8, _scroll_rows: u8) -> Result<(), Error<B::Error>> {
        Err(Error::Unsupported)
    }

    /// Not supported (see [`set_scroll_horizontal`](Self::set_scroll_horizontal)).
    ///
    /// # Errors
    ///
    /// Always [`Error::Unsupported`]; nothing is sent.
    pub fn scroll_start(&mut self) -> Result<(), Error<B::Error>> {
        Err(Error::Unsupported)
    }

    /// Not supported (see [`set_scroll_horizontal`](Self::set_scroll_horizontal)).
    ///
    /// # Errors
    ///
    /// Always [`Error::Unsupported`]; nothing is sent.
    pub fn scroll_stop(&mut self) -> Result<(), Error<B::Error>> {
        Err(Error::Unsupported)
    }

    /// Select the internal (`0xAD 0x50`) or the external (`0xAD 0x40`) IREF; send with the display off.
    pub fn set_internal_iref(&mut self, enabled: bool) -> Result<(), Error<B::Error>> {
        self.inner.command(&[0xAD, if enabled { 0x50 } else { 0x40 }])
    }

    /// Lock (`0xFD 0x16`) or unlock (`0xFD 0x12`) the command interface; while locked the chip ignores everything
    /// but the unlock.
    pub fn set_command_lock(&mut self, lock: bool) -> Result<(), Error<B::Error>> {
        self.inner.command(&[0xFD, if lock { 0x16 } else { 0x12 }])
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

    fn full(setup: Vec<u8>, extra: Vec<Tx>) -> Ssd1312Full<I2cBus<I2cMock, NoopDelay>> {
        let mut tx = init_tx(setup);
        tx.extend(extra);
        Ssd1312Full::new(I2cMock::new(&tx), A, NoopDelay::new(), 128, 64, false, false).unwrap()
    }

    fn finish(chip: Ssd1312Full<I2cBus<I2cMock, NoopDelay>>) {
        let (mut i2c, _) = chip.release();
        i2c.done();
    }


    fn setup_default() -> Vec<u8> {
        vec![
            0x00, 0xAE, 0xD5, 0x80, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x8D, 0x12, 0x20, 0x02, 0xA0, 0xC0, 0xDA, 0x12, 0x81,
            0x7F, 0xD9, 0x22, 0xDB, 0x20, 0xA4, 0xA6,
        ]
    }

    #[test]
    fn init_sequence_pump_and_iref() {
        let chip = Ssd1312Minimal::new(I2cMock::new(&init_tx(setup_default())), A, NoopDelay::new(), 128, 64, false, false).unwrap();
        assert_eq!((chip.width(), chip.height()), (128, 64));
        let (mut i2c, _) = chip.release();
        i2c.done();
        let mut s = setup_default();
        s.splice(23..23, [0xAD, 0x50]);
        let chip = Ssd1312Minimal::new(I2cMock::new(&init_tx(s)), A, NoopDelay::new(), 128, 64, false, true).unwrap();
        let (mut i2c, _) = chip.release();
        i2c.done();
        let mut s = setup_default();
        s[10] = 0x10;
        let chip = Ssd1312Minimal::new(I2cMock::new(&init_tx(s)), A, NoopDelay::new(), 128, 64, true, false).unwrap();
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
            cmd(&[0xDB, 0x30]),
            cmd(&[0x8D, 0x12]),
            cmd(&[0x8D, 0x52]),
            cmd(&[0x8D, 0x72]),
            cmd(&[0x8D, 0x92]),
            cmd(&[0x8D, 0x10]),
            cmd(&[0xDA, 0x10]),
            cmd(&[0xDA, 0x00]),
            cmd(&[0xDA, 0x30]),
        ]);
        chip.set_contrast(0x55).unwrap();
        chip.set_contrast(0).unwrap();
        chip.set_precharge(4, 10).unwrap();
        chip.set_precharge(3, 5).unwrap();
        chip.set_vcomh(0xFF).unwrap();
        chip.set_charge_pump(true, PumpVoltage::V7_5).unwrap();
        chip.set_charge_pump(true, PumpVoltage::V8_0).unwrap();
        chip.set_charge_pump(true, PumpVoltage::V9_0).unwrap();
        chip.set_charge_pump(true, PumpVoltage::V10_0).unwrap();
        chip.set_charge_pump(false, PumpVoltage::V10_0).unwrap();
        chip.set_com_config(true, false).unwrap();
        chip.set_com_config(false, false).unwrap();
        chip.set_com_config(true, true).unwrap();
        finish(chip);
    }

    #[test]
    fn addressing_modes_and_seg_page_guard() {
        let mut extra = vec![cmd(&[0x20, 0x01]), cmd(&[0x21, 0, 127, 0x22, 0, 7])];
        extra.extend(data_tx(&[0u8; 1024]));
        extra.push(cmd(&[0x20, 0x09]));
        extra.push(cmd(&[0x20, 0x02]));
        for p in 0..8 {
            extra.push(Tx::write(A, addr(p)));
            extra.extend(data_tx(&[0u8; 128]));
        }
        let mut chip = full(setup_default(), extra);
        chip.set_addressing_mode(Addressing::Vertical).unwrap();
        chip.show().unwrap();
        chip.set_addressing_mode(Addressing::SegPage).unwrap();
        assert!(matches!(chip.show(), Err(Error::Unsupported)));
        assert!(matches!(chip.show_page(0), Err(Error::Unsupported)));
        chip.set_addressing_mode(Addressing::Page).unwrap();
        chip.show().unwrap();
        finish(chip);
    }

    #[test]
    fn scrolling_is_unsupported_and_sends_nothing() {
        let mut chip = full(setup_default(), vec![cmd(&[0xFD, 0x16]), cmd(&[0xFD, 0x12]), cmd(&[0xAD, 0x50]), cmd(&[0xAD, 0x40])]);
        assert!(matches!(chip.set_scroll_horizontal(true, 0, 7, 0), Err(Error::Unsupported)));
        assert!(matches!(chip.set_scroll_vertical(true, 0, 7, 0, 1), Err(Error::Unsupported)));
        assert!(matches!(chip.set_scroll_area(0, 8), Err(Error::Unsupported)));
        assert!(matches!(chip.scroll_start(), Err(Error::Unsupported)));
        assert!(matches!(chip.scroll_stop(), Err(Error::Unsupported)));
        chip.set_command_lock(true).unwrap();
        chip.set_command_lock(false).unwrap();
        chip.set_internal_iref(true).unwrap();
        chip.set_internal_iref(false).unwrap();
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
        let chip = Ssd1312SpiFull::new_spi(MockBus { events: vec![] }, 128, 64, false, true).unwrap();
        let ev = chip.release_spi().events;
        assert_eq!(ev[0], Ev::Reset);
        let cmds: Vec<u8> = ev.iter().filter_map(|e| if let Ev::Cmd(c) = e { Some(*c) } else { None }).collect();
        let mut want = setup_default()[1..].to_vec();
        want.splice(22..22, [0xAD, 0x50]);
        assert_eq!(&cmds[..26], &want[..]);
        assert_eq!(*cmds.last().unwrap(), 0xAF);
        let data = ev.iter().filter(|e| matches!(e, Ev::Data(128))).count();
        assert_eq!(data, 8);
    }
}
