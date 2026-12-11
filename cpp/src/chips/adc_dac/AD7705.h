#pragma once
#include "AD7706.h"

// The AD7705 is the 2-channel version of the AD7706 (same register map, access protocol and
// calibration); it reuses the AD7706 driver with two channels (AIN1+/AIN1−, AIN2+/AIN2−).

/** @brief AD7705 minimal driver — Channel 1 voltage read with sensible defaults. */
class AD7705Minimal : public AD7706Minimal {
public:
    AD7705Minimal(Connection& connection, float vref, uint32_t mclk_hz, OutputPin* reset_pin = nullptr)
        : AD7706Minimal(connection, vref, mclk_hz, reset_pin, 2) {}
};

/** @brief AD7705 full driver — adds per-channel configuration, calibration, and power control. */
class AD7705Full : public AD7706Full {
public:
    AD7705Full(Connection& connection, float vref, uint32_t mclk_hz, OutputPin* reset_pin = nullptr)
        : AD7706Full(connection, vref, mclk_hz, reset_pin, 2) {}
};
