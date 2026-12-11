'use strict';

/**
 * Shared CRC routines used by chip drivers and connections.
 *
 * All functions take an iterable of byte values (Buffer, Uint8Array or array)
 * and return the CRC as a number.
 *
 * - crc8(): CRC-8, MSB first, no reflection, no final XOR. Defaults to the
 *   Sensirion CRC (polynomial 0x31, init 0xFF); init 0x00 is the Si7021 /
 *   HTU21D-F / HTU31D variant.
 * - crc8Smbus(): SMBus PEC / CRC-8-ATM (polynomial 0x07, init 0x00).
 * - crc8Tmc(): the Trinamic UART datagram CRC (polynomial 0x07, init 0x00,
 *   each byte fed LSB first).
 * - crc16Modbus(): CRC-16/MODBUS (reflected polynomial 0xA001, init 0xFFFF).
 *
 * @module periph/connection/crc
 */

/**
 * CRC-8, MSB first, no reflection, no final XOR.
 * @param {Iterable<number>} data - Bytes to check.
 * @param {number} [polynomial=0x31] - Generator polynomial without the x^8 term.
 * @param {number} [init=0xFF] - Initial value (0xFF is the Sensirion CRC).
 * @returns {number} The CRC (crc8([0xBE, 0xEF]) === 0x92).
 */
function crc8(data, polynomial = 0x31, init = 0xFF) {
    let crc = init;
    for (const byte of data) {
        crc ^= byte;
        for (let i = 0; i < 8; i++) crc = (crc & 0x80) ? ((crc << 1) ^ polynomial) & 0xFF : (crc << 1) & 0xFF;
    }
    return crc;
}

/**
 * SMBus PEC: CRC-8 with polynomial 0x07 (x^8 + x^2 + x + 1), init 0x00.
 * @param {Iterable<number>} data - Bytes to check.
 * @returns {number} The PEC byte.
 */
function crc8Smbus(data) {
    return crc8(data, 0x07, 0x00);
}

/**
 * Trinamic UART CRC-8: polynomial 0x07, init 0x00, each byte fed LSB first.
 * @param {Iterable<number>} data - Datagram bytes without the CRC.
 * @returns {number} The CRC byte.
 */
function crc8Tmc(data) {
    let crc = 0;
    for (let byte of data) {
        for (let i = 0; i < 8; i++) {
            if (((crc >> 7) ^ (byte & 1)) !== 0) crc = ((crc << 1) ^ 0x07) & 0xFF;
            else crc = (crc << 1) & 0xFF;
            byte >>= 1;
        }
    }
    return crc;
}

/**
 * CRC-16/MODBUS: reflected polynomial 0xA001, init 0xFFFF, no final XOR.
 * @param {Iterable<number>} data - Bytes to check.
 * @returns {number} The 16-bit CRC (transmitted low byte first).
 */
function crc16Modbus(data) {
    let crc = 0xFFFF;
    for (const byte of data) {
        crc ^= byte;
        for (let i = 0; i < 8; i++) crc = (crc & 1) ? (crc >>> 1) ^ 0xA001 : crc >>> 1;
    }
    return crc;
}

module.exports = { crc8, crc8Smbus, crc8Tmc, crc16Modbus };
