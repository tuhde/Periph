#pragma once
#include "Lps22hb.h"

// The LPS33HW is register- and wire-compatible with the LPS22HB (same WHO_AM_I,
// register map, scaling and FIFO), so its classes are thin subclasses of the
// LPS22HB ones. Compile Lps22hb.cpp for either chip.

/** @brief LPS33HW water-resistant MEMS absolute pressure sensor — minimal interface.
 *
 *  Calibrated pressure (Pa) and temperature (°C) with no configuration beyond the
 *  connection. I²C address is 0x5C (SA0=GND) or 0x5D (SA0=VDD). Behaves exactly as
 *  LPS22HBMinimal.
 *
 *  @param connection Configured I²C or SPI connection pointing at the device.
 */
class LPS33HWMinimal : public LPS22HBMinimal {
public:
    using LPS22HBMinimal::LPS22HBMinimal;
};

/** @brief LPS33HW full interface — extends LPS22HBFull (configuration, one-shot,
 *  FIFO, interrupt, AUTOZERO/AUTORIFP, reset, and reboot).
 */
class LPS33HWFull : public LPS22HBFull {
public:
    using LPS22HBFull::LPS22HBFull;
};
