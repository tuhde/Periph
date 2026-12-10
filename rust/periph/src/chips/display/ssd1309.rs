//! SSD1309 — 128 x 64 OLED/PLED segment/common driver with controller (Solomon Systech), a command-compatible
//! sibling of the SSD1306 **without a charge pump**: the panel supply VCC (7..16 V) comes from the board, `0x8D`
//! is never sent and `external_vcc` must be `true`.
//!
//! The driver wraps the [`ssd1306`](super::ssd1306) driver (framebuffer, drawing, transports) and replaces the
//! commands that differ: the initialization profile (no charge pump, oscillator `0x70`, VCOMH `0x34`), the VCOMH
//! mask and the two scroll setups with their own interval table; it adds content scroll, GPIO and command lock.
//! Everything else is reached through `Deref` to the SSD1306 types. Addresses (`0x3C` / `0x3D`) and the 4-wire
//! SPI interface are those of the SSD1306.

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

pub use super::mono_oled::Error;
use super::mono_oled::{I2cBus, SpiBus, Transport};
pub use super::ssd1306::AddressingMode;
use super::ssd1306::{Profile, Ssd1306Full, Ssd1306Minimal};
use crate::connection::display::DisplayBus;

/// Initialization profile of the SSD1309: no charge pump, oscillator `0x70`, VCOMH `0x34`.
fn profile() -> Profile {
    let mut p = Profile::SSD1306;
    p.pump_on = None;
    p.clock = 0x70;
    p.vcomh = 0x34;
    p
}

/// SSD1309 minimal driver: the [`Ssd1306Minimal`] driver with the SSD1309 initialization (reachable through `Deref`).
pub struct Ssd1309Minimal<B> {
    inner: Ssd1306Minimal<B>,
}

impl<B> core::ops::Deref for Ssd1309Minimal<B> {
    type Target = Ssd1306Minimal<B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<B> core::ops::DerefMut for Ssd1309Minimal<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<I2C: I2c, D: DelayNs> Ssd1309Minimal<I2cBus<I2C, D>> {
    /// Create the driver on an I²C bus and run the initialisation sequence (about 100 ms).
    ///
    /// Arguments as for [`Ssd1306Minimal::new`]; `external_vcc` must be `true` (the chip has no charge pump).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a bad size or `external_vcc == false`, [`Error::Bus`] when a transfer fails.
    pub fn new(
        i2c: I2C,
        addr: u8,
        delay: D,
        width: usize,
        height: usize,
        external_vcc: bool,
    ) -> Result<Self, Error<I2C::Error>> {
        if !external_vcc {
            return Err(Error::InvalidArgument);
        }
        Ok(Self { inner: Ssd1306Minimal::with_profile(i2c, addr, delay, width, height, external_vcc, profile())? })
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }
}

impl<DB: DisplayBus> Ssd1309Minimal<SpiBus<DB>> {
    /// Create the driver on a 4-wire SPI display connection (arguments as for [`Ssd1309Minimal::new`]).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a bad size or `external_vcc == false`, [`Error::Bus`] when a transfer fails.
    pub fn new_spi(
        connection: DB,
        width: usize,
        height: usize,
        external_vcc: bool,
    ) -> Result<Self, Error<DB::Error>> {
        if !external_vcc {
            return Err(Error::InvalidArgument);
        }
        Ok(Self { inner: Ssd1306Minimal::with_profile_spi(connection, width, height, external_vcc, profile())? })
    }

