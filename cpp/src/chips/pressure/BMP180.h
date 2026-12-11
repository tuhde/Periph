#pragma once
#include "BMP085.h"

// The BMP180 is the function-compatible successor of the BMP085 (same registers, chip ID,
// calibration layout and compensation), so its classes are thin subclasses of the BMP085 ones.
// Compile BMP085.cpp for either chip.

/** @brief BMP180 piezo-resistive pressure + temperature sensor — minimal interface.
 *
 *  Provides calibrated temperature (°C) and pressure (Pa) with no configuration
 *  beyond the connection. The BMP180 has a fixed I²C address (0x77) and no
 *  programmable address pin. Behaves exactly as BMP085Minimal.
 *
 *  Default OSS = 0 (Ultra Low Power, 4.5 ms conversion).
 *
 *  @param connection RegisterConnection (I²C or SMBus) pointing at the device.
 */
class BMP180Minimal : public BMP085Minimal {
public:
    using BMP085Minimal::BMP085Minimal;
};

/** @brief BMP180 full interface — extends BMP085Full (OSS control and altitude helpers).
 *
 *  @param connection RegisterConnection (I²C or SMBus) pointing at the device.
 *  @param oss       Oversampling mode 0–3 (default 0 = ULP).
 */
class BMP180Full : public BMP085Full {
public:
    using BMP085Full::BMP085Full;
};
