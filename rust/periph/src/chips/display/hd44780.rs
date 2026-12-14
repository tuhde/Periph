//! HD44780 — character LCD controller/driver (also SPLC780D, AiP31068, RW1063).
//!
//! The driver is generic over a [`CharLcdBus`]: a PCF8574 I²C backpack, a 4-bit parallel GPIO
//! bus or a native I²C controller. It is write-only; every instruction is followed by a fixed
//! wait. The constructor runs the initialisation sequence: interface reset, backlight on,
//! function set, display off, clear, entry mode (increment, no shift), display on with cursor
//! and blink off.
//!
//! Contrast is set by the module's V0 potentiometer, not by software: a blank or solid-block
//! display is almost always contrast.
//!
//! See `specs/display/hd44780.md`.

use crate::connection::charlcd::CharLcdBus;

const CMD_CLEAR: u8 = 0x01;
const CMD_HOME: u8 = 0x02;
const CMD_ENTRY: u8 = 0x04;
const CMD_DISPLAY: u8 = 0x08;
const CMD_SHIFT: u8 = 0x10;
const CMD_FUNCTION: u8 = 0x20;
const CMD_CGRAM: u8 = 0x40;
const CMD_DDRAM: u8 = 0x80;

/// Character ROM variant of the module.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Rom {
    /// Japanese character set (most backpack modules).
    A00,
    /// European character set.
    A02,
}

/// Error type of the HD44780 driver.
#[derive(Debug)]
pub enum Error<E> {
    /// The link reported an error.
    Bus(E),
    /// Unsupported geometry, or a character index / row count out of range.
    InvalidArgument,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

/// Map a character to the character code of the ROM variant (`?` if unmapped).
fn char_code(c: char, rom: Rom) -> u8 {
    let cp = c as u32;
    if cp <= 0x0F {
        return cp as u8;
    }
    match rom {
        Rom::A00 => match cp {
            0x20..=0x5B | 0x5D..=0x7D => cp as u8,
            0xFF61..=0xFF9F => (cp - 0xFEC0) as u8,
            0x00A5 => 0x5C,
            0x2192 => 0x7E,
            0x2190 => 0x7F,
            0x00B0 => 0xDF,
            0x03B1 => 0xE0,
            0x00E4 => 0xE1,
            0x03B2 | 0x00DF => 0xE2,
            0x03B5 => 0xE3,
            0x00B5 | 0x03BC => 0xE4,
            0x03C3 => 0xE5,
            0x03C1 => 0xE6,
            0x221A => 0xE8,
            0x00A2 => 0xEC,
            0x00F1 => 0xEE,
            0x00F6 => 0xEF,
            0x03B8 => 0xF2,
            0x221E => 0xF3,
            0x03A9 => 0xF4,
            0x00FC => 0xF5,
            0x03A3 => 0xF6,
            0x03C0 => 0xF7,
            0x00F7 => 0xFD,
            0x2588 => 0xFF,
            _ => b'?',
        },
        Rom::A02 => match cp {
            0x20..=0x7E => cp as u8,
            0xA1..=0xA7 | 0xA9..=0xAB | 0xAE | 0xB0..=0xB3 | 0xB5..=0xB7 | 0xB9..=0xFF => cp as u8,
            0x2302 => 0x7F,
            0x2191 => 0x18,
            0x2193 => 0x19,
            0x2192 => 0x1A,
            0x2190 => 0x1B,
            0x2264 => 0x1C,
            0x2265 => 0x1D,
            0x03B1 => 0x90,
            0x03C0 => 0x93,
            0x03A3 => 0x94,
            0x03C3 => 0x95,
            0x03C4 => 0x97,
            0x0398 => 0x99,
            0x03A9 => 0x9A,
            0x03B4 => 0x9B,
            0x221E => 0x9C,
            0x2665 => 0x9D,
            0x03B5 => 0x9E,
            0x0192 => 0xA8,
            0x03C9 => 0xB8,
            0x03BC => 0xB5,
            _ => b'?',
        },
    }
}

/// HD44780 minimal driver — print text on a 16 × 2 (or 20 × 4) character LCD.
pub struct Hd44780Minimal<L> {
    bus: L,
    columns: u8,
    rows: u8,
    rom: Rom,
    tall: bool,
    display: u8,     // Display ON/OFF byte: D, C, B
    address: u8,     // tracked DDRAM address counter
    increment: bool, // entry mode I/D
}

impl<L: CharLcdBus> Hd44780Minimal<L> {
    /// Create the driver and initialise the display.
    ///
    /// # Arguments
    /// * `bus` — Link to the controller.
    /// * `columns` — Characters per row (usually 16).
    /// * `rows` — 1, 2 or 4; `columns * rows` must not exceed 80.
    /// * `rom` — Character ROM of the module.
    pub fn new(bus: L, columns: u8, rows: u8, rom: Rom) -> Result<Self, Error<L::Error>> {
        Self::with_font(bus, columns, rows, rom, false)
    }

