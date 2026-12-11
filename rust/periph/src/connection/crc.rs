//! Shared CRC routines used by chip drivers and connections.
//!
//! - [`crc8`]: CRC-8, MSB first, no reflection, no final XOR. Polynomial 0x31
//!   with init 0xFF is the Sensirion CRC; init 0x00 is the Si7021 / HTU21D-F /
//!   HTU31D variant.
//! - [`crc8_smbus`]: SMBus PEC / CRC-8-ATM (polynomial 0x07, init 0x00).
//! - [`crc8_tmc`]: the Trinamic UART datagram CRC (polynomial 0x07, init 0x00,
//!   each byte fed LSB first).
//! - [`crc16_modbus`]: CRC-16/MODBUS (reflected polynomial 0xA001, init 0xFFFF).

/// Feed one byte into an MSB-first CRC-8 with the given polynomial.
pub fn crc8_update(mut crc: u8, byte: u8, polynomial: u8) -> u8 {
    crc ^= byte;
    for _ in 0..8 {
        crc = if crc & 0x80 != 0 { (crc << 1) ^ polynomial } else { crc << 1 };
    }
    crc
}

/// CRC-8, MSB first, no reflection, no final XOR (`crc8(&[0xBE, 0xEF], 0x31, 0xFF) == 0x92`).
pub fn crc8(data: &[u8], polynomial: u8, init: u8) -> u8 {
    data.iter().fold(init, |crc, &b| crc8_update(crc, b, polynomial))
}

/// SMBus PEC: CRC-8 with polynomial 0x07 (`x⁸ + x² + x + 1`), init 0x00.
pub fn crc8_smbus(data: &[u8]) -> u8 {
    crc8(data, 0x07, 0x00)
}

/// Trinamic UART CRC-8: polynomial 0x07, init 0x00, each byte fed LSB first.
pub fn crc8_tmc(data: &[u8]) -> u8 {
    let mut crc = 0u8;
    for &b in data {
        let mut byte = b;
        for _ in 0..8 {
            if ((crc >> 7) ^ (byte & 1)) != 0 {
                crc = (crc << 1) ^ 0x07;
            } else {
                crc <<= 1;
            }
            byte >>= 1;
        }
    }
    crc
}

/// CRC-16/MODBUS: reflected polynomial 0xA001, init 0xFFFF, no final XOR
/// (transmitted low byte first).
pub fn crc16_modbus(data: &[u8]) -> u16 {
    let mut crc = 0xFFFFu16;
    for &b in data {
        crc ^= b as u16;
        for _ in 0..8 {
            crc = if crc & 1 != 0 { (crc >> 1) ^ 0xA001 } else { crc >> 1 };
        }
    }
    crc
}

