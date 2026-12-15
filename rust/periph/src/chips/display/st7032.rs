//! ST7032 — character LCD controller (I²C, 3.3 V COG modules such as the Newhaven
//! NHD-C0216CiZ).
//!
//! The HD44780-compatible instruction set has an extension table (Function Set `IS = 1`) for
//! bias / internal oscillator, booster, follower and contrast; the 3.3 V preset is sent at
//! initialisation.
//!
//! The driver is generic over a [`CharLcdBus`], normally [`I2cCharLcd`](crate::connection::charlcd::I2cCharLcd)
//! at address `0x3E` (at most 400 kHz). It is write-only: every instruction and data byte is
//! followed by a fixed wait (30 us, 2 ms after Clear / Return Home).
//!
//! See `specs/display/st7032.md`.

use crate::connection::charlcd::CharLcdBus;

/// Characters per line of the reference module.
pub const COLUMNS: u8 = 16;
/// Lines of the reference module.
pub const ROWS: u8 = 2;

const CMD_CLEAR: u8 = 0x01;
const CMD_HOME: u8 = 0x02;
const CMD_ENTRY: u8 = 0x04;
const CMD_DISPLAY: u8 = 0x08;
const CMD_SHIFT: u8 = 0x10;
const CMD_FUNCTION: u8 = 0x20;
const CMD_CGRAM: u8 = 0x40;
const CMD_DDRAM: u8 = 0x80;
const CMD_BIAS: u8 = 0x10; // table 1: 0x10 | BS << 3 | F2..F0
const CMD_ICONADDR: u8 = 0x40; // table 1
const CMD_POWER: u8 = 0x50; // table 1: | Ion << 3 | Bon << 2 | C5 << 1 | C4
const CMD_FOLLOWER: u8 = 0x60; // table 1: | Fon << 3 | Rab2..0
const CMD_CONTRAST: u8 = 0x70; // table 1: | C3..C0

/// Supply of the module (selects the booster preset).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Supply {
    /// 3.3 V, booster on (needs the booster capacitors).
    V3_3,
    /// 5 V, booster off.
    V5,
}

/// Error type of the ST7032 driver.
#[derive(Debug)]
pub enum Error<E> {
    /// The link reported an error.
    Bus(E),
    /// `lines` was not 1 or 2, or `columns` not 8 or 16.
    InvalidArgument,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

/// ST7032 character LCD controller — minimal interface (2 x 16, 3.3 V).
///
/// See the [module documentation](self). `L` is the link ([`CharLcdBus`]).
pub struct St7032Minimal<L: CharLcdBus> {
    bus: L,
    lines: u8,
    columns: u8,
    phys_n: u8,   // N of the module's line count
    n: u8,        // Function Set N
    dh: u8,       // Function Set DH
    bon: u8,      // booster on
    ion: u8,      // ICON display on
    contrast: u8, // C5..C0
    fon: u8,      // follower on
    rab: u8,      // Rab2..0
    bs: u8,       // bias 1/4
    f: u8,        // oscillator F2..F0
    display: u8,  // Display ON/OFF byte
    entry: u8,    // Entry Mode byte
    addr: u8,     // cached DDRAM address
}

impl<L: CharLcdBus> St7032Minimal<L> {
    /// Create the driver and run the 2 x 16, 3.3 V initialisation sequence.
    ///
    /// Interface reset (50 ms), Function Set `0x39`, Bias `0x14`, Contrast `0x78`, Power `0x56`
    /// (booster on), Follower `0x6C`, 200 ms, Function Set `0x38`, Display on `0x0C`, Clear,
    /// Entry Mode `0x06`.
    ///
    /// # Arguments
    ///
    /// * `bus` – Link to the controller (I²C address `0x3E`).
    ///
    /// # Errors
    ///
    /// [`Error::Bus`] on a bus error.
    pub fn new(bus: L) -> Result<Self, Error<L::Error>> {
        Self::configure(bus, ROWS, COLUMNS, Supply::V3_3, None)
    }

