#include "Tsl2591.h"
#include <math.h>

// Out-of-class definitions for ODR-used static constexpr members; required
// before C++17 (AVR Arduino builds as C++11), redundant but valid after.
constexpr uint8_t Tsl2591Minimal::I2C_ADDRESS;
constexpr uint8_t Tsl2591Minimal::DEVICE_ID;
constexpr uint8_t Tsl2591Minimal::GAIN_LOW;
constexpr uint8_t Tsl2591Minimal::GAIN_MEDIUM;
constexpr uint8_t Tsl2591Minimal::GAIN_HIGH;
constexpr uint8_t Tsl2591Minimal::GAIN_MAX;
constexpr uint8_t Tsl2591Minimal::ATIME_100MS;
constexpr uint8_t Tsl2591Minimal::ATIME_200MS;
constexpr uint8_t Tsl2591Minimal::ATIME_300MS;
constexpr uint8_t Tsl2591Minimal::ATIME_400MS;
constexpr uint8_t Tsl2591Minimal::ATIME_500MS;
constexpr uint8_t Tsl2591Minimal::ATIME_600MS;
constexpr int Tsl2591Minimal::ERR_NONE;
constexpr int Tsl2591Minimal::ERR_BUS;
constexpr int Tsl2591Minimal::ERR_ID;
constexpr int Tsl2591Minimal::ERR_SATURATED;
constexpr int Tsl2591Minimal::ERR_ARG;
constexpr int Tsl2591Minimal::ERR_TIMEOUT;
constexpr uint8_t Tsl2591Minimal::CMD;
constexpr uint8_t Tsl2591Minimal::REG_ENABLE;
constexpr uint8_t Tsl2591Minimal::REG_CONFIG;
constexpr uint8_t Tsl2591Minimal::REG_ID;
constexpr uint8_t Tsl2591Minimal::REG_STATUS;
constexpr uint8_t Tsl2591Minimal::REG_C0DATAL;
constexpr uint8_t Tsl2591Minimal::ENABLE_PON;
constexpr uint8_t Tsl2591Minimal::ENABLE_AEN;
constexpr uint8_t Tsl2591Minimal::STATUS_AVALID;
constexpr unsigned Tsl2591Minimal::POLL_MS;

unsigned Tsl2591Minimal::waitPercent = 100;

// Nominal gain factors of the ams formula, indexed by AGAIN (gain >> 4).
static const float TSL2591_GAIN_FACTOR[4] = { 1.0f, 25.0f, 428.0f, 9876.0f };
// Glass attenuation × device factor of the ams DN40 formula.
static const float TSL2591_LUX_DF = 408.0f;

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

// Tsl2591Minimal

void Tsl2591Minimal::_delayMs(unsigned ms) { periph_delay_ms(ms); }

void Tsl2591Minimal::_wait(unsigned ms) {
    unsigned scaled = (unsigned)((unsigned long)ms * waitPercent / 100);
    if (scaled) _delayMs(scaled);
}

bool Tsl2591Minimal::_readByte(uint8_t reg, uint8_t& value) {
    _connection.read(CMD | reg, &value, 1);
    return _connection.ok() ? true : _fail(ERR_BUS);
}

bool Tsl2591Minimal::_writeByte(uint8_t reg, uint8_t value) {
    _connection.write(CMD | reg, &value, 1);
    return _connection.ok() ? true : _fail(ERR_BUS);
}

bool Tsl2591Minimal::_waitValid() {
    unsigned timeoutMs = (unsigned)(_atime + 1) * 110 + 10;
    unsigned steps = timeoutMs / POLL_MS + 1;
    for (unsigned i = 0; i < steps; i++) {
        uint8_t status = 0;
        if (!_readByte(REG_STATUS, status)) return false;
        if (status & STATUS_AVALID) return true;
        _wait(POLL_MS);
    }
    return _fail(ERR_TIMEOUT);
}

bool Tsl2591Minimal::_readChannels(uint16_t& ch0, uint16_t& ch1) {
    if (!_waitValid()) return false;
    uint8_t buf[4] = { 0, 0, 0, 0 };
    _connection.read(CMD | REG_C0DATAL, buf, 4);
    if (!_connection.ok()) return _fail(ERR_BUS);
    ch0 = (uint16_t)(buf[0] | (buf[1] << 8));
    ch1 = (uint16_t)(buf[2] | (buf[3] << 8));
    return true;
}

bool Tsl2591Minimal::_applyDefaults() {
    _gain = GAIN_MEDIUM;
    _atime = ATIME_100MS;
    _enable = ENABLE_PON | ENABLE_AEN;
    if (!_writeByte(REG_CONFIG, (uint8_t)(_gain | _atime))) return false;
    if (!_writeByte(REG_ENABLE, _enable)) return false;
    if (!_waitValid()) return false;
    _error = ERR_NONE;
    return true;
}

float Tsl2591Minimal::calculateLux(uint16_t ch0, uint16_t ch1, uint8_t gain, uint8_t atime) {
    if ((gain & 0x0F) != 0 || gain > GAIN_MAX || atime > ATIME_600MS) return NAN;
    if (ch0 == 0) return 0.0f;
    float c0 = (float)ch0;
    float c1 = (float)ch1;
    float cpl = ((float)(atime + 1) * 100.0f * TSL2591_GAIN_FACTOR[gain >> 4]) / TSL2591_LUX_DF;
    return ((c0 - c1) * (1.0f - c1 / c0)) / cpl;
}

float Tsl2591Minimal::_luxFrom(uint16_t ch0, uint16_t ch1) {
    uint16_t limit = saturationCount(_atime);
    if (ch0 >= limit || ch1 >= limit) {
        _error = ERR_SATURATED;
        return NAN;
    }
    _error = ERR_NONE;
    return calculateLux(ch0, ch1, _gain, _atime);
}

bool Tsl2591Minimal::init() {
    uint8_t id = 0;
    if (!_readByte(REG_ID, id)) return false;
    if (id != DEVICE_ID) return _fail(ERR_ID);
    return _applyDefaults();
}

float Tsl2591Minimal::read() {
    uint16_t ch0, ch1;
    if (!_readChannels(ch0, ch1)) return NAN;
    return _luxFrom(ch0, ch1);
}
