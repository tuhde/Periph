//! VEML6070 — UVA light sensor (Vishay).
//!
//! The chip has no register pointer: one 8-bit command byte is written to address `0x38`, and the
//! 16-bit UV value is read as two single bytes, the MSB from address `0x39` and the LSB from
//! address `0x38`. The SMBus Alert Response Address `0x18` is read to release the `ACK` output.
//! All three addresses are fixed, so the driver takes the I²C bus and addresses them itself.
//!
//! `init()` writes the command `0x06` (integration time 1T, running, ACK output off).
//! `read_uva()` does not block: the caller waits at least the refresh time (125 ms at 1T with
//! RSET = 300 kΩ) between samples. Construction does no bus access.

use embedded_hal::i2c::{Error as _, ErrorKind, I2c};

/// Address of the command register and the LSB read.
pub const VEML6070_I2C_ADDRESS: u8 = 0x38;
/// Address of the MSB read (never written).
pub const VEML6070_I2C_ADDRESS_MSB: u8 = 0x39;
/// SMBus Alert Response Address.
pub const VEML6070_I2C_ADDRESS_ARA: u8 = 0x18;

const CMD_DEFAULT: u8 = 0x06;
const CMD_RESERVED: u8 = 0x02;
const BIT_SD: u8 = 0x01;
const BIT_ACK_THD: u8 = 0x10;
const BIT_ACK: u8 = 0x20;
const IT_SHIFT: u8 = 2;
const IT_MASK: u8 = 0x0C;

/// Integration time (`IT` bits), a multiple of the RSET-defined time T.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum IntegrationTime {
    /// ½T (`IT = 00`).
    Half,
    /// 1T (`IT = 01`, default).
    T1,
    /// 2T (`IT = 10`).
    T2,
    /// 4T (`IT = 11`).
    T4,
}

impl IntegrationTime {
    /// The factor relative to T: 0.5, 1, 2 or 4.
    pub fn factor(self) -> f32 {
        match self {
            IntegrationTime::Half => 0.5,
            IntegrationTime::T1 => 1.0,
            IntegrationTime::T2 => 2.0,
            IntegrationTime::T4 => 4.0,
        }
    }

    fn code(self) -> u8 {
        self as u8
    }

    fn from_code(code: u8) -> Self {
        match code & 0x03 {
            0 => IntegrationTime::Half,
            1 => IntegrationTime::T1,
            2 => IntegrationTime::T2,
            _ => IntegrationTime::T4,
        }
    }
}

/// ACK threshold (`ACK_THD`).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum AckThreshold {
    /// 102 steps (`ACK_THD = 0`, default).
    Steps102,
    /// 145 steps (`ACK_THD = 1`).
    Steps145,
}

/// Driver error.
#[derive(Debug, PartialEq, Eq)]
pub enum Error<E> {
    /// Underlying I²C bus error.
    Bus(E),
    /// RSET value not positive.
    InvalidArgument,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

/// VEML6070 minimal driver — one call reads the 16-bit UVA value.
///
/// Default configuration: integration time 1T, shutdown off, ACK off (command `0x06`).
pub struct VEML6070Minimal<I2C> {
    i2c: I2C,
    command: u8,
}

impl<I2C: I2c> VEML6070Minimal<I2C> {
    /// Create a new `VEML6070Minimal`; the constructor does no bus access.
    ///
    /// # Arguments
    /// * `i2c` — Configured I²C bus implementing [`embedded_hal::i2c::I2c`]; the driver uses
    ///   addresses `0x38` and `0x39` on it.
    pub fn new(i2c: I2C) -> Self {
        Self { i2c, command: CMD_DEFAULT }
    }

    /// Release the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.i2c
    }

    fn write_command(&mut self, cmd: u8) -> Result<(), Error<I2C::Error>> {
        let cmd = (cmd & 0x3D) | CMD_RESERVED; // bits 7:6 = 0, bit 1 = 1
        self.i2c.write(VEML6070_I2C_ADDRESS, &[cmd])?;
        self.command = cmd;
        Ok(())
    }

