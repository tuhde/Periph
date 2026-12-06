//! PCF8577C — 32/64-segment LCD direct/duplex driver (NXP).
//!
//! Drives up to 32 segments in direct drive (one backplane BP1) or 64
//! segments in duplex drive (BP1/BP2). The chip is write-only over I²C
//! (fixed 7-bit address `0x3A`); the driver only writes.
//!
//! Every transaction is `[control byte] [segment byte]…`. The control byte is
//! `MODE BANK V5 V4 V3 V2 V1 V0` (direct/duplex, displayed bank, segment byte
//! vector = cascade subaddress and first register). A transaction that
//! contains only the control byte changes MODE/BANK without touching the
//! segment data — see `specs/display/pcf8577c.md`.

use embedded_hal::i2c::I2c;

const MODE: u8 = 0x80;

/// Fixed 7-bit I²C address.
pub const PCF8577C_I2C_ADDRESS: u8 = 0x3A;
/// Number of segments of one device.
pub const PCF8577C_SEGMENTS: u8 = 32;

/// Longest `data` accepted by [`Pcf8577cMinimal::write_raw`] and
/// [`Pcf8577cFull::write_raw_at`] in one transaction.
pub const PCF8577C_MAX_DATA: usize = 64;

/// Errors from the PCF8577C driver.
#[derive(Debug)]
pub enum Pcf8577cError<E> {
    /// The underlying I²C bus returned an error.
    Bus(E),
    /// An argument is out of range.
    InvalidArgument,
}

impl<E> From<E> for Pcf8577cError<E> {
    fn from(e: E) -> Self {
        Pcf8577cError::Bus(e)
    }
}

fn mask_bytes(bits: u32) -> [u8; 4] {
    bits.to_le_bytes()
}

/// PCF8577C — minimal interface: blank display, segment writes and raw bytes
/// for a 32-segment direct-drive LCD.
pub struct Pcf8577cMinimal<I2C> {
    i2c: I2C,
    addr: u8,
    mode: u8,
    bank: u8,
    sub: u8,
    // Shadow of the even (bank A / BP1) and odd (bank B / BP2) registers.
    masks: [u32; 2],
}

impl<I2C: I2c> Pcf8577cMinimal<I2C> {
    /// Construct the driver and blank the display in one transaction: control
    /// byte `0x00` (direct drive, bank A, subaddress 0) followed by four zero
    /// bytes. Wait at least 1 ms after power-on first. `addr` is `0x3A`.
    pub fn new(i2c: I2C, addr: u8) -> Result<Self, I2C::Error> {
        let mut s = Self { i2c, addr, mode: 0, bank: 0, sub: 0, masks: [0, 0] };
        s.write_direct(0, 0)?;
        Ok(s)
    }

    fn control(&self, register: u8) -> u8 {
        self.mode | (self.bank << 6) | (self.sub << 3) | (register & 0x07)
    }

    fn write_direct(&mut self, bank: u8, bits: u32) -> Result<(), I2C::Error> {
        self.masks[bank as usize] = bits;
        let m = mask_bytes(bits);
        self.i2c.write(self.addr, &[self.control(bank), m[0], m[1], m[2], m[3]])
    }

    fn current(&self) -> u32 {
        if self.mode != 0 { self.masks[0] } else { self.masks[self.bank as usize] }
    }

    fn write_duplex_raw(&mut self, bp1: u32, bp2: u32) -> Result<(), I2C::Error> {
        self.masks = [bp1, bp2];
        let (a, b) = (mask_bytes(bp1), mask_bytes(bp2));
        self.i2c.write(
            self.addr,
            &[self.control(0), a[0], b[0], a[1], b[1], a[2], b[2], a[3], b[3]],
        )
    }

    /// Write all 32 segments in one transaction; bit 0 = S1 … bit 31 = S32.
    pub fn write_segments(&mut self, bits: u32) -> Result<(), I2C::Error> {
        if self.mode != 0 {
            let bp2 = self.masks[1];
            self.write_duplex_raw(bits, bp2)
        } else {
            self.write_direct(self.bank, bits)
        }
    }

    /// Switch all segments off (one transaction).
    pub fn clear(&mut self) -> Result<(), I2C::Error> {
        self.write_segments(0)
    }

    /// Switch one segment (`segment` 1–32) on or off; the others keep their
    /// state. Updates the shadow copy and writes all four segment bytes.
    pub fn set_segment(&mut self, segment: u8, on: bool) -> Result<(), Pcf8577cError<I2C::Error>> {
        if !(1..=PCF8577C_SEGMENTS).contains(&segment) {
            return Err(Pcf8577cError::InvalidArgument);
        }
        let bit = 1u32 << (segment - 1);
        let bits = self.current();
        self.write_segments(if on { bits | bit } else { bits & !bit })?;
        Ok(())
    }

