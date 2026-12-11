#pragma once
#include "HDC1008.h"

// The HDC1080 shares the HDC1008 register map and measurement sequence; it reuses the
// HDC1008 driver and adds the manufacturer and device ID registers.

/** @brief HDC1080 humidity and temperature sensor (Texas Instruments) — minimal interface.
 *
 * Each read() triggers one sequence measurement (pointer 0x00, temperature then humidity),
 * polls the NACKed read header until the chip ACKs (timeout 50 ms) and converts both words.
 * init() writes the configuration 0x1000 (14-bit, sequence mode, heater off).
 *
 * @param connection Connection (I²C) pointing at the device (0x40). The constructor does
 *        no bus access.
 */
class HDC1080Minimal : public HDC1008Minimal {
public:
    HDC1080Minimal(Connection& connection) : HDC1008Minimal(connection) {}
};

/** @brief HDC1080 full interface — single values, resolution, heater, battery, serial ID, manufacturer/device ID.
 *
 * Extends HDC10xxFull, the full interface shared with the HDC1008.
 *
 * @param connection Connection (I²C) pointing at the device (0x40);
 */
class HDC1080Full : public HDC10xxFull {
public:
    HDC1080Full(Connection& connection) : HDC10xxFull(connection) {}

    /** @brief Read the manufacturer ID register 0xFE (0x5449 = Texas Instruments). */
    uint16_t manufacturer_id() { return _read_word(0xFE); }

    /** @brief Read the device ID register 0xFF (0x1050 for the HDC1080). */
    uint16_t device_id() { return _read_word(0xFF); }

private:
    uint16_t _read_word(uint8_t reg) {
        uint8_t d[2] = {0};
        _connection.write(&reg, 1);
        _connection.read(d, 2);
        return (uint16_t)((d[0] << 8) | d[1]);
    }
};