    fn with_font(bus: L, columns: u8, rows: u8, rom: Rom, tall_font: bool) -> Result<Self, Error<L::Error>> {
        if !matches!(rows, 1 | 2 | 4) || columns < 1 || columns as u16 * rows as u16 > 80 {
            return Err(Error::InvalidArgument);
        }
        let mut s = Self {
            bus,
            columns,
            rows,
            rom,
            tall: tall_font && rows == 1,
            display: 0x0C,
            address: 0,
            increment: true,
        };
        s.bus.reset_interface()?;
        s.bus.set_backlight(true)?;
        let mut function = CMD_FUNCTION;
        if s.bus.interface_bits() == 8 {
            function |= 0x10;
        }
        if rows > 1 {
            function |= 0x08;
        }
        if s.tall {
            function |= 0x04;
        }
        s.command(function)?;
        s.command(CMD_DISPLAY)?;
        s.bus.write(CMD_CLEAR, false)?;
        s.bus.delay_ms(10);
        s.command(CMD_ENTRY | 0x02)?;
        s.command(s.display)?;
        Ok(s)
    }

    /// The link, e.g. to use its delays.
    pub fn bus_mut(&mut self) -> &mut L {
        &mut self.bus
    }

    /// Release the link.
    pub fn release(self) -> L {
        self.bus
    }

    fn command(&mut self, value: u8) -> Result<(), Error<L::Error>> {
        self.bus.write(value, false)?;
        if value <= 0x03 {
            self.bus.delay_ms(5);
        } else {
            self.bus.delay_us(100);
        }
        Ok(())
    }

    fn data(&mut self, value: u8) -> Result<(), Error<L::Error>> {
        self.bus.write(value, true)?;
        self.bus.delay_us(100);
        Ok(())
    }

    // Move the tracked address counter one cell, wrapping as the controller does.
    fn step(&mut self, forward: bool) {
        let mut address = self.address as i16 + if forward { 1 } else { -1 };
        if self.rows > 1 {
            if address == 0x28 {
                address = 0x40;
            } else if address == 0x68 || address < 0 {
                address = if forward { 0x00 } else { 0x67 };
            } else if address == 0x3F {
                address = 0x27;
            }
        } else if address >= 0x50 {
            address = 0x00;
        } else if address < 0 {
            address = 0x4F;
        }
        self.address = address as u8;
    }

    /// Clear the display (spaces, address 0, shift undone, entry direction increment).
    pub fn clear(&mut self) -> Result<(), Error<L::Error>> {
        self.command(CMD_CLEAR)?;
        self.address = 0;
        self.increment = true;
        Ok(())
    }

    /// Return the cursor to address 0 and undo a display shift; DDRAM is kept.
    pub fn home(&mut self) -> Result<(), Error<L::Error>> {
        self.command(CMD_HOME)?;
        self.address = 0;
        Ok(())
    }

    /// Move the cursor to (`col`, `row`). Out-of-range positions are ignored.
    pub fn set_cursor(&mut self, col: u8, row: u8) -> Result<(), Error<L::Error>> {
        if col >= self.columns || row >= self.rows {
            return Ok(());
        }
        let start = if row & 1 != 0 { 0x40 } else { 0x00 } + if row >= 2 { self.columns } else { 0 };
        self.address = start + col;
        self.command(CMD_DDRAM | self.address)
    }

