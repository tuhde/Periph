//! SX1272 / SX1273 — LoRa transceivers, 860–1020 MHz (Semtech).
//!
//! The SX1272 and SX1273 share pins, register map, SPI protocol and LoRa modem; the SX1273 only
//! limits the spreading factor to 9. The register map is **not** the SX1276's (RFM9x): the
//! bandwidth sits in `RegModemConfig1[7:6]`, there is no `RegModemConfig3`, `RegPaDac` is at
//! 0x5A and the RSSI offset is −139 dB.
//!
//! The driver is generic over [`SpiDevice`] and [`DelayNs`] from `embedded-hal` 1.0; it never
//! drives CS itself (the `SpiDevice` owns it). `RegVersion` must read 0x22.
//!
//! [`Sx1272Minimal`] sends and receives packets at a fixed frequency with sensible defaults
//! (SF7, 125 kHz, CR 4/5, CRC on, 8 preamble symbols, sync word 0x12, +17 dBm on PA_BOOST or
//! +14 dBm on RFO). [`Sx1272Full`] wraps it and adds the whole chip: modem configuration, power,
//! frequency, preamble, sync word, IQ inversion, continuous receive, channel activity detection,
//! RSSI/SNR, sleep and interrupt flags. The SX1273 variants are created with `new_sx1273`.
//!
//! **Pins.** RESET (active high) and DIO0 (active high) are plain GPIOs the driver does not own:
//! pass the RESET pin to [`Sx1272Full::reset`], and the DIO0 pin to
//! [`Sx1272Full::receive_with_pin`]. [`Sx1272Full::poll_interrupt`] reads and clears
//! `RegIrqFlags` for a user-implemented interrupt handler.
//!
//! **Regulation.** The default +17 dBm exceeds the limit of some bands (14 dBm ERP in most of the
//! EU 863–870 MHz band); the caller is responsible for transmit power and duty cycle.
//!
//! See `specs/comms/sx1272.md`.

use embedded_hal::delay::DelayNs;
use embedded_hal::digital::{InputPin, OutputPin};
use embedded_hal::spi::{Operation, SpiDevice};

const REG_FIFO: u8 = 0x00;
const REG_OP_MODE: u8 = 0x01;
const REG_FRF_MSB: u8 = 0x06;
const REG_PA_CONFIG: u8 = 0x09;
const REG_OCP: u8 = 0x0B;
const REG_LNA: u8 = 0x0C;
const REG_FIFO_ADDR_PTR: u8 = 0x0D;
const REG_FIFO_TX_BASE: u8 = 0x0E;
const REG_FIFO_RX_BASE: u8 = 0x0F;
const REG_FIFO_RX_CURRENT: u8 = 0x10;
const REG_IRQ_FLAGS_MASK: u8 = 0x11;
const REG_IRQ_FLAGS: u8 = 0x12;
const REG_RX_NB_BYTES: u8 = 0x13;
const REG_PKT_SNR: u8 = 0x19;
const REG_PKT_RSSI: u8 = 0x1A;
const REG_RSSI: u8 = 0x1B;
const REG_MODEM_CONFIG_1: u8 = 0x1D;
const REG_MODEM_CONFIG_2: u8 = 0x1E;
const REG_SYMB_TIMEOUT: u8 = 0x1F;
const REG_PREAMBLE_MSB: u8 = 0x20;
const REG_PREAMBLE_LSB: u8 = 0x21;
const REG_PAYLOAD_LENGTH: u8 = 0x22;
const REG_MAX_PAYLOAD_LEN: u8 = 0x23;
const REG_HOP_PERIOD: u8 = 0x24;
const REG_DETECT_OPTIMIZE: u8 = 0x31;
const REG_INVERT_IQ: u8 = 0x33;
const REG_DETECT_THRESH: u8 = 0x37;
const REG_SYNC_WORD: u8 = 0x39;
const REG_INVERT_IQ2: u8 = 0x3B;
const REG_DIO_MAPPING_1: u8 = 0x40;
const REG_VERSION: u8 = 0x42;
const REG_PA_DAC: u8 = 0x5A;

const EXPECTED_VERSION: u8 = 0x22;
const FXOSC: u64 = 32_000_000;

const LORA: u8 = 0x80;
const MODE_SLEEP: u8 = 0x00;
const MODE_STANDBY: u8 = 0x01;
const MODE_TX: u8 = 0x03;
const MODE_RX_CONT: u8 = 0x05;
const MODE_RX_SINGLE: u8 = 0x06;
const MODE_CAD: u8 = 0x07;

const DIO0_RX_DONE: u8 = 0x00;
const DIO0_TX_DONE: u8 = 0x40;
const DIO0_CAD_DONE: u8 = 0x80;

/// Lowest carrier frequency in Hz.
pub const FREQ_MIN_HZ: u32 = 860_000_000;
/// Highest carrier frequency in Hz.
pub const FREQ_MAX_HZ: u32 = 1_020_000_000;

/// `RegIrqFlags` bit: receive timeout.
pub const SOURCE_RX_TIMEOUT: u8 = 0x80;
/// `RegIrqFlags` bit: packet received.
pub const SOURCE_RX_DONE: u8 = 0x40;
/// `RegIrqFlags` bit: payload CRC error.
pub const SOURCE_PAYLOAD_CRC_ERROR: u8 = 0x20;
/// `RegIrqFlags` bit: valid header received.
pub const SOURCE_VALID_HEADER: u8 = 0x10;
/// `RegIrqFlags` bit: transmission done.
pub const SOURCE_TX_DONE: u8 = 0x08;
/// `RegIrqFlags` bit: channel activity detection done.
pub const SOURCE_CAD_DONE: u8 = 0x04;
/// `RegIrqFlags` bit: FHSS channel change.
pub const SOURCE_FHSS_CHANGE_CHANNEL: u8 = 0x02;
/// `RegIrqFlags` bit: channel activity detected.
pub const SOURCE_CAD_DETECTED: u8 = 0x01;

/// Error type of the SX1272 driver.
#[derive(Debug)]
pub enum Error<E> {
    /// The SPI bus (or a GPIO pin) reported an error.
    Bus(E),
    /// An argument was out of range (frequency, SF, bandwidth, coding rate, payload length …).
    InvalidArgument,
    /// `RegVersion` did not read 0x22.
    ChipNotFound(u8),
    /// TxDone or CadDone did not arrive in time.
    Timeout,
}

impl<E> From<E> for Error<E> {
    fn from(e: E) -> Self {
        Error::Bus(e)
    }
}

