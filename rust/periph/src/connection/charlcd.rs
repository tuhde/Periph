//! Character LCD links: HD44780 register interface (RS + instruction / data byte), write-only.
//!
//! [`CharLcdBus`] delivers one instruction or data byte to an HD44780-style controller and owns
//! everything link-specific: nibble splitting, E strobes, I²C control bytes, the interface-width
//! reset sequence, the backlight line and the delays. Three links implement it:
//!
//! - [`Pcf8574CharLcd`] — PCF8574 I²C backpack
//! - [`ParallelCharLcd`] — 4-bit parallel GPIO bus
//! - [`I2cCharLcd`] — controller with a native I²C interface (AiP31068, RW1063, ST7032)
//!
//! `CharLcdMock` (feature `std`) records every call for unit tests.
//!
//! See `specs/transport_charlcd.md`.

use embedded_hal::delay::DelayNs;
use embedded_hal::digital::OutputPin;
use embedded_hal::i2c::I2c;

/// Link to an HD44780-style character LCD controller (write-only).
pub trait CharLcdBus {
    /// Error of the underlying bus or pins.
    type Error;

    /// Send one instruction (`rs` false) or data (`rs` true) byte; does not wait for execution.
    fn write(&mut self, value: u8, rs: bool) -> Result<(), Self::Error>;

    /// Power-up wait and interface-width synchronisation, called once before Function Set.
    fn reset_interface(&mut self) -> Result<(), Self::Error>;

    /// Width of the controller interface, 4 or 8 (the Function Set DL bit).
    fn interface_bits(&self) -> u8;

    /// Switch the backlight; ignored where there is no backlight line.
    fn set_backlight(&mut self, on: bool) -> Result<(), Self::Error>;

    /// True if the link can switch a backlight.
    fn has_backlight(&self) -> bool;

    /// Block for at least `us` microseconds.
    fn delay_us(&mut self, us: u32);

    /// Block for at least `ms` milliseconds.
    fn delay_ms(&mut self, ms: u32);
}

/// PCF8574 output bit number (0..7) of each LCD signal. R/W is always written 0.
#[derive(Clone, Copy, Debug)]
pub struct Pcf8574Pins {
    /// Register select.
    pub rs: u8,
    /// Read / write (held low).
    pub rw: u8,
    /// Enable.
    pub e: u8,
    /// Backlight (1 = on).
    pub backlight: u8,
    /// Data bit 4.
    pub d4: u8,
    /// Data bit 5.
    pub d5: u8,
    /// Data bit 6.
    pub d6: u8,
    /// Data bit 7.
    pub d7: u8,
}

impl Default for Pcf8574Pins {
    /// The wiring of the common backpacks: RS, R/W, E, backlight, D4..D7 on P0..P7.
    fn default() -> Self {
        Self { rs: 0, rw: 1, e: 2, backlight: 3, d4: 4, d5: 5, d6: 6, d7: 7 }
    }
}

/// Character LCD behind a PCF8574 I²C backpack.
///
/// Each byte written to the expander sets all eight outputs, so one instruction or data byte is
/// one I²C write transaction of 4 bytes (5 when RS changes).
pub struct Pcf8574CharLcd<I2C, D> {
    i2c: I2C,
    delay: D,
    addr: u8,
    pins: Pcf8574Pins,
    rs: Option<bool>, // RS level on the expander outputs, None = unknown
    backlight: bool,
}

impl<I2C: I2c, D: DelayNs> Pcf8574CharLcd<I2C, D> {
    /// Create the link with the default backpack wiring.
    ///
    /// # Arguments
    /// * `i2c` — I²C bus (100 kHz maximum).
    /// * `delay` — Delay provider.
    /// * `addr` — Expander address, `0x27` (PCF8574) or `0x3F` (PCF8574A) on most backpacks.
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self::with_pins(i2c, delay, addr, Pcf8574Pins::default())
    }

    /// Create the link with a custom wiring.
    pub fn with_pins(i2c: I2C, delay: D, addr: u8, pins: Pcf8574Pins) -> Self {
        Self { i2c, delay, addr, pins, rs: None, backlight: true }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        (self.i2c, self.delay)
    }

    fn byte(&self, nibble: u8, rs: bool) -> u8 {
        let p = &self.pins;
        let mut value = 0;
        if rs {
            value |= 1 << p.rs;
        }
        if self.backlight {
            value |= 1 << p.backlight;
        }
        for (i, bit) in [p.d4, p.d5, p.d6, p.d7].iter().enumerate() {
            if nibble & (1 << i) != 0 {
                value |= 1 << bit;
            }
        }
        value
    }

    fn idle(&mut self) -> Result<(), I2C::Error> {
        self.rs = Some(false);
        let value = self.byte(0, false);
        self.i2c.write(self.addr, &[value])
    }

    fn strobe(&mut self, nibble: u8) -> Result<(), I2C::Error> {
        let value = self.byte(nibble, false);
        self.i2c.write(self.addr, &[value | (1 << self.pins.e), value])
    }
}

