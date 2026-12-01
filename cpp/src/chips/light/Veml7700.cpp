#include "Veml7700.h"
#include <math.h>

// Out-of-class definitions for ODR-used static constexpr members; required
// before C++17 (AVR Arduino builds as C++11), redundant but valid after.
constexpr uint8_t Veml7700Minimal::I2C_ADDRESS;
constexpr uint8_t Veml7700Minimal::DEVICE_ID;
constexpr int Veml7700Minimal::ERR_NONE;
constexpr int Veml7700Minimal::ERR_BUS;
constexpr int Veml7700Minimal::ERR_ID;
constexpr int Veml7700Minimal::ERR_ARG;
constexpr uint8_t Veml7700Minimal::REG_ALS_CONF_0;
constexpr uint8_t Veml7700Minimal::REG_ALS_WH;
constexpr uint8_t Veml7700Minimal::REG_ALS_WL;
constexpr uint8_t Veml7700Minimal::REG_POWER_SAVING;
constexpr uint8_t Veml7700Minimal::REG_ALS;
constexpr uint8_t Veml7700Minimal::REG_WHITE;
constexpr uint8_t Veml7700Minimal::REG_ALS_INT;
constexpr uint8_t Veml7700Minimal::REG_ID;

constexpr uint16_t Veml7700Full::FLAG_LOW;
constexpr uint16_t Veml7700Full::FLAG_HIGH;
constexpr uint16_t Veml7700Full::AUTO_LOW;
constexpr uint16_t Veml7700Full::AUTO_HIGH;
constexpr uint8_t Veml7700Full::GAIN_SHIFT;
constexpr uint16_t Veml7700Full::GAIN_MASK;
constexpr uint8_t Veml7700Full::IT_SHIFT;
constexpr uint16_t Veml7700Full::IT_MASK;
constexpr uint8_t Veml7700Full::PERS_SHIFT;
constexpr uint16_t Veml7700Full::PERS_MASK;
constexpr uint16_t Veml7700Full::INT_EN;
constexpr uint16_t Veml7700Full::SD;

unsigned Veml7700Minimal::waitPercent = 100;

#ifdef __linux__
#include <unistd.h>
static void periph_delay_ms(unsigned ms) { usleep(ms * 1000); }
#elif defined(__ZEPHYR__)
#include <zephyr/kernel.h>
static void periph_delay_ms(unsigned ms) { k_sleep(K_MSEC(ms)); }
#elif defined(ESP_PLATFORM)
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
static void periph_delay_ms(unsigned ms) { vTaskDelay(pdMS_TO_TICKS(ms) ? pdMS_TO_TICKS(ms) : 1); }
#elif __has_include(<stm32f4xx_hal.h>)
#include <stm32f4xx_hal.h>
static void periph_delay_ms(unsigned ms) { HAL_Delay(ms); }
#elif __has_include(<pico/time.h>)
#include <pico/time.h>
static void periph_delay_ms(unsigned ms) { sleep_ms(ms); }
#else
#include <Arduino.h>
static void periph_delay_ms(unsigned ms) { delay(ms); }
#endif

// Gain -> ALS_GAIN code.
static const float VEML7700_GAINS[4] = { 1.0f, 2.0f, 0.125f, 0.25f };
// Integration time (ms) and ALS_IT code.
static const uint16_t VEML7700_IT_MS[6] = { 25, 50, 100, 200, 400, 800 };
static const uint8_t VEML7700_IT_CODE[6] = { 0x0C, 0x08, 0x00, 0x01, 0x02, 0x03 };
static const uint8_t VEML7700_PERSISTENCE[4] = { 1, 2, 4, 8 };

// Auto-range ladder, least to most sensitive.
struct Veml7700Step { float gain; uint16_t itMs; };
static const Veml7700Step VEML7700_LADDER[9] = {
    { 0.125f, 25 }, { 0.25f, 25 }, { 1.0f, 25 }, { 2.0f, 25 }, { 2.0f, 50 },
    { 2.0f, 100 }, { 2.0f, 200 }, { 2.0f, 400 }, { 2.0f, 800 },
};

static int veml7700GainCode(float gain) {
    for (int i = 0; i < 4; i++) if (VEML7700_GAINS[i] == gain) return i;
    return -1;
}

static int veml7700ItIndex(uint16_t ms) {
    for (int i = 0; i < 6; i++) if (VEML7700_IT_MS[i] == ms) return i;
    return -1;
}

// Veml7700Minimal

void Veml7700Minimal::_delayMs(unsigned ms) { periph_delay_ms(ms); }

void Veml7700Minimal::_wait(unsigned ms) {
    unsigned scaled = (unsigned)((unsigned long)ms * waitPercent / 100);
    if (scaled) _delayMs(scaled);
}

bool Veml7700Minimal::_readWord(uint8_t cmd, uint16_t& value) {
    uint8_t buf[2] = { 0, 0 };
    _connection.read(cmd, buf, 2);
    if (!_connection.ok()) return _fail(ERR_BUS);
    value = (uint16_t)(buf[0] | (buf[1] << 8));
    return true;
}

