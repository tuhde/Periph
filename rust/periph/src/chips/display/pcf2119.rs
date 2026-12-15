//! PCF2119x / PCF2113x — character LCD controller/driver with icons (NXP / Philips).
//!
//! Communicates over I²C (address 0x3A when SA0 = VSS, 0x3B when SA0 = VDD, 400 kHz maximum).
//! The chip is the successor of the PCF2116 (HD44780-style instructions, control-byte framing)
//! with an extended instruction table (`H = 1`) for icons, software-set LCD voltage,
//! temperature compensation and display mirroring. Every transaction starts with a control byte
//! (`Co RS 000000`); the driver uses plain I²C writes with `Co = 0`: `0x00` followed by an
//! instruction byte, or `0x40` followed by data bytes. It never reads the busy flag (except in
//! [`Pcf2119Full::read_busy`]); every instruction is followed by a fixed wait (40 µs, 2 ms after
//! Clear / Return Home).
//!
//! The PCF2119 needs an external reset on its POR pin, which the driver does not drive.
//! [`init`](Pcf2119Minimal::init) runs the initialisation by instruction (works with and without
//! it), zeroes the CGRAM (it also holds the icons), clears the display and switches it on.
//!
//! **LCD voltage:** with `vlcd = None` the internal voltage generator stays off, which is right
//! for modules with an external VLCD supply (switching the generator on against an external
//! supply damages the chip). A module without an external supply shows nothing until `vlcd`
//! (volts, 2.2 … 6.5) is given.
//!
//! ## Constants
//!
//! Addresses: [`ADDR_SA0_LOW`], [`ADDR_SA0_HIGH`]. Rows: [`ROWS`].
//!
//! The constants are not re-exported from `chips::display` (the sibling PCF8576 / PCF8578
//! drivers use overlapping names); reach them as `chips::display::pcf2119::...`.
//!
//! See `specs/display/pcf2119.md`.

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

/// I²C address with SA0 = VSS.
pub const ADDR_SA0_LOW: u8 = 0x3A;
/// I²C address with SA0 = VDD.
pub const ADDR_SA0_HIGH: u8 = 0x3B;
/// Lines of the default 2-line layout.
pub const ROWS: u8 = 2;

const CTRL_INSTR: u8 = 0x00;
const CTRL_DATA: u8 = 0x40;
const CTRL_READ_INSTR: u8 = 0x00; // write of the control byte before the repeated-start read

const CMD_CLEAR: u8 = 0x01;
const CMD_HOME: u8 = 0x02;
const CMD_ENTRY: u8 = 0x04;
const CMD_DISPLAY: u8 = 0x08;
const CMD_SHIFT: u8 = 0x10;
const CMD_FUNCTION: u8 = 0x20;
const CMD_CGRAM: u8 = 0x40;
const CMD_DDRAM: u8 = 0x80;

const CHUNK: usize = 128; // data bytes per transaction
const TC_CODE: [u8; 4] = [0, 2, 1, 3];

/// Chip variant: the PCF2119x (2 × 16, 160 icons) or the PCF2113x (2 × 12, 120 icons).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Variant {
    /// PCF2119x — 2 × 16 characters, 160 icons, character sets A, D, F, I, R, S.
    Pcf2119,
    /// PCF2113x — 2 × 12 characters, 120 icons, character sets A, D, E, W.
    Pcf2113,
}

/// Display layout (Function set M, SL bits).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Layout {
    /// 2 lines (default).
    TwoLines,
    /// 1 line of twice the columns.
    OneLine,
    /// 1 line, MUX 1:9 (only line 1 is shown).
    OneLineMux9,
}

/// Error type of the PCF2119 driver.
#[derive(Debug)]
pub enum Error<E> {
    /// The I²C bus reported an error.
    Bus(E),
    /// An argument was out of range (variant/character set, `vlcd`, index, number of row patterns).
    InvalidArgument,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

fn vlcd_code<E>(volts: f32) -> Result<u8, Error<E>> {
    if !(2.2..=6.5).contains(&volts) {
        return Err(Error::InvalidArgument);
    }
    let code = ((volts - 1.82) / 0.08 + 0.5) as u32;
    Ok(code.min(58) as u8)
}

/// PCF2119 minimal driver — print text on a 2 × 16 (PCF2119x) or 2 × 12 (PCF2113x) character LCD.
///
/// Default: PCF2119x, character set A, 2 lines, generator off, ×4 stages, no mirroring, icons
/// cleared, display on, cursor off, increment without shift.
pub struct Pcf2119Minimal<I2C, D> {
    i2c: I2C,
    delay: D,
    addr: u8,
    variant: Variant,
    charset: u8,
    offset: u8,
    fullcols: u8,
    nicons: u8,
    iaddr: u8,
    layout: Layout,
    columns: u8,
    rows: u8,
    va: u8,
    vb: u8,
    stages: u8,
    tc: u8,
    screen: u8,
    disp_cfg: u8,
    icon_ctl: u8,
    display: u8,
    entry: u8,
    ddram: u8,
    icons: [u8; 32],
    iblink: [u8; 32],
}

impl<I2C: I2c, D: DelayNs> Pcf2119Minimal<I2C, D> {
    /// Create the driver (PCF2119x, character set A, generator off); no bus traffic until
    /// [`init`](Self::init).
    ///
    /// # Arguments
    /// * `i2c` — Configured I²C bus (400 kHz maximum).
    /// * `delay` — Delay provider for the instruction waits.
    /// * `addr` — 7-bit I²C address (0x3A or 0x3B).
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self::with_config(i2c, delay, addr, Variant::Pcf2119, 'A', None).expect("default configuration")
    }

