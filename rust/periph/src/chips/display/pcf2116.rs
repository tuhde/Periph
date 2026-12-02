//! PCF2116 — character LCD controller/driver (NXP / Philips PCF2116 / PCF2114 family).
//!
//! Communicates over I²C (address 0x3A when SA0 = VSS, 0x3B when SA0 = VDD, 100 kHz maximum).
//! The chip has an HD44780-style instruction set but no register map: every transaction starts
//! with a control byte (`Co RS R/W 0 0 0 0 0`). The driver uses plain I²C writes with `Co = 0`:
//! `0x00` followed by an instruction byte, or `0x40` followed by data bytes. It never reads the
//! busy flag (except in [`Pcf2116Full::read_busy`]); every instruction is followed by a fixed
//! wait (40 µs, 2 ms after Clear / Return Home).
//!
//! The default layout is 2 lines × 24 characters (PCF2116x, MUX 1:32, G = 0: the LCD voltage is
//! set by the external V0 input). DDRAM lines are not consecutive, so the cursor does not wrap
//! to the next line.
//!
//! ## Constants
//!
//! Addresses: [`ADDR_SA0_LOW`], [`ADDR_SA0_HIGH`]. Default size: [`COLUMNS`], [`ROWS`].
//!
//! The constants are not re-exported from `chips::display` (the sibling PCF8576 / PCF8578
//! drivers use overlapping names); reach them as `chips::display::pcf2116::...`.
//!
//! See `specs/display/pcf2116.md`.

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

/// I²C address with SA0 = VSS.
pub const ADDR_SA0_LOW: u8 = 0x3A;
/// I²C address with SA0 = VDD.
pub const ADDR_SA0_HIGH: u8 = 0x3B;
/// Characters per line of the default 2 × 24 layout.
pub const COLUMNS: u8 = 24;
/// Lines of the default 2 × 24 layout.
pub const ROWS: u8 = 2;

const CTRL_INSTR: u8 = 0x00;
const CTRL_DATA: u8 = 0x40;
const CTRL_READ_INSTR: u8 = 0x20; // Co = 0, RS = 0, R/W = 1

const CMD_CLEAR: u8 = 0x01;
const CMD_HOME: u8 = 0x02;
const CMD_ENTRY: u8 = 0x04;
const CMD_DISPLAY: u8 = 0x08;
const CMD_SHIFT: u8 = 0x10;
const CMD_FUNCTION: u8 = 0x20;
const CMD_CGRAM: u8 = 0x40;
const CMD_DDRAM: u8 = 0x80;

const CHUNK: usize = 128; // data bytes per transaction

/// Display layout (Function set N, M bits).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Layout {
    /// 1 line × 24 characters, MUX 1:16 (PCF2116x).
    OneLine24,
    /// 2 lines × 12 characters, MUX 1:16 (PCF2114x).
    TwoLines12,
    /// 2 lines × 24 characters, MUX 1:32 (default).
    TwoLines24,
    /// 4 lines × 12 characters, MUX 1:32.
    FourLines12,
}

impl Layout {
    // (N, M, columns, DDRAM line start addresses, lines)
    fn params(self) -> (u8, u8, u8, [u8; 4], u8) {
        match self {
            Layout::OneLine24 => (0, 0, 24, [0x00, 0, 0, 0], 1),
            Layout::TwoLines12 => (0, 0, 12, [0x00, 0x40, 0, 0], 2),
            Layout::TwoLines24 => (1, 0, 24, [0x00, 0x40, 0, 0], 2),
            Layout::FourLines12 => (1, 1, 12, [0x00, 0x20, 0x40, 0x60], 4),
        }
    }
}