    fn configure(
        bus: L,
        lines: u8,
        columns: u8,
        supply: Supply,
        contrast: Option<u8>,
    ) -> Result<Self, Error<L::Error>> {
        if !(1..=2).contains(&lines) || (columns != 8 && columns != 16) {
            return Err(Error::InvalidArgument);
        }
        let phys_n = if lines == 2 { 1 } else { 0 };
        let (bon, preset) = if supply == Supply::V3_3 { (1, 40) } else { (0, 9) };
        let mut d = Self {
            bus,
            lines,
            columns,
            phys_n,
            n: phys_n,
            dh: 0,
            bon,
            ion: 0,
            contrast: contrast.map_or(preset, |c| c & 0x3F),
            fon: 1,
            rab: 4,
            bs: 0,
            f: 4,
            display: 0x0C,
            entry: 0x06,
            addr: 0,
        };
        d.init_sequence()?;
        Ok(d)
    }

    /// Characters per line.
    pub fn columns(&self) -> u8 {
        self.columns
    }

    /// Number of lines.
    pub fn rows(&self) -> u8 {
        self.lines
    }

    /// Consume the driver and return the link.
    pub fn release(self) -> L {
        self.bus
    }

    // ---- internals ---------------------------------------------------------------------

    /// Send one instruction byte and wait `wait_us` microseconds.
    fn instr(&mut self, byte: u8, wait_us: u32) -> Result<(), Error<L::Error>> {
        self.bus.write(byte, false)?;
        if wait_us >= 1000 {
            self.bus.delay_ms(wait_us.div_ceil(1000));
        } else {
            self.bus.delay_us(wait_us);
        }
        Ok(())
    }

    fn instr30(&mut self, byte: u8) -> Result<(), Error<L::Error>> {
        self.instr(byte, 30)
    }

    /// Send one data byte and wait 30 us.
    fn data(&mut self, byte: u8) -> Result<(), Error<L::Error>> {
        self.bus.write(byte, true)?;
        self.bus.delay_us(30);
        Ok(())
    }

    fn set_ddram(&mut self, addr: u8) -> Result<(), Error<L::Error>> {
        self.addr = addr & 0x7F;
        self.instr30(CMD_DDRAM | self.addr)
    }

    /// Function Set byte (DL = 1) for the cached N / DH and instruction table 0 or 1.
    fn function(&self, table: u8) -> u8 {
        CMD_FUNCTION | 0x10 | (self.n << 3) | (self.dh << 2) | (table & 1)
    }

    /// Power/ICON/Contrast high byte from the cached Ion, Bon and contrast.
    fn power_byte(&self) -> u8 {
        CMD_POWER | (self.ion << 3) | (self.bon << 2) | ((self.contrast >> 4) & 3)
    }

    fn bias_byte(&self) -> u8 {
        CMD_BIAS | (self.bs << 3) | self.f
    }

    /// Power-up wait and the initialisation sequence of the spec.
    fn init_sequence(&mut self) -> Result<(), Error<L::Error>> {
        self.bus.reset_interface()?;
        self.instr30(self.function(1))?;
        self.instr30(self.bias_byte())?;
        self.instr30(CMD_CONTRAST | (self.contrast & 0x0F))?;
        self.instr30(self.power_byte())?;
        self.instr30(CMD_FOLLOWER | (self.fon << 3) | self.rab)?;
        self.bus.delay_ms(200); // booster / V0 settle
        self.instr30(self.function(0))?;
        self.instr30(self.display)?;
        self.instr(CMD_CLEAR, 2000)?;
        self.instr30(self.entry)?;
        self.addr = 0;
        Ok(())
    }

    // ---- public API --------------------------------------------------------------------

    /// Clear the display (Clear Display, 2 ms); the cursor goes to the top left.
    pub fn clear(&mut self) -> Result<(), Error<L::Error>> {
        self.instr(CMD_CLEAR, 2000)?;
        self.addr = 0;
        Ok(())
    }

    /// Return the cursor (and a shifted display) to the home position (Return Home, 2 ms).
    pub fn home(&mut self) -> Result<(), Error<L::Error>> {
        self.instr(CMD_HOME, 2000)?;
        self.addr = 0;
        Ok(())
    }