    /// Write one to four raw segment bytes into bank A, starting at register 0
    /// (S1–S8, S9–S16, S17–S24, S25–S32; bit 0 = lowest segment of the byte).
    pub fn write_raw(&mut self, data: &[u8]) -> Result<(), Pcf8577cError<I2C::Error>> {
        if data.is_empty() || data.len() > 4 {
            return Err(Pcf8577cError::InvalidArgument);
        }
        let mut buf = [0u8; 5];
        buf[0] = self.control(0);
        for (i, &v) in data.iter().enumerate() {
            self.masks[0] = (self.masks[0] & !(0xFFu32 << (8 * i))) | ((v as u32) << (8 * i));
            buf[1 + i] = v;
        }
        self.i2c.write(self.addr, &buf[..=data.len()])?;
        Ok(())
    }

    /// Consume the driver and return the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.i2c
    }
}

/// PCF8577C — full interface: extends [`Pcf8577cMinimal`] with duplex drive
/// (64 segments), the two display memories, cascade subaddressing, raw writes
/// with an explicit segment byte vector and the output-expander use.
///
/// The driver keeps a shadow of both memories (direct drive: bank A / B,
/// duplex: BP1 / BP2 — the register layout is identical), so single-segment
/// updates never read the chip. Switching MODE does not rewrite the data.
pub struct Pcf8577cFull<I2C> {
    inner: Pcf8577cMinimal<I2C>,
}

impl<I2C: I2c> Pcf8577cFull<I2C> {
    /// Construct the driver and blank the display (see [`Pcf8577cMinimal::new`]).
    pub fn new(i2c: I2C, addr: u8) -> Result<Self, I2C::Error> {
        Ok(Self { inner: Pcf8577cMinimal::new(i2c, addr)? })
    }

    /// Write all 32 segments; in duplex mode this loads backplane 1 and keeps
    /// backplane 2. Delegates to [`Pcf8577cMinimal::write_segments`].
    pub fn write_segments(&mut self, bits: u32) -> Result<(), I2C::Error> {
        self.inner.write_segments(bits)
    }

    /// Switch all segments off. Delegates to [`Pcf8577cMinimal::clear`].
    pub fn clear(&mut self) -> Result<(), I2C::Error> {
        self.inner.clear()
    }

    /// Switch one segment on or off. Delegates to [`Pcf8577cMinimal::set_segment`].
    pub fn set_segment(&mut self, segment: u8, on: bool) -> Result<(), Pcf8577cError<I2C::Error>> {
        self.inner.set_segment(segment, on)
    }

    /// Write raw bank-A bytes. Delegates to [`Pcf8577cMinimal::write_raw`].
    pub fn write_raw(&mut self, data: &[u8]) -> Result<(), Pcf8577cError<I2C::Error>> {
        self.inner.write_raw(data)
    }

    /// Select direct (`duplex` false, 32 segments) or duplex (true, 64
    /// segments) drive. Sends the control byte alone; the segment registers
    /// are unchanged.
    pub fn set_mode(&mut self, duplex: bool) -> Result<(), I2C::Error> {
        self.inner.mode = if duplex { MODE } else { 0 };
        let c = self.inner.control(0);
        self.inner.i2c.write(self.inner.addr, &[c])
    }

    /// Write both backplane masks (bit 0 = S1). In duplex mode this is one
    /// eight-byte transaction `[bp1_0, bp2_0, bp1_1, bp2_1, …]`; in direct
    /// drive the data go to bank A (`bp1`) and bank B (`bp2`) in two
    /// transactions.
    pub fn write_duplex(&mut self, bp1: u32, bp2: u32) -> Result<(), I2C::Error> {
        if self.inner.mode == 0 {
            self.inner.write_direct(0, bp1)?;
            self.inner.write_direct(1, bp2)
        } else {
            self.inner.write_duplex_raw(bp1, bp2)
        }
    }

    /// Switch one segment (1–32) of one `backplane` (1 or 2) on or off.
    pub fn set_segment_duplex(&mut self, segment: u8, backplane: u8, on: bool) -> Result<(), Pcf8577cError<I2C::Error>> {
        if !(1..=PCF8577C_SEGMENTS).contains(&segment) || !(1..=2).contains(&backplane) {
            return Err(Pcf8577cError::InvalidArgument);
        }
        let bit = 1u32 << (segment - 1);
        let mut masks = self.inner.masks;
        let m = &mut masks[(backplane - 1) as usize];
        *m = if on { *m | bit } else { *m & !bit };
        self.write_duplex(masks[0], masks[1])?;
        Ok(())
    }