    /// Release the display connection.
    pub fn release_spi(self) -> DB {
        self.inner.release_spi()
    }
}

/// SSD1309 full driver — [`Ssd1306Full`] (reachable through `Deref`) with the SSD1309 differences: VCOMH mask,
/// no charge pump, column-windowed scroll setups with their own interval table, and the new content scroll,
/// GPIO and command lock.
pub struct Ssd1309Full<B> {
    inner: Ssd1306Full<B>,
}

impl<B> core::ops::Deref for Ssd1309Full<B> {
    type Target = Ssd1306Full<B>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<B> core::ops::DerefMut for Ssd1309Full<B> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

/// SSD1309 over 4-wire SPI — minimal driver (create it with `new_spi`).
pub type Ssd1309SpiMinimal<DB> = Ssd1309Minimal<SpiBus<DB>>;
/// SSD1309 over 4-wire SPI — full driver (create it with `new_spi`).
pub type Ssd1309SpiFull<DB> = Ssd1309Full<SpiBus<DB>>;

impl<I2C: I2c, D: DelayNs> Ssd1309Full<I2cBus<I2C, D>> {
    /// Create the driver on an I²C bus and run the initialisation sequence (arguments as for
    /// [`Ssd1309Minimal::new`]).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a bad size or `external_vcc == false`, [`Error::Bus`] when a transfer fails.
    pub fn new(
        i2c: I2C,
        addr: u8,
        delay: D,
        width: usize,
        height: usize,
        external_vcc: bool,
    ) -> Result<Self, Error<I2C::Error>> {
        if !external_vcc {
            return Err(Error::InvalidArgument);
        }
        Ok(Self { inner: Ssd1306Full::with_profile(i2c, addr, delay, width, height, external_vcc, profile())? })
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }
}

impl<DB: DisplayBus> Ssd1309Full<SpiBus<DB>> {
    /// Create the driver on a 4-wire SPI display connection (arguments as for [`Ssd1309Minimal::new_spi`]).
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for a bad size or `external_vcc == false`, [`Error::Bus`] when a transfer fails.
    pub fn new_spi(
        connection: DB,
        width: usize,
        height: usize,
        external_vcc: bool,
    ) -> Result<Self, Error<DB::Error>> {
        if !external_vcc {
            return Err(Error::InvalidArgument);
        }
        Ok(Self { inner: Ssd1306Full::with_profile_spi(connection, width, height, external_vcc, profile())? })
    }

    /// Release the display connection.
    pub fn release_spi(self) -> DB {
        self.inner.release_spi()
    }
}

impl<B: Transport> Ssd1309Full<B> {
    /// Set the VCOMH deselect level (only bits 5:2 used; reset `0x34`).
    pub fn set_vcomh(&mut self, value: u8) -> Result<(), Error<B::Error>> {
        self.inner.command(&[0xDB, value & 0x3C])
    }

    /// The SSD1309 has no charge pump: nothing is sent for `enabled == false`.
    ///
    /// # Errors
    ///
    /// [`Error::Unsupported`] for `enabled == true`.
    pub fn set_charge_pump(&mut self, enabled: bool) -> Result<(), Error<B::Error>> {
        if enabled {
            Err(Error::Unsupported)
        } else {
            Ok(())
        }
    }