    /// Move the cursor to (`col`, `row`). Out-of-range positions are ignored.
    pub fn set_cursor(&mut self, col: u8, row: u8) -> Result<(), Error<L::Error>> {
        let rows = if self.dh == 1 { 1 } else { self.lines };
        if col >= self.columns || row >= rows {
            return Ok(());
        }
        self.set_ddram(row * 0x40 + col)
    }

    /// Write text at the cursor, one data byte per character with a 30 us gap.
    ///
    /// ASCII `0x20 ..= 0x7D` is written as is; any other character becomes `?`. The cursor
    /// does not wrap to the next line.
    pub fn write(&mut self, text: &str) -> Result<(), Error<L::Error>> {
        for ch in text.chars() {
            let c = ch as u32;
            self.write_char(if (0x20..=0x7D).contains(&c) { c as u8 } else { b'?' })?;
        }
        Ok(())
    }

    /// Write one raw character code (including the CGRAM codes 0..7) at the cursor.
    pub fn write_char(&mut self, code: u8) -> Result<(), Error<L::Error>> {
        self.data(code)?;
        self.addr = (self.addr + 1) & 0x7F;
        Ok(())
    }

    /// Move the cursor to (`col`, `row`) and write `text`.
    pub fn print_at(&mut self, col: u8, row: u8, text: &str) -> Result<(), Error<L::Error>> {
        self.set_cursor(col, row)?;
        self.write(text)
    }
}

/// ST7032 character LCD controller — full interface.
///
/// Extends [`St7032Minimal`] (reachable through `Deref`) with 1 or 2 lines of 8 or 16 columns
/// at 3.3 V or 5 V, display control (on/off, cursor, blink, entry mode, shift), contrast,
/// booster, follower, bias, oscillator frequency, custom characters (CGRAM), double height,
/// ICON RAM and raw instructions.
pub struct St7032Full<L: CharLcdBus> {
    inner: St7032Minimal<L>,
}

impl<L: CharLcdBus> core::ops::Deref for St7032Full<L> {
    type Target = St7032Minimal<L>;
    fn deref(&self) -> &Self::Target {
        &self.inner
    }
}

impl<L: CharLcdBus> core::ops::DerefMut for St7032Full<L> {
    fn deref_mut(&mut self) -> &mut Self::Target {
        &mut self.inner
    }
}

impl<L: CharLcdBus> St7032Full<L> {
    /// Create the driver and run the initialisation sequence of the preset.
    ///
    /// # Arguments
    ///
    /// * `bus`      – Link to the controller (I²C address `0x3E`).
    /// * `lines`    – 1 or 2.
    /// * `columns`  – 8 or 16.
    /// * `supply`   – [`Supply::V3_3`] (booster on) or [`Supply::V5`] (booster off).
    /// * `contrast` – Contrast `C5..C0` 0..63, or `None` for the preset of the supply.
    ///
    /// # Errors
    ///
    /// [`Error::InvalidArgument`] for unsupported `lines` / `columns`, [`Error::Bus`] on a
    /// bus error.
    pub fn new(
        bus: L,
        lines: u8,
        columns: u8,
        supply: Supply,
        contrast: Option<u8>,
    ) -> Result<Self, Error<L::Error>> {
        Ok(Self { inner: St7032Minimal::configure(bus, lines, columns, supply, contrast)? })
    }

    /// Consume the driver and return the link.
    pub fn release(self) -> L {
        self.inner.bus
    }

    // ---- display control ---------------------------------------------------------------

    fn set_display_bit(&mut self, mask: u8, on: bool) -> Result<(), Error<L::Error>> {
        let d = &mut self.inner;
        d.display = if on { d.display | mask } else { d.display & !mask };
        d.display = (d.display & 0x07) | CMD_DISPLAY;
        d.instr30(d.display)
    }

    /// Turn the display on or off (the DDRAM content is kept).
    pub fn display(&mut self, on: bool) -> Result<(), Error<L::Error>> {
        self.set_display_bit(0x04, on)
    }

