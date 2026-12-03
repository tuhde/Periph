//! PCF8566 — 24 × 4 universal LCD segment driver (NXP).
//!
//! Drives an LCD with up to four backplanes and 24 segments (up to twelve
//! 7-segment digits): static, 1:2, 1:3 or 1:4 multiplex with 1/2 or 1/3 bias,
//! blinking (including alternate-RAM-bank blinking), RAM bank switching in
//! static and 1:2 mode and a power-saving mode. The chip is write-only over
//! I²C (`0x3E` with SA0 = VSS, `0x3F` with SA0 = VDD); the driver only writes.
//!
//! Every transaction is `[command byte]… [display data byte]…`. Bit 7 of a
//! command byte is the continuation bit C: 1 means another command follows,
//! 0 marks the last command; all bytes after it are display data — see
//! `specs/display/pcf8566.md`.

use embedded_hal::i2c::I2c;

const CMD_MODE_SET: u8 = 0x40;
const CMD_LOAD_PTR: u8 = 0x00;
const CMD_DEVICE_SELECT: u8 = 0x60;
const CMD_BLINK: u8 = 0x70;
const CMD_BANK_SELECT: u8 = 0x78;
const CONTINUE: u8 = 0x80;

const MODE_LP: u8 = 0x10;
const MODE_E: u8 = 0x08;
const MODE_B: u8 = 0x04;

// M1:M0 and display RAM columns per data byte, indexed by backplanes (1–4).
const MODE_CODES: [u8; 5] = [0, 0x01, 0x02, 0x03, 0x00];
const COLUMNS_PER_BYTE: [u8; 5] = [0, 8, 4, 3, 2];

const COLUMNS: u8 = 24;

/// Longest `data` accepted by [`Pcf8566Minimal::write_raw`] in one transaction.
pub const PCF8566_MAX_DATA: usize = 24;

/// 7-bit I²C address with SA0 = VSS; SA0 = VDD gives `0x3F`.
pub const PCF8566_I2C_ADDRESS: u8 = 0x3E;

/// 7-segment bytes for digits 0–9 in the default 1:4 wiring (bits a c b DP f e g d).
pub const PCF8566_SEVEN_SEG: [u8; 10] = [0xED, 0x60, 0xA7, 0xE3, 0x6A, 0xCB, 0xCF, 0xE0, 0xEF, 0xEB];
/// Decimal point bit; OR it into a [`PCF8566_SEVEN_SEG`] byte.
pub const PCF8566_SEG_DP: u8 = 0x10;
/// Blank digit.
pub const PCF8566_SEG_BLANK: u8 = 0x00;

/// Blink off.
pub const PCF8566_BLINK_OFF: u8 = 0;
/// Blink at about 2 Hz.
pub const PCF8566_BLINK_2_HZ: u8 = 1;
/// Blink at about 1 Hz.
pub const PCF8566_BLINK_1_HZ: u8 = 2;
/// Blink at about 0.5 Hz.
pub const PCF8566_BLINK_0_5_HZ: u8 = 3;
/// 1/3 bias.
pub const PCF8566_BIAS_1_3: u8 = 0;
/// 1/2 bias.
pub const PCF8566_BIAS_1_2: u8 = 1;

/// Errors from the PCF8566 driver.
#[derive(Debug)]
pub enum Pcf8566Error<E> {
    /// The underlying I²C bus returned an error.
    Bus(E),
    /// An argument is out of range.
    InvalidArgument,
}

impl<E> From<E> for Pcf8566Error<E> {
    fn from(e: E) -> Self {
        Pcf8566Error::Bus(e)
    }
}

fn clear_bytes(backplanes: u8) -> usize {
    let cpb = COLUMNS_PER_BYTE[backplanes as usize] as usize;
    (COLUMNS as usize).div_ceil(cpb)
}

/// PCF8566 — minimal interface: initialise, clear, raw writes and 7-segment digits.
pub struct Pcf8566Minimal<I2C> {
    i2c: I2C,
    addr: u8,
    backplanes: u8,
}