/// The "Initializing by Instruction" sequence shared by the two 4-bit links.
macro_rules! reset_4bit {
    ($self:ident) => {{
        $self.idle()?;
        $self.delay.delay_ms(50);
        $self.strobe(0x3)?;
        $self.delay.delay_ms(5);
        $self.strobe(0x3)?;
        $self.delay.delay_us(150);
        $self.strobe(0x3)?;
        $self.delay.delay_us(150);
        $self.strobe(0x2)?;
        $self.delay.delay_us(150);
        Ok(())
    }};
}

impl<I2C: I2c, D: DelayNs> CharLcdBus for Pcf8574CharLcd<I2C, D> {
    type Error = I2C::Error;

    fn write(&mut self, value: u8, rs: bool) -> Result<(), I2C::Error> {
        let e = 1 << self.pins.e;
        let high = self.byte(value >> 4, rs);
        let low = self.byte(value & 0x0F, rs);
        // The leading `high` gives RS its setup time before E rises.
        let data = [high, high | e, high, low | e, low];
        let start = if self.rs == Some(rs) { 1 } else { 0 };
        self.rs = Some(rs);
        self.i2c.write(self.addr, &data[start..])
    }

    fn reset_interface(&mut self) -> Result<(), I2C::Error> {
        reset_4bit!(self)
    }

    fn interface_bits(&self) -> u8 {
        4
    }

    fn set_backlight(&mut self, on: bool) -> Result<(), I2C::Error> {
        self.backlight = on;
        let value = self.byte(0, self.rs == Some(true));
        self.i2c.write(self.addr, &[value])
    }

    fn has_backlight(&self) -> bool {
        true
    }

    fn delay_us(&mut self, us: u32) {
        self.delay.delay_us(us);
    }

    fn delay_ms(&mut self, ms: u32) {
        self.delay.delay_ms(ms);
    }
}

/// Character LCD on a 4-bit parallel bus of GPIOs. Tie R/W to GND; leave D0..D3 open.
pub struct ParallelCharLcd<P, D> {
    rs: P,
    e: P,
    data: [P; 4],
    backlight_pin: Option<P>,
    delay: D,
    backlight: bool,
}

impl<P: OutputPin, D: DelayNs> ParallelCharLcd<P, D> {
    /// Create the link.
    ///
    /// # Arguments
    /// * `rs` — Register select.
    /// * `e` — Enable.
    /// * `data` — D4, D5, D6, D7.
    /// * `backlight` — Optional pin driving the backlight transistor (high = on).
    /// * `delay` — Delay provider.
    pub fn new(rs: P, e: P, data: [P; 4], backlight: Option<P>, delay: D) -> Self {
        Self { rs, e, data, backlight_pin: backlight, delay, backlight: true }
    }

    fn set(pin: &mut P, high: bool) -> Result<(), P::Error> {
        if high {
            pin.set_high()
        } else {
            pin.set_low()
        }
    }

    fn strobe_nibble(&mut self, nibble: u8) -> Result<(), P::Error> {
        for (i, pin) in self.data.iter_mut().enumerate() {
            Self::set(pin, nibble & (1 << i) != 0)?;
        }
        self.delay.delay_us(1);
        self.e.set_high()?;
        self.delay.delay_us(1);
        self.e.set_low()?;
        self.delay.delay_us(1);
        Ok(())
    }

    fn idle(&mut self) -> Result<(), P::Error> {
        self.e.set_low()?;
        self.rs.set_low()?;
        match &mut self.backlight_pin {
            Some(pin) => Self::set(pin, self.backlight),
            None => Ok(()),
        }
    }

    fn strobe(&mut self, nibble: u8) -> Result<(), P::Error> {
        self.rs.set_low()?;
        self.strobe_nibble(nibble)
    }
}

impl<P: OutputPin, D: DelayNs> CharLcdBus for ParallelCharLcd<P, D> {
    type Error = P::Error;

    fn write(&mut self, value: u8, rs: bool) -> Result<(), P::Error> {
        Self::set(&mut self.rs, rs)?;
        self.strobe_nibble(value >> 4)?;
        self.strobe_nibble(value & 0x0F)
    }

    fn reset_interface(&mut self) -> Result<(), P::Error> {
        reset_4bit!(self)
    }

    fn interface_bits(&self) -> u8 {
        4
    }