    /// Write text at the cursor, one cell per code point, mapped to the ROM variant.
    ///
    /// Code points `0x00..=0x0F` pass through (CGRAM characters; newline and tab are not
    /// interpreted); characters the ROM does not have become `?`.
    pub fn write(&mut self, text: &str) -> Result<(), Error<L::Error>> {
        for c in text.chars() {
            self.write_char(char_code(c, self.rom))?;
        }
        Ok(())
    }

    /// Write one raw character code at the cursor.
    pub fn write_char(&mut self, code: u8) -> Result<(), Error<L::Error>> {
        self.data(code)?;
        self.step(self.increment);
        Ok(())
    }

    /// Move the cursor to (`col`, `row`) and write `text`.
    pub fn print_at(&mut self, col: u8, row: u8, text: &str) -> Result<(), Error<L::Error>> {
        self.set_cursor(col, row)?;
        self.write(text)
    }
}

/// HD44780 full driver — everything in [`Hd44780Minimal`] plus the 5 × 10 font, display /
/// cursor / blink control, backlight, entry mode, shifts, raw DDRAM addressing, user
/// characters (CGRAM) and raw instruction / data access.
pub struct Hd44780Full<L> {
    inner: Hd44780Minimal<L>,
}

impl<L: CharLcdBus> Hd44780Full<L> {
    /// Create the driver and initialise the display; `tall_font` (5 × 10) is only used with
    /// `rows == 1`. The other arguments are those of [`Hd44780Minimal::new`].
    pub fn new(bus: L, columns: u8, rows: u8, rom: Rom, tall_font: bool) -> Result<Self, Error<L::Error>> {
        Ok(Self { inner: Hd44780Minimal::with_font(bus, columns, rows, rom, tall_font)? })
    }

    /// See [`Hd44780Minimal::bus_mut`].
    pub fn bus_mut(&mut self) -> &mut L {
        self.inner.bus_mut()
    }

    /// See [`Hd44780Minimal::release`].
    pub fn release(self) -> L {
        self.inner.release()
    }

    /// See [`Hd44780Minimal::clear`].
    pub fn clear(&mut self) -> Result<(), Error<L::Error>> {
        self.inner.clear()
    }

    /// See [`Hd44780Minimal::home`].
    pub fn home(&mut self) -> Result<(), Error<L::Error>> {
        self.inner.home()
    }

    /// See [`Hd44780Minimal::set_cursor`].
    pub fn set_cursor(&mut self, col: u8, row: u8) -> Result<(), Error<L::Error>> {
        self.inner.set_cursor(col, row)
    }

    /// See [`Hd44780Minimal::write`].
    pub fn write(&mut self, text: &str) -> Result<(), Error<L::Error>> {
        self.inner.write(text)
    }

    /// See [`Hd44780Minimal::write_char`].
    pub fn write_char(&mut self, code: u8) -> Result<(), Error<L::Error>> {
        self.inner.write_char(code)
    }

    /// See [`Hd44780Minimal::print_at`].
    pub fn print_at(&mut self, col: u8, row: u8, text: &str) -> Result<(), Error<L::Error>> {
        self.inner.print_at(col, row, text)
    }

    /// Turn the display on or off (the DDRAM content is kept).
    pub fn display(&mut self, on: bool) -> Result<(), Error<L::Error>> {
        let d = if on { self.inner.display | 0x04 } else { self.inner.display & !0x04 };
        self.inner.display = d;
        self.inner.command(d)
    }

    /// Show or hide the underline cursor and the blinking block.
    pub fn cursor(&mut self, on: bool, blink: bool) -> Result<(), Error<L::Error>> {
        let d = (self.inner.display & 0x0C) | if on { 0x02 } else { 0 } | blink as u8;
        self.inner.display = d;
        self.inner.command(d)
    }