    /// Create the driver with an explicit variant, character set and internal LCD voltage.
    ///
    /// # Arguments
    /// * `variant` — [`Variant::Pcf2119`] or [`Variant::Pcf2113`].
    /// * `charset` — Character ROM of the type number: `A`, `D`, `F`, `I`, `R`, `S` (PCF2119) or
    ///   `A`, `D`, `E`, `W` (PCF2113).
    /// * `vlcd` — Internal LCD voltage in volts (2.2 … 6.5), or `None` to leave the generator off.
    ///
    /// # Errors
    /// [`Error::InvalidArgument`] for a character set not available for the variant or a `vlcd`
    /// out of range.
    pub fn with_config(
        i2c: I2C,
        delay: D,
        addr: u8,
        variant: Variant,
        charset: char,
        vlcd: Option<f32>,
    ) -> Result<Self, Error<I2C::Error>> {
        let cs = charset.to_ascii_uppercase();
        let allowed = match variant {
            Variant::Pcf2119 => "ADFIRS",
            Variant::Pcf2113 => "ADEW",
        };
        if !allowed.contains(cs) {
            return Err(Error::InvalidArgument);
        }
        let va = match vlcd {
            Some(v) => vlcd_code(v)?,
            None => 0,
        };
        let (fullcols, nicons) = match variant {
            Variant::Pcf2119 => (16u8, 160u8),
            Variant::Pcf2113 => (12u8, 120u8),
        };
        let mut s = Self {
            i2c,
            delay,
            addr,
            variant,
            charset: cs as u8,
            offset: if "EFRS".contains(cs) { 0x80 } else { 0 },
            fullcols,
            nicons,
            iaddr: nicons / 5,
            layout: Layout::TwoLines,
            columns: fullcols,
            rows: 2,
            va,
            vb: 0,
            stages: 4,
            tc: 0,
            screen: 0,
            disp_cfg: 0,
            icon_ctl: 0,
            display: 0x0C,
            entry: 0x06,
            ddram: 0,
            icons: [0; 32],
            iblink: [0; 32],
        };
        s.apply_layout();
        Ok(s)
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        (self.i2c, self.delay)
    }

    /// The chip variant.
    pub fn variant(&self) -> Variant {
        self.variant
    }

    /// Number of display rows of the current layout.
    pub fn rows(&self) -> u8 {
        self.rows
    }

    /// Number of characters per line of the current layout.
    pub fn columns(&self) -> u8 {
        self.columns
    }

    fn apply_layout(&mut self) {
        match self.layout {
            Layout::OneLine => {
                self.columns = 2 * self.fullcols;
                self.rows = 1;
            }
            Layout::OneLineMux9 => {
                self.columns = self.fullcols;
                self.rows = 1;
            }
            Layout::TwoLines => {
                self.columns = self.fullcols;
                self.rows = 2;
            }
        }
    }