    /// Write the default command `0x06` (1T, running, ACK off) to address `0x38`.
    pub fn init(&mut self) -> Result<(), Error<I2C::Error>> {
        self.write_command(CMD_DEFAULT)
    }

    /// Read the 16-bit UVA value (MSB from `0x39`, then LSB from `0x38`), in steps.
    pub fn read_uva(&mut self) -> Result<u16, Error<I2C::Error>> {
        let mut msb = [0u8; 1];
        let mut lsb = [0u8; 1];
        self.i2c.read(VEML6070_I2C_ADDRESS_MSB, &mut msb)?;
        self.i2c.read(VEML6070_I2C_ADDRESS, &mut lsb)?;
        Ok(((msb[0] as u16) << 8) | lsb[0] as u16)
    }
}

/// VEML6070 full driver — integration time, shutdown, ACK output, irradiance and the ARA-based
/// interrupt poll.
///
/// Owns a [`VEML6070Minimal`] and delegates `init` and `read_uva`. The command register cannot be
/// read back; the driver keeps a shadow copy ([`command`](Self::command)). Interrupts are polled
/// only: [`poll_interrupt`](Self::poll_interrupt) reads the Alert Response Address `0x18`.
pub struct VEML6070Full<I2C> {
    inner: VEML6070Minimal<I2C>,
}

impl<I2C: I2c> VEML6070Full<I2C> {
    /// Create a new `VEML6070Full`; same arguments as [`VEML6070Minimal::new`]. No bus access.
    pub fn new(i2c: I2C) -> Self {
        Self { inner: VEML6070Minimal::new(i2c) }
    }

    /// Release the underlying I²C bus.
    pub fn release(self) -> I2C {
        self.inner.release()
    }

    /// Clear a pending ACK (one ARA read; a NACK is ignored), then write `0x06`.
    pub fn init(&mut self) -> Result<(), Error<I2C::Error>> {
        self.poll_interrupt()?;
        self.inner.init()
    }

    /// Read the 16-bit UVA value (see [`VEML6070Minimal::read_uva`]).
    pub fn read_uva(&mut self) -> Result<u16, Error<I2C::Error>> {
        self.inner.read_uva()
    }

    /// Refresh time in seconds for the current integration time and an RSET value in kΩ
    /// (1T = RSET / 2.4 ms: 300 kΩ → 0.125 s).
    pub fn refresh_time(&self, rset_kohm: f32) -> Result<f32, Error<I2C::Error>> {
        if !(rset_kohm > 0.0) {
            return Err(Error::InvalidArgument);
        }
        Ok(rset_kohm / 2.4 * self.integration_time().factor() / 1000.0)
    }

    /// Read the UVA value and convert it to irradiance in W/m².
    ///
    /// 5 µW/cm² per step (0.05 W/m²) at RSET = 240 kΩ, 1T (refresh 100 ms), scaled inversely with
    /// the refresh time (inferred from the datasheet; needs confirmation on hardware).
    pub fn read_irradiance(&mut self, rset_kohm: f32) -> Result<f32, Error<I2C::Error>> {
        let refresh_ms = self.refresh_time(rset_kohm)? * 1000.0;
        let steps = self.read_uva()?;
        Ok(steps as f32 * 0.05 * (100.0 / refresh_ms))
    }

    /// Set the integration time (`IT` bits).
    pub fn set_integration_time(&mut self, it: IntegrationTime) -> Result<(), Error<I2C::Error>> {
        let cmd = (self.inner.command & !IT_MASK) | (it.code() << IT_SHIFT);
        self.inner.write_command(cmd)
    }

    /// The integration time from the shadow command.
    pub fn integration_time(&self) -> IntegrationTime {
        IntegrationTime::from_code((self.inner.command & IT_MASK) >> IT_SHIFT)
    }

    /// Enter the 1 µA shutdown mode (`SD = 1`).
    pub fn shutdown(&mut self) -> Result<(), Error<I2C::Error>> {
        let cmd = self.inner.command | BIT_SD;
        self.inner.write_command(cmd)
    }