    fn set_backlight(&mut self, on: bool) -> Result<(), P::Error> {
        self.backlight = on;
        match &mut self.backlight_pin {
            Some(pin) => Self::set(pin, on),
            None => Ok(()),
        }
    }

    fn has_backlight(&self) -> bool {
        self.backlight_pin.is_some()
    }

    fn delay_us(&mut self, us: u32) {
        self.delay.delay_us(us);
    }

    fn delay_ms(&mut self, ms: u32) {
        self.delay.delay_ms(ms);
    }
}

/// Character LCD controller with a native I²C interface (AiP31068, RW1063, ST7032).
///
/// Every byte is one I²C write of `[control, value]`: control `0x00` = instruction, `0x40` =
/// data. No backlight line.
pub struct I2cCharLcd<I2C, D> {
    i2c: I2C,
    delay: D,
    addr: u8,
}

impl<I2C: I2c, D: DelayNs> I2cCharLcd<I2C, D> {
    /// Create the link.
    ///
    /// # Arguments
    /// * `i2c` — I²C bus (400 kHz maximum).
    /// * `delay` — Delay provider.
    /// * `addr` — `0x3E` (AiP31068, ST7032) or `0x3C..=0x3F` (RW1063).
    pub fn new(i2c: I2C, delay: D, addr: u8) -> Self {
        Self { i2c, delay, addr }
    }

    /// Release the I²C bus and the delay provider.
    pub fn release(self) -> (I2C, D) {
        (self.i2c, self.delay)
    }
}

impl<I2C: I2c, D: DelayNs> CharLcdBus for I2cCharLcd<I2C, D> {
    type Error = I2C::Error;

    fn write(&mut self, value: u8, rs: bool) -> Result<(), I2C::Error> {
        self.i2c.write(self.addr, &[if rs { 0x40 } else { 0x00 }, value])
    }

    fn reset_interface(&mut self) -> Result<(), I2C::Error> {
        self.delay.delay_ms(50);
        Ok(())
    }

    fn interface_bits(&self) -> u8 {
        8
    }

    fn set_backlight(&mut self, _on: bool) -> Result<(), I2C::Error> {
        Ok(())
    }

    fn has_backlight(&self) -> bool {
        false
    }

    fn delay_us(&mut self, us: u32) {
        self.delay.delay_us(us);
    }

    fn delay_ms(&mut self, ms: u32) {
        self.delay.delay_ms(ms);
    }
}

/// One recorded call of [`CharLcdMock`].
#[cfg(feature = "std")]
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum CharLcdEvent {
    /// `reset_interface()`.
    Reset,
    /// `write(value, rs)`.
    Write(bool, u8),
    /// `set_backlight(on)`.
    Backlight(bool),
    /// `delay_us(us)`.
    DelayUs(u32),
    /// `delay_ms(ms)`.
    DelayMs(u32),
}

/// In-memory [`CharLcdBus`] for unit tests: records every call in `events`; delays return at once.
#[cfg(feature = "std")]
pub struct CharLcdMock {
    /// Every call in order.
    pub events: std::vec::Vec<CharLcdEvent>,
    bits: u8,
    backlight: bool,
}

#[cfg(feature = "std")]
impl CharLcdMock {
    /// Create a mock reporting `interface_bits` (4 or 8) and whether it has a backlight.
    pub fn new(interface_bits: u8, has_backlight: bool) -> Self {
        Self { events: std::vec::Vec::new(), bits: interface_bits, backlight: has_backlight }
    }

    /// `(rs, value)` of every write so far.
    pub fn writes(&self) -> std::vec::Vec<(bool, u8)> {
        self.events
            .iter()
            .filter_map(|e| match *e {
                CharLcdEvent::Write(rs, value) => Some((rs, value)),
                _ => None,
            })
            .collect()
    }
}

#[cfg(feature = "std")]
impl CharLcdBus for CharLcdMock {
    type Error = core::convert::Infallible;

    fn write(&mut self, value: u8, rs: bool) -> Result<(), Self::Error> {
        self.events.push(CharLcdEvent::Write(rs, value));
        Ok(())
    }

    fn reset_interface(&mut self) -> Result<(), Self::Error> {
        self.events.push(CharLcdEvent::Reset);
        Ok(())
    }

    fn interface_bits(&self) -> u8 {
        self.bits
    }

    fn set_backlight(&mut self, on: bool) -> Result<(), Self::Error> {
        self.events.push(CharLcdEvent::Backlight(on));
        Ok(())
    }

    fn has_backlight(&self) -> bool {
        self.backlight
    }

    fn delay_us(&mut self, us: u32) {
        self.events.push(CharLcdEvent::DelayUs(us));
    }

    fn delay_ms(&mut self, ms: u32) {
        self.events.push(CharLcdEvent::DelayMs(ms));
    }
}