    /// Set up a horizontal scroll, one column per step (start with `scroll_start`); `interval` is a table index
    /// 0..=7 = 5, 64, 128, 256, 2, 3, 4, 1 frames; the scrolled columns are `start_col..=end_col`.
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
            0x00,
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
            0x00,
            start_col & 0x7F,
            end_col & 0x7F,
        ])?;
        self.inner.delay_ms(20);
        Ok(())
    }

    /// Configure the GPIO pin: 0 HiZ / input off, 1 HiZ / input on, 2 output low (reset), 3 output high.
    pub fn set_gpio(&mut self, mode: u8) -> Result<(), Error<B::Error>> {
        self.inner.command(&[0xDC, mode & 3])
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

    fn full(setup: Vec<u8>, extra: Vec<Tx>) -> Ssd1309Full<I2cBus<I2cMock, NoopDelay>> {
        let mut tx = init_tx(setup);
        tx.extend(extra);
        Ssd1309Full::new(I2cMock::new(&tx), A, NoopDelay::new(), 128, 64, true).unwrap()
    }

    fn finish(chip: Ssd1309Full<I2cBus<I2cMock, NoopDelay>>) {
        let (mut i2c, _) = chip.release();
        i2c.done();
    }


    fn setup_default() -> Vec<u8> {
        vec![
            0x00, 0xAE, 0xD5, 0x70, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x20, 0x02, 0xA0, 0xC0, 0xDA, 0x12, 0x81, 0x7F, 0xD9,
            0x22, 0xDB, 0x34, 0xA4, 0xA6,
        ]
    }

    #[test]
    fn init_sequence_has_no_charge_pump() {
        let chip = Ssd1309Minimal::new(I2cMock::new(&init_tx(setup_default())), A, NoopDelay::new(), 128, 64, true).unwrap();
        assert_eq!((chip.width(), chip.height()), (128, 64));
        let (mut i2c, _) = chip.release();
        i2c.done();
    }

    #[test]
    fn external_vcc_false_is_rejected() {
        let r = Ssd1309SpiFull::new_spi(MockBus { events: vec![] }, 128, 64, false);
        assert!(matches!(r, Err(Error::InvalidArgument)));
        let r = Ssd1309SpiMinimal::new_spi(MockBus { events: vec![] }, 128, 64, false);
        assert!(matches!(r, Err(Error::InvalidArgument)));
    }

    #[test]
    fn overridden_commands() {
        let mut chip = full(setup_default(), vec![
            cmd(&[0xDB, 0x3C]),
            cmd(&[0xDB, 0x34]),
            cmd(&[0x26, 0x00, 0, 7, 7, 0x00, 0x00, 0x7F]),
            cmd(&[0x27, 0x00, 1, 4, 3, 0x00, 8, 120]),
            cmd(&[0x29, 0x01, 0, 6, 7, 5, 0x00, 0x7F]),
            cmd(&[0x2A, 0x00, 2, 0, 4, 1, 4, 100]),
            cmd(&[0x81, 0x00]),
            cmd(&[0xD9, 0x52]),
        ]);
        chip.set_vcomh(0xFF).unwrap();
        chip.set_vcomh(0x34).unwrap();
        chip.set_charge_pump(false).unwrap();
        assert!(matches!(chip.set_charge_pump(true), Err(Error::Unsupported)));
        chip.set_scroll_horizontal(true, 0, 7, 7, 0, 127).unwrap();
        chip.set_scroll_horizontal(false, 1, 3, 4, 8, 120).unwrap();
        chip.set_scroll_vertical(true, 0, 7, 6, 5, 1, 0, 127).unwrap();
        chip.set_scroll_vertical(false, 2, 4, 0, 1, 0, 4, 100).unwrap();
        chip.set_contrast(0).unwrap();
        chip.set_precharge(2, 5).unwrap();
        finish(chip);
    }

    #[test]
    fn new_commands() {
        let mut chip = full(setup_default(), vec![
            cmd(&[0x2D, 0x00, 2, 0x01, 5, 0x00, 8, 120]),
            cmd(&[0x2C, 0x00, 0, 0x01, 7, 0x00, 0, 127]),
            cmd(&[0xDC, 0x03]),
            cmd(&[0xDC, 0x00]),
            cmd(&[0xFD, 0x16]),
            cmd(&[0xFD, 0x12]),
            cmd(&[0xAF]),
            cmd(&[0xE3, 0xE3]),
        ]);
        chip.scroll_content(false, 2, 5, 8, 120).unwrap();
        chip.scroll_content(true, 0, 7, 0, 127).unwrap();
        chip.set_gpio(3).unwrap();
        chip.set_gpio(0).unwrap();
        chip.set_command_lock(true).unwrap();
        chip.set_command_lock(false).unwrap();
        chip.set_display(true).unwrap();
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
        let chip = Ssd1309SpiFull::new_spi(MockBus { events: vec![] }, 128, 64, true).unwrap();
        let ev = chip.release_spi().events;
        assert_eq!(ev[0], Ev::Reset);
        let cmds: Vec<u8> = ev.iter().filter_map(|e| if let Ev::Cmd(c) = e { Some(*c) } else { None }).collect();
        assert_eq!(&cmds[..22], &setup_default()[1..]);
        assert_eq!(*cmds.last().unwrap(), 0xAF);
        let data = ev.iter().filter(|e| matches!(e, Ev::Data(128))).count();
        assert_eq!(data, 8);
    }
}