impl<I2C: I2c> Pcf8566Minimal<I2C> {
    /// Construct the driver and run the initialization sequence in one
    /// transaction: mode set `0xC8` (1:4 multiplex, 1/3 bias, display enabled,
    /// normal power, continued) and load data pointer 0 followed by 12 zero
    /// bytes that clear all 24 columns. Wait at least 1 ms after power-on
    /// first. `addr` is `0x3E` or `0x3F`.
    pub fn new(i2c: I2C, addr: u8) -> Result<Self, I2C::Error> {
        let mut s = Self { i2c, addr, backplanes: 4 };
        let mut buf = [0u8; 2 + 12];
        buf[0] = CONTINUE | CMD_MODE_SET | MODE_E | MODE_CODES[4];
        buf[1] = CMD_LOAD_PTR;
        s.i2c.write(s.addr, &buf)?;
        Ok(s)
    }

    fn write_cmd(&mut self, cmd: u8) -> Result<(), I2C::Error> {
        self.i2c.write(self.addr, &[cmd])
    }

    /// Zero the display RAM (all segments off) with enough zero bytes to cover
    /// all 24 columns in the current drive mode.
    pub fn clear(&mut self) -> Result<(), I2C::Error> {
        let buf = [0u8; 1 + 12];
        let n = 1 + clear_bytes(self.backplanes);
        self.i2c.write(self.addr, &buf[..n])
    }

    /// Load the data pointer with `address` (0–23) and write raw display data
    /// (at most [`PCF8566_MAX_DATA`] bytes). One byte covers 2 columns in 1:4
    /// mode (8 / 4 / 3 in static / 1:2 / 1:3 mode). Empty `data` sends nothing.
    pub fn write_raw(&mut self, address: u8, data: &[u8]) -> Result<(), Pcf8566Error<I2C::Error>> {
        if address >= COLUMNS || data.len() > PCF8566_MAX_DATA {
            return Err(Pcf8566Error::InvalidArgument);
        }
        if data.is_empty() {
            return Ok(());
        }
        let mut buf = [0u8; 1 + PCF8566_MAX_DATA];
        buf[0] = CMD_LOAD_PTR | address;
        buf[1..=data.len()].copy_from_slice(data);
        self.i2c.write(self.addr, &buf[..=data.len()])?;
        Ok(())
    }

    /// Write one 7-segment byte (bits a c b DP f e g d; see
    /// [`PCF8566_SEVEN_SEG`] and [`PCF8566_SEG_DP`]) at RAM column
    /// `position * 2` (1:4 mode). `position` is 0–11.
    pub fn set_digit_7seg(&mut self, position: u8, segments: u8) -> Result<(), Pcf8566Error<I2C::Error>> {
        if position >= COLUMNS / 2 {
            return Err(Pcf8566Error::InvalidArgument);
        }
        self.write_raw(position * 2, &[segments])
    }

    /// Consume the driver and return the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.i2c
    }
}

/// PCF8566 — full interface: extends [`Pcf8566Minimal`] with display enable,
/// drive mode and bias, power-saving mode, blinking, RAM bank selection and
/// device select for cascaded drivers.
///
/// Every mode-set command is rebuilt from the driver's copy of E, LP, bias
/// and drive mode, so changing one field keeps the others.
pub struct Pcf8566Full<I2C> {
    inner: Pcf8566Minimal<I2C>,
    enabled: bool,
    power_saving: bool,
    bias: u8,
}

impl<I2C: I2c> Pcf8566Full<I2C> {
    /// Construct the driver and run the initialization sequence (see
    /// [`Pcf8566Minimal::new`]).
    pub fn new(i2c: I2C, addr: u8) -> Result<Self, I2C::Error> {
        Ok(Self { inner: Pcf8566Minimal::new(i2c, addr)?, enabled: true, power_saving: false, bias: PCF8566_BIAS_1_3 })
    }

    /// Zero the display RAM. Delegates to [`Pcf8566Minimal::clear`].
    pub fn clear(&mut self) -> Result<(), I2C::Error> {
        self.inner.clear()
    }

    /// Write raw display data. Delegates to [`Pcf8566Minimal::write_raw`].
    pub fn write_raw(&mut self, address: u8, data: &[u8]) -> Result<(), Pcf8566Error<I2C::Error>> {
        self.inner.write_raw(address, data)
    }

    /// Write one 7-segment digit. Delegates to [`Pcf8566Minimal::set_digit_7seg`].
    pub fn set_digit_7seg(&mut self, position: u8, segments: u8) -> Result<(), Pcf8566Error<I2C::Error>> {
        self.inner.set_digit_7seg(position, segments)
    }