/// Error type of the PCF2116 driver.
#[derive(Debug)]
pub enum Error<E> {
    /// The I²C bus reported an error.
    Bus(E),
    /// An argument was out of range (character index, number of row patterns).
    InvalidArgument,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

/// PCF2116 minimal driver — print text on a 2 × 24 character LCD.
///
/// Default: 2 lines × 24 characters, MUX 1:32, G = 0, display on, cursor off, blink off,
/// increment, no shift.
pub struct Pcf2116Minimal<I2C, D> {
    i2c: I2C,
    delay: D,
    addr: u8,
    n: u8,
    m: u8,
    g: u8,
    columns: u8,
    lines: u8,
    starts: [u8; 4],
    display: u8,
    entry: u8,
}

impl<I2C: I2c, D: DelayNs> Pcf2116Minimal<I2C, D> {
    /// Create the driver; no bus traffic until [`init`](Self::init).
    ///
    /// # Arguments
    /// * `i2c` — Configured I²C bus (100 kHz maximum).
    /// * `delay` — Delay provider for the instruction waits.
    /// * `addr` — 7-bit I²C address (0x3A or 0x3B).
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self::with_layout(i2c, delay, addr, Layout::TwoLines24, false)
    }

    fn with_layout(i2c: I2C, delay: D, addr: u8, layout: Layout, generator: bool) -> Self {
        let mut s = Self {
            i2c,
            delay,
            addr,
            n: 0,
            m: 0,
            g: 0,
            columns: 0,
            lines: 0,
            starts: [0; 4],
            display: 0x0C,
            entry: 0x06,
        };
        s.set_layout(layout, generator);
        s
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        (self.i2c, self.delay)
    }

    fn set_layout(&mut self, layout: Layout, generator: bool) {
        let (n, m, columns, starts, lines) = layout.params();
        self.n = n;
        self.m = m;
        self.columns = columns;
        self.starts = starts;
        self.lines = lines;
        self.g = generator as u8;
    }

    fn function_byte(&self) -> u8 {
        CMD_FUNCTION | (self.n << 3) | (self.m << 2) | (self.g << 1)
    }

    fn instr(&mut self, byte: u8, wait_us: u32) -> Result<(), Error<I2C::Error>> {
        self.i2c.write(self.addr, &[CTRL_INSTR, byte])?;
        if wait_us >= 1000 {
            self.delay.delay_ms(wait_us / 1000);
        } else {
            self.delay.delay_us(wait_us);
        }
        Ok(())
    }

    fn data(&mut self, codes: &[u8]) -> Result<(), Error<I2C::Error>> {
        let mut buf = [0u8; 1 + CHUNK];
        buf[0] = CTRL_DATA;
        for chunk in codes.chunks(CHUNK) {
            buf[1..=chunk.len()].copy_from_slice(chunk);
            self.i2c.write(self.addr, &buf[..=chunk.len()])?;
            self.delay.delay_us(40);
        }
        Ok(())
    }

    fn init_sequence(&mut self) -> Result<(), Error<I2C::Error>> {
        self.delay.delay_ms(2); // internal power-up reset
        let f = self.function_byte();
        self.instr(f, 40)?;
        let d = self.display;
        self.instr(d, 40)?;
        self.instr(CMD_CLEAR, 2000)?;
        let e = self.entry;
        self.instr(e, 40)
    }

    /// Run the initialisation sequence: wait 2 ms, Function set, Display control (display on,
    /// cursor off), Clear display, Entry mode (increment, no shift).
    pub fn init(&mut self) -> Result<(), Error<I2C::Error>> {
        self.init_sequence()
    }

    /// Clear the display (Clear display, 2 ms); the cursor goes to the top left.
    pub fn clear(&mut self) -> Result<(), Error<I2C::Error>> {
        self.instr(CMD_CLEAR, 2000)
    }

    /// Return the cursor (and a shifted display) to the home position (waits 2 ms).
    pub fn home(&mut self) -> Result<(), Error<I2C::Error>> {
        self.instr(CMD_HOME, 2000)
    }

    /// Move the cursor to (`col`, `row`). Out-of-range positions are ignored.
    ///
    /// # Arguments
    /// * `col` — Column, 0 .. columns − 1.
    /// * `row` — Row, 0 .. lines − 1.
    pub fn set_cursor(&mut self, col: i32, row: i32) -> Result<(), Error<I2C::Error>> {
        if col < 0 || row < 0 || col >= i32::from(self.columns) || row >= i32::from(self.lines) {
            return Ok(());
        }
        let addr = self.starts[row as usize] + col as u8;
        self.instr(CMD_DDRAM | addr, 40)
    }