    /// Switch the backlight; ignored where the link has none.
    pub fn backlight(&mut self, on: bool) -> Result<(), Error<L::Error>> {
        Ok(self.inner.bus.set_backlight(on)?)
    }

    /// Set the cursor direction (`increment`) and the display shift on write (`shift`).
    pub fn set_entry_mode(&mut self, increment: bool, shift: bool) -> Result<(), Error<L::Error>> {
        self.inner.increment = increment;
        self.inner.command(CMD_ENTRY | if increment { 0x02 } else { 0 } | shift as u8)
    }

    /// Move the cursor one position without writing.
    pub fn shift_cursor(&mut self, right: bool) -> Result<(), Error<L::Error>> {
        self.inner.command(CMD_SHIFT | if right { 0x04 } else { 0 })?;
        self.inner.step(right);
        Ok(())
    }

    /// Shift every row of the display one position; DDRAM is unchanged.
    pub fn shift_display(&mut self, right: bool) -> Result<(), Error<L::Error>> {
        self.inner.command(CMD_SHIFT | 0x08 | if right { 0x04 } else { 0 })
    }

    /// Set the raw DDRAM address `0x00..=0x7F`, for text beyond the visible window.
    pub fn set_ddram_address(&mut self, address: u8) -> Result<(), Error<L::Error>> {
        self.inner.address = address & 0x7F;
        self.inner.command(CMD_DDRAM | self.inner.address)
    }

    /// Define a user character in CGRAM and restore the DDRAM address.
    ///
    /// It is shown by character code `index` (tall font: `index * 2`).
    ///
    /// # Arguments
    /// * `index` — 0..=7 (tall font: 0..=3).
    /// * `rows` — 8 row patterns of 5 bits, bit 4 = leftmost (tall font: 10 rows).
    pub fn create_char(&mut self, index: u8, rows: &[u8]) -> Result<(), Error<L::Error>> {
        let (count, chars, stride) = if self.inner.tall { (10, 4, 16) } else { (8, 8, 8) };
        if index >= chars || rows.len() != count {
            return Err(Error::InvalidArgument);
        }
        let base = index * stride;
        let increment = self.inner.increment;
        // With a decrementing address counter the pattern is written from its last row.
        let start = if increment { base } else { base + count as u8 - 1 };
        self.inner.command(CMD_CGRAM | start)?;
        for i in 0..count {
            let row = rows[if increment { i } else { count - 1 - i }];
            self.inner.data(row & 0x1F)?;
        }
        self.inner.command(CMD_DDRAM | self.inner.address)
    }

    /// Send a raw instruction; waits 5 ms for `0x01..=0x03`, else 100 µs. Bypasses the address
    /// tracking: call [`set_cursor`](Self::set_cursor) afterwards.
    pub fn send_command(&mut self, value: u8) -> Result<(), Error<L::Error>> {
        self.inner.command(value)
    }

    /// Send a raw data byte. Bypasses the address tracking.
    pub fn send_data(&mut self, value: u8) -> Result<(), Error<L::Error>> {
        self.inner.data(value)
    }
}

#[cfg(all(test, feature = "std"))]
mod tests {
    use super::*;
    use crate::connection::charlcd::{CharLcdEvent as Ev, CharLcdMock, I2cCharLcd, ParallelCharLcd, Pcf8574CharLcd, Pcf8574Pins};
    use std::cell::RefCell;
    use std::rc::Rc;
    use std::vec;
    use std::vec::Vec;

    type Full = Hd44780Full<CharLcdMock>;

    fn full(columns: u8, rows: u8, rom: Rom, tall: bool) -> Full {
        Hd44780Full::new(CharLcdMock::new(4, true), columns, rows, rom, tall).unwrap()
    }

    fn take(lcd: &mut Full) -> Vec<Ev> {
        core::mem::take(&mut lcd.bus_mut().events)
    }

    fn writes(events: Vec<Ev>) -> Vec<(bool, u8)> {
        events.iter().filter_map(|e| match *e { Ev::Write(rs, v) => Some((rs, v)), _ => None }).collect()
    }