    /// Load one display memory (`bank` 0 = even registers / BP1, 1 = odd
    /// registers / BP2) without changing which one is displayed.
    pub fn write_bank(&mut self, bank: u8, bits: u32) -> Result<(), Pcf8577cError<I2C::Error>> {
        if bank > 1 {
            return Err(Pcf8577cError::InvalidArgument);
        }
        if self.inner.mode != 0 {
            let mut masks = self.inner.masks;
            masks[bank as usize] = bits;
            self.write_duplex(masks[0], masks[1])?;
        } else {
            self.inner.write_direct(bank, bits)?;
        }
        Ok(())
    }

    /// Display bank A (0) or B (1) in direct drive. Sends the control byte
    /// alone, so the segment data stay untouched.
    pub fn show_bank(&mut self, bank: u8) -> Result<(), Pcf8577cError<I2C::Error>> {
        if bank > 1 {
            return Err(Pcf8577cError::InvalidArgument);
        }
        self.inner.bank = bank;
        let c = self.inner.control(0);
        self.inner.i2c.write(self.inner.addr, &[c])?;
        Ok(())
    }

    /// Select the cascaded device (0–7) for the following writes (SBV bits
    /// V5:V3 of every control byte). Makes no bus access.
    pub fn set_subaddress(&mut self, subaddress: u8) -> Result<(), Pcf8577cError<I2C::Error>> {
        if subaddress > 7 {
            return Err(Pcf8577cError::InvalidArgument);
        }
        self.inner.sub = subaddress;
        Ok(())
    }

    /// Write raw segment bytes starting at the explicit segment byte vector
    /// `sbv` (0–63: subaddress << 3 | register). The control byte carries the
    /// current MODE and BANK bits; the shadow copy is not updated. Empty
    /// `data` sends the control byte only.
    pub fn write_raw_at(&mut self, sbv: u8, data: &[u8]) -> Result<(), Pcf8577cError<I2C::Error>> {
        if sbv > 63 || data.len() > PCF8577C_MAX_DATA {
            return Err(Pcf8577cError::InvalidArgument);
        }
        let mut buf = [0u8; 1 + PCF8577C_MAX_DATA];
        buf[0] = self.inner.mode | (self.inner.bank << 6) | sbv;
        buf[1..=data.len()].copy_from_slice(data);
        self.inner.i2c.write(self.inner.addr, &buf[..=data.len()])?;
        Ok(())
    }