    fn function_byte(&self, h: u8) -> u8 {
        let m: u8 = if self.layout == Layout::OneLine { 0 } else { 1 };
        let sl: u8 = if self.layout == Layout::OneLineMux9 { 1 } else { 0 };
        CMD_FUNCTION | 0x10 | (m << 2) | (sl << 1) | h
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

    /// Instructions of the extended table (`H = 1`), followed by Function set `H = 0`.
    fn ext(&mut self, instructions: &[u8]) -> Result<(), Error<I2C::Error>> {
        let f1 = self.function_byte(1);
        self.instr(f1, 40)?;
        for &b in instructions {
            self.instr(b, 40)?;
        }
        let f0 = self.function_byte(0);
        self.instr(f0, 40)
    }

    fn ext_restore(&mut self) -> Result<(), Error<I2C::Error>> {
        let list = [
            0x02 | self.screen,
            0x04 | self.disp_cfg,
            0x08 | self.icon_ctl,
            0x10 | TC_CODE[self.tc as usize],
            0x40 | (self.stages - 2),
            0x80 | self.va,
            0xC0 | self.vb,
        ];
        for b in list {
            self.instr(b, 40)?;
        }
        Ok(())
    }

    fn init_sequence(&mut self) -> Result<(), Error<I2C::Error>> {
        self.delay.delay_ms(2); // reset busy time
        self.instr(0x30, 2000)?;
        self.instr(0x30, 2000)?;
        self.instr(0x30, 40)?;
        let f1 = self.function_byte(1);
        self.instr(f1, 40)?;
        self.ext_restore()?;
        let f0 = self.function_byte(0);
        self.instr(f0, 40)?;
        self.instr(CMD_DISPLAY, 40)?;
        self.instr(CMD_DDRAM, 40)?;
        self.instr(CMD_CGRAM, 40)?;
        self.data(&[0u8; 128])?;
        self.entry = 0x06;
        self.clear_display()?;
        let e = self.entry;
        self.instr(e, 40)?;
        self.display = 0x0C;
        let d = self.display;
        self.instr(d, 40)
    }

    fn clear_display(&mut self) -> Result<(), Error<I2C::Error>> {
        if self.charset == b'R' {
            // Clear display would leave the 0x20 glyph; fill the DDRAM with the blank 0xA0.
            self.instr(0x06, 40)?;
            self.instr(CMD_DDRAM, 40)?;
            self.data(&[0xA0u8; 80])?;
            self.instr(CMD_HOME, 2000)?;
            self.entry = 0x06 | (self.entry & 1);
            let e = self.entry;
            self.instr(e, 40)?;
        } else {
            self.instr(CMD_CLEAR, 2000)?;
        }
        self.ddram = 0;
        Ok(())
    }

    fn advance(&mut self, n: usize) {
        let n = (n & 0x7F) as u8;
        self.ddram = if self.entry & 2 != 0 { self.ddram.wrapping_add(n) } else { self.ddram.wrapping_sub(n) } & 0x7F;
    }

    /// Run the initialisation sequence: initialisation by instruction, extended-table values,
    /// CGRAM zeroing, Clear display, Entry mode (increment, no shift), display on.
    pub fn init(&mut self) -> Result<(), Error<I2C::Error>> {
        self.init_sequence()
    }

    /// Clear the display (2 ms); the cursor goes to the top left. Set R shows the 0x20 glyph
    /// after Clear display, so the driver fills the DDRAM with the blank 0xA0 instead.
    pub fn clear(&mut self) -> Result<(), Error<I2C::Error>> {
        self.clear_display()
    }

    /// Return the cursor (and a shifted display) to the home position (waits 2 ms).
    pub fn home(&mut self) -> Result<(), Error<I2C::Error>> {
        self.instr(CMD_HOME, 2000)?;
        self.ddram = 0;
        Ok(())
    }

    /// Move the cursor to (`col`, `row`). Out-of-range positions are ignored.
    ///
    /// # Arguments
    /// * `col` — Column, 0 .. columns − 1.
    /// * `row` — Row, 0 .. rows − 1.
    pub fn set_cursor(&mut self, col: i32, row: i32) -> Result<(), Error<I2C::Error>> {
        if col < 0 || row < 0 || col >= i32::from(self.columns) || row >= i32::from(self.rows) {
            return Ok(());
        }
        let addr = if row == 0 { 0x00 } else { 0x40 } + col as u8;
        self.ddram = addr;
        self.instr(CMD_DDRAM | addr, 40)
    }

    /// Write text at the cursor in one data transaction per 128 characters.
    ///
    /// ASCII 0x20 .. 0x7E is written as is (offset by 0x80 for the character sets E, F, R and S,
    /// whose ROM holds ASCII at 0xA0 .. 0xFF); any other character becomes `?`. The cursor does
    /// not wrap to the next line.
    pub fn write(&mut self, text: &str) -> Result<(), Error<I2C::Error>> {
        let mut buf = [0u8; CHUNK];
        let mut n = 0;
        for c in text.chars() {
            let code = c as u32;
            let b = if (0x20..=0x7E).contains(&code) { code as u8 } else { 0x3F };
            buf[n] = b | self.offset;
            n += 1;
            if n == CHUNK {
                self.data(&buf[..n])?;
                self.advance(n);
                n = 0;
            }
        }
        if n > 0 {
            self.data(&buf[..n])?;
            self.advance(n);
        }
        Ok(())
    }

    /// Write one raw character code (including the CGRAM codes 0..15) at the cursor.
    pub fn write_char(&mut self, code: u8) -> Result<(), Error<I2C::Error>> {
        self.data(&[code])?;
        self.advance(1);
        Ok(())
    }

    /// Move the cursor to (`col`, `row`) and write `text`.
    pub fn print_at(&mut self, col: i32, row: i32, text: &str) -> Result<(), Error<I2C::Error>> {
        self.set_cursor(col, row)?;
        self.write(text)
    }
}

/// PCF2119 full interface — extends Minimal with the display layouts, display control
/// (on/off, cursor, blink, entry mode, shifts), the LCD voltage generator (character and icon
/// voltage, stages, temperature coefficient), 160 / 120 icons with blink, mirroring, 16 user
/// characters (CGRAM), raw character writes, re-initialisation and the optional busy-flag
/// read-back.
///
/// Characters 0..3 (PCF2113: 0..2) of the CGRAM are the icon patterns, 4..7 (4..6) the blink
/// phase of the icons; `create_char` on these codes overwrites icons.
pub struct Pcf2119Full<I2C, D> {
    inner: Pcf2119Minimal<I2C, D>,
}

impl<I2C: I2c, D: DelayNs> Pcf2119Full<I2C, D> {
    /// Create the driver (PCF2119x, character set A, generator off); no bus traffic until
    /// [`init`](Self::init).
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { inner: Pcf2119Minimal::new(i2c, delay, addr) }
    }