    fn cmds(v: &[u8]) -> Vec<(bool, u8)> {
        v.iter().map(|&b| (false, b)).collect()
    }

    fn dats(v: &[u8]) -> Vec<(bool, u8)> {
        v.iter().map(|&b| (true, b)).collect()
    }

    #[test]
    fn init_sequence() {
        let mut lcd = full(16, 2, Rom::A00, false);
        assert_eq!(take(&mut lcd), vec![
            Ev::Reset, Ev::Backlight(true),
            Ev::Write(false, 0x28), Ev::DelayUs(100), Ev::Write(false, 0x08), Ev::DelayUs(100),
            Ev::Write(false, 0x01), Ev::DelayMs(10), Ev::Write(false, 0x06), Ev::DelayUs(100),
            Ev::Write(false, 0x0C), Ev::DelayUs(100),
        ]);
        let first = |bits, cols, rows, tall| {
            Hd44780Full::new(CharLcdMock::new(bits, true), cols, rows, Rom::A00, tall).unwrap().release().writes()[0].1
        };
        assert_eq!(first(8, 16, 2, false), 0x38);
        assert_eq!(first(4, 8, 1, false), 0x20);
        assert_eq!(first(4, 16, 1, true), 0x24);
        assert_eq!(first(4, 16, 2, true), 0x28);
    }

    #[test]
    fn bad_geometry() {
        for (cols, rows) in [(16, 3), (40, 4), (0, 2)] {
            assert!(Hd44780Minimal::new(CharLcdMock::new(4, true), cols, rows, Rom::A00).is_err());
        }
    }

    #[test]
    fn cursor_and_text() {
        let mut lcd = full(20, 4, Rom::A00, false);
        take(&mut lcd);
        for (row, start) in [0x00u8, 0x40, 0x14, 0x54].iter().enumerate() {
            lcd.set_cursor(2, row as u8).unwrap();
            assert_eq!(writes(take(&mut lcd)), cmds(&[0x80 | (start + 2)]));
        }
        lcd.set_cursor(20, 0).unwrap();
        lcd.set_cursor(0, 4).unwrap();
        assert!(take(&mut lcd).is_empty());
        lcd.clear().unwrap();
        assert_eq!(take(&mut lcd), vec![Ev::Write(false, 1), Ev::DelayMs(5)]);
        lcd.home().unwrap();
        assert_eq!(take(&mut lcd), vec![Ev::Write(false, 2), Ev::DelayMs(5)]);
        lcd.write("Hi").unwrap();
        assert_eq!(take(&mut lcd), vec![Ev::Write(true, b'H'), Ev::DelayUs(100), Ev::Write(true, b'i'), Ev::DelayUs(100)]);
        lcd.print_at(1, 1, "X").unwrap();
        lcd.write_char(0xF4).unwrap();
        assert_eq!(writes(take(&mut lcd)), [cmds(&[0xC1]), dats(&[0x58, 0xF4])].concat());
    }

    #[test]
    fn rom_a00() {
        let mut lcd = full(16, 2, Rom::A00, false);
        take(&mut lcd);
        lcd.write("\x00\x07\n\x10\\~}¥→←°αäβßεµμσρ√¢ñöθ∞ΩüΣπ÷█｡ﾟé").unwrap();
        let codes: Vec<u8> = writes(take(&mut lcd)).iter().map(|w| w.1).collect();
        assert_eq!(codes, vec![
            0x00, 0x07, 0x0A, 0x3F, 0x3F, 0x3F, 0x7D, 0x5C, 0x7E, 0x7F, 0xDF, 0xE0, 0xE1, 0xE2, 0xE2, 0xE3, 0xE4,
            0xE4, 0xE5, 0xE6, 0xE8, 0xEC, 0xEE, 0xEF, 0xF2, 0xF3, 0xF4, 0xF5, 0xF6, 0xF7, 0xFD, 0xFF, 0xA1, 0xDF,
            0x3F,
        ]);
    }

