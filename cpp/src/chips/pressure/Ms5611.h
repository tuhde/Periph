#pragma once
#include "Ms5607.h"

// The MS5611 shares the command set, PROM layout and CRC-4 of the MS5607; only the compensation
// constants differ, so its classes are thin subclasses of the MS5607 ones. Compile Ms5607.cpp for
// either chip.

/** @brief MS5611 barometric pressure sensor (TE Connectivity) — minimal interface.
 *
 * init() resets the chip, reads the eight PROM words and verifies the CRC-4. Each read() converts the
 * temperature (D2) and then the pressure (D1) at oversampling ratio 4096 and applies the first- and
 * second-order compensation. Pressure is in pascals.
 *
 * @param connection Connection (I²C) pointing at the device (address 0x77, or 0x76 with CSB high).
 *        The constructor does no bus access.
 */
class MS5611Minimal : public MS5607Minimal {
public:
    explicit MS5611Minimal(Connection& connection) : MS5607Minimal(connection, MS5611_PARAMS) {}
};

/** @brief MS5611 full interface — single values, raw codes, oversampling, non-blocking conversion, PROM access, altitude.
 *
 * Extends MS5607Full with the MS5611 compensation constants.
 */
class MS5611Full : public MS5607Full {
public:
    explicit MS5611Full(Connection& connection) : MS5607Full(connection, MS5611_PARAMS) {}
};