/// Minimal driver — send and receive LoRa packets at a fixed frequency.
///
/// Created with [`new`](Self::new) (SX1272, SF up to 12) or [`new_sx1273`](Self::new_sx1273)
/// (SF up to 9); the constructor runs the init sequence.
pub struct Sx1272Minimal<SPI, D> {
    spi: SPI,
    delay: D,
    max_sf: u8,
    frequency_hz: u32,
    pa_boost: bool,
    sf: u8,
    bw_code: u8,
    bw_khz: u16,
    cr_code: u8,
    crc_on: bool,
    implicit_length: u8,
    preamble: u16,
    symb_timeout: u16,
    ldro: u8,
    rx_pending: bool,
}

impl<SPI: SpiDevice, D: DelayNs> Sx1272Minimal<SPI, D> {
    /// Create an SX1272 driver and run the init sequence (no hardware reset).
    ///
    /// # Arguments
    /// * `spi` — SPI device (mode 0, at most 10 MHz) that owns CS.
    /// * `delay` — Delay provider.
    /// * `frequency_hz` — Carrier frequency in Hz (860 MHz … 1020 MHz).
    /// * `pa_boost` — `true` if the antenna is wired to PA_BOOST, `false` for RFO.
    ///
    /// # Errors
    /// [`Error::InvalidArgument`] for a frequency out of range, [`Error::ChipNotFound`] if
    /// `RegVersion` is not 0x22.
    pub fn new(spi: SPI, delay: D, frequency_hz: u32, pa_boost: bool) -> Result<Self, Error<SPI::Error>> {
        Self::with_max_sf(spi, delay, frequency_hz, pa_boost, 12)
    }

    /// Create an SX1273 driver (spreading factor limited to 9); see [`new`](Self::new).
    pub fn new_sx1273(spi: SPI, delay: D, frequency_hz: u32, pa_boost: bool) -> Result<Self, Error<SPI::Error>> {
        Self::with_max_sf(spi, delay, frequency_hz, pa_boost, 9)
    }

    fn with_max_sf(spi: SPI, delay: D, frequency_hz: u32, pa_boost: bool, max_sf: u8) -> Result<Self, Error<SPI::Error>> {
        check_frequency(frequency_hz)?;
        let mut s = Self {
            spi,
            delay,
            max_sf,
            frequency_hz,
            pa_boost,
            sf: 7,
            bw_code: 0,
            bw_khz: 125,
            cr_code: 1,
            crc_on: true,
            implicit_length: 0,
            preamble: 8,
            symb_timeout: 0x64,
            ldro: 0,
            rx_pending: false,
        };
        s.delay.delay_ms(10);
        s.init_registers()?;
        Ok(s)
    }

    /// Release the SPI device and the delay provider.
    pub fn release(self) -> (SPI, D) {
        (self.spi, self.delay)
    }

    fn write_reg(&mut self, reg: u8, value: u8) -> Result<(), Error<SPI::Error>> {
        self.spi.write(&[reg | 0x80, value])?;
        Ok(())
    }

    fn read_reg(&mut self, reg: u8) -> Result<u8, Error<SPI::Error>> {
        let mut buf = [0u8; 1];
        self.spi.transaction(&mut [Operation::Write(&[reg & 0x7F]), Operation::Read(&mut buf)])?;
        Ok(buf[0])
    }

    fn init_registers(&mut self) -> Result<(), Error<SPI::Error>> {
        let version = self.read_reg(REG_VERSION)?;
        if version != EXPECTED_VERSION {
            return Err(Error::ChipNotFound(version));
        }
        self.write_reg(REG_OP_MODE, 0x00)?;
        self.write_reg(REG_OP_MODE, LORA | MODE_SLEEP)?;
        self.write_frequency(self.frequency_hz)?;
        self.write_reg(REG_FIFO_TX_BASE, 0x00)?;
        self.write_reg(REG_FIFO_RX_BASE, 0x00)?;
        self.write_reg(REG_LNA, 0x23)?;

        self.sf = 7;
        self.bw_code = 0;
        self.bw_khz = 125;
        self.cr_code = 1;
        self.crc_on = true;
        self.implicit_length = 0;
        self.preamble = 8;
        self.symb_timeout = 0x64;
        self.ldro = 0;
        self.write_modem_config()?;
        self.write_reg(REG_SYMB_TIMEOUT, (self.symb_timeout & 0xFF) as u8)?;
        self.write_reg(REG_PREAMBLE_MSB, 0x00)?;
        self.write_reg(REG_PREAMBLE_LSB, 0x08)?;
        self.write_reg(REG_PAYLOAD_LENGTH, 0x01)?;
        self.write_reg(REG_MAX_PAYLOAD_LEN, 0xFF)?;
        self.write_reg(REG_HOP_PERIOD, 0x00)?;
        self.write_reg(REG_SYNC_WORD, 0x12)?;
        let detect = self.read_reg(REG_DETECT_OPTIMIZE)?;
        self.write_reg(REG_DETECT_OPTIMIZE, (detect & 0x78) | 0x03)?;
        self.write_reg(REG_DETECT_THRESH, 0x0A)?;
        self.write_reg(REG_INVERT_IQ, 0x27)?;
        self.write_reg(REG_INVERT_IQ2, 0x1D)?;
        if self.pa_boost {
            self.write_tx_power(17, true)?;
        } else {
            self.write_tx_power(14, false)?;
        }
        self.write_reg(REG_IRQ_FLAGS_MASK, 0x00)?;
        self.write_reg(REG_IRQ_FLAGS, 0xFF)?;
        self.write_reg(REG_OP_MODE, LORA | MODE_STANDBY)?;
        Ok(())
    }

    fn write_modem_config(&mut self) -> Result<(), Error<SPI::Error>> {
        let cfg1 = (self.bw_code << 6)
            | (self.cr_code << 3)
            | if self.implicit_length != 0 { 0x04 } else { 0x00 }
            | if self.crc_on { 0x02 } else { 0x00 }
            | self.ldro;
        self.write_reg(REG_MODEM_CONFIG_1, cfg1)?;
        self.write_reg(REG_MODEM_CONFIG_2, (self.sf << 4) | 0x04 | ((self.symb_timeout >> 8) & 0x03) as u8)
    }

    fn write_frequency(&mut self, frequency_hz: u32) -> Result<(), Error<SPI::Error>> {
        let frf = ((frequency_hz as u64) * 524_288 + FXOSC / 2) / FXOSC;
        self.write_reg(REG_FRF_MSB, ((frf >> 16) & 0xFF) as u8)?;
        self.write_reg(REG_FRF_MSB + 1, ((frf >> 8) & 0xFF) as u8)?;
        self.write_reg(REG_FRF_MSB + 2, (frf & 0xFF) as u8)
    }