    /// Leave shutdown (`SD = 0`); wait one refresh time before reading.
    pub fn wake(&mut self) -> Result<(), Error<I2C::Error>> {
        let cmd = self.inner.command & !BIT_SD;
        self.inner.write_command(cmd)
    }

    /// Configure the ACK (alert) output: `ACK` and `ACK_THD`.
    pub fn set_ack(&mut self, enabled: bool, threshold: AckThreshold) -> Result<(), Error<I2C::Error>> {
        let mut cmd = self.inner.command & !(BIT_ACK | BIT_ACK_THD);
        if enabled {
            cmd |= BIT_ACK;
        }
        if threshold == AckThreshold::Steps145 {
            cmd |= BIT_ACK_THD;
        }
        self.inner.write_command(cmd)
    }

    /// The last written command byte (the chip has no read-back; `0x06` after `init()`).
    pub fn command(&self) -> u8 {
        self.inner.command
    }

    /// Read the Alert Response Address `0x18` once; this releases ACK.
    ///
    /// Returns 1 if a device acknowledged the read (the VEML6070 was alerting), 0 on a NACK.
    /// Other bus errors are returned as [`Error::Bus`].
    pub fn poll_interrupt(&mut self) -> Result<u8, Error<I2C::Error>> {
        let mut buf = [0u8; 1];
        match self.inner.i2c.read(VEML6070_I2C_ADDRESS_ARA, &mut buf) {
            Ok(()) => Ok(1),
            Err(e) if matches!(e.kind(), ErrorKind::NoAcknowledge(_)) => Ok(0),
            Err(e) => Err(Error::Bus(e)),
        }
    }

    /// Enable the ACK output with a threshold (`set_ack(true, threshold)`).
    pub fn enable_interrupt(&mut self, threshold: AckThreshold) -> Result<(), Error<I2C::Error>> {
        self.set_ack(true, threshold)
    }