    /// Show or hide the underline cursor and the blinking block.
    pub fn cursor(&mut self, on: bool, blink: bool) -> Result<(), Error<L::Error>> {
        self.set_display_bit(0x02, on)?;
        self.set_display_bit(0x01, blink)
    }

    /// Set the entry mode: cursor direction (`increment`) and display shift on write.
    pub fn set_entry_mode(&mut self, increment: bool, shift: bool) -> Result<(), Error<L::Error>> {
        self.inner.entry = CMD_ENTRY | if increment { 2 } else { 0 } | if shift { 1 } else { 0 };
        self.inner.instr30(self.inner.entry)
    }

    /// Shift the cursor one position.
    pub fn shift_cursor(&mut self, right: bool) -> Result<(), Error<L::Error>> {
        self.inner.instr30(CMD_SHIFT | if right { 0x04 } else { 0 })
    }

    /// Shift the whole display one position (the cursor follows).
    pub fn shift_display(&mut self, right: bool) -> Result<(), Error<L::Error>> {
        self.inner.instr30(CMD_SHIFT | 0x08 | if right { 0x04 } else { 0 })
    }

    /// Return the cursor and a shifted display to the home position (Return Home, 2 ms).
    pub fn return_home(&mut self) -> Result<(), Error<L::Error>> {
        self.inner.home()
    }

    /// Set a raw DDRAM address `0x00 ..= 0x7F` (for use with display shift).
    pub fn set_ddram_address(&mut self, address: u8) -> Result<(), Error<L::Error>> {
        self.inner.set_ddram(address)
    }

    // ---- contrast and supply -----------------------------------------------------------

    fn ext_begin(&mut self) -> Result<(), Error<L::Error>> {
        self.inner.instr30(self.inner.function(1))
    }

    fn ext_end(&mut self) -> Result<(), Error<L::Error>> {
        self.inner.instr30(self.inner.function(0))
    }

    /// Set the contrast `C5..C0` (0..63).
    pub fn set_contrast(&mut self, value: u8) -> Result<(), Error<L::Error>> {
        self.inner.contrast = value & 0x3F;
        self.ext_begin()?;
        self.inner.instr30(self.inner.power_byte())?;
        self.inner.instr30(CMD_CONTRAST | (self.inner.contrast & 0x0F))?;
        self.ext_end()
    }

    /// Switch the voltage booster on or off (needed at 3.3 V).
    pub fn set_booster(&mut self, on: bool) -> Result<(), Error<L::Error>> {
        self.inner.bon = on as u8;
        self.ext_begin()?;
        self.inner.instr30(self.inner.power_byte())?;
        self.ext_end()
    }

    /// Voltage follower on/off and V0 amplification `ratio` (`Rab2..Rab0` 0..7:
    /// 1 + Rb/Ra = 1, 1.25, 1.5, 1.8, 2, 2.5, 3, 3.75).
    pub fn set_follower(&mut self, on: bool, ratio: u8) -> Result<(), Error<L::Error>> {
        self.inner.fon = on as u8;
        self.inner.rab = ratio & 7;
        self.ext_begin()?;
        self.inner.instr30(CMD_FOLLOWER | (self.inner.fon << 3) | self.inner.rab)?;
        self.ext_end()
    }

    /// LCD bias: 1/5 (default) or 1/4 (`quarter`); the oscillator frequency is kept.
    pub fn set_bias(&mut self, quarter: bool) -> Result<(), Error<L::Error>> {
        self.inner.bs = quarter as u8;
        self.ext_begin()?;
        self.inner.instr30(self.inner.bias_byte())?;
        self.ext_end()
    }

    /// Internal oscillator frequency `F2..F0` (0..7, 4 = 183 Hz); the bias is kept.
    pub fn set_osc_frequency(&mut self, value: u8) -> Result<(), Error<L::Error>> {
        self.inner.f = value & 7;
        self.ext_begin()?;
        self.inner.instr30(self.inner.bias_byte())?;
        self.ext_end()
    }