    fn write_tx_power(&mut self, power_dbm: i8, pa_boost: bool) -> Result<(), Error<SPI::Error>> {
        if pa_boost {
            if power_dbm >= 20 {
                self.write_reg(REG_PA_DAC, 0x87)?;
                self.write_reg(REG_OCP, 0x3B)?;
                self.write_reg(REG_PA_CONFIG, 0x8F)
            } else {
                let p = power_dbm.clamp(2, 17);
                self.write_reg(REG_PA_DAC, 0x84)?;
                self.write_reg(REG_OCP, 0x2B)?;
                self.write_reg(REG_PA_CONFIG, 0x80 | (p - 2) as u8)
            }
        } else {
            let p = power_dbm.clamp(-1, 14);
            self.write_reg(REG_PA_DAC, 0x84)?;
            self.write_reg(REG_OCP, 0x2B)?;
            self.write_reg(REG_PA_CONFIG, (p + 1) as u8)
        }
    }

    pub(crate) fn set_frequency(&mut self, frequency_hz: u32) -> Result<(), Error<SPI::Error>> {
        check_frequency(frequency_hz)?;
        self.standby()?;
        self.write_frequency(frequency_hz)?;
        self.frequency_hz = frequency_hz;
        Ok(())
    }

    pub(crate) fn set_tx_power(&mut self, power_dbm: i8, pa_boost: Option<bool>) -> Result<(), Error<SPI::Error>> {
        let pin = pa_boost.unwrap_or(self.pa_boost);
        self.write_tx_power(power_dbm, pin)?;
        self.pa_boost = pin;
        Ok(())
    }

    pub(crate) fn configure(
        &mut self,
        sf: u8,
        bandwidth_khz: u16,
        coding_rate: u8,
        crc: bool,
        implicit_length: u8,
    ) -> Result<(), Error<SPI::Error>> {
        let bw_code = match bandwidth_khz {
            125 => 0,
            250 => 1,
            500 => 2,
            _ => return Err(Error::InvalidArgument),
        };
        if sf < 6 || sf > self.max_sf || !(5..=8).contains(&coding_rate) {
            return Err(Error::InvalidArgument);
        }
        if sf == 6 && implicit_length == 0 {
            return Err(Error::InvalidArgument);
        }
        self.standby()?;
        self.sf = sf;
        self.bw_code = bw_code;
        self.bw_khz = bandwidth_khz;
        self.cr_code = coding_rate - 4;
        self.crc_on = crc;
        self.implicit_length = implicit_length;
        self.ldro = if (1u32 << sf) >= 16 * bandwidth_khz as u32 { 1 } else { 0 };
        self.write_modem_config()?;
        let detect = self.read_reg(REG_DETECT_OPTIMIZE)?;
        if sf == 6 {
            self.write_reg(REG_DETECT_OPTIMIZE, (detect & 0x78) | 0x05)?;
            self.write_reg(REG_DETECT_THRESH, 0x0C)?;
        } else {
            self.write_reg(REG_DETECT_OPTIMIZE, (detect & 0x78) | 0x03)?;
            self.write_reg(REG_DETECT_THRESH, 0x0A)?;
        }
        if implicit_length != 0 {
            self.write_reg(REG_PAYLOAD_LENGTH, implicit_length)?;
        }
        Ok(())
    }

    pub(crate) fn set_preamble_length(&mut self, symbols: u16) -> Result<(), Error<SPI::Error>> {
        if symbols < 6 {
            return Err(Error::InvalidArgument);
        }
        self.write_reg(REG_PREAMBLE_MSB, (symbols >> 8) as u8)?;
        self.write_reg(REG_PREAMBLE_LSB, (symbols & 0xFF) as u8)?;
        self.preamble = symbols;
        Ok(())
    }

    pub(crate) fn set_sync_word(&mut self, sync_word: u8) -> Result<(), Error<SPI::Error>> {
        self.write_reg(REG_SYNC_WORD, sync_word)
    }

    pub(crate) fn set_invert_iq(&mut self, rx: bool, tx: bool) -> Result<(), Error<SPI::Error>> {
        let v = 0x26 | if tx { 0x00 } else { 0x01 } | if rx { 0x40 } else { 0x00 };
        self.write_reg(REG_INVERT_IQ, v)?;
        self.write_reg(REG_INVERT_IQ2, if rx || tx { 0x19 } else { 0x1D })
    }

    fn symbol_time_s(&self) -> f64 {
        (1u32 << self.sf) as f64 / (self.bw_khz as f64 * 1000.0)
    }

    pub(crate) fn time_on_air(&self, length: usize) -> f64 {
        let sf = self.sf as i32;
        let ih = if self.implicit_length != 0 { 1 } else { 0 };
        let crc = if self.crc_on { 1 } else { 0 };
        let num = 8 * length as i32 - 4 * sf + 28 + 16 * crc - 20 * ih;
        let den = 4 * (sf - 2 * self.ldro as i32);
        let blocks = if num > 0 { (num + den - 1) / den } else { 0 };
        let n_pay = 8 + (blocks * (self.cr_code as i32 + 4)).max(0);
        (self.preamble as f64 + 4.25 + n_pay as f64) * self.symbol_time_s()
    }

    pub(crate) fn standby(&mut self) -> Result<(), Error<SPI::Error>> {
        self.write_reg(REG_OP_MODE, LORA | MODE_STANDBY)
    }

    pub(crate) fn sleep(&mut self) -> Result<(), Error<SPI::Error>> {
        self.write_reg(REG_OP_MODE, LORA | MODE_SLEEP)
    }

    pub(crate) fn version(&mut self) -> Result<u8, Error<SPI::Error>> {
        self.read_reg(REG_VERSION)
    }

    fn start_operation(&mut self, dio0: u8) -> Result<(), Error<SPI::Error>> {
        self.standby()?;
        self.write_reg(REG_IRQ_FLAGS, 0xFF)?;
        self.write_reg(REG_DIO_MAPPING_1, dio0)?;
        self.rx_pending = false;
        Ok(())
    }

    /// Transmit one packet and wait for it to leave the antenna.
    ///
    /// # Arguments
    /// * `data` — Payload, 1–255 bytes; in implicit header mode exactly `implicit_length` bytes.
    ///
    /// # Errors
    /// [`Error::InvalidArgument`] for a bad length, [`Error::Timeout`] if TxDone does not arrive
    /// within 2 × time on air + 100 ms.
    pub fn send(&mut self, data: &[u8]) -> Result<(), Error<SPI::Error>> {
        let n = data.len();
        if n < 1 || n > 255 || (self.implicit_length != 0 && n != self.implicit_length as usize) {
            return Err(Error::InvalidArgument);
        }
        self.start_operation(DIO0_TX_DONE)?;
        self.write_reg(REG_FIFO_ADDR_PTR, 0x00)?;
        let mut frame = [0u8; 256];
        frame[0] = REG_FIFO | 0x80;
        frame[1..=n].copy_from_slice(data);
        self.spi.write(&frame[..=n])?;
        self.write_reg(REG_PAYLOAD_LENGTH, n as u8)?;
        self.write_reg(REG_OP_MODE, LORA | MODE_TX)?;

        let limit = (2000.0 * self.time_on_air(n)) as u32 + 100;
        let mut elapsed = 0u32;
        loop {
            if self.read_reg(REG_IRQ_FLAGS)? & SOURCE_TX_DONE != 0 {
                break;
            }
            if elapsed > limit {
                self.standby()?;
                return Err(Error::Timeout);
            }
            self.delay.delay_ms(1);
            elapsed += 1;
        }
        self.write_reg(REG_IRQ_FLAGS, SOURCE_TX_DONE)?;
        self.standby()
    }

