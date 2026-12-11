#pragma once
#include <stdint.h>
#include <stddef.h>

/** @file Crc.h
 *  @brief Shared CRC routines used by chip drivers and connections.
 *
 *  - periphCrc8(): CRC-8, MSB first, no reflection, no final XOR. Polynomial
 *    0x31 with init 0xFF is the Sensirion CRC; init 0x00 is the Si7021 /
 *    HTU21D-F / HTU31D variant.
 *  - periphCrc8Smbus(): SMBus PEC / CRC-8-ATM (polynomial 0x07, init 0x00).
 *  - periphCrc8Tmc(): the Trinamic UART datagram CRC (polynomial 0x07, init
 *    0x00, each byte fed LSB first).
 *  - periphCrc16Modbus(): CRC-16/MODBUS (reflected polynomial 0xA001, init 0xFFFF).
 */

/** @brief CRC-8, MSB first, no reflection, no final XOR.
 *  @param data       Bytes to check.
 *  @param len        Number of bytes.
 *  @param polynomial Generator polynomial without the x^8 term.
 *  @param init       Initial value (or the running CRC when chaining).
 *  @return The CRC ({0xBE, 0xEF} with 0x31 / 0xFF gives 0x92). */
inline uint8_t periphCrc8(const uint8_t* data, size_t len, uint8_t polynomial, uint8_t init) {
    uint8_t crc = init;
    for (size_t i = 0; i < len; i++) {
        crc ^= data[i];
        for (uint8_t b = 0; b < 8; b++)
            crc = (crc & 0x80) ? (uint8_t)((crc << 1) ^ polynomial) : (uint8_t)(crc << 1);
    }
    return crc;
}

/** @brief SMBus PEC: CRC-8 with polynomial 0x07, init 0x00 (or a running CRC).
 *  @param data Bytes to check.
 *  @param len  Number of bytes.
 *  @param crc  Running CRC when chaining several segments (default 0).
 *  @return The PEC byte. */
inline uint8_t periphCrc8Smbus(const uint8_t* data, size_t len, uint8_t crc = 0) {
    return periphCrc8(data, len, 0x07, crc);
}

/** @brief Trinamic UART CRC-8: polynomial 0x07, init 0x00, each byte fed LSB first.
 *  @param data Datagram bytes without the CRC.
 *  @param len  Number of bytes.
 *  @return The CRC byte. */
inline uint8_t periphCrc8Tmc(const uint8_t* data, size_t len) {
    uint8_t crc = 0;
    for (size_t i = 0; i < len; i++) {
        uint8_t byte = data[i];
        for (uint8_t b = 0; b < 8; b++) {
            if (((crc >> 7) ^ (byte & 1)) != 0) crc = (uint8_t)((crc << 1) ^ 0x07);
            else crc = (uint8_t)(crc << 1);
            byte >>= 1;
        }
    }
    return crc;
}

/** @brief CRC-16/MODBUS: reflected polynomial 0xA001, init 0xFFFF, no final XOR.
 *  @param data Bytes to check.
 *  @param len  Number of bytes.
 *  @return The 16-bit CRC (transmitted low byte first). */
inline uint16_t periphCrc16Modbus(const uint8_t* data, size_t len) {
    uint16_t crc = 0xFFFF;
    for (size_t i = 0; i < len; i++) {
        crc ^= data[i];
        for (uint8_t b = 0; b < 8; b++)
            crc = (crc & 1) ? (uint16_t)((crc >> 1) ^ 0xA001) : (uint16_t)(crc >> 1);
    }
    return crc;
}