    // ---- custom characters and special modes -------------------------------------------

    /// Define a user character (CGRAM `index & 7`, rows of 5 bits, bit 4 = leftmost pixel) and
    /// restore the DDRAM address.
    pub fn create_char(&mut self, index: u8, rows: &[u8; 8]) -> Result<(), Error<L::Error>> {
        let saved = self.inner.addr;
        self.inner.instr30(CMD_CGRAM | ((index & 7) << 3))?;
        for r in rows {
            self.inner.data(r & 0x1F)?;
        }
        self.inner.set_ddram(saved)
    }

    /// Double-height font: one line of `columns` characters, only row 0 addressable.
    ///
    /// On switches to 1-line mode (`N = 0`, `DH = 1`); off restores `N` for the line count
    /// and `DH = 0`. The cursor goes to (0, 0); DDRAM is not cleared.
    pub fn set_double_height(&mut self, on: bool) -> Result<(), Error<L::Error>> {
        if on {
            self.inner.n = 0;
            self.inner.dh = 1;
        } else {
            self.inner.n = self.inner.phys_n;
            self.inner.dh = 0;
        }
        self.inner.instr30(self.inner.function(0))?;
        self.inner.set_ddram(0)
    }

    /// ICON display on/off (the reference module has no icons).
    pub fn icon(&mut self, on: bool) -> Result<(), Error<L::Error>> {
        self.inner.ion = on as u8;
        self.ext_begin()?;
        self.inner.instr30(self.inner.power_byte())?;
        self.ext_end()
    }

    /// Write one ICON RAM byte (`address` 0..15) and restore the DDRAM address.
    pub fn write_icon(&mut self, address: u8, value: u8) -> Result<(), Error<L::Error>> {
        let saved = self.inner.addr;
        self.ext_begin()?;
        self.inner.instr30(CMD_ICONADDR | (address & 0x0F))?;
        self.inner.data(value)?;
        self.ext_end()?;
        self.inner.set_ddram(saved)
    }

    /// Send any instruction byte; waits 2 ms for `0x01..=0x03`, else 30 us.
    pub fn send_command(&mut self, instruction: u8) -> Result<(), Error<L::Error>> {
        let wait = if (1..=3).contains(&instruction) { 2000 } else { 30 };
        self.inner.instr(instruction, wait)
    }

    /// Send any data byte and wait 30 us.
    pub fn send_data(&mut self, value: u8) -> Result<(), Error<L::Error>> {
        self.inner.write_char(value)
    }
}

#[cfg(all(test, feature = "std"))]
mod tests {
    use super::*;
    use crate::connection::charlcd::{CharLcdEvent, CharLcdMock};

    /// R reset, I<hh> instruction, D<hh> data byte, d<ms> delay, u<us> microsecond delay.
    fn trace(bus: &CharLcdMock, from: usize) -> String {
        bus.events[from..]
            .iter()
            .map(|e| match *e {
                CharLcdEvent::Reset => "R".to_string(),
                CharLcdEvent::Write(false, v) => format!("I{:02X}", v),
                CharLcdEvent::Write(true, v) => format!("D{:02X}", v),
                CharLcdEvent::DelayMs(ms) => format!("d{}", ms),
                CharLcdEvent::DelayUs(us) => format!("u{}", us),
                CharLcdEvent::Backlight(_) => "B".to_string(),
            })
            .collect::<Vec<_>>()
            .join(" ")
    }

    fn mock() -> CharLcdMock {
        CharLcdMock::new(8, false)
    }

    fn full(lines: u8, columns: u8, supply: Supply) -> St7032Full<CharLcdMock> {
        St7032Full::new(mock(), lines, columns, supply, None).unwrap()
    }

    fn mark(d: &St7032Full<CharLcdMock>) -> usize {
        d.inner.bus.events.len()
    }

    const TAIL: &str = " d200 I38 u30 I0C u30 I01 d2 I06 u30";