    /// Receive a single packet into `buf`.
    ///
    /// # Arguments
    /// * `buf` — Buffer of at least 255 bytes.
    /// * `timeout_ms` — Receive timeout in milliseconds.
    ///
    /// # Returns
    /// `Some(length)` with the payload in `buf[..length]`, or `None` on timeout or payload CRC
    /// error.
    pub fn receive(&mut self, buf: &mut [u8], timeout_ms: u32) -> Result<Option<usize>, Error<SPI::Error>> {
        self.receive_inner(buf, timeout_ms, None::<&mut NoPin>)
    }

    pub(crate) fn receive_inner<P: InputPin>(
        &mut self,
        buf: &mut [u8],
        timeout_ms: u32,
        mut pin: Option<&mut P>,
    ) -> Result<Option<usize>, Error<SPI::Error>> {
        self.start_operation(DIO0_RX_DONE)?;
        let t_sym = self.symbol_time_s();
        let mut symbols = libm::ceil((timeout_ms as f64 / 1000.0) / t_sym) as u32;
        symbols = symbols.clamp(4, 1023);
        self.symb_timeout = symbols as u16;
        self.write_reg(REG_MODEM_CONFIG_2, (self.sf << 4) | 0x04 | ((symbols >> 8) & 0x03) as u8)?;
        self.write_reg(REG_SYMB_TIMEOUT, (symbols & 0xFF) as u8)?;
        self.write_reg(REG_FIFO_ADDR_PTR, 0x00)?;
        if self.implicit_length != 0 {
            self.write_reg(REG_PAYLOAD_LENGTH, self.implicit_length)?;
        }
        self.write_reg(REG_OP_MODE, LORA | MODE_RX_SINGLE)?;

        let guard = timeout_ms + (1000.0 * self.time_on_air(255)) as u32 + 1;
        let mut elapsed = 0u32;
        loop {
            let mut flags = self.read_reg(REG_IRQ_FLAGS)?;
            if let Some(p) = pin.as_mut() {
                if !p.is_high().map_err(|_| Error::InvalidArgument)? {
                    flags &= SOURCE_RX_TIMEOUT;
                }
            }
            if flags & SOURCE_RX_DONE != 0 {
                self.write_reg(REG_IRQ_FLAGS, 0xFF)?;
                if flags & SOURCE_PAYLOAD_CRC_ERROR != 0 {
                    return Ok(None);
                }
                return Ok(Some(self.read_payload(buf)?));
            }
            if flags & SOURCE_RX_TIMEOUT != 0 {
                self.write_reg(REG_IRQ_FLAGS, SOURCE_RX_TIMEOUT)?;
                if elapsed >= timeout_ms {
                    return Ok(None);
                }
                self.write_reg(REG_FIFO_ADDR_PTR, 0x00)?;
                self.write_reg(REG_OP_MODE, LORA | MODE_RX_SINGLE)?;
            }
            if elapsed > guard {
                self.standby()?;
                return Ok(None);
            }
            self.delay.delay_ms(1);
            elapsed += 1;
        }
    }

    fn read_payload(&mut self, buf: &mut [u8]) -> Result<usize, Error<SPI::Error>> {
        let current = self.read_reg(REG_FIFO_RX_CURRENT)?;
        self.write_reg(REG_FIFO_ADDR_PTR, current)?;
        let n = (self.read_reg(REG_RX_NB_BYTES)? as usize).min(buf.len());
        if n > 0 {
            self.spi.transaction(&mut [Operation::Write(&[REG_FIFO & 0x7F]), Operation::Read(&mut buf[..n])])?;
        }
        Ok(n)
    }

    pub(crate) fn receive_continuous(&mut self) -> Result<(), Error<SPI::Error>> {
        self.start_operation(DIO0_RX_DONE)?;
        self.write_reg(REG_FIFO_ADDR_PTR, 0x00)?;
        if self.implicit_length != 0 {
            self.write_reg(REG_PAYLOAD_LENGTH, self.implicit_length)?;
        }
        self.write_reg(REG_OP_MODE, LORA | MODE_RX_CONT)
    }

    pub(crate) fn read_packet(&mut self, buf: &mut [u8]) -> Result<Option<usize>, Error<SPI::Error>> {
        let flags = self.read_reg(REG_IRQ_FLAGS)?;
        if flags & SOURCE_RX_DONE == 0 && !self.rx_pending {
            return Ok(None);
        }
        self.rx_pending = false;
        if flags & SOURCE_PAYLOAD_CRC_ERROR != 0 {
            self.write_reg(REG_IRQ_FLAGS, flags)?;
            return Ok(None);
        }
        if flags != 0 {
            self.write_reg(REG_IRQ_FLAGS, flags)?;
        }
        Ok(Some(self.read_payload(buf)?))
    }

    pub(crate) fn poll_interrupt(&mut self) -> Result<u8, Error<SPI::Error>> {
        let flags = self.read_reg(REG_IRQ_FLAGS)?;
        if flags != 0 {
            self.write_reg(REG_IRQ_FLAGS, flags)?;
        }
        if flags & SOURCE_RX_DONE != 0 && flags & SOURCE_PAYLOAD_CRC_ERROR == 0 {
            self.rx_pending = true;
        }
        Ok(flags)
    }

    pub(crate) fn channel_active(&mut self) -> Result<bool, Error<SPI::Error>> {
        self.start_operation(DIO0_CAD_DONE)?;
        self.write_reg(REG_OP_MODE, LORA | MODE_CAD)?;
        let limit = 100 + (8000.0 * self.symbol_time_s()) as u32;
        let mut elapsed = 0u32;
        let flags = loop {
            let flags = self.read_reg(REG_IRQ_FLAGS)?;
            if flags & SOURCE_CAD_DONE != 0 {
                break flags;
            }
            if elapsed > limit {
                self.standby()?;
                return Err(Error::Timeout);
            }
            self.delay.delay_ms(1);
            elapsed += 1;
        };
        self.write_reg(REG_IRQ_FLAGS, SOURCE_CAD_DONE | SOURCE_CAD_DETECTED)?;
        self.standby()?;
        Ok(flags & SOURCE_CAD_DETECTED != 0)
    }

