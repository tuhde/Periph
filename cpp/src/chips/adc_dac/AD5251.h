#pragma once
#include "AD5252.h"

// The AD5251 is the 64-position version of the AD5252 (same instruction set, quick
// commands and EEMEM); it reuses the AD5252 driver with 64 positions.

/** @brief AD5251 dual 64-position I²C digital potentiometer with EEMEM (Analog Devices) — minimal interface.
 *
 *  Two independent 3-terminal potentiometers (A, W, B) usable as voltage
 *  dividers or 2-terminal rheostats. The chip has no register map: the
 *  instruction byte works as a one-byte register pointer (RDAC1 = 0x01 for
 *  channel 0, RDAC3 = 0x03 for channel 1), so the driver uses a
 *  RegisterConnection with a 1-byte register width. The I²C address is
 *  0x2C–0x2F (AD1, AD0 pins). Wipers power up from EEMEM (midscale 32 until
 *  a value is stored).
 *
 *  Resistances follow `R_WB = D/64 · RAB + RW`. The constructor makes no
 *  bus access.
 *
 *  @param connection RegisterConnection (I²C or SMBus) pointing at the device (0x2C–0x2F).
 *  @param rAb        End-to-end resistance RAB in Ω (default 50 kΩ part).
 *  @param rWiper     Wiper resistance RW in Ω (typical 75 Ω).
 */
class AD5251Minimal : public AD5252Minimal {
public:
    explicit AD5251Minimal(RegisterConnection& connection, float rAb = 50000.0f, float rWiper = 75.0f)
        : AD5252Minimal(connection, rAb, rWiper, 64) {}
};

/** @brief AD5251 full interface — extends Minimal with ratio and W–A helpers,
 *  quick commands (±1 step, ±6 dB), EEMEM store/restore/reset, user EEMEM and
 *  the factory RAB tolerance.
 *
 *  EEMEM writes (store, writeEemem, reset) take ≈ 26 ms during which the chip
 *  does not acknowledge; they poll with the NOP quick command (timeout 100 ms).
 *
 *  @param connection RegisterConnection (I²C or SMBus) pointing at the device (0x2C–0x2F).
 *  @param rAb        End-to-end resistance RAB in Ω.
 *  @param rWiper     Wiper resistance RW in Ω.
 */
class AD5251Full : public AD5252Full {
public:
    explicit AD5251Full(RegisterConnection& connection, float rAb = 50000.0f, float rWiper = 75.0f)
        : AD5252Full(connection, rAb, rWiper, 64) {}
};