    /// Write text at the cursor in one data transaction per 128 characters.
    ///
    /// ASCII 0x20 .. 0x7E is written as is; any other character becomes `?`. The cursor does
    /// not wrap to the next line (the DDRAM lines are not consecutive).
    pub fn write(&mut self, text: &str) -> Result<(), Error<I2C::Error>> {
        let mut buf = [0u8; CHUNK];
        let mut n = 0;
        for c in text.chars() {
            let code = c as u32;
            buf[n] = if (0x20..=0x7E).contains(&code) { code as u8 } else { 0x3F };
            n += 1;
            if n == CHUNK {
                self.data(&buf[..n])?;
                n = 0;
            }
        }
        if n > 0 {
            self.data(&buf[..n])?;
        }
        Ok(())
    }

    /// Write one raw character code (including the CGRAM codes 0..15) at the cursor.
    pub fn write_char(&mut self, code: u8) -> Result<(), Error<I2C::Error>> {
        self.data(&[code])
    }

    /// Move the cursor to (`col`, `row`) and write `text`.
    pub fn print_at(&mut self, col: i32, row: i32, text: &str) -> Result<(), Error<I2C::Error>> {
        self.set_cursor(col, row)?;
        self.write(text)
    }
}

/// PCF2116 full interface — extends Minimal with the four layouts of the PCF2116x / PCF2114x
/// family, the voltage generator bit, display control (on/off, cursor, blink, entry mode,
/// shifts), 16 user characters (CGRAM), raw character writes, the initialisation-by-instruction
/// sequence and the optional busy-flag read-back.
pub struct Pcf2116Full<I2C, D> {
    inner: Pcf2116Minimal<I2C, D>,
    cgram: [u8; 128],
}