    pub(crate) fn stop_receive(&mut self) -> Result<(), Error<SPI::Error>> {
        self.standby()
    }

    pub(crate) fn rssi(&mut self) -> Result<f32, Error<SPI::Error>> {
        Ok(-139.0 + self.read_reg(REG_RSSI)? as f32)
    }

    pub(crate) fn last_packet_snr(&mut self) -> Result<f32, Error<SPI::Error>> {
        let raw = self.read_reg(REG_PKT_SNR)? as i8;
        Ok(raw as f32 / 4.0)
    }

    pub(crate) fn last_packet_rssi(&mut self) -> Result<f32, Error<SPI::Error>> {
        let raw = self.read_reg(REG_PKT_RSSI)? as f32;
        let snr = self.last_packet_snr()?;
        Ok(if snr < 0.0 { -139.0 + raw + snr } else { -139.0 + raw })
    }

    pub(crate) fn pulse_reset<P: OutputPin>(&mut self, pin: &mut P) -> Result<(), Error<SPI::Error>> {
        pin.set_high().map_err(|_| Error::InvalidArgument)?;
        self.delay.delay_ms(1);
        pin.set_low().map_err(|_| Error::InvalidArgument)?;
        self.delay.delay_ms(5);
        self.init_registers()
    }
}

fn check_frequency<E>(frequency_hz: u32) -> Result<(), Error<E>> {
    if (FREQ_MIN_HZ..=FREQ_MAX_HZ).contains(&frequency_hz) {
        Ok(())
    } else {
        Err(Error::InvalidArgument)
    }
}

/// Placeholder pin type for "no DIO0 pin" in the polling receive path.
pub(crate) struct NoPin;

impl embedded_hal::digital::ErrorType for NoPin {
    type Error = core::convert::Infallible;
}

impl InputPin for NoPin {
    fn is_high(&mut self) -> Result<bool, Self::Error> {
        Ok(true)
    }
    fn is_low(&mut self) -> Result<bool, Self::Error> {
        Ok(false)
    }
}

/// Full driver — the complete SX1272 / SX1273 feature set. Wraps [`Sx1272Minimal`].
pub struct Sx1272Full<SPI, D> {
    inner: Sx1272Minimal<SPI, D>,
}

impl<SPI: SpiDevice, D: DelayNs> Sx1272Full<SPI, D> {
    /// Create an SX1272 full driver and run the init sequence; see [`Sx1272Minimal::new`].
    pub fn new(spi: SPI, delay: D, frequency_hz: u32, pa_boost: bool) -> Result<Self, Error<SPI::Error>> {
        Ok(Self { inner: Sx1272Minimal::new(spi, delay, frequency_hz, pa_boost)? })
    }

    /// Create an SX1273 full driver (SF up to 9); see [`Sx1272Minimal::new_sx1273`].
    pub fn new_sx1273(spi: SPI, delay: D, frequency_hz: u32, pa_boost: bool) -> Result<Self, Error<SPI::Error>> {
        Ok(Self { inner: Sx1272Minimal::new_sx1273(spi, delay, frequency_hz, pa_boost)? })
    }

    /// Release the SPI device and the delay provider.
    pub fn release(self) -> (SPI, D) {
        self.inner.release()
    }

    /// Pulse the RESET pin (active high: 1 ms high, 5 ms wait) and re-run the init sequence
    /// (restores all defaults). RESET must float during power-on reset.
    pub fn reset<P: OutputPin>(&mut self, pin: &mut P) -> Result<(), Error<SPI::Error>> {
        self.inner.pulse_reset(pin)
    }

    /// Configure the LoRa modulation parameters.
    ///
    /// # Arguments
    /// * `sf` — Spreading factor 6–12 (SX1273: 6–9).
    /// * `bandwidth_khz` — 125, 250 or 500.
    /// * `coding_rate` — Coding rate denominator 5–8 (4/5 … 4/8).
    /// * `crc` — Append and check a payload CRC.
    /// * `implicit_length` — Greater than 0 selects implicit header mode with this payload length;
    ///   required for SF6.
    pub fn configure(&mut self, sf: u8, bandwidth_khz: u16, coding_rate: u8, crc: bool, implicit_length: u8) -> Result<(), Error<SPI::Error>> {
        self.inner.configure(sf, bandwidth_khz, coding_rate, crc, implicit_length)
    }

    /// Set the carrier frequency in Hz (860 MHz … 1020 MHz); returns the chip to STDBY first.
    pub fn set_frequency(&mut self, frequency_hz: u32) -> Result<(), Error<SPI::Error>> {
        self.inner.set_frequency(frequency_hz)
    }

    /// Set the TX output power in dBm. RFO: −1 … +14. PA_BOOST: +2 … +17, or +20 (high-power mode,
    /// duty cycle at most 1 %); 18 and 19 are clamped to +17. `pa_boost`: `Some(true)` PA_BOOST,
    /// `Some(false)` RFO, `None` keeps the current pin.
    pub fn set_tx_power(&mut self, power_dbm: i8, pa_boost: Option<bool>) -> Result<(), Error<SPI::Error>> {
        self.inner.set_tx_power(power_dbm, pa_boost)
    }

    /// Set the preamble length in symbols (6 … 65535).
    pub fn set_preamble_length(&mut self, symbols: u16) -> Result<(), Error<SPI::Error>> {
        self.inner.set_preamble_length(symbols)
    }

    /// Set the LoRa sync word (0x12 private networks, 0x34 LoRaWAN).
    pub fn set_sync_word(&mut self, sync_word: u8) -> Result<(), Error<SPI::Error>> {
        self.inner.set_sync_word(sync_word)
    }

    /// Invert the I and Q signals on the receive and/or transmit path.
    pub fn set_invert_iq(&mut self, rx: bool, tx: bool) -> Result<(), Error<SPI::Error>> {
        self.inner.set_invert_iq(rx, tx)
    }

    /// Transmit one packet; see [`Sx1272Minimal::send`].
    pub fn send(&mut self, data: &[u8]) -> Result<(), Error<SPI::Error>> {
        self.inner.send(data)
    }

    /// Receive a single packet by polling `RegIrqFlags`; see [`Sx1272Minimal::receive`].
    pub fn receive(&mut self, buf: &mut [u8], timeout_ms: u32) -> Result<Option<usize>, Error<SPI::Error>> {
        self.inner.receive(buf, timeout_ms)
    }

    /// Receive a single packet, waiting for RxDone on the DIO0 level (`pin`, active high)
    /// instead of polling the flag.
    pub fn receive_with_pin<P: InputPin>(&mut self, buf: &mut [u8], timeout_ms: u32, pin: &mut P) -> Result<Option<usize>, Error<SPI::Error>> {
        self.inner.receive_inner(buf, timeout_ms, Some(pin))
    }