    fn send_mode(&mut self) -> Result<(), I2C::Error> {
        let mut mode = CMD_MODE_SET | MODE_CODES[self.inner.backplanes as usize];
        if self.power_saving {
            mode |= MODE_LP;
        }
        if self.enabled {
            mode |= MODE_E;
        }
        if self.bias == PCF8566_BIAS_1_2 {
            mode |= MODE_B;
        }
        self.inner.write_cmd(mode)
    }

    /// Enable the display (mode set with E = 1).
    pub fn enable(&mut self) -> Result<(), I2C::Error> {
        self.enabled = true;
        self.send_mode()
    }

    /// Blank the display (E = 0); the RAM contents are kept.
    pub fn disable(&mut self) -> Result<(), I2C::Error> {
        self.enabled = false;
        self.send_mode()
    }

    /// Set the drive mode — `backplanes` 1 (static), 2 (1:2), 3 (1:3) or 4
    /// (1:4 multiplex) — and `bias` ([`PCF8566_BIAS_1_3`] or
    /// [`PCF8566_BIAS_1_2`]). Display enable and power-saving are kept.
    pub fn set_mode(&mut self, backplanes: u8, bias: u8) -> Result<(), Pcf8566Error<I2C::Error>> {
        if !(1..=4).contains(&backplanes) || bias > 1 {
            return Err(Pcf8566Error::InvalidArgument);
        }
        self.inner.backplanes = backplanes;
        self.bias = bias;
        self.send_mode()?;
        Ok(())
    }

    /// Switch power-saving mode (LP bit) on or off.
    pub fn set_power_saving(&mut self, on: bool) -> Result<(), I2C::Error> {
        self.power_saving = on;
        self.send_mode()
    }

    /// Set blinking: `frequency` 0 = off, 1 ≈ 2 Hz, 2 ≈ 1 Hz, 3 ≈ 0.5 Hz (at
    /// 200 kHz); `alternate_bank` selects alternate-RAM-bank blinking (static
    /// and 1:2 only).
    pub fn set_blink(&mut self, frequency: u8, alternate_bank: bool) -> Result<(), Pcf8566Error<I2C::Error>> {
        if frequency > 3 {
            return Err(Pcf8566Error::InvalidArgument);
        }
        let ab = if alternate_bank { 0x04 } else { 0 };
        self.inner.write_cmd(CMD_BLINK | ab | frequency)?;
        Ok(())
    }

    /// Select the RAM bank that stores arriving data (`input_bank`) and the
    /// bank that is displayed (`output_bank`), each 0 or 1 (static and 1:2 only).
    pub fn set_bank(&mut self, input_bank: u8, output_bank: u8) -> Result<(), Pcf8566Error<I2C::Error>> {
        if input_bank > 1 || output_bank > 1 {
            return Err(Pcf8566Error::InvalidArgument);
        }
        self.inner.write_cmd(CMD_BANK_SELECT | (input_bank << 1) | output_bank)?;
        Ok(())
    }

    /// Set the subaddress counter (0–7) for cascaded drivers; it must match the
    /// A0–A2 pins of the target device.
    pub fn device_select(&mut self, subaddress: u8) -> Result<(), Pcf8566Error<I2C::Error>> {
        if subaddress > 7 {
            return Err(Pcf8566Error::InvalidArgument);
        }
        self.inner.write_cmd(CMD_DEVICE_SELECT | subaddress)?;
        Ok(())
    }

    /// RAM columns one data byte covers in the current mode: 8 (static),
    /// 4 (1:2), 3 (1:3) or 2 (1:4).
    pub fn columns_per_byte(&self) -> u8 {
        COLUMNS_PER_BYTE[self.inner.backplanes as usize]
    }

    /// Consume the driver and return the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.inner.release()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as I2cTransaction};

    const ADDR: u8 = PCF8566_I2C_ADDRESS;

    fn with_zeros(head: &[u8], n: usize) -> Vec<u8> {
        let mut v = head.to_vec();
        v.extend(std::iter::repeat(0u8).take(n));
        v
    }

    fn init() -> I2cTransaction {
        I2cTransaction::write(ADDR, with_zeros(&[0xC8, 0x00], 12))
    }

