#pragma once
#include <stdint.h>
#include <stddef.h>
#include "Vcnl4200.h"

/** @brief VCNL4040 proximity sensor with ambient light sensor (Vishay) — minimal interface.
 *
 * Combines a proximity sensor (12- or 16-bit output, internal 940 nm IRED at
 * 50–200 mA), a 16-bit ambient-light sensor (0.0125–0.1 lx/count) and a
 * white channel. Fixed I²C address 0x60; every command code selects a 16-bit
 * register transferred low byte first.
 *
 * init() checks the ID (0x0186), powers on the ALS (80 ms, 0.1 lx/count) and
 * the PS (16 bit, duty 1/160, 1T, 50 mA, white channel off) and waits for the
 * first ALS result. Errors are reported through lastError().
 *
 * The VCNL4040 shares its register protocol with the VCNL4200 and reuses that driver
 * (Vcnl4200.h) with its own register addresses, value tables and defaults.
 */
class Vcnl4040Minimal : public Vcnl4200Minimal {
public:
    static constexpr uint8_t I2C_ADDRESS = 0x60;   ///< Fixed 7-bit I²C address.
    static constexpr uint16_t DEVICE_ID = 0x0186;  ///< Expected ID register value.
    static constexpr uint8_t FLAG_PROTECTION = 0x40;  ///< PS entered protection mode.

    /** @brief Construct the driver; no bus access until init(). @param connection RegisterConnection at 0x60. */
    explicit Vcnl4040Minimal(RegisterConnection& connection) : Vcnl4200Minimal(connection, CHIP) {}

    /**
     * @brief ALS resolution of an integration time.
     * @param milliseconds 80, 160, 320 or 640.
     * @return lx per count (0.1, 0.05, 0.025, 0.0125); NAN for an invalid time.
     */
    static float alsSensitivity(uint16_t milliseconds);

    /**
     * @brief Maximum ALS detection range of an integration time.
     * @param milliseconds 80, 160, 320 or 640.
     * @return 65535 × the sensitivity in lx (6553.5 … 819.2); NAN for an invalid time.
     */
    static float alsMaxRange(uint16_t milliseconds) { return 65535.0f * alsSensitivity(milliseconds); }

protected:
    friend class Vcnl4040Full;
    static const Chip CHIP;
};

/**
 * @brief VCNL4040 full interface — extends Minimal with the raw ALS and white
 * channels, ALS and PS configuration, thresholds, cancellation, active-force
 * and logic-output modes, power control and interrupts.
 *
 * Fields sharing a word (0x03, 0x04) are changed by read-modify-write.
 * Methods returning bool report false with lastError() ERR_ARG, ERR_BUS or ERR_MODE.
 */
class Vcnl4040Full : public Vcnl4x00Full {
public:
    static constexpr uint8_t I2C_ADDRESS = Vcnl4040Minimal::I2C_ADDRESS;          ///< Fixed 7-bit I²C address.
    static constexpr uint16_t DEVICE_ID = Vcnl4040Minimal::DEVICE_ID;             ///< Expected ID register value.
    static constexpr uint8_t FLAG_PROTECTION = Vcnl4040Minimal::FLAG_PROTECTION;  ///< PS entered protection mode.

    /** @brief Construct the driver; call init() before use. @param connection RegisterConnection at 0x60. */
    explicit Vcnl4040Full(RegisterConnection& connection) : Vcnl4x00Full(connection, Vcnl4040Minimal::CHIP) {}

    /** @brief See Vcnl4040Minimal::alsSensitivity(). */
    static float alsSensitivity(uint16_t milliseconds) { return Vcnl4040Minimal::alsSensitivity(milliseconds); }

    /** @brief See Vcnl4040Minimal::alsMaxRange(). */
    static float alsMaxRange(uint16_t milliseconds) { return Vcnl4040Minimal::alsMaxRange(milliseconds); }

    /** @brief Enable or disable sunlight cancellation (PS_SC_EN). @param on true enables. @return true on success. */
    bool setPsSunlightCancel(bool on) { return _setBit(REG_PS_CONF3_MS, PS_SC_EN, on); }

    /** @brief Enable or disable the white channel (WHITE_EN, active low). @param on true enables. @return true on success. */
    bool setWhiteChannel(bool on) { return _setBit(REG_PS_CONF3_MS, WHITE_EN, !on); }

protected:
    static constexpr uint16_t WHITE_EN = 0x8000;
};