    /// Disable the ACK output (`ACK = 0`; the threshold bit is kept).
    pub fn disable_interrupt(&mut self) -> Result<(), Error<I2C::Error>> {
        let cmd = self.inner.command & !BIT_ACK;
        self.inner.write_command(cmd)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use embedded_hal::i2c::NoAcknowledgeSource;
    use embedded_hal_mock::eh1::i2c::{Mock as I2cMock, Transaction as I2cTransaction};

    fn cmd(code: u8) -> I2cTransaction {
        I2cTransaction::write(0x38, vec![code])
    }

    fn uva(v: u16) -> [I2cTransaction; 2] {
        [I2cTransaction::read(0x39, vec![(v >> 8) as u8]), I2cTransaction::read(0x38, vec![v as u8])]
    }

    fn ara_ack() -> I2cTransaction {
        I2cTransaction::read(0x18, vec![0x71])
    }

    fn ara_nack() -> I2cTransaction {
        I2cTransaction::read(0x18, vec![0]).with_error(ErrorKind::NoAcknowledge(NoAcknowledgeSource::Address))
    }

    fn close(a: f32, b: f32) -> bool {
        (a - b).abs() <= 1e-5
    }

    #[test]
    fn constructor_does_no_bus_access() {
        VEML6070Full::new(I2cMock::new(&[])).release().done();
        VEML6070Minimal::new(I2cMock::new(&[])).release().done();
    }

    #[test]
    fn minimal_init_and_read() {
        let mut t = vec![cmd(0x06)];
        t.extend(uva(0x1234));
        let mut s = VEML6070Minimal::new(I2cMock::new(&t));
        s.init().unwrap();
        assert_eq!(s.read_uva().unwrap(), 0x1234);
        s.release().done();
    }

    #[test]
    fn full_init_reads_ara_first_and_ignores_nack() {
        let mut s = VEML6070Full::new(I2cMock::new(&[ara_nack(), cmd(0x06)]));
        s.init().unwrap();
        assert_eq!(s.command(), 0x06);
        s.release().done();
    }

    #[test]
    fn integration_time_commands() {
        let t = [cmd(0x02), cmd(0x06), cmd(0x0A), cmd(0x0E)];
        let mut s = VEML6070Full::new(I2cMock::new(&t));
        for (it, f) in [
            (IntegrationTime::Half, 0.5),
            (IntegrationTime::T1, 1.0),
            (IntegrationTime::T2, 2.0),
            (IntegrationTime::T4, 4.0),
        ] {
            s.set_integration_time(it).unwrap();
            assert_eq!(s.integration_time(), it);
            assert_eq!(it.factor(), f);
        }
        s.release().done();
    }

    #[test]
    fn refresh_time_and_irradiance() {
        let mut t = vec![cmd(0x0E), cmd(0x06)];
        t.extend(uva(100));
        t.extend(uva(100));
        let mut s = VEML6070Full::new(I2cMock::new(&t));
        assert!(close(s.refresh_time(300.0).unwrap(), 0.125));
        assert!(close(s.refresh_time(240.0).unwrap(), 0.100));
        s.set_integration_time(IntegrationTime::T4).unwrap();
        assert!(close(s.refresh_time(600.0).unwrap(), 1.0));
        s.set_integration_time(IntegrationTime::T1).unwrap();
        assert_eq!(s.refresh_time(0.0), Err(Error::InvalidArgument));
        assert!(close(s.read_irradiance(240.0).unwrap(), 5.0));
        assert!(close(s.read_irradiance(300.0).unwrap(), 4.0));
        assert_eq!(s.read_irradiance(-1.0), Err(Error::InvalidArgument));
        s.release().done();
    }

    #[test]
    fn shutdown_and_wake_keep_other_bits() {
        let t = [cmd(0x0A), cmd(0x0B), cmd(0x0A)];
        let mut s = VEML6070Full::new(I2cMock::new(&t));
        s.set_integration_time(IntegrationTime::T2).unwrap();
        s.shutdown().unwrap();
        s.wake().unwrap();
        s.release().done();
    }

    #[test]
    fn ack_configuration() {
        let t = [cmd(0x26), cmd(0x36), cmd(0x16), cmd(0x06), cmd(0x26), cmd(0x36), cmd(0x16)];
        let mut s = VEML6070Full::new(I2cMock::new(&t));
        s.set_ack(true, AckThreshold::Steps102).unwrap();
        s.set_ack(true, AckThreshold::Steps145).unwrap();
        s.set_ack(false, AckThreshold::Steps145).unwrap();
        s.set_ack(false, AckThreshold::Steps102).unwrap();
        s.enable_interrupt(AckThreshold::Steps102).unwrap();
        s.enable_interrupt(AckThreshold::Steps145).unwrap();
        s.disable_interrupt().unwrap();
        assert_eq!(s.command(), 0x16);
        s.release().done();
    }

    #[test]
    fn poll_interrupt_ack_and_nack() {
        let mut s = VEML6070Full::new(I2cMock::new(&[ara_ack(), ara_nack()]));
        assert_eq!(s.poll_interrupt().unwrap(), 1);
        assert_eq!(s.poll_interrupt().unwrap(), 0);
        s.release().done();
    }

    #[test]
    fn poll_interrupt_other_error_is_returned() {
        let t = [I2cTransaction::read(0x18, vec![0]).with_error(ErrorKind::ArbitrationLoss)];
        let mut s = VEML6070Full::new(I2cMock::new(&t));
        assert!(matches!(s.poll_interrupt(), Err(Error::Bus(_))));
        s.release().done();
    }

    #[test]
    fn failed_write_keeps_shadow() {
        let t = [I2cTransaction::write(0x38, vec![0x26]).with_error(ErrorKind::NoAcknowledge(NoAcknowledgeSource::Data))];
        let mut s = VEML6070Full::new(I2cMock::new(&t));
        assert!(s.set_ack(true, AckThreshold::Steps102).is_err());
        assert_eq!(s.command(), 0x06);
        s.release().done();
    }
}