    #[test]
    fn rom_a02() {
        let mut lcd = full(16, 2, Rom::A02, false);
        take(&mut lcd);
        lcd.write("\\~⌂↑↓→←≤≥απΣστΘΩδ∞♥εƒωμµé°¨ÿ€").unwrap();
        let codes: Vec<u8> = writes(take(&mut lcd)).iter().map(|w| w.1).collect();
        assert_eq!(codes, vec![
            0x5C, 0x7E, 0x7F, 0x18, 0x19, 0x1A, 0x1B, 0x1C, 0x1D, 0x90, 0x93, 0x94, 0x95, 0x97, 0x99, 0x9A, 0x9B,
            0x9C, 0x9D, 0x9E, 0xA8, 0xB8, 0xB5, 0xB5, 0xE9, 0xB0, 0x3F, 0xFF, 0x3F,
        ]);
    }

    #[test]
    fn display_control() {
        let mut lcd = full(16, 2, Rom::A00, false);
        take(&mut lcd);
        lcd.display(false).unwrap();
        lcd.cursor(true, true).unwrap();
        lcd.display(true).unwrap();
        lcd.cursor(true, false).unwrap();
        lcd.cursor(false, true).unwrap();
        lcd.cursor(false, false).unwrap();
        assert_eq!(writes(take(&mut lcd)), cmds(&[0x08, 0x0B, 0x0F, 0x0E, 0x0D, 0x0C]));
        lcd.backlight(false).unwrap();
        assert_eq!(take(&mut lcd), vec![Ev::Backlight(false)]);
        lcd.set_entry_mode(true, true).unwrap();
        lcd.set_entry_mode(false, false).unwrap();
        lcd.shift_cursor(true).unwrap();
        lcd.shift_cursor(false).unwrap();
        lcd.shift_display(true).unwrap();
        lcd.shift_display(false).unwrap();
        assert_eq!(writes(take(&mut lcd)), cmds(&[0x07, 0x04, 0x14, 0x10, 0x1C, 0x18]));
        lcd.send_command(0x02).unwrap();
        lcd.send_command(0x80).unwrap();
        lcd.send_data(0x41).unwrap();
        assert_eq!(take(&mut lcd), vec![
            Ev::Write(false, 2), Ev::DelayMs(5), Ev::Write(false, 0x80), Ev::DelayUs(100),
            Ev::Write(true, 0x41), Ev::DelayUs(100),
        ]);
    }

    #[test]
    fn create_char_and_address_tracking() {
        let ramp = [1, 2, 3, 4, 5, 6, 7, 8];
        let mut lcd = full(16, 2, Rom::A00, false);
        lcd.set_cursor(3, 1).unwrap();
        lcd.write("ab").unwrap();
        take(&mut lcd);
        lcd.create_char(2, &[0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0xFF]).unwrap();
        assert_eq!(writes(take(&mut lcd)),
                   [cmds(&[0x50]), dats(&[0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x1F]), cmds(&[0xC5])].concat());

        fn restored(lcd: &mut Full) -> u8 {
            lcd.create_char(0, &[0; 8]).unwrap();
            writes(take(lcd)).last().unwrap().1 & 0x7F
        }
        lcd.shift_cursor(false).unwrap();
        assert_eq!(restored(&mut lcd), 0x44);
        lcd.clear().unwrap();
        assert_eq!(restored(&mut lcd), 0x00);
        lcd.set_ddram_address(0x27).unwrap();
        lcd.write_char(b' ').unwrap();
        assert_eq!(restored(&mut lcd), 0x40);
        lcd.set_ddram_address(0x67).unwrap();
        lcd.write_char(b' ').unwrap();
        assert_eq!(restored(&mut lcd), 0x00);
        lcd.shift_cursor(false).unwrap();
        assert_eq!(restored(&mut lcd), 0x67);
        lcd.home().unwrap();
        assert_eq!(restored(&mut lcd), 0x00);

        lcd.set_ddram_address(0x05).unwrap();
        lcd.set_entry_mode(false, false).unwrap();
        lcd.write_char(b' ').unwrap();
        take(&mut lcd);
        lcd.create_char(1, &ramp).unwrap();
        assert_eq!(writes(take(&mut lcd)), [cmds(&[0x4F]), dats(&[8, 7, 6, 5, 4, 3, 2, 1]), cmds(&[0x84])].concat());
        lcd.clear().unwrap();
        take(&mut lcd);
        lcd.create_char(1, &ramp).unwrap();
        assert_eq!(writes(take(&mut lcd))[0], (false, 0x48));
        assert!(lcd.create_char(8, &ramp).is_err());
        assert!(lcd.create_char(0, &ramp[..7]).is_err());

        let mut tall = full(16, 1, Rom::A00, true);
        take(&mut tall);
        let rows = [1, 2, 3, 4, 5, 6, 7, 8, 9, 10];
        tall.create_char(3, &rows).unwrap();
        assert_eq!(writes(take(&mut tall)), [cmds(&[0x70]), dats(&rows), cmds(&[0x80])].concat());
        assert!(tall.create_char(4, &rows).is_err());
        assert!(tall.create_char(0, &ramp).is_err());
    }