    #[test]
    fn minimal_api() {
        let expectations = [
            init(),
            I2cTransaction::write(ADDR, with_zeros(&[0x00], 12)),
            I2cTransaction::write(ADDR, vec![0x05, 0xAB, 0xCD]),
            I2cTransaction::write(ADDR, vec![0x17, 0x01]),
            I2cTransaction::write(ADDR, vec![0x06, 0xE0]),
            I2cTransaction::write(ADDR, vec![0x16, 0xFF]),
        ];
        let mut i2c = I2cMock::new(&expectations);
        let mut lcd = Pcf8566Minimal::new(i2c.clone(), ADDR).unwrap();
        lcd.clear().unwrap();
        lcd.write_raw(5, &[0xAB, 0xCD]).unwrap();
        lcd.write_raw(23, &[0x01]).unwrap();
        lcd.write_raw(3, &[]).unwrap(); // no bus access
        assert!(matches!(lcd.write_raw(24, &[1]), Err(Pcf8566Error::InvalidArgument)));
        assert!(matches!(lcd.write_raw(0, &[0; 25]), Err(Pcf8566Error::InvalidArgument)));
        lcd.set_digit_7seg(3, PCF8566_SEVEN_SEG[7]).unwrap();
        lcd.set_digit_7seg(11, PCF8566_SEVEN_SEG[8] | PCF8566_SEG_DP).unwrap();
        assert!(matches!(lcd.set_digit_7seg(12, 0), Err(Pcf8566Error::InvalidArgument)));
        i2c.done();
    }

    #[test]
    fn full_api() {
        let w = |b: u8| I2cTransaction::write(ADDR, vec![b]);
        let expectations = [
            init(),
            w(0x40), // disable
            w(0x48), // enable
            w(0x4D), // set_mode(1, 1/2)
            I2cTransaction::write(ADDR, with_zeros(&[0x00], 3)),
            w(0x4A), // set_mode(2, 1/3)
            I2cTransaction::write(ADDR, with_zeros(&[0x00], 6)),
            w(0x4B), // set_mode(3, 1/3)
            I2cTransaction::write(ADDR, with_zeros(&[0x00], 8)),
            w(0x48), // set_mode(4, 1/3)
            w(0x58), // power saving on
            w(0x5E), // set_mode(2, 1/2) keeps LP
            w(0x56), // disable keeps LP and mode
            w(0x5E), // enable
            w(0x4E), // power saving off
            w(0x72), // blink 1 Hz
            w(0x77), // blink 0.5 Hz alternate bank
            w(0x7A), // bank 1, 0
            w(0x79), // bank 0, 1
            w(0x65), // device select 5
        ];
        let mut i2c = I2cMock::new(&expectations);
        let mut lcd = Pcf8566Full::new(i2c.clone(), ADDR).unwrap();
        assert_eq!(lcd.columns_per_byte(), 2);
        lcd.disable().unwrap();
        lcd.enable().unwrap();
        for (bp, bias, cpb) in [(1, PCF8566_BIAS_1_2, 8), (2, PCF8566_BIAS_1_3, 4), (3, PCF8566_BIAS_1_3, 3)] {
            lcd.set_mode(bp, bias).unwrap();
            assert_eq!(lcd.columns_per_byte(), cpb);
            lcd.clear().unwrap();
        }
        lcd.set_mode(4, PCF8566_BIAS_1_3).unwrap();
        assert!(matches!(lcd.set_mode(5, 0), Err(Pcf8566Error::InvalidArgument)));
        assert!(matches!(lcd.set_mode(4, 2), Err(Pcf8566Error::InvalidArgument)));
        lcd.set_power_saving(true).unwrap();
        lcd.set_mode(2, PCF8566_BIAS_1_2).unwrap();
        lcd.disable().unwrap();
        lcd.enable().unwrap();
        lcd.set_power_saving(false).unwrap();
        lcd.set_blink(PCF8566_BLINK_1_HZ, false).unwrap();
        lcd.set_blink(PCF8566_BLINK_0_5_HZ, true).unwrap();
        assert!(matches!(lcd.set_blink(4, false), Err(Pcf8566Error::InvalidArgument)));
        lcd.set_bank(1, 0).unwrap();
        lcd.set_bank(0, 1).unwrap();
        assert!(matches!(lcd.set_bank(2, 0), Err(Pcf8566Error::InvalidArgument)));
        lcd.device_select(5).unwrap();
        assert!(matches!(lcd.device_select(8), Err(Pcf8566Error::InvalidArgument)));
        i2c.done();
    }
}
