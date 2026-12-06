//! 47L04/47C04/47L16/47C16 — 4/16 Kbit I²C EERAM (SRAM with EEPROM backup).
//!
//! The SRAM is read and written at bus speed (no write cycle, no ACK
//! polling, unlimited endurance) and is copied to the backup EEPROM
//! automatically on power loss (Auto-Store, needs a VCAP capacitor), on a
//! Hardware Store pulse or on the software Store command, and copied back at
//! power-up or on the software Recall command.
//!
//! The chip answers on two I²C addresses: the SRAM array at `0x50` + (A2 A1)
//! × 2 (2-byte big-endian address) and the control registers at `0x18` +
//! (A2 A1) × 2 (1-byte address). `embedded-hal` addresses the target per
//! call, so one bus serves both: the drivers take the SRAM address and
//! derive the control address (`addr - 0x38`). [`Eeram47xxxMinimal::new`] and
//! [`Eeram47xxxFull::new`] perform no I²C traffic.
//!
//! Sequential accesses wrap silently in hardware at the last address; this
//! driver rejects any range that would wrap with [`Error::OutOfRange`]. A
//! write to a block-protected address is NACKed by the chip and surfaces as
//! [`Error::Bus`].

use embedded_hal::delay::DelayNs;
use embedded_hal::i2c::I2c;

use crate::connection::register;

const REG_BYTES: u8 = 2;
const REG_STATUS: u32 = 0x00;
const REG_COMMAND: u32 = 0x55;
const CMD_STORE: u8 = 0x33;
const CMD_RECALL: u8 = 0xDD;
const AM: u8 = 0x80;
const BP_MASK: u8 = 0x1C;
const ASE: u8 = 0x02;
const EVENT: u8 = 0x01;
const CONTROL_OFFSET: u8 = 0x38;
/// Largest `max_chunk` accepted (limited by the register helper's buffer).
const MAX_CHUNK_LIMIT: usize = 32;

/// Driver error: either an I²C bus error or an address-range violation.
#[derive(Debug, PartialEq, Eq)]
pub enum Error<E> {
    /// Underlying I²C bus error.
    Bus(E),
    /// Address or range outside the array (no silent wrap-around), or an
    /// argument outside its valid range (`size`, `bp`).
    OutOfRange,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

/// 47XXX minimal driver — fast, power-fail-safe byte storage.
///
/// Default configuration: nothing is written; with a VCAP capacitor fitted
/// and Auto-Store enabled (factory default) data survives power loss.
pub struct Eeram47xxxMinimal<I2C> {
    i2c: I2C,
    addr: u8,
    size: usize,
}

impl<I2C: I2c> Eeram47xxxMinimal<I2C> {
    /// Create a new `Eeram47xxxMinimal`; no bus traffic.
    ///
    /// # Arguments
    /// * `i2c`  — Configured I²C bus implementing [`embedded_hal::i2c::I2c`].
    /// * `addr` — 7-bit SRAM address `0x50`, `0x52`, `0x54` or `0x56` (pins A2:A1).
    /// * `size` — Array size in bytes: 512 (47X04) or 2048 (47X16). Any other
    ///   value is treated as 512.
    pub fn new(i2c: I2C, addr: u8, size: usize) -> Self {
        let size = if size == 2048 { 2048 } else { 512 };
        Self { i2c, addr, size }
    }

    /// Release the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.i2c
    }

    /// Read a single byte (random read).
    ///
    /// # Arguments
    /// * `address` — Memory address 0 to size-1.
    pub fn read_byte(&mut self, address: u16) -> Result<u8, Error<I2C::Error>> {
        if address as usize >= self.size {
            return Err(Error::OutOfRange);
        }
        let mut buf = [0u8; 1];
        register::read_register(&mut self.i2c, self.addr, address.into(), REG_BYTES, &mut buf)?;
        Ok(buf[0])
    }