    /// Create the driver with an explicit variant, character set and internal LCD voltage (see
    /// [`Pcf2119Minimal::with_config`]).
    pub fn with_config(
        i2c: I2C,
        delay: D,
        addr: u8,
        variant: Variant,
        charset: char,
        vlcd: Option<f32>,
    ) -> Result<Self, Error<I2C::Error>> {
        Ok(Self { inner: Pcf2119Minimal::with_config(i2c, delay, addr, variant, charset, vlcd)? })
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        self.inner.release()
    }

    /// Run the initialisation sequence (see [`Pcf2119Minimal::init`]).
    pub fn init(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.init()
    }

    /// Clear the display (see [`Pcf2119Minimal::clear`]).
    pub fn clear(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.clear()
    }

    /// Return home (see [`Pcf2119Minimal::home`]).
    pub fn home(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.home()
    }

    /// Move the cursor (see [`Pcf2119Minimal::set_cursor`]).
    pub fn set_cursor(&mut self, col: i32, row: i32) -> Result<(), Error<I2C::Error>> {
        self.inner.set_cursor(col, row)
    }

    /// Write text at the cursor (see [`Pcf2119Minimal::write`]).
    pub fn write(&mut self, text: &str) -> Result<(), Error<I2C::Error>> {
        self.inner.write(text)
    }

    /// Write one raw character code (see [`Pcf2119Minimal::write_char`]).
    pub fn write_char(&mut self, code: u8) -> Result<(), Error<I2C::Error>> {
        self.inner.write_char(code)
    }

    /// Move the cursor and write text (see [`Pcf2119Minimal::print_at`]).
    pub fn print_at(&mut self, col: i32, row: i32, text: &str) -> Result<(), Error<I2C::Error>> {
        self.inner.print_at(col, row, text)
    }

    /// Select the display layout (Function set); updates [`rows`](Self::rows) and
    /// [`columns`](Self::columns).
    pub fn configure(&mut self, layout: Layout) -> Result<(), Error<I2C::Error>> {
        self.inner.layout = layout;
        self.inner.apply_layout();
        let f = self.inner.function_byte(0);
        self.inner.instr(f, 40)
    }

    /// Number of display rows of the current layout.
    pub fn rows(&self) -> u8 {
        self.inner.rows
    }

    /// Number of characters per line of the current layout.
    pub fn columns(&self) -> u8 {
        self.inner.columns
    }

    /// Run the initialisation sequence again with the current layout and voltage settings.
    /// Clears the text, the CGRAM and the icons.
    pub fn reset_by_instruction(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.icons = [0; 32];
        self.inner.iblink = [0; 32];
        self.inner.init_sequence()
    }

    fn set_display_bit(&mut self, mask: u8, on: bool) -> Result<(), Error<I2C::Error>> {
        let d = if on { self.inner.display | mask } else { self.inner.display & !mask };
        self.inner.display = (d & 0x07) | CMD_DISPLAY;
        let b = self.inner.display;
        self.inner.instr(b, 40)
    }