    /// Use the segment outputs as an I²C output expander; identical to
    /// [`Pcf8577cFull::write_segments`] (LCD bias levels apply, not logic levels).
    pub fn output_expander(&mut self, bits: u32) -> Result<(), I2C::Error> {
        self.write_segments(bits)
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

    const ADDR: u8 = PCF8577C_I2C_ADDRESS;

    fn w(bytes: &[u8]) -> I2cTransaction {
        I2cTransaction::write(ADDR, bytes.to_vec())
    }

    fn init() -> I2cTransaction {
        w(&[0x00, 0, 0, 0, 0])
    }

    #[test]
    fn minimal_api() {
        let expectations = [
            init(),
            w(&[0x00, 0x01, 0x02, 0x03, 0x04]),
            w(&[0x00, 0xFF, 0xFF, 0xFF, 0xFF]),
            w(&[0x00, 0, 0, 0, 0]),
            w(&[0x00, 0x01, 0, 0, 0]),
            w(&[0x00, 0x01, 0, 0, 0x80]),
            w(&[0x00, 0x00, 0, 0, 0x80]),
            w(&[0x00, 0xAA]),
            w(&[0x00, 0xAB, 0, 0, 0x80]),
            w(&[0x00, 1, 2, 3, 4]),
        ];
        let mut i2c = I2cMock::new(&expectations);
        let mut lcd = Pcf8577cMinimal::new(i2c.clone(), ADDR).unwrap();
        lcd.write_segments(0x04030201).unwrap();
        lcd.write_segments(0xFFFF_FFFF).unwrap();
        lcd.clear().unwrap();
        lcd.set_segment(1, true).unwrap();
        lcd.set_segment(32, true).unwrap();
        lcd.set_segment(1, false).unwrap();
        assert!(matches!(lcd.set_segment(0, true), Err(Pcf8577cError::InvalidArgument)));
        assert!(matches!(lcd.set_segment(33, true), Err(Pcf8577cError::InvalidArgument)));
        lcd.write_raw(&[0xAA]).unwrap();
        lcd.set_segment(1, true).unwrap(); // the raw write updated the shadow
        lcd.write_raw(&[1, 2, 3, 4]).unwrap();
        assert!(matches!(lcd.write_raw(&[]), Err(Pcf8577cError::InvalidArgument)));
        assert!(matches!(lcd.write_raw(&[0; 5]), Err(Pcf8577cError::InvalidArgument)));
        i2c.done();
    }

    #[test]
    fn full_direct_banks_and_cascade() {
        let expectations = [
            init(),
            w(&[0x01, 0x00, 0xFF, 0x00, 0x00]), // write_bank(1)
            w(&[0x00, 0x04, 0x03, 0x02, 0x01]), // write_bank(0)
            w(&[0x40]),                         // show_bank(1): control byte only
            w(&[0x40, 0x11, 0, 0, 0]),          // write_bank(0) keeps bank B displayed
            w(&[0x41, 0x22, 0, 0, 0]),          // write_bank(1)
            w(&[0x41, 0x23, 0, 0, 0]),          // set_segment targets the displayed bank
            w(&[0x00]),                         // show_bank(0)
            w(&[0x28, 0x01, 0, 0, 0]),          // subaddress 5 in the control byte
            w(&[0x68]),                         // show_bank(1) with subaddress 5
            w(&[0x28]),                         // show_bank(0) with subaddress 5
            w(&[0x00, 0xA5, 0xA5, 0xA5, 0xA5]), // output_expander, subaddress 0 again
        ];
        let mut i2c = I2cMock::new(&expectations);
        let mut lcd = Pcf8577cFull::new(i2c.clone(), ADDR).unwrap();
        lcd.write_bank(1, 0x0000_FF00).unwrap();
        lcd.write_bank(0, 0x0102_0304).unwrap();
        assert!(matches!(lcd.write_bank(2, 0), Err(Pcf8577cError::InvalidArgument)));
        lcd.show_bank(1).unwrap();
        assert!(matches!(lcd.show_bank(2), Err(Pcf8577cError::InvalidArgument)));
        lcd.write_bank(0, 0x11).unwrap();
        lcd.write_bank(1, 0x22).unwrap();
        lcd.set_segment(1, true).unwrap();
        lcd.show_bank(0).unwrap();
        assert!(matches!(lcd.set_subaddress(8), Err(Pcf8577cError::InvalidArgument)));
        lcd.set_subaddress(5).unwrap(); // no bus access
        lcd.write_segments(1).unwrap();
        lcd.show_bank(1).unwrap();
        lcd.show_bank(0).unwrap();
        lcd.set_subaddress(0).unwrap();
        lcd.output_expander(0xA5A5_A5A5).unwrap();
        i2c.done();
    }

    #[test]
    fn full_duplex_and_raw() {
        let expectations = [
            init(),
            w(&[0x80]),
            w(&[0x80, 0x01, 0x05, 0x02, 0x06, 0x03, 0x07, 0x04, 0x08]),
            w(&[0x80, 0x01, 0x05, 0x02, 0x06, 0x03, 0x07, 0x04, 0x08]),
            w(&[0x80, 0x01, 0x04, 0x02, 0x06, 0x03, 0x07, 0x04, 0x08]),
            w(&[0x80, 0x01, 0x04, 0x02, 0x06, 0x03, 0x07, 0x84, 0x08]),
            w(&[0x80, 0x0F, 0x04, 0x00, 0x06, 0x00, 0x07, 0x00, 0x08]),
            w(&[0x80, 0x0F, 0, 0, 0, 0, 0, 0, 0]),
            w(&[0x00]),
            w(&[0x00, 0x01, 0, 0, 0]), // write_duplex in direct drive: bank A, then bank B
            w(&[0x01, 0x02, 0, 0, 0]),
            w(&[0x13, 1, 2, 3]),
            w(&[0x40]),
            w(&[0x7F, 0xFF]),
            w(&[0x48]),
        ];
        let mut i2c = I2cMock::new(&expectations);
        let mut lcd = Pcf8577cFull::new(i2c.clone(), ADDR).unwrap();
        lcd.set_mode(true).unwrap();
        lcd.write_duplex(0x04030201, 0x08070605).unwrap();
        lcd.set_segment_duplex(1, 2, true).unwrap();
        lcd.set_segment_duplex(1, 2, false).unwrap();
        lcd.set_segment_duplex(32, 1, true).unwrap();
        assert!(matches!(lcd.set_segment_duplex(1, 3, true), Err(Pcf8577cError::InvalidArgument)));
        assert!(matches!(lcd.set_segment_duplex(0, 1, true), Err(Pcf8577cError::InvalidArgument)));
        lcd.write_segments(0x0F).unwrap(); // BP1 in duplex mode
        lcd.write_bank(1, 0).unwrap(); // BP2 in duplex mode
        lcd.set_mode(false).unwrap();
        lcd.write_duplex(1, 2).unwrap();
        lcd.write_raw_at(0x13, &[1, 2, 3]).unwrap();
        lcd.show_bank(1).unwrap();
        lcd.write_raw_at(0x3F, &[0xFF]).unwrap();
        lcd.write_raw_at(0x08, &[]).unwrap();
        assert!(matches!(lcd.write_raw_at(64, &[0]), Err(Pcf8577cError::InvalidArgument)));
        i2c.done();
    }
}
