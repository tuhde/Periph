#include "Vcnl4040.h"
#include <math.h>

// Out-of-class definitions for ODR-used static constexpr members; required
// before C++17 (AVR Arduino builds as C++11), redundant but valid after.
constexpr uint8_t Vcnl4040Minimal::I2C_ADDRESS;
constexpr uint16_t Vcnl4040Minimal::DEVICE_ID;
constexpr uint8_t Vcnl4040Minimal::FLAG_PROTECTION;
constexpr uint8_t Vcnl4040Full::I2C_ADDRESS;
constexpr uint16_t Vcnl4040Full::DEVICE_ID;
constexpr uint8_t Vcnl4040Full::FLAG_PROTECTION;
constexpr uint16_t Vcnl4040Full::WHITE_EN;

// Lookup tables: register code -> setting.
static const uint16_t VCNL4040_ALS_IT_MS[4] = { 80, 160, 320, 640 };
static const uint16_t VCNL4040_PS_DUTY[4] = { 40, 80, 160, 320 };
static const float VCNL4040_PS_IT[8] = { 1.0f, 1.5f, 2.0f, 2.5f, 3.0f, 3.5f, 4.0f, 8.0f };

const Vcnl4040Minimal::Chip Vcnl4040Minimal::CHIP = {
    0x0B, 0x0C,                  // INT_FLAG, ID
    DEVICE_ID, 0xFFFF,
    0x0000, 0x0880, 0x8000,      // ALS 80 ms on; PS duty 1/160, 1T, on, 16 bit; white off, 50 mA
    VCNL4040_ALS_IT_MS, VCNL4040_PS_DUTY, VCNL4040_PS_IT, 8,
    0x4000,                      // PS_MS
    100,                         // first ALS result after power-on (80 ms + margin)
    20,                          // active-force cycle; no datasheet bound, 20 ms covers 8T x 8 pulses
    &Vcnl4040Minimal::alsSensitivity,
};

float Vcnl4040Minimal::alsSensitivity(uint16_t milliseconds) {
    switch (milliseconds) {
        case 80: return 0.1f;
        case 160: return 0.05f;
        case 320: return 0.025f;
        case 640: return 0.0125f;
        default: return NAN;
    }
}