    /// Enter continuous receive mode; fetch packets with [`read_packet`](Self::read_packet).
    pub fn receive_continuous(&mut self) -> Result<(), Error<SPI::Error>> {
        self.inner.receive_continuous()
    }

    /// Fetch the next packet received in continuous mode into `buf`; `None` if none is waiting or
    /// it had a payload CRC error.
    pub fn read_packet(&mut self, buf: &mut [u8]) -> Result<Option<usize>, Error<SPI::Error>> {
        self.inner.read_packet(buf)
    }

    /// Leave receive mode and return to STDBY.
    pub fn stop_receive(&mut self) -> Result<(), Error<SPI::Error>> {
        self.inner.stop_receive()
    }

    /// Run channel activity detection; `true` if a LoRa preamble was detected.
    pub fn channel_active(&mut self) -> Result<bool, Error<SPI::Error>> {
        self.inner.channel_active()
    }

    /// Time on air in seconds of a packet of `length` payload bytes with the current settings.
    pub fn time_on_air(&self, length: usize) -> f64 {
        self.inner.time_on_air(length)
    }

    /// Current channel RSSI in dBm (valid in RX modes).
    pub fn rssi(&mut self) -> Result<f32, Error<SPI::Error>> {
        self.inner.rssi()
    }

    /// RSSI of the last received packet in dBm.
    pub fn last_packet_rssi(&mut self) -> Result<f32, Error<SPI::Error>> {
        self.inner.last_packet_rssi()
    }

    /// SNR of the last received packet in dB (0.25 dB resolution).
    pub fn last_packet_snr(&mut self) -> Result<f32, Error<SPI::Error>> {
        self.inner.last_packet_snr()
    }

    /// Enter SLEEP mode (lowest power; FIFO contents are lost).
    pub fn sleep(&mut self) -> Result<(), Error<SPI::Error>> {
        self.inner.sleep()
    }

    /// Enter STANDBY mode (crystal on, FIFO accessible).
    pub fn standby(&mut self) -> Result<(), Error<SPI::Error>> {
        self.inner.standby()
    }

    /// Read `RegVersion` (0x22 for the SX1272 and SX1273).
    pub fn version(&mut self) -> Result<u8, Error<SPI::Error>> {
        self.inner.version()
    }