impl<I2C: I2c, D: DelayNs> Pcf2116Full<I2C, D> {
    /// Create the driver with the default 2 × 24 layout; no bus traffic until
    /// [`init`](Self::init).
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self::with_layout(i2c, delay, addr, Layout::TwoLines24, false)
    }

    /// Create the driver with an explicit layout and voltage generator bit.
    pub fn with_layout(i2c: I2C, delay: D, addr: u8, layout: Layout, generator: bool) -> Self {
        Self { inner: Pcf2116Minimal::with_layout(i2c, delay, addr, layout, generator), cgram: [0; 128] }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }

    /// Run the initialisation sequence (see [`Pcf2116Minimal::init`]).
    pub fn init(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.init()
    }

    /// Clear the display (see [`Pcf2116Minimal::clear`]).
    pub fn clear(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.clear()
    }

    /// Return home (see [`Pcf2116Minimal::home`]).
    pub fn home(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.home()
    }

    /// Move the cursor (see [`Pcf2116Minimal::set_cursor`]).
    pub fn set_cursor(&mut self, col: i32, row: i32) -> Result<(), Error<I2C::Error>> {
        self.inner.set_cursor(col, row)
    }

    /// Write text at the cursor (see [`Pcf2116Minimal::write`]).
    pub fn write(&mut self, text: &str) -> Result<(), Error<I2C::Error>> {
        self.inner.write(text)
    }

    /// Write one raw character code (see [`Pcf2116Minimal::write_char`]).
    pub fn write_char(&mut self, code: u8) -> Result<(), Error<I2C::Error>> {
        self.inner.write_char(code)
    }

    /// Move the cursor and write text (see [`Pcf2116Minimal::print_at`]).
    pub fn print_at(&mut self, col: i32, row: i32, text: &str) -> Result<(), Error<I2C::Error>> {
        self.inner.print_at(col, row, text)
    }

    /// Select the display layout and the voltage generator (Function set).
    ///
    /// # Arguments
    /// * `layout` — The new [`Layout`].
    /// * `generator` — `true` = G bit set (VLCD = V0 − 0.8·VDD), `false` = VLCD = V0.
    pub fn configure(&mut self, layout: Layout, generator: bool) -> Result<(), Error<I2C::Error>> {
        self.inner.set_layout(layout, generator);
        let f = self.inner.function_byte();
        self.inner.instr(f, 40)
    }

    /// Number of display lines of the current layout.
    pub fn lines(&self) -> u8 {
        self.inner.lines
    }

    /// Number of characters per line of the current layout.
    pub fn columns(&self) -> u8 {
        self.inner.columns
    }

    /// Initialise by instruction (datasheet Table 9) for a supply that misses the reset: three
    /// function sets with the required waits, then the configured function set, display
    /// control, clear and entry mode.
    pub fn reset_by_instruction(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.delay.delay_ms(2);
        self.inner.instr(0x30, 2000)?;
        self.inner.instr(0x30, 40)?;
        self.inner.instr(0x30, 40)?;
        self.inner.init_sequence()
    }

    fn set_display_bit(&mut self, mask: u8, on: bool) -> Result<(), Error<I2C::Error>> {
        let d = if on { self.inner.display | mask } else { self.inner.display & !mask };
        self.inner.display = (d & 0x07) | CMD_DISPLAY;
        let b = self.inner.display;
        self.inner.instr(b, 40)
    }

    /// Turn the display on or off (the DDRAM content is kept).
    pub fn display(&mut self, on: bool) -> Result<(), Error<I2C::Error>> {
        self.set_display_bit(0x04, on)
    }

    /// Show or hide the cursor (underline) and its blinking.
    pub fn cursor(&mut self, on: bool, blink: bool) -> Result<(), Error<I2C::Error>> {
        self.set_display_bit(0x02, on)?;
        self.set_display_bit(0x01, blink)
    }

    /// Set the entry mode: cursor direction and display shift on write.
    ///
    /// # Arguments
    /// * `increment` — `true` = address + 1 after a write, `false` = address − 1.
    /// * `shift` — `true` = shift the display on every write.
    pub fn set_entry_mode(&mut self, increment: bool, shift: bool) -> Result<(), Error<I2C::Error>> {
        self.inner.entry = CMD_ENTRY | if increment { 2 } else { 0 } | shift as u8;
        let e = self.inner.entry;
        self.inner.instr(e, 40)
    }

    /// Shift the whole display one position (the cursor follows).
    pub fn shift_display(&mut self, right: bool) -> Result<(), Error<I2C::Error>> {
        self.inner.instr(CMD_SHIFT | 0x08 | if right { 0x04 } else { 0 }, 40)
    }

    /// Shift the cursor one position.
    pub fn shift_cursor(&mut self, right: bool) -> Result<(), Error<I2C::Error>> {
        self.inner.instr(CMD_SHIFT | if right { 0x04 } else { 0 }, 40)
    }

    /// Define a user character (CGRAM) and set the address counter back to DDRAM address 0.
    ///
    /// Characters 8..15 lie beyond the 6-bit Set CGRAM address, so they are reached by writing
    /// the shadowed pattern of the characters below them first (the CGRAM address
    /// auto-increments past 0x3F).
    ///
    /// # Arguments
    /// * `index` — Character code 0..15.
    /// * `rows` — 8 row patterns, 5 bits each (bit 4 = leftmost pixel); the 8th row is ORed with
    ///   the cursor.
    pub fn create_char(&mut self, index: u8, rows: &[u8]) -> Result<(), Error<I2C::Error>> {
        if index > 15 || rows.len() != 8 {
            return Err(Error::InvalidArgument);
        }
        let base = index as usize * 8;
        for (i, r) in rows.iter().enumerate() {
            self.cgram[base + i] = r & 0x1F;
        }
        if index < 8 {
            self.inner.instr(CMD_CGRAM | base as u8, 40)?;
            let pattern = self.cgram;
            self.inner.data(&pattern[base..base + 8])?;
        } else {
            self.inner.instr(CMD_CGRAM, 40)?;
            let pattern = self.cgram;
            self.inner.data(&pattern[..base + 8])?;
        }
        self.inner.instr(CMD_DDRAM, 40)
    }

    /// Write raw character codes at the cursor (one data transaction per 128 codes).
    pub fn write_chars(&mut self, codes: &[u8]) -> Result<(), Error<I2C::Error>> {
        if codes.is_empty() {
            return Ok(());
        }
        self.inner.data(codes)
    }

    /// Read the busy flag and the address counter: sends the control byte with R/W = 1, then
    /// reads one byte. Returns `(busy, address)`.
    pub fn read_busy(&mut self) -> Result<(bool, u8), Error<I2C::Error>> {
        self.inner.i2c.write(self.inner.addr, &[CTRL_READ_INSTR])?;
        let mut b = [0u8; 1];
        self.inner.i2c.read(self.inner.addr, &mut b)?;
        Ok((b[0] & 0x80 != 0, b[0] & 0x7F))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as T};

    const ADDR: u8 = ADDR_SA0_LOW;

    fn i(b: u8) -> T {
        T::write(ADDR, vec![0x00, b])
    }

    fn init_txns(function: u8) -> Vec<T> {
        vec![i(function), i(0x0C), i(0x01), i(0x06)]
    }

    const HEART: [u8; 8] = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00];

    #[test]
    fn minimal_init_and_text() {
        let mut t = init_txns(0x28);
        t.push(i(0x01)); // clear
        t.push(i(0x02)); // home
        t.push(i(0x85)); // set_cursor(5, 0)
        t.push(i(0xC5)); // set_cursor(5, 1)
        // out-of-range set_cursor calls produce no traffic
        t.push(T::write(ADDR, vec![0x40, 0x48, 0x69])); // write("Hi")
        t.push(T::write(ADDR, vec![0x40, 0x61, 0x3F, 0x7E, 0x3F])); // write("a\u{e9}~\u{7f}")
        // write("") produces no traffic
        t.push(T::write(ADDR, vec![0x40, 0xFF])); // write_char
        t.push(i(0xC2)); // print_at(2, 1, "X")
        t.push(T::write(ADDR, vec![0x40, 0x58]));
        let mut i2c = I2cMock::new(&t);
        let mut lcd = Pcf2116Minimal::new(i2c.clone(), NoopDelay::new(), ADDR);
        lcd.init().unwrap();
        lcd.clear().unwrap();
        lcd.home().unwrap();
        lcd.set_cursor(5, 0).unwrap();
        lcd.set_cursor(5, 1).unwrap();
        lcd.set_cursor(24, 0).unwrap();
        lcd.set_cursor(0, 2).unwrap();
        lcd.set_cursor(-1, 0).unwrap();
        lcd.write("Hi").unwrap();
        lcd.write("a\u{e9}~\u{7f}").unwrap();
        lcd.write("").unwrap();
        lcd.write_char(0xFF).unwrap();
        lcd.print_at(2, 1, "X").unwrap();
        i2c.done();
    }

    #[test]
    fn full_layouts_and_display_control() {
        let mut t = init_txns(0x28);
        // configure: 1x24, 2x12, 2x24, 4x12, 2x24 with G
        t.extend([i(0x20), i(0x20), i(0x28), i(0x2C), i(0x2A)]);
        // 4 lines: rows 0..3 at column 3 (out-of-range calls send nothing)
        t.push(i(0x2C));
        t.extend([i(0x83), i(0xA3), i(0xC3), i(0xE3)]);
        // 1 line: column 23, then back to 2 x 24
        t.extend([i(0x20), i(0x80 | 23), i(0x28)]);
        // display control
        t.extend([i(0x08), i(0x0C), i(0x0E), i(0x0F), i(0x0F), i(0x0E), i(0x0A), i(0x08), i(0x08), i(0x0C)]);
        // entry mode and shifts
        t.extend([i(0x06), i(0x05), i(0x1C), i(0x18), i(0x14), i(0x10)]);
        let mut i2c = I2cMock::new(&t);
        let mut lcd = Pcf2116Full::new(i2c.clone(), NoopDelay::new(), ADDR);
        lcd.init().unwrap();
        for (layout, generator, lines, columns) in [
            (Layout::OneLine24, false, 1, 24),
            (Layout::TwoLines12, false, 2, 12),
            (Layout::TwoLines24, false, 2, 24),
            (Layout::FourLines12, false, 4, 12),
            (Layout::TwoLines24, true, 2, 24),
        ] {
            lcd.configure(layout, generator).unwrap();
            assert_eq!((lcd.lines(), lcd.columns()), (lines, columns));
        }
        lcd.configure(Layout::FourLines12, false).unwrap();
        for row in 0..4 {
            lcd.set_cursor(3, row).unwrap();
        }
        lcd.set_cursor(12, 0).unwrap();
        lcd.set_cursor(0, 4).unwrap();
        lcd.configure(Layout::OneLine24, false).unwrap();
        lcd.set_cursor(23, 0).unwrap();
        lcd.configure(Layout::TwoLines24, false).unwrap();

        lcd.display(false).unwrap();
        lcd.display(true).unwrap();
        lcd.cursor(true, true).unwrap();
        lcd.cursor(true, false).unwrap();
        lcd.display(false).unwrap();
        lcd.cursor(false, false).unwrap();
        lcd.display(true).unwrap();

        lcd.set_entry_mode(true, false).unwrap();
        lcd.set_entry_mode(false, true).unwrap();
        lcd.shift_display(true).unwrap();
        lcd.shift_display(false).unwrap();
        lcd.shift_cursor(true).unwrap();
        lcd.shift_cursor(false).unwrap();
        i2c.done();
    }

    #[test]
    fn full_init_with_layout() {
        let t = init_txns(0x2E);
        let mut i2c = I2cMock::new(&t);
        let mut lcd = Pcf2116Full::with_layout(i2c.clone(), NoopDelay::new(), ADDR, Layout::FourLines12, true);
        lcd.init().unwrap();
        i2c.done();
    }

    #[test]
    fn custom_chars_raw_writes_and_reset() {
        let mut t = init_txns(0x28);
        // create_char(2): set CGRAM address 16, data, back to DDRAM 0
        t.push(i(0x40 | 16));
        let mut d = vec![0x40];
        d.extend(HEART);
        t.push(T::write(ADDR, d));
        t.push(i(0x80));
        // create_char(9): from CGRAM address 0, 80 shadow bytes
        t.push(i(0x40));
        let mut d = vec![0x40];
        d.extend([0u8; 16]);
        d.extend(HEART);
        d.extend([0u8; 48]);
        d.extend([0x1F; 8]);
        t.push(T::write(ADDR, d));
        t.push(i(0x80));
        t.push(T::write(ADDR, vec![0x40, 1, 2, 3])); // write_chars
        // reset_by_instruction
        t.extend([i(0x30), i(0x30), i(0x30)]);
        t.extend(init_txns(0x28));
        // read_busy
        t.push(T::write(ADDR, vec![0x20]));
        t.push(T::read(ADDR, vec![0x85]));
        t.push(T::write(ADDR, vec![0x20]));
        t.push(T::read(ADDR, vec![0x13]));
        let mut i2c = I2cMock::new(&t);
        let mut lcd = Pcf2116Full::new(i2c.clone(), NoopDelay::new(), ADDR);
        lcd.init().unwrap();
        lcd.create_char(2, &HEART).unwrap();
        lcd.create_char(9, &[0xFF; 8]).unwrap();
        assert!(matches!(lcd.create_char(16, &HEART), Err(Error::InvalidArgument)));
        assert!(matches!(lcd.create_char(0, &[0; 7]), Err(Error::InvalidArgument)));
        lcd.write_chars(&[1, 2, 3]).unwrap();
        lcd.write_chars(&[]).unwrap();
        lcd.reset_by_instruction().unwrap();
        assert_eq!(lcd.read_busy().unwrap(), (true, 5));
        assert_eq!(lcd.read_busy().unwrap(), (false, 0x13));
        i2c.done();
    }
}