    #[test]
    fn init_sequence_3v3() {
        let d = St7032Minimal::new(mock()).unwrap();
        assert_eq!((d.columns(), d.rows()), (16, 2));
        assert_eq!(trace(&d.release(), 0), format!("R I39 u30 I14 u30 I78 u30 I56 u30 I6C u30{}", TAIL));
    }

    #[test]
    fn minimal_operations() {
        let mut d = St7032Minimal::new(mock()).unwrap();
        let mut n = d.bus.events.len();
        d.clear().unwrap();
        assert_eq!(trace(&d.bus, n), "I01 d2");
        n = d.bus.events.len();
        d.home().unwrap();
        assert_eq!(trace(&d.bus, n), "I02 d2");
        n = d.bus.events.len();
        d.set_cursor(3, 1).unwrap();
        assert_eq!(trace(&d.bus, n), "IC3 u30");
        n = d.bus.events.len();
        d.set_cursor(16, 0).unwrap();
        d.set_cursor(0, 2).unwrap();
        assert_eq!(d.bus.events.len(), n);
        d.write("Hi").unwrap();
        assert_eq!(trace(&d.bus, n), "D48 u30 D69 u30");
        n = d.bus.events.len();
        d.write("aäz~").unwrap();
        assert_eq!(trace(&d.bus, n), "D61 u30 D3F u30 D7A u30 D3F u30");
        n = d.bus.events.len();
        d.write_char(0x05).unwrap();
        assert_eq!(trace(&d.bus, n), "D05 u30");
        n = d.bus.events.len();
        d.print_at(2, 1, "x").unwrap();
        assert_eq!(trace(&d.bus, n), "IC2 u30 D78 u30");
    }

    #[test]
    fn presets() {
        let t = |lines, columns, supply, contrast: Option<u8>| {
            let d = St7032Full::new(mock(), lines, columns, supply, contrast).unwrap();
            trace(&d.release(), 0)
        };
        assert_eq!(t(2, 16, Supply::V3_3, None), format!("R I39 u30 I14 u30 I78 u30 I56 u30 I6C u30{}", TAIL));
        assert_eq!(t(2, 16, Supply::V5, None), format!("R I39 u30 I14 u30 I79 u30 I50 u30 I6C u30{}", TAIL));
        let one = " d200 I30 u30 I0C u30 I01 d2 I06 u30";
        assert_eq!(t(1, 8, Supply::V3_3, None), format!("R I31 u30 I14 u30 I78 u30 I56 u30 I6C u30{}", one));
        assert_eq!(t(1, 16, Supply::V5, None), format!("R I31 u30 I14 u30 I79 u30 I50 u30 I6C u30{}", one));
        assert_eq!(
            t(2, 16, Supply::V3_3, Some(0x2A)),
            format!("R I39 u30 I14 u30 I7A u30 I56 u30 I6C u30{}", TAIL)
        );
        let d = full(1, 8, Supply::V3_3);
        assert_eq!((d.columns(), d.rows()), (8, 1));
        assert!(matches!(St7032Full::new(mock(), 3, 16, Supply::V3_3, None), Err(Error::InvalidArgument)));
        assert!(matches!(St7032Full::new(mock(), 2, 20, Supply::V3_3, None), Err(Error::InvalidArgument)));
    }

    #[test]
    fn control_instructions() {
        let mut d = full(2, 16, Supply::V3_3);
        let cases: Vec<(Box<dyn Fn(&mut St7032Full<CharLcdMock>)>, &str)> = vec![
            (Box::new(|d| d.display(false).unwrap()), "I08 u30"),
            (Box::new(|d| d.display(true).unwrap()), "I0C u30"),
            (Box::new(|d| d.cursor(true, true).unwrap()), "I0E u30 I0F u30"),
            (Box::new(|d| d.cursor(false, false).unwrap()), "I0D u30 I0C u30"),
            (Box::new(|d| d.set_entry_mode(false, true).unwrap()), "I05 u30"),
            (Box::new(|d| d.set_entry_mode(true, false).unwrap()), "I06 u30"),
            (Box::new(|d| { d.shift_cursor(true).unwrap(); d.shift_cursor(false).unwrap() }), "I14 u30 I10 u30"),
            (Box::new(|d| { d.shift_display(true).unwrap(); d.shift_display(false).unwrap() }), "I1C u30 I18 u30"),
            (Box::new(|d| d.return_home().unwrap()), "I02 d2"),
            (Box::new(|d| d.set_ddram_address(0x45).unwrap()), "IC5 u30"),
            (
                Box::new(|d| { d.send_command(0x1F).unwrap(); d.send_command(0x02).unwrap(); d.send_data(0x41).unwrap() }),
                "I1F u30 I02 d2 D41 u30",
            ),
        ];
        for (f, want) in cases {
            let n = mark(&d);
            f(&mut d);
            assert_eq!(trace(&d.inner.bus, n), want);
        }
    }