    /// Read and clear `RegIrqFlags` (for a user DIO0 interrupt handler); test the result against
    /// the `SOURCE_*` constants. A received packet without CRC error is remembered for
    /// [`read_packet`](Self::read_packet).
    pub fn poll_interrupt(&mut self) -> Result<u8, Error<SPI::Error>> {
        self.inner.poll_interrupt()
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use core::convert::Infallible;
    use embedded_hal::spi::ErrorType;
    use embedded_hal_mock::eh1::delay::NoopDelay;
    use embedded_hal_mock::eh1::spi::{Mock as SpiMock, Transaction as SpiTransaction};
    use std::cell::RefCell;
    use std::rc::Rc;

    struct State {
        regs: Vec<u8>,
        fifo: Vec<u8>,
        log: Vec<(u8, u8)>,
        rx_packet: Option<Vec<u8>>,
        rx_crc_error: bool,
        tx_never_done: bool,
        cad_detect: bool,
    }

    impl State {
        fn last(&self, reg: u8) -> Option<u8> {
            self.log.iter().rev().find(|e| e.0 == reg).map(|e| e.1)
        }
        fn wrote(&self, reg: u8, v: u8) -> bool {
            self.log.iter().any(|e| *e == (reg, v))
        }
        fn deliver(&mut self) {
            let p = self.rx_packet.clone().unwrap();
            self.fifo = p.clone();
            self.regs[0x10] = 0;
            self.regs[0x13] = p.len() as u8;
            self.regs[0x12] |= 0x40 | if self.rx_crc_error { 0x20 } else { 0 };
        }
    }

    #[derive(Clone)]
    struct RadioMock(Rc<RefCell<State>>);

    impl RadioMock {
        fn new() -> Self {
            let mut s = State {
                regs: vec![0; 128],
                fifo: vec![],
                log: vec![],
                rx_packet: None,
                rx_crc_error: false,
                tx_never_done: false,
                cad_detect: false,
            };
            s.regs[0x42] = 0x22;
            s.regs[0x31] = 0xC3;
            RadioMock(Rc::new(RefCell::new(s)))
        }
    }

    impl ErrorType for RadioMock {
        type Error = Infallible;
    }

    impl SpiDevice for RadioMock {
        fn transaction(&mut self, ops: &mut [Operation<'_, u8>]) -> Result<(), Infallible> {
            let mut st = self.0.borrow_mut();
            let mut addr: Option<u8> = None;
            for op in ops.iter_mut() {
                match op {
                    Operation::Write(data) => {
                        let reg = data[0] & 0x7F;
                        if data[0] & 0x80 == 0 {
                            addr = Some(reg);
                            continue;
                        }
                        if reg == 0x00 {
                            st.fifo = data[1..].to_vec();
                            continue;
                        }
                        let v = data[1];
                        st.log.push((reg, v));
                        if reg == 0x12 {
                            st.regs[0x12] &= !v;
                            continue;
                        }
                        st.regs[reg as usize] = v;
                        if reg == 0x01 {
                            match v & 0x07 {
                                0x03 if !st.tx_never_done => st.regs[0x12] |= 0x08,
                                0x05 | 0x06 => {
                                    if st.rx_packet.is_some() {
                                        st.deliver();
                                    } else if v & 0x07 == 0x06 {
                                        st.regs[0x12] |= 0x80;
                                    }
                                }
                                0x07 => st.regs[0x12] |= 0x04 | if st.cad_detect { 0x01 } else { 0 },
                                _ => {}
                            }
                        }
                    }
                    Operation::Read(buf) => {
                        let reg = addr.unwrap();
                        for (i, b) in buf.iter_mut().enumerate() {
                            *b = if reg == 0 { *st.fifo.get(i).unwrap_or(&0) } else { st.regs[reg as usize + i] };
                        }
                    }
                    _ => {}
                }
            }
            Ok(())
        }
    }

    fn full(pa_boost: bool) -> (RadioMock, Sx1272Full<RadioMock, NoopDelay>) {
        let m = RadioMock::new();
        let r = Sx1272Full::new(m.clone(), NoopDelay::new(), 868_000_000, pa_boost).unwrap();
        (m, r)
    }

    #[test]
    fn init_sequence_matches_register_map() {
        let w = |b: &[u8]| {
            vec![
                SpiTransaction::transaction_start(),
                SpiTransaction::write_vec(b.to_vec()),
                SpiTransaction::transaction_end(),
            ]
        };
        let mut t = vec![
            SpiTransaction::transaction_start(),
            SpiTransaction::write_vec(vec![0x42]),
            SpiTransaction::read_vec(vec![0x22]),
            SpiTransaction::transaction_end(),
        ];
        for b in [
            &[0x81u8, 0x00][..], &[0x81, 0x80], &[0x86, 0xD9], &[0x87, 0x00], &[0x88, 0x00],
            &[0x8E, 0x00], &[0x8F, 0x00], &[0x8C, 0x23], &[0x9D, 0x0A], &[0x9E, 0x74], &[0x9F, 0x64],
            &[0xA0, 0x00], &[0xA1, 0x08], &[0xA2, 0x01], &[0xA3, 0xFF], &[0xA4, 0x00], &[0xB9, 0x12],
        ] {
            t.extend(w(b));
        }
        t.extend(vec![
            SpiTransaction::transaction_start(),
            SpiTransaction::write_vec(vec![0x31]),
            SpiTransaction::read_vec(vec![0xC3]),
            SpiTransaction::transaction_end(),
        ]);
        for b in [
            &[0xB1u8, 0x43][..], &[0xB7, 0x0A], &[0xB3, 0x27], &[0xBB, 0x1D], &[0xDA, 0x84], &[0x8B, 0x2B],
            &[0x89, 0x8F], &[0x91, 0x00], &[0x92, 0xFF], &[0x81, 0x81],
        ] {
            t.extend(w(b));
        }
        let mut spi = SpiMock::new(&t);
        let r = Sx1272Minimal::new(spi.clone(), NoopDelay::new(), 868_000_000, true).unwrap();
        drop(r);
        spi.done();
    }

    #[test]
    fn init_registers_and_errors() {
        let (m, _r) = full(true);
        let s = m.0.borrow();
        assert_eq!([s.last(0x06), s.last(0x07), s.last(0x08)], [Some(0xD9), Some(0x00), Some(0x00)]);
        assert_eq!(s.last(0x1D), Some(0x0A));
        assert_eq!(s.last(0x1E), Some(0x74));
        assert_eq!(s.last(0x26), None); // no RegModemConfig3 on this chip
        assert_eq!(s.last(0x09), Some(0x8F));
        assert_eq!(s.last(0x5A), Some(0x84));
        assert_eq!(s.last(0x01), Some(0x81));
        drop(s);

        let bad = RadioMock::new();
        bad.0.borrow_mut().regs[0x42] = 0x12;
        assert!(matches!(
            Sx1272Minimal::new(bad, NoopDelay::new(), 868_000_000, true),
            Err(Error::ChipNotFound(0x12))
        ));
        assert!(matches!(
            Sx1272Minimal::new(RadioMock::new(), NoopDelay::new(), 433_000_000, true),
            Err(Error::InvalidArgument)
        ));
        let (m, _r) = {
            let m = RadioMock::new();
            let r = Sx1272Full::new(m.clone(), NoopDelay::new(), 915_000_000, false).unwrap();
            (m, r)
        };
        let s = m.0.borrow();
        assert_eq!([s.last(0x06), s.last(0x07), s.last(0x08)], [Some(0xE4), Some(0xC0), Some(0x00)]);
        assert_eq!(s.last(0x09), Some(0x0F));
    }

    #[test]
    fn send_and_receive() {
        let (m, mut r) = full(true);
        m.0.borrow_mut().log.clear();
        r.send(b"hello").unwrap();
        {
            let s = m.0.borrow();
            assert_eq!(s.fifo, b"hello");
            assert_eq!(s.last(0x22), Some(5));
            assert_eq!(s.last(0x40), Some(0x40));
            assert!(s.wrote(0x01, 0x83));
            assert_eq!(s.last(0x01), Some(0x81));
        }
        assert!(matches!(r.send(&[]), Err(Error::InvalidArgument)));
        assert!(matches!(r.send(&[0u8; 256]), Err(Error::InvalidArgument)));
        m.0.borrow_mut().tx_never_done = true;
        assert!(matches!(r.send(b"x"), Err(Error::Timeout)));
        assert_eq!(m.0.borrow().last(0x01), Some(0x81));

        let mut buf = [0u8; 255];
        m.0.borrow_mut().rx_packet = Some(vec![1, 2, 3]);
        assert_eq!(r.receive(&mut buf, 500).unwrap(), Some(3));
        assert_eq!(&buf[..3], &[1, 2, 3]);
        m.0.borrow_mut().rx_crc_error = true;
        assert_eq!(r.receive(&mut buf, 500).unwrap(), None);
        m.0.borrow_mut().rx_packet = None;
        assert_eq!(r.receive(&mut buf, 100).unwrap(), None);
        assert_eq!(m.0.borrow().last(0x1F), Some(98));
        r.receive(&mut buf, 1).unwrap();
        assert_eq!(m.0.borrow().last(0x1F), Some(4));
        r.receive(&mut buf, 5000).unwrap();
        assert_eq!([m.0.borrow().last(0x1E), m.0.borrow().last(0x1F)], [Some(0x77), Some(0xFF)]);
    }

    #[test]
    fn configure_variants() {
        let (m, mut r) = full(true);
        r.configure(12, 125, 8, false, 0).unwrap();
        assert_eq!(m.0.borrow().last(0x1D), Some((4 << 3) | 0x01));
        assert_eq!(m.0.borrow().last(0x1E).unwrap() >> 4, 12);
        r.configure(7, 500, 6, true, 0).unwrap();
        assert_eq!(m.0.borrow().last(0x1D), Some((2 << 6) | (2 << 3) | 0x02));
        r.configure(12, 250, 5, true, 0).unwrap();
        assert_eq!(m.0.borrow().last(0x1D).unwrap() & 1, 1);
        r.configure(12, 500, 5, true, 0).unwrap();
        assert_eq!(m.0.borrow().last(0x1D).unwrap() & 1, 0);
        r.configure(10, 125, 5, true, 0).unwrap();
        assert_eq!(m.0.borrow().last(0x1D).unwrap() & 1, 0);
        assert!(r.configure(7, 62, 5, true, 0).is_err());
        assert!(r.configure(13, 125, 5, true, 0).is_err());
        assert!(r.configure(7, 125, 9, true, 0).is_err());
        assert!(r.configure(6, 125, 5, true, 0).is_err());
        r.configure(6, 125, 5, true, 10).unwrap();
        {
            let s = m.0.borrow();
            assert_eq!(s.last(0x1D).unwrap() & 0x04, 0x04);
            assert_eq!(s.last(0x31).unwrap() & 7, 5);
            assert_eq!(s.last(0x37), Some(0x0C));
            assert_eq!(s.last(0x22), Some(10));
        }
        assert!(matches!(r.send(b"abc"), Err(Error::InvalidArgument)));
        r.send(&[0u8; 10]).unwrap();
        r.configure(7, 125, 5, true, 0).unwrap();
        assert_eq!(m.0.borrow().last(0x31).unwrap() & 7, 3);
        assert_eq!(m.0.borrow().last(0x37), Some(0x0A));

        let m3 = RadioMock::new();
        let mut r3 = Sx1272Full::new_sx1273(m3, NoopDelay::new(), 868_000_000, true).unwrap();
        assert!(r3.configure(10, 125, 5, true, 0).is_err());
        r3.configure(9, 125, 5, true, 0).unwrap();
    }

    #[test]
    fn power_frequency_iq_and_timing() {
        let (m, mut r) = full(true);
        assert!((r.time_on_air(10) - 0.041216).abs() < 1e-9);
        r.configure(12, 125, 5, true, 0).unwrap();
        assert!((r.time_on_air(10) - 0.991232).abs() < 1e-9);
        r.set_preamble_length(0x1234).unwrap();
        assert_eq!([m.0.borrow().last(0x20), m.0.borrow().last(0x21)], [Some(0x12), Some(0x34)]);
        assert!(r.set_preamble_length(5).is_err());
        r.set_frequency(915_000_000).unwrap();
        assert_eq!(m.0.borrow().last(0x06), Some(0xE4));
        assert!(r.set_frequency(100_000_000).is_err());
        r.set_tx_power(20, None).unwrap();
        assert_eq!([m.0.borrow().last(0x5A), m.0.borrow().last(0x0B), m.0.borrow().last(0x09)], [Some(0x87), Some(0x3B), Some(0x8F)]);
        r.set_tx_power(19, None).unwrap();
        assert_eq!(m.0.borrow().last(0x09), Some(0x8F));
        assert_eq!(m.0.borrow().last(0x5A), Some(0x84));
        r.set_tx_power(0, None).unwrap();
        assert_eq!(m.0.borrow().last(0x09), Some(0x80));
        r.set_tx_power(10, Some(false)).unwrap();
        assert_eq!(m.0.borrow().last(0x09), Some(0x0B));
        r.set_tx_power(30, None).unwrap();
        assert_eq!(m.0.borrow().last(0x09), Some(0x0F));
        r.set_sync_word(0x34).unwrap();
        assert_eq!(m.0.borrow().last(0x39), Some(0x34));
        r.set_invert_iq(true, false).unwrap();
        assert_eq!([m.0.borrow().last(0x33), m.0.borrow().last(0x3B)], [Some(0x67), Some(0x19)]);
        r.set_invert_iq(false, true).unwrap();
        assert_eq!([m.0.borrow().last(0x33), m.0.borrow().last(0x3B)], [Some(0x26), Some(0x19)]);
        r.set_invert_iq(false, false).unwrap();
        assert_eq!([m.0.borrow().last(0x33), m.0.borrow().last(0x3B)], [Some(0x27), Some(0x1D)]);
        r.sleep().unwrap();
        assert_eq!(m.0.borrow().last(0x01), Some(0x80));
        r.standby().unwrap();
        assert_eq!(r.version().unwrap(), 0x22);
    }

    #[test]
    fn rssi_snr_cad_continuous() {
        let (m, mut r) = full(true);
        m.0.borrow_mut().regs[0x1B] = 60;
        assert_eq!(r.rssi().unwrap(), -79.0);
        m.0.borrow_mut().regs[0x1A] = 100;
        m.0.borrow_mut().regs[0x19] = 20;
        assert_eq!(r.last_packet_snr().unwrap(), 5.0);
        assert_eq!(r.last_packet_rssi().unwrap(), -39.0);
        m.0.borrow_mut().regs[0x19] = 0xF0;
        assert_eq!(r.last_packet_snr().unwrap(), -4.0);
        assert_eq!(r.last_packet_rssi().unwrap(), -43.0);
        assert!(!r.channel_active().unwrap());
        assert!(m.0.borrow().wrote(0x40, 0x80));
        m.0.borrow_mut().cad_detect = true;
        assert!(r.channel_active().unwrap());

        let mut buf = [0u8; 255];
        r.receive_continuous().unwrap();
        assert_eq!(m.0.borrow().last(0x01), Some(0x85));
        assert_eq!(r.read_packet(&mut buf).unwrap(), None);
        {
            let mut s = m.0.borrow_mut();
            s.rx_packet = Some(b"abc".to_vec());
            s.deliver();
        }
        assert_eq!(r.read_packet(&mut buf).unwrap(), Some(3));
        assert_eq!(&buf[..3], b"abc");
        m.0.borrow_mut().deliver();
        let flags = r.poll_interrupt().unwrap();
        assert_ne!(flags & SOURCE_RX_DONE, 0);
        assert_eq!(m.0.borrow().regs[0x12], 0);
        assert_eq!(r.read_packet(&mut buf).unwrap(), Some(3));
        assert_eq!(r.read_packet(&mut buf).unwrap(), None);
        m.0.borrow_mut().rx_crc_error = true;
        m.0.borrow_mut().deliver();
        assert_ne!(r.poll_interrupt().unwrap() & SOURCE_PAYLOAD_CRC_ERROR, 0);
        assert_eq!(r.read_packet(&mut buf).unwrap(), None);
        r.stop_receive().unwrap();
        assert_eq!(m.0.borrow().last(0x01), Some(0x81));
    }

    struct Pin {
        calls: Vec<bool>,
        level: bool,
    }
    impl embedded_hal::digital::ErrorType for Pin {
        type Error = Infallible;
    }
    impl OutputPin for Pin {
        fn set_low(&mut self) -> Result<(), Infallible> {
            self.calls.push(false);
            Ok(())
        }
        fn set_high(&mut self) -> Result<(), Infallible> {
            self.calls.push(true);
            Ok(())
        }
    }
    impl InputPin for Pin {
        fn is_high(&mut self) -> Result<bool, Infallible> {
            Ok(self.level)
        }
        fn is_low(&mut self) -> Result<bool, Infallible> {
            Ok(!self.level)
        }
    }

    #[test]
    fn reset_and_dio0_pin() {
        let (m, mut r) = full(true);
        let mut rst = Pin { calls: vec![], level: false };
        r.reset(&mut rst).unwrap();
        assert_eq!(rst.calls, vec![true, false]);
        assert_eq!(m.0.borrow().last(0x01), Some(0x81));

        let mut buf = [0u8; 255];
        let mut dio0 = Pin { calls: vec![], level: true };
        m.0.borrow_mut().rx_packet = Some(b"xyz".to_vec());
        assert_eq!(r.receive_with_pin(&mut buf, 500, &mut dio0).unwrap(), Some(3));
        m.0.borrow_mut().rx_packet = None;
        dio0.level = false;
        assert_eq!(r.receive_with_pin(&mut buf, 50, &mut dio0).unwrap(), None);
    }
}