bool Veml7700Minimal::_writeWord(uint8_t cmd, uint16_t value) {
    const uint8_t buf[2] = { (uint8_t)(value & 0xFF), (uint8_t)(value >> 8) };
    _connection.write(cmd, buf, 2);
    if (!_connection.ok()) return _fail(ERR_BUS);
    return true;
}

bool Veml7700Minimal::init() {
    _error = ERR_NONE;
    uint16_t id;
    if (!_readWord(REG_ID, id)) return false;
    if ((id & 0xFF) != DEVICE_ID) return _fail(ERR_ID);
    _gain = 1.0f;
    _itMs = 100;
    _conf = 0x0000;
    if (!_writeWord(REG_ALS_CONF_0, _conf)) return false;
    if (!_writeWord(REG_POWER_SAVING, 0x0000)) return false;
    _wait(2 * _integrationWaitMs(_itMs));
    return true;
}

float Veml7700Minimal::readLux() {
    uint16_t raw;
    if (!_readWord(REG_ALS, raw)) return NAN;
    return raw * resolutionFor(_gain, _itMs);
}

// Veml7700Full

bool Veml7700Full::_updateConf(uint16_t mask, uint16_t value) {
    _conf = (uint16_t)((_conf & ~mask) | (value & mask));
    return _writeWord(REG_ALS_CONF_0, _conf);
}

bool Veml7700Full::_apply(float gain, uint16_t itMs) {
    const int g = veml7700GainCode(gain);
    const int t = veml7700ItIndex(itMs);
    if (g < 0 || t < 0) return _fail(ERR_ARG);
    if (!_updateConf(GAIN_MASK | IT_MASK,
                     (uint16_t)((g << GAIN_SHIFT) | (VEML7700_IT_CODE[t] << IT_SHIFT)))) return false;
    _gain = gain;
    _itMs = itMs;
    _wait(2 * _integrationWaitMs(itMs));
    return true;
}

int32_t Veml7700Full::readRaw() {
    uint16_t v;
    return _readWord(REG_ALS, v) ? (int32_t)v : -1;
}

int32_t Veml7700Full::readWhite() {
    uint16_t v;
    return _readWord(REG_WHITE, v) ? (int32_t)v : -1;
}

bool Veml7700Full::setGain(float gain) { return _apply(gain, _itMs); }

bool Veml7700Full::setIntegrationTime(uint16_t ms) { return _apply(_gain, ms); }

bool Veml7700Full::setPersistence(uint8_t count) {
    for (uint8_t i = 0; i < 4; i++) {
        if (VEML7700_PERSISTENCE[i] == count) return _updateConf(PERS_MASK, (uint16_t)(i << PERS_SHIFT));
    }
    return _fail(ERR_ARG);
}

bool Veml7700Full::setThresholds(uint16_t low, uint16_t high) {
    return _writeWord(REG_ALS_WL, low) && _writeWord(REG_ALS_WH, high);
}

bool Veml7700Full::getThresholds(uint16_t& low, uint16_t& high) {
    return _readWord(REG_ALS_WL, low) && _readWord(REG_ALS_WH, high);
}

bool Veml7700Full::enableThresholdFlags(bool enable) { return _updateConf(INT_EN, enable ? INT_EN : 0); }

int32_t Veml7700Full::readInterruptFlags() {
    uint16_t v;
    return _readWord(REG_ALS_INT, v) ? (int32_t)(v & (FLAG_LOW | FLAG_HIGH)) : -1;
}

bool Veml7700Full::setPowerSaving(uint8_t mode, bool enable) {
    if (mode < 1 || mode > 4) return _fail(ERR_ARG);
    return _writeWord(REG_POWER_SAVING, (uint16_t)(((mode - 1) << 1) | (enable ? 1 : 0)));
}

bool Veml7700Full::shutdown() { return _updateConf(SD, SD); }

bool Veml7700Full::wake() {
    if (!_updateConf(SD, 0)) return false;
    _wait(_integrationWaitMs(_itMs));
    return true;
}

int32_t Veml7700Full::readId() {
    uint16_t v;
    return _readWord(REG_ID, v) ? (int32_t)v : -1;
}

float Veml7700Full::autoRange() {
    int32_t raw = readRaw();
    if (raw < 0) return NAN;
    for (int i = 0; i < 9; i++) {
        const float sensitivity = _gain * _itMs;
        const Veml7700Step* step = nullptr;
        if (raw < AUTO_LOW) {
            for (int k = 0; k < 9 && !step; k++)
                if (VEML7700_LADDER[k].gain * VEML7700_LADDER[k].itMs > sensitivity) step = &VEML7700_LADDER[k];
        } else if (raw > AUTO_HIGH) {
            for (int k = 8; k >= 0 && !step; k--)
                if (VEML7700_LADDER[k].gain * VEML7700_LADDER[k].itMs < sensitivity) step = &VEML7700_LADDER[k];
        }
        if (!step) break;
        if (!_apply(step->gain, step->itMs)) return NAN;
        raw = readRaw();
        if (raw < 0) return NAN;
    }
    return raw * resolution();
}