    /// Turn the display on or off (the DDRAM content is kept; the voltage generator stops).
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
        self.inner.ddram = if right { self.inner.ddram.wrapping_add(1) } else { self.inner.ddram.wrapping_sub(1) } & 0x7F;
        self.inner.instr(CMD_SHIFT | if right { 0x04 } else { 0 }, 40)
    }

    /// Set the LCD voltage VA of the character mode: 2.2 … 6.5 V (never above 6.5 V), or `None`
    /// to switch the generator off (external VLCD supply).
    pub fn set_vlcd(&mut self, volts: Option<f32>) -> Result<(), Error<I2C::Error>> {
        self.inner.va = match volts {
            Some(v) => vlcd_code(v)?,
            None => 0,
        };
        let b = 0x80 | self.inner.va;
        self.inner.ext(&[b])
    }

    /// Set the LCD voltage VB used in the icon mode: 2.2 … 6.5 V, or `None` for generator off.
    pub fn set_icon_vlcd(&mut self, volts: Option<f32>) -> Result<(), Error<I2C::Error>> {
        self.inner.vb = match volts {
            Some(v) => vlcd_code(v)?,
            None => 0,
        };
        let b = 0xC0 | self.inner.vb;
        self.inner.ext(&[b])
    }

    /// Set the number of stages of the high-voltage generator: 2, 3 or 4 (reset value 4).
    pub fn set_voltage_multiplier(&mut self, stages: u8) -> Result<(), Error<I2C::Error>> {
        if !(2..=4).contains(&stages) {
            return Err(Error::InvalidArgument);
        }
        self.inner.stages = stages;
        self.inner.ext(&[0x40 | (stages - 2)])
    }

    /// Set the temperature coefficient of the LCD voltage: level 0..3 = −0.16, −0.18, −0.21,
    /// −0.24 %/K.
    pub fn set_temperature_coefficient(&mut self, level: u8) -> Result<(), Error<I2C::Error>> {
        if level > 3 {
            return Err(Error::InvalidArgument);
        }
        self.inner.tc = level;
        self.inner.ext(&[0x10 | TC_CODE[level as usize]])
    }

    /// Mirror the display columns (P) and/or rows (Q); both = rotate by 180 degrees.
    pub fn set_orientation(&mut self, mirror_columns: bool, mirror_rows: bool) -> Result<(), Error<I2C::Error>> {
        self.inner.disp_cfg = if mirror_columns { 2 } else { 0 } | mirror_rows as u8;
        let b = 0x04 | self.inner.disp_cfg;
        self.inner.ext(&[b])
    }

    /// Select the split-screen column connection (L bit).
    pub fn set_screen(&mut self, mirrored: bool) -> Result<(), Error<I2C::Error>> {
        self.inner.screen = mirrored as u8;
        let b = 0x02 | self.inner.screen;
        self.inner.ext(&[b])
    }

    /// Write `data` into the CGRAM from `address` (0..127) and restore the DDRAM address.
    fn cgram_write(&mut self, address: u8, data: &[u8]) -> Result<(), Error<I2C::Error>> {
        let fix = self.inner.entry & 3 != 2;
        if fix {
            self.inner.instr(0x06, 40)?;
        }
        self.inner.instr(CMD_DDRAM | (address & 0x40), 40)?;
        self.inner.instr(CMD_CGRAM | (address & 0x3F), 40)?;
        self.inner.data(data)?;
        let a = self.inner.ddram;
        self.inner.instr(CMD_DDRAM | a, 40)?;
        if fix {
            let e = self.inner.entry;
            self.inner.instr(e, 40)?;
        }
        Ok(())
    }

    fn write_odd_phase(&mut self, start: usize, count: usize) -> Result<(), Error<I2C::Error>> {
        let mut buf = [0u8; 32];
        for i in 0..count {
            buf[i] = self.inner.icons[start + i] & !self.inner.iblink[start + i] & 0x1F;
        }
        self.cgram_write(32 + start as u8, &buf[..count])
    }

    /// Define a user character (CGRAM) and restore the DDRAM address.
    ///
    /// # Arguments
    /// * `index` — Character code 0..15 (0..3 / 4..7 double as icon patterns).
    /// * `rows` — 8 row patterns, 5 bits each (bit 4 = leftmost pixel); the 8th row is ORed with
    ///   the cursor.
    pub fn create_char(&mut self, index: u8, rows: &[u8]) -> Result<(), Error<I2C::Error>> {
        if index > 15 || rows.len() != 8 {
            return Err(Error::InvalidArgument);
        }
        let mut buf = [0u8; 8];
        for (i, r) in rows.iter().enumerate() {
            buf[i] = r & 0x1F;
        }
        self.cgram_write(index * 8, &buf)
    }

    /// Set the icon control bits IM, IB and DM. Switching the blink on writes the blink-phase
    /// icon bytes. `direct = true` sets VLCD = VDD2 and must **not** be used with an external
    /// VLCD supply.
    pub fn set_icon_mode(&mut self, icons_only: bool, blink: bool, direct: bool) -> Result<(), Error<I2C::Error>> {
        let was_blinking = self.inner.icon_ctl & 2 != 0;
        self.inner.icon_ctl = if icons_only { 4 } else { 0 } | if blink { 2 } else { 0 } | direct as u8;
        let b = 0x08 | self.inner.icon_ctl;
        self.inner.ext(&[b])?;
        if blink && !was_blinking {
            let n = self.inner.iaddr as usize;
            self.write_odd_phase(0, n)?;
        }
        Ok(())
    }

    /// Switch one icon on or off. `index` is 0..159 (PCF2113: 0..119); with `blink` the icon
    /// blinks while the icon blink is enabled ([`set_icon_mode`](Self::set_icon_mode)).
    pub fn set_icon(&mut self, index: u8, on: bool, blink: bool) -> Result<(), Error<I2C::Error>> {
        if index >= self.inner.nicons {
            return Err(Error::InvalidArgument);
        }
        let a = (index / 5) as usize;
        let bit = 1u8 << (4 - index % 5);
        if on {
            self.inner.icons[a] |= bit;
        } else {
            self.inner.icons[a] &= !bit;
        }
        if on && blink {
            self.inner.iblink[a] |= bit;
        } else {
            self.inner.iblink[a] &= !bit;
        }
        let byte = [self.inner.icons[a]];
        self.cgram_write(a as u8, &byte)?;
        if self.inner.icon_ctl & 2 != 0 {
            self.write_odd_phase(a, 1)?;
        }
        Ok(())
    }

    /// Switch all icons off.
    pub fn clear_icons(&mut self) -> Result<(), Error<I2C::Error>> {
        self.inner.icons = [0; 32];
        self.inner.iblink = [0; 32];
        let n = self.inner.iaddr as usize;
        let zeros = [0u8; 32];
        self.cgram_write(0, &zeros[..n])?;
        if self.inner.icon_ctl & 2 != 0 {
            self.write_odd_phase(0, n)?;
        }
        Ok(())
    }

    /// Write raw character codes at the cursor (one data transaction per 128 codes).
    pub fn write_chars(&mut self, codes: &[u8]) -> Result<(), Error<I2C::Error>> {
        if codes.is_empty() {
            return Ok(());
        }
        self.inner.data(codes)?;
        self.inner.advance(codes.len());
        Ok(())
    }

    /// Read the busy flag and the address counter: writes the control byte `0x00`, then reads one
    /// byte (repeated start). Returns `(busy, address)`.
    pub fn read_busy(&mut self) -> Result<(bool, u8), Error<I2C::Error>> {
        let mut b = [0u8; 1];
        self.inner.i2c.write_read(self.inner.addr, &[CTRL_READ_INSTR], &mut b)?;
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

    fn ins(bytes: &[u8]) -> Vec<T> {
        bytes.iter().map(|&b| i(b)).collect()
    }

    fn data(first: u8, rest: &[u8]) -> T {
        let mut d = vec![first];
        d.extend_from_slice(rest);
        T::write(ADDR, d)
    }

    /// H = 1, instruction(s), H = 0 for the default 2-line layout.
    fn ext(bytes: &[u8]) -> Vec<T> {
        let mut t = vec![i(0x35)];
        t.extend(ins(bytes));
        t.push(i(0x34));
        t
    }

    /// Initialisation sequence of the default configuration (VA code `va`).
    fn init_txns(function_h1: u8, function_h0: u8, va: u8) -> Vec<T> {
        let mut t = ins(&[0x30, 0x30, 0x30, function_h1, 0x02, 0x04, 0x08, 0x10, 0x42, 0x80 | va, 0xC0, function_h0, 0x08, 0x80, 0x40]);
        t.push(data(0x40, &[0u8; 128]));
        t.extend(ins(&[0x01, 0x06, 0x0C]));
        t
    }

    const HEART: [u8; 8] = [0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00];

    #[test]
    fn minimal_init_and_text() {
        let mut t = init_txns(0x35, 0x34, 0);
        t.push(i(0x01)); // clear
        t.push(i(0x02)); // home
        t.push(i(0x85)); // set_cursor(5, 0)
        t.push(i(0xC5)); // set_cursor(5, 1)
        // out-of-range set_cursor calls produce no traffic
        t.push(data(0x40, &[0x48, 0x69])); // write("Hi")
        t.push(data(0x40, &[0x61, 0x3F, 0x7E, 0x3F])); // write("a\u{e9}~\u{7f}")
        // write("") produces no traffic
        t.push(data(0x40, &[0xFF])); // write_char
        t.push(i(0xC2)); // print_at(2, 1, "X")
        t.push(data(0x40, &[0x58]));
        let mut i2c = I2cMock::new(&t);
        let mut lcd = Pcf2119Minimal::new(i2c.clone(), NoopDelay::new(), ADDR);
        lcd.init().unwrap();
        assert_eq!((lcd.rows(), lcd.columns()), (2, 16));
        lcd.clear().unwrap();
        lcd.home().unwrap();
        lcd.set_cursor(5, 0).unwrap();
        lcd.set_cursor(5, 1).unwrap();
        lcd.set_cursor(16, 0).unwrap();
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
    fn config_vlcd_and_character_sets() {
        // vlcd 5.0 V -> code 40
        let t = init_txns(0x35, 0x34, 40);
        let mut i2c = I2cMock::new(&t);
        let mut lcd = Pcf2119Minimal::with_config(i2c.clone(), NoopDelay::new(), ADDR, Variant::Pcf2119, 'A', Some(5.0)).unwrap();
        lcd.init().unwrap();
        i2c.done();
        let (mut min, mut max) = (I2cMock::new(&init_txns(0x35, 0x34, 5)), I2cMock::new(&init_txns(0x35, 0x34, 58)));
        Pcf2119Minimal::with_config(min.clone(), NoopDelay::new(), ADDR, Variant::Pcf2119, 'A', Some(2.2)).unwrap().init().unwrap();
        Pcf2119Minimal::with_config(max.clone(), NoopDelay::new(), ADDR, Variant::Pcf2119, 'A', Some(6.5)).unwrap().init().unwrap();
        min.done();
        max.done();
        // invalid arguments
        for (variant, cs, vlcd) in [
            (Variant::Pcf2119, 'A', Some(2.0)),
            (Variant::Pcf2119, 'A', Some(7.0)),
            (Variant::Pcf2119, 'W', None),
            (Variant::Pcf2113, 'R', None),
        ] {
            let mut bus = I2cMock::new(&[]);
            assert!(matches!(
                Pcf2119Minimal::with_config(bus.clone(), NoopDelay::new(), ADDR, variant, cs, vlcd),
                Err(Error::InvalidArgument)
            ));
            bus.done();
        }
        // PCF2113 set E: 12 columns, ASCII offset 0x80
        let mut t = init_txns(0x35, 0x34, 0);
        t.push(data(0x40, &[0xC1, 0xFE, 0xA0]));
        let mut i2c = I2cMock::new(&t);
        let mut lcd = Pcf2119Minimal::with_config(i2c.clone(), NoopDelay::new(), ADDR, Variant::Pcf2113, 'e', None).unwrap();
        lcd.init().unwrap();
        assert_eq!(lcd.columns(), 12);
        lcd.write("A~ ").unwrap();
        i2c.done();
    }

    #[test]
    fn charset_r_uses_blank_a0() {
        let mut t = ins(&[0x30, 0x30, 0x30, 0x35, 0x02, 0x04, 0x08, 0x10, 0x42, 0x80, 0xC0, 0x34, 0x08, 0x80, 0x40]);
        t.push(data(0x40, &[0u8; 128]));
        t.extend(ins(&[0x06, 0x80]));
        t.push(data(0x40, &[0xA0u8; 80]));
        t.extend(ins(&[0x02, 0x06, 0x06, 0x0C])); // home, entry, entry, display on
        // clear() again
        t.extend(ins(&[0x06, 0x80]));
        t.push(data(0x40, &[0xA0u8; 80]));
        t.extend(ins(&[0x02, 0x06]));
        let mut i2c = I2cMock::new(&t);
        let mut lcd = Pcf2119Minimal::with_config(i2c.clone(), NoopDelay::new(), ADDR, Variant::Pcf2119, 'R', None).unwrap();
        lcd.init().unwrap();
        lcd.clear().unwrap();
        i2c.done();
    }

    #[test]
    fn full_layouts_and_display_control() {
        let mut t = init_txns(0x35, 0x34, 0);
        t.extend(ins(&[0x30, 0x36, 0x34])); // configure: 1 line, MUX 1:9, 2 lines
        t.extend(ins(&[0x30, 0x80 | 31, 0x34])); // 1 line, column 31, back to 2 lines
        t.extend(ins(&[0x08, 0x0C, 0x0E, 0x0F, 0x0D, 0x0C, 0x0C])); // display off/on, cursor then blink bit, both off, display on
        t.extend(ins(&[0x06, 0x05, 0x1C, 0x18, 0x14, 0x10])); // entry mode and shifts
        let mut i2c = I2cMock::new(&t);
        let mut lcd = Pcf2119Full::new(i2c.clone(), NoopDelay::new(), ADDR);
        lcd.init().unwrap();
        for (layout, rows, columns) in [(Layout::OneLine, 1, 32), (Layout::OneLineMux9, 1, 16), (Layout::TwoLines, 2, 16)] {
            lcd.configure(layout).unwrap();
            assert_eq!((lcd.rows(), lcd.columns()), (rows, columns));
        }
        lcd.configure(Layout::OneLine).unwrap();
        lcd.set_cursor(31, 0).unwrap();
        lcd.configure(Layout::TwoLines).unwrap();
        lcd.display(false).unwrap();
        lcd.display(true).unwrap();
        lcd.cursor(true, true).unwrap();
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
    fn extended_table_operations() {
        let mut t = init_txns(0x35, 0x34, 0);
        t.extend(ext(&[0x80 | 40])); // set_vlcd(5.0)
        t.extend(ext(&[0x80])); // set_vlcd(None)
        t.extend(ext(&[0xC0 | 27])); // set_icon_vlcd(4.0)
        t.extend(ext(&[0x41])); // set_voltage_multiplier(3)
        for code in [0, 2, 1, 3] {
            t.extend(ext(&[0x10 | code]));
        }
        t.extend(ext(&[0x07])); // set_orientation(true, true)
        t.extend(ext(&[0x03])); // set_screen(true)
        let mut i2c = I2cMock::new(&t);
        let mut lcd = Pcf2119Full::new(i2c.clone(), NoopDelay::new(), ADDR);
        lcd.init().unwrap();
        lcd.set_vlcd(Some(5.0)).unwrap();
        lcd.set_vlcd(None).unwrap();
        lcd.set_icon_vlcd(Some(4.0)).unwrap();
        assert!(matches!(lcd.set_vlcd(Some(7.0)), Err(Error::InvalidArgument)));
        lcd.set_voltage_multiplier(3).unwrap();
        assert!(matches!(lcd.set_voltage_multiplier(5), Err(Error::InvalidArgument)));
        for level in 0..4 {
            lcd.set_temperature_coefficient(level).unwrap();
        }
        assert!(matches!(lcd.set_temperature_coefficient(4), Err(Error::InvalidArgument)));
        lcd.set_orientation(true, true).unwrap();
        lcd.set_screen(true).unwrap();
        i2c.done();
    }

    #[test]
    fn custom_chars_icons_and_reset() {
        let mut t = init_txns(0x35, 0x34, 0);
        t.push(i(0xC3)); // set_cursor(3, 1)
        // create_char(2): DDRAM bit 6, CGRAM address 16, data, DDRAM restored
        t.extend(ins(&[0x80, 0x40 | 16]));
        t.push(data(0x40, &HEART));
        t.push(i(0xC3));
        // create_char(9): CGRAM address 72 -> DDRAM 0x40, CGRAM 8
        t.extend(ins(&[0xC0, 0x40 | 8]));
        t.push(data(0x40, &[0x1F; 8]));
        t.push(i(0xC3));
        // set_icon(7, true): address 1, bit 2
        t.extend(ins(&[0x80, 0x41]));
        t.push(data(0x40, &[0x04]));
        t.push(i(0xC3));
        // set_icon(0, true, blink) with blink disabled: no odd-phase write
        t.extend(ins(&[0x80, 0x40]));
        t.push(data(0x40, &[0x10]));
        t.push(i(0xC3));
        // set_icon_mode(false, true, false): H=1, 0x0A, H=0, then odd phase from address 32
        t.extend(ext(&[0x0A]));
        t.extend(ins(&[0x80, 0x60]));
        let mut odd = vec![0u8; 32];
        odd[1] = 0x04;
        t.push(data(0x40, &odd));
        t.push(i(0xC3));
        // clear_icons: 32 zeros at address 0 and, blinking being on, 32 zeros at 32
        t.extend(ins(&[0x80, 0x40]));
        t.push(data(0x40, &[0u8; 32]));
        t.push(i(0xC3));
        t.extend(ins(&[0x80, 0x60]));
        t.push(data(0x40, &[0u8; 32]));
        t.push(i(0xC3));
        t.push(data(0x40, &[1, 2, 3])); // write_chars
        let mut i2c = I2cMock::new(&t);
        let mut lcd = Pcf2119Full::new(i2c.clone(), NoopDelay::new(), ADDR);
        lcd.init().unwrap();
        lcd.set_cursor(3, 1).unwrap();
        lcd.create_char(2, &HEART).unwrap();
        lcd.create_char(9, &[0xFF; 8]).unwrap();
        assert!(matches!(lcd.create_char(16, &HEART), Err(Error::InvalidArgument)));
        assert!(matches!(lcd.create_char(0, &[0; 7]), Err(Error::InvalidArgument)));
        lcd.set_icon(7, true, false).unwrap();
        lcd.set_icon(0, true, true).unwrap();
        assert!(matches!(lcd.set_icon(160, true, false), Err(Error::InvalidArgument)));
        lcd.set_icon_mode(false, true, false).unwrap();
        lcd.clear_icons().unwrap();
        lcd.write_chars(&[1, 2, 3]).unwrap();
        lcd.write_chars(&[]).unwrap();
        i2c.done();
    }

    #[test]
    fn reset_and_read_busy() {
        let mut t = init_txns(0x35, 0x34, 40);
        t.extend(ins(&[0x30, 0x30, 0x30, 0x35, 0x02, 0x04, 0x08, 0x10, 0x42, 0x80 | 40, 0xC0, 0x34, 0x08, 0x80, 0x40]));
        t.push(data(0x40, &[0u8; 128]));
        t.extend(ins(&[0x01, 0x06, 0x0C]));
        t.push(T::write_read(ADDR, vec![0x00], vec![0x85]));
        t.push(T::write_read(ADDR, vec![0x00], vec![0x13]));
        let mut i2c = I2cMock::new(&t);
        let mut lcd = Pcf2119Full::with_config(i2c.clone(), NoopDelay::new(), ADDR, Variant::Pcf2119, 'A', Some(5.0)).unwrap();
        lcd.init().unwrap();
        lcd.reset_by_instruction().unwrap();
        assert_eq!(lcd.read_busy().unwrap(), (true, 5));
        assert_eq!(lcd.read_busy().unwrap(), (false, 0x13));
        i2c.done();
    }
}