    #[test]
    fn extension_table_instructions() {
        let mut d = full(2, 16, Supply::V3_3);
        let cases: Vec<(Box<dyn Fn(&mut St7032Full<CharLcdMock>)>, &str)> = vec![
            (Box::new(|d| d.set_contrast(0x2D).unwrap()), "I39 u30 I56 u30 I7D u30 I38 u30"),
            (Box::new(|d| d.set_booster(false).unwrap()), "I39 u30 I52 u30 I38 u30"),
            (Box::new(|d| d.set_booster(true).unwrap()), "I39 u30 I56 u30 I38 u30"),
            (Box::new(|d| d.set_follower(true, 3).unwrap()), "I39 u30 I6B u30 I38 u30"),
            (Box::new(|d| d.set_follower(false, 7).unwrap()), "I39 u30 I67 u30 I38 u30"),
            (Box::new(|d| d.set_bias(true).unwrap()), "I39 u30 I1C u30 I38 u30"),
            (Box::new(|d| d.set_osc_frequency(7).unwrap()), "I39 u30 I1F u30 I38 u30"),
            (Box::new(|d| d.set_bias(false).unwrap()), "I39 u30 I17 u30 I38 u30"),
            (Box::new(|d| d.icon(true).unwrap()), "I39 u30 I5E u30 I38 u30"),
            (Box::new(|d| d.write_icon(3, 0x15).unwrap()), "I39 u30 I43 u30 D15 u30 I38 u30 I80 u30"),
        ];
        for (f, want) in cases {
            let n = mark(&d);
            f(&mut d);
            assert_eq!(trace(&d.inner.bus, n), want);
        }
    }

    #[test]
    fn custom_characters_and_double_height() {
        let mut d = full(2, 16, Supply::V3_3);
        d.set_cursor(5, 1).unwrap();
        let mut n = mark(&d);
        d.create_char(2, &[0x1F, 0x00, 0xFF, 0x01, 0x02, 0x04, 0x08, 0x10]).unwrap();
        assert_eq!(
            trace(&d.inner.bus, n),
            "I50 u30 D1F u30 D00 u30 D1F u30 D01 u30 D02 u30 D04 u30 D08 u30 D10 u30 IC5 u30"
        );
        n = mark(&d);
        d.create_char(9, &[0; 8]).unwrap();
        assert!(trace(&d.inner.bus, n).starts_with("I48 u30"));
        n = mark(&d);
        d.set_double_height(true).unwrap();
        assert_eq!(trace(&d.inner.bus, n), "I34 u30 I80 u30");
        n = mark(&d);
        d.set_cursor(0, 1).unwrap();
        assert_eq!(mark(&d), n);
        d.set_contrast(0x28).unwrap();
        assert!(trace(&d.inner.bus, n).starts_with("I35 u30"));
        n = mark(&d);
        d.set_double_height(false).unwrap();
        assert_eq!(trace(&d.inner.bus, n), "I38 u30 I80 u30");

        let mut one = full(1, 8, Supply::V3_3);
        n = mark(&one);
        one.set_double_height(true).unwrap();
        assert_eq!(trace(&one.inner.bus, n), "I34 u30 I80 u30");
        n = mark(&one);
        one.set_double_height(false).unwrap();
        assert_eq!(trace(&one.inner.bus, n), "I30 u30 I80 u30");
    }
}