    // --- links ------------------------------------------------------------------------------

    #[derive(Clone, Debug, PartialEq)]
    enum Io {
        I2c(Vec<u8>),
        Pin(&'static str, bool),
        Ms(u32),
        Us(u32),
    }

    type Log = Rc<RefCell<Vec<Io>>>;

    struct I2cRec(Log);
    impl embedded_hal::i2c::ErrorType for I2cRec {
        type Error = core::convert::Infallible;
    }
    impl embedded_hal::i2c::I2c for I2cRec {
        fn transaction(&mut self, _addr: u8, ops: &mut [embedded_hal::i2c::Operation<'_>]) -> Result<(), Self::Error> {
            for op in ops {
                if let embedded_hal::i2c::Operation::Write(data) = op {
                    self.0.borrow_mut().push(Io::I2c(data.to_vec()));
                }
            }
            Ok(())
        }
    }

    struct PinRec(Log, &'static str);
    impl embedded_hal::digital::ErrorType for PinRec {
        type Error = core::convert::Infallible;
    }
    impl embedded_hal::digital::OutputPin for PinRec {
        fn set_low(&mut self) -> Result<(), Self::Error> {
            self.0.borrow_mut().push(Io::Pin(self.1, false));
            Ok(())
        }
        fn set_high(&mut self) -> Result<(), Self::Error> {
            self.0.borrow_mut().push(Io::Pin(self.1, true));
            Ok(())
        }
    }

    struct DelayRec(Log);
    impl embedded_hal::delay::DelayNs for DelayRec {
        fn delay_ns(&mut self, ns: u32) {
            self.0.borrow_mut().push(Io::Us(ns / 1000));
        }
        fn delay_us(&mut self, us: u32) {
            self.0.borrow_mut().push(Io::Us(us));
        }
        fn delay_ms(&mut self, ms: u32) {
            self.0.borrow_mut().push(Io::Ms(ms));
        }
    }

    fn drain(log: &Log) -> Vec<Io> {
        core::mem::take(&mut *log.borrow_mut())
    }

    fn i2c(bytes: &[u8]) -> Io {
        Io::I2c(bytes.to_vec())
    }

    #[test]
    fn pcf8574_link() {
        let log: Log = Default::default();
        let mut link = Pcf8574CharLcd::new(I2cRec(log.clone()), DelayRec(log.clone()), 0x27);
        assert!(link.interface_bits() == 4 && link.has_backlight());
        link.reset_interface().unwrap();
        let strobe3 = i2c(&[0x3C, 0x38]);
        assert_eq!(drain(&log), vec![
            i2c(&[0x08]), Io::Ms(50), strobe3.clone(), Io::Ms(5), strobe3.clone(), Io::Us(150),
            strobe3, Io::Us(150), i2c(&[0x2C, 0x28]), Io::Us(150),
        ]);
        link.write(0x28, false).unwrap();
        link.write(0x41, true).unwrap();
        link.write(0x42, true).unwrap();
        assert_eq!(drain(&log), vec![
            i2c(&[0x2C, 0x28, 0x8C, 0x88]), i2c(&[0x49, 0x4D, 0x49, 0x1D, 0x19]), i2c(&[0x4D, 0x49, 0x2D, 0x29]),
        ]);
        link.set_backlight(false).unwrap();
        link.write(0x41, true).unwrap();
        link.write(0x01, false).unwrap();
        assert_eq!(drain(&log), vec![i2c(&[0x01]), i2c(&[0x45, 0x41, 0x15, 0x11]), i2c(&[0x00, 0x04, 0x00, 0x14, 0x10])]);

        let pins = Pcf8574Pins { rs: 6, rw: 5, e: 4, backlight: 7, d4: 0, d5: 1, d6: 2, d7: 3 };
        let mut other = Pcf8574CharLcd::with_pins(I2cRec(log.clone()), DelayRec(log.clone()), 0x3F, pins);
        other.write(0xA5, true).unwrap();
        assert_eq!(drain(&log), vec![i2c(&[0xCA, 0xDA, 0xCA, 0xD5, 0xC5])]);
    }

    // (RS, nibble) on every falling edge of E.
    fn latched(events: &[Io]) -> Vec<(bool, u8)> {
        let (mut e, mut rs, mut d, mut out) = (false, false, [false; 4], Vec::new());
        for ev in events {
            if let Io::Pin(name, level) = *ev {
                match name {
                    "e" => {
                        if e && !level {
                            out.push((rs, (0..4).fold(0, |n, i| n | (d[i] as u8) << i)));
                        }
                        e = level;
                    }
                    "rs" => rs = level,
                    "d4" => d[0] = level,
                    "d5" => d[1] = level,
                    "d6" => d[2] = level,
                    "d7" => d[3] = level,
                    _ => {}
                }
            }
        }
        out
    }

    #[test]
    fn parallel_link() {
        let log: Log = Default::default();
        let pin = |name| PinRec(log.clone(), name);
        let mut link = ParallelCharLcd::new(pin("rs"), pin("e"), [pin("d4"), pin("d5"), pin("d6"), pin("d7")],
                                            Some(pin("bl")), DelayRec(log.clone()));
        assert!(link.interface_bits() == 4 && link.has_backlight());
        link.reset_interface().unwrap();
        let events = drain(&log);
        assert_eq!(latched(&events), vec![(false, 3), (false, 3), (false, 3), (false, 2)]);
        let waits: Vec<Io> = events.iter()
            .filter(|e| matches!(e, Io::Ms(_) | Io::Us(150)))
            .cloned()
            .collect();
        assert_eq!(waits, vec![Io::Ms(50), Io::Ms(5), Io::Us(150), Io::Us(150), Io::Us(150)]);
        assert!(events.contains(&Io::Pin("bl", true)));
        link.write(0xA5, true).unwrap();
        let events = drain(&log);
        assert_eq!(latched(&events), vec![(true, 0xA), (true, 0x5)]);
        assert_eq!(&events[..9], &[
            Io::Pin("rs", true), Io::Pin("d4", false), Io::Pin("d5", true), Io::Pin("d6", false),
            Io::Pin("d7", true), Io::Us(1), Io::Pin("e", true), Io::Us(1), Io::Pin("e", false),
        ]);
        link.set_backlight(false).unwrap();
        assert_eq!(drain(&log), vec![Io::Pin("bl", false)]);
        let bare = ParallelCharLcd::new(pin("rs"), pin("e"), [pin("d4"), pin("d5"), pin("d6"), pin("d7")],
                                        None, DelayRec(log.clone()));
        assert!(!bare.has_backlight());
    }

    #[test]
    fn native_i2c_link() {
        let log: Log = Default::default();
        let mut link = I2cCharLcd::new(I2cRec(log.clone()), DelayRec(log.clone()), 0x3E);
        link.write(0x38, false).unwrap();
        link.write(0x41, true).unwrap();
        link.set_backlight(true).unwrap();
        assert_eq!(drain(&log), vec![i2c(&[0x00, 0x38]), i2c(&[0x40, 0x41])]);
        assert!(link.interface_bits() == 8 && !link.has_backlight());
    }
}