    /// Write a single byte; returns when the transfer completes (no polling).
    ///
    /// # Arguments
    /// * `address` — Memory address 0 to size-1.
    /// * `value`   — Byte value 0-255.
    pub fn write_byte(&mut self, address: u16, value: u8) -> Result<(), Error<I2C::Error>> {
        if address as usize >= self.size {
            return Err(Error::OutOfRange);
        }
        register::write_register(&mut self.i2c, self.addr, address.into(), REG_BYTES, &[value])?;
        Ok(())
    }
}

/// 47XXX full driver — extends [`Eeram47xxxMinimal`] with block access, the
/// STATUS register and the software Store / Recall commands.
pub struct Eeram47xxxFull<I2C> {
    inner: Eeram47xxxMinimal<I2C>,
    max_chunk: usize,
}

impl<I2C: I2c> Eeram47xxxFull<I2C> {
    /// Create a new `Eeram47xxxFull`; same arguments as [`Eeram47xxxMinimal::new`].
    /// The control-register address is derived as `addr - 0x38`. `max_chunk`
    /// defaults to 30.
    pub fn new(i2c: I2C, addr: u8, size: usize) -> Self {
        Self { inner: Eeram47xxxMinimal::new(i2c, addr, size), max_chunk: 30 }
    }

    /// Release the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.inner.release()
    }

    /// Read a single byte; delegates to the inner driver.
    pub fn read_byte(&mut self, address: u16) -> Result<u8, Error<I2C::Error>> {
        self.inner.read_byte(address)
    }

    /// Write a single byte; delegates to the inner driver.
    pub fn write_byte(&mut self, address: u16, value: u8) -> Result<(), Error<I2C::Error>> {
        self.inner.write_byte(address, value)
    }

    /// Maximum data bytes per bus transaction (default 30).
    pub fn max_chunk(&self) -> usize {
        self.max_chunk
    }

    /// Set the maximum data bytes per bus transaction, clamped to 1-32.
    ///
    /// Arduino `Wire` limits transfers to 32 bytes including the 2 address
    /// bytes, hence the default of 30.
    pub fn set_max_chunk(&mut self, value: usize) {
        self.max_chunk = value.clamp(1, MAX_CHUNK_LIMIT);
    }

    /// Array size in bytes (512 or 2048).
    pub fn size(&self) -> usize {
        self.inner.size
    }

    fn check_range(&self, address: u16, length: usize) -> Result<(), Error<I2C::Error>> {
        if address as usize + length > self.inner.size {
            Err(Error::OutOfRange)
        } else {
            Ok(())
        }
    }

    /// Sequential read of `buf.len()` bytes starting at `address`, in `max_chunk` pieces.
    ///
    /// Returns [`Error::OutOfRange`] if the range does not lie inside the array.
    pub fn read(&mut self, address: u16, buf: &mut [u8]) -> Result<(), Error<I2C::Error>> {
        self.check_range(address, buf.len())?;
        let mut addr = address;
        for chunk in buf.chunks_mut(self.max_chunk) {
            register::read_register(&mut self.inner.i2c, self.inner.addr, addr.into(), REG_BYTES, chunk)?;
            addr = addr.wrapping_add(chunk.len() as u16);
        }
        Ok(())
    }

    /// Sequential write of `data` starting at `address`, in `max_chunk` pieces.
    ///
    /// Each chunk is a fresh transaction; no delay between chunks. Returns
    /// [`Error::OutOfRange`] if the range does not lie inside the array.
    pub fn write(&mut self, address: u16, data: &[u8]) -> Result<(), Error<I2C::Error>> {
        self.check_range(address, data.len())?;
        let mut addr = address;
        for chunk in data.chunks(self.max_chunk) {
            register::write_register(&mut self.inner.i2c, self.inner.addr, addr.into(), REG_BYTES, chunk)?;
            addr = addr.wrapping_add(chunk.len() as u16);
        }
        Ok(())
    }

    /// Write `value` over `length` bytes starting at `address`, chunked.
    ///
    /// Returns [`Error::OutOfRange`] if the range does not lie inside the array.
    pub fn fill(&mut self, address: u16, length: usize, value: u8) -> Result<(), Error<I2C::Error>> {
        self.check_range(address, length)?;
        let block = [value; MAX_CHUNK_LIMIT];
        let mut addr = address;
        let mut remaining = length;
        while remaining > 0 {
            let n = remaining.min(self.max_chunk);
            register::write_register(&mut self.inner.i2c, self.inner.addr, addr.into(), REG_BYTES, &block[..n])?;
            addr = addr.wrapping_add(n as u16);
            remaining -= n;
        }
        Ok(())
    }

    fn control_addr(&self) -> u8 {
        self.inner.addr - CONTROL_OFFSET
    }

    /// Read the STATUS register (bit 7 AM, bits 4:2 BP, bit 1 ASE, bit 0 EVENT).
    pub fn read_status(&mut self) -> Result<u8, Error<I2C::Error>> {
        let mut buf = [0u8; 1];
        let ctrl = self.control_addr();
        register::read_register(&mut self.inner.i2c, ctrl, REG_STATUS, 1, &mut buf)?;
        Ok(buf[0])
    }

    fn write_status<D: DelayNs>(&mut self, value: u8, delay: &mut D) -> Result<(), Error<I2C::Error>> {
        let ctrl = self.control_addr();
        register::write_register(&mut self.inner.i2c, ctrl, REG_STATUS, 1, &[value])?;
        delay.delay_ms(1); // TWC <= 1 ms
        Ok(())
    }

    /// `true` if the SRAM was written since the last Store/Recall (AM bit).
    pub fn array_modified(&mut self) -> Result<bool, Error<I2C::Error>> {
        Ok(self.read_status()? & AM != 0)
    }

    /// `true` if Auto-Store on power-down is enabled (ASE bit).
    pub fn auto_store_enabled(&mut self) -> Result<bool, Error<I2C::Error>> {
        Ok(self.read_status()? & ASE != 0)
    }

    /// Enable or disable Auto-Store (read-modify-write of STATUS); waits TWC (1 ms).
    pub fn set_auto_store<D: DelayNs>(&mut self, enable: bool, delay: &mut D) -> Result<(), Error<I2C::Error>> {
        let mut s = self.read_status()? & (BP_MASK | ASE | EVENT);
        if enable {
            s |= ASE;
        } else {
            s &= !ASE;
        }
        self.write_status(s, delay)
    }

    /// `true` if a Hardware Store pulse was detected on HS (EVENT bit).
    pub fn event(&mut self) -> Result<bool, Error<I2C::Error>> {
        Ok(self.read_status()? & EVENT != 0)
    }

    /// Clear the EVENT flag (read-modify-write of STATUS); waits TWC (1 ms).
    pub fn clear_event<D: DelayNs>(&mut self, delay: &mut D) -> Result<(), Error<I2C::Error>> {
        let s = self.read_status()? & (BP_MASK | ASE);
        self.write_status(s, delay)
    }

    /// Block-protect setting BP2:BP0: 0 (none) to 7 (whole array); 1 = upper 1/64 … 6 = upper 1/2.
    pub fn block_protect(&mut self) -> Result<u8, Error<I2C::Error>> {
        Ok((self.read_status()? & BP_MASK) >> 2)
    }

    /// Write the block-protect bits BP2:BP0 (0-7); waits TWC (1 ms).
    ///
    /// Returns [`Error::OutOfRange`] if `bp` is greater than 7.
    pub fn set_block_protect<D: DelayNs>(&mut self, bp: u8, delay: &mut D) -> Result<(), Error<I2C::Error>> {
        if bp > 7 {
            return Err(Error::OutOfRange);
        }
        let s = self.read_status()? & (ASE | EVENT);
        self.write_status(s | (bp << 2), delay)
    }

    /// Software Store (SRAM → EEPROM); waits TSTORE (8 ms for 512 bytes, 25 ms for 2048 bytes).
    pub fn store<D: DelayNs>(&mut self, delay: &mut D) -> Result<(), Error<I2C::Error>> {
        let ctrl = self.control_addr();
        register::write_register(&mut self.inner.i2c, ctrl, REG_COMMAND, 1, &[CMD_STORE])?;
        delay.delay_ms(if self.inner.size == 512 { 8 } else { 25 });
        Ok(())
    }

    /// Software Recall (EEPROM → SRAM); waits TRECALL (2 ms for 512 bytes, 5 ms for 2048 bytes).
    pub fn recall<D: DelayNs>(&mut self, delay: &mut D) -> Result<(), Error<I2C::Error>> {
        let ctrl = self.control_addr();
        register::write_register(&mut self.inner.i2c, ctrl, REG_COMMAND, 1, &[CMD_RECALL])?;
        delay.delay_ms(if self.inner.size == 512 { 2 } else { 5 });
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as I2cTransaction};

    const ADDR: u8 = 0x50;
    const CTRL: u8 = 0x18;

    #[test]
    fn minimal_byte_access() {
        let t = vec![
            I2cTransaction::write_read(ADDR, vec![0x01, 0xFF], vec![0x42]),
            I2cTransaction::write(ADDR, vec![0x00, 0x10, 0x99]),
        ];
        let mut chip = Eeram47xxxMinimal::new(I2cMock::new(&t), ADDR, 512);
        assert_eq!(chip.read_byte(0x01FF).unwrap(), 0x42);
        chip.write_byte(0x0010, 0x99).unwrap();
        assert_eq!(chip.read_byte(0x0200), Err(Error::OutOfRange));
        assert_eq!(chip.write_byte(0x0200, 1), Err(Error::OutOfRange));
        chip.i2c.done();
    }

    #[test]
    fn size_2048_accepts_upper_range() {
        let t = vec![I2cTransaction::write_read(ADDR, vec![0x07, 0xFF], vec![0x07])];
        let mut chip = Eeram47xxxMinimal::new(I2cMock::new(&t), ADDR, 2048);
        assert_eq!(chip.read_byte(0x07FF).unwrap(), 0x07);
        assert_eq!(chip.read_byte(0x0800), Err(Error::OutOfRange));
        chip.i2c.done();
    }

    #[test]
    fn chunked_write_read_fill() {
        let data: Vec<u8> = (0..70).collect();
        let t = vec![
            I2cTransaction::write(ADDR, [vec![0x01, 0x00], data[..30].to_vec()].concat()),
            I2cTransaction::write(ADDR, [vec![0x01, 30], data[30..60].to_vec()].concat()),
            I2cTransaction::write(ADDR, [vec![0x01, 60], data[60..].to_vec()].concat()),
            I2cTransaction::write_read(ADDR, vec![0x01, 0x00], data[..30].to_vec()),
            I2cTransaction::write_read(ADDR, vec![0x01, 30], data[30..60].to_vec()),
            I2cTransaction::write_read(ADDR, vec![0x01, 60], data[60..].to_vec()),
            // max_chunk = 8: fill 20 bytes -> 8 + 8 + 4
            I2cTransaction::write(ADDR, [vec![0x00, 0x00], vec![0xAB; 8]].concat()),
            I2cTransaction::write(ADDR, [vec![0x00, 0x08], vec![0xAB; 8]].concat()),
            I2cTransaction::write(ADDR, [vec![0x00, 0x10], vec![0xAB; 4]].concat()),
        ];
        let mut chip = Eeram47xxxFull::new(I2cMock::new(&t), ADDR, 512);
        assert_eq!(chip.size(), 512);
        assert_eq!(chip.max_chunk(), 30);
        chip.write(0x0100, &data).unwrap();
        let mut buf = [0u8; 70];
        chip.read(0x0100, &mut buf).unwrap();
        assert_eq!(&buf[..], &data[..]);
        chip.set_max_chunk(8);
        assert_eq!(chip.max_chunk(), 8);
        chip.fill(0x0000, 20, 0xAB).unwrap();
        chip.inner.i2c.done();
    }

    #[test]
    fn range_rules() {
        let t = vec![I2cTransaction::write(ADDR, vec![0x01, 0xFE, 1, 2])];
        let mut chip = Eeram47xxxFull::new(I2cMock::new(&t), ADDR, 512);
        chip.write(0x01FE, &[1, 2]).unwrap();
        assert_eq!(chip.write(0x01FF, &[1, 2]), Err(Error::OutOfRange));
        let mut buf = [0u8; 0x20];
        assert_eq!(chip.read(0x01F0, &mut buf), Err(Error::OutOfRange));
        assert_eq!(chip.fill(0x01FF, 2, 0), Err(Error::OutOfRange));
        chip.inner.i2c.done();
    }

    #[test]
    fn status_flags() {
        // AM=1, BP=5, ASE=1, EVENT=1 -> 0x97, read five times.
        let t = vec![I2cTransaction::write_read(CTRL, vec![0x00], vec![0x97]); 5];
        let mut chip = Eeram47xxxFull::new(I2cMock::new(&t), ADDR, 512);
        assert_eq!(chip.read_status().unwrap(), 0x97);
        assert!(chip.array_modified().unwrap());
        assert!(chip.auto_store_enabled().unwrap());
        assert!(chip.event().unwrap());
        assert_eq!(chip.block_protect().unwrap(), 5);
        chip.inner.i2c.done();
    }

    #[test]
    fn status_writes_preserve_other_bits() {
        let t = vec![
            // set_auto_store(true) from 0x00
            I2cTransaction::write_read(CTRL, vec![0x00], vec![0x00]),
            I2cTransaction::write(CTRL, vec![0x00, 0x02]),
            // set_block_protect(3) from ASE
            I2cTransaction::write_read(CTRL, vec![0x00], vec![0x02]),
            I2cTransaction::write(CTRL, vec![0x00, 0x02 | (3 << 2)]),
            // set_auto_store(false) keeps BP, drops AM
            I2cTransaction::write_read(CTRL, vec![0x00], vec![0x80 | (3 << 2) | 0x02]),
            I2cTransaction::write(CTRL, vec![0x00, 3 << 2]),
            // clear_event keeps BP and ASE
            I2cTransaction::write_read(CTRL, vec![0x00], vec![0x80 | (3 << 2) | 0x02 | 0x01]),
            I2cTransaction::write(CTRL, vec![0x00, (3 << 2) | 0x02]),
            // set_block_protect(0)
            I2cTransaction::write_read(CTRL, vec![0x00], vec![0x02 | (3 << 2)]),
            I2cTransaction::write(CTRL, vec![0x00, 0x02]),
        ];
        let mut chip = Eeram47xxxFull::new(I2cMock::new(&t), ADDR, 512);
        let mut delay = NoopDelay::new();
        chip.set_auto_store(true, &mut delay).unwrap();
        chip.set_block_protect(3, &mut delay).unwrap();
        chip.set_auto_store(false, &mut delay).unwrap();
        chip.clear_event(&mut delay).unwrap();
        chip.set_block_protect(0, &mut delay).unwrap();
        assert_eq!(chip.set_block_protect(8, &mut delay), Err(Error::OutOfRange));
        chip.inner.i2c.done();
    }

    #[test]
    fn store_and_recall() {
        let t = vec![
            I2cTransaction::write(CTRL, vec![0x55, 0x33]),
            I2cTransaction::write(CTRL, vec![0x55, 0xDD]),
        ];
        let mut chip = Eeram47xxxFull::new(I2cMock::new(&t), ADDR, 2048);
        let mut delay = NoopDelay::new();
        chip.store(&mut delay).unwrap();
        chip.recall(&mut delay).unwrap();
        chip.inner.i2c.done();
    }
}
