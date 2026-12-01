#include "Veml6075.h"
#include <math.h>

// Out-of-class definitions for ODR-used static constexpr members; required
// before C++17 (AVR Arduino builds as C++11), redundant but valid after.
constexpr uint8_t Veml6075Minimal::I2C_ADDRESS;
constexpr uint16_t Veml6075Minimal::DEVICE_ID;
constexpr int Veml6075Minimal::ERR_NONE;
constexpr int Veml6075Minimal::ERR_BUS;
constexpr int Veml6075Minimal::ERR_ID;
constexpr int Veml6075Minimal::ERR_ARG;
constexpr int Veml6075Minimal::ERR_STATE;
constexpr uint8_t Veml6075Minimal::REG_UV_CONF;
constexpr uint8_t Veml6075Minimal::REG_UVA_DATA;
constexpr uint8_t Veml6075Minimal::REG_UVB_DATA;
constexpr uint8_t Veml6075Minimal::REG_UVCOMP1_DATA;
constexpr uint8_t Veml6075Minimal::REG_UVCOMP2_DATA;
constexpr uint8_t Veml6075Minimal::REG_ID;
constexpr uint16_t Veml6075Minimal::ID_MASK;
constexpr uint16_t Veml6075Minimal::DEFAULT_UV_CONF;

constexpr uint16_t Veml6075Full::UV_IT_MASK;
constexpr uint16_t Veml6075Full::HD;
constexpr uint16_t Veml6075Full::UV_TRIG;
constexpr uint16_t Veml6075Full::UV_AF;
constexpr uint16_t Veml6075Full::SD;
constexpr uint16_t Veml6075Full::CONF_MASK;

unsigned Veml6075Minimal::waitPercent = 100;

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

// UV_IT code -> integration time in ms (codes 5–7 are reserved).
static const uint16_t VEML6075_IT_MS[5] = { 50, 100, 200, 400, 800 };

// Responses of the UV-index coefficients apply at this integration time.
static const float VEML6075_RESPONSE_IT_MS = 100.0f;
// Datasheet responsivity at 50 ms in counts per µW/cm².
static const float VEML6075_UVA_RESPONSIVITY = 0.93f;
static const float VEML6075_UVB_RESPONSIVITY = 2.1f;
static const float VEML6075_RESPONSIVITY_IT_MS = 50.0f;
// 1 µW/cm² = 0.01 W/m².
static const float VEML6075_UW_CM2_TO_W_M2 = 0.01f;

// Veml6075Minimal

void Veml6075Minimal::_delayMs(unsigned ms) { periph_delay_ms(ms); }

void Veml6075Minimal::_wait(unsigned ms) {
    unsigned scaled = (unsigned)((unsigned long)ms * waitPercent / 100);
    if (scaled) _delayMs(scaled);
}

bool Veml6075Minimal::_readWord(uint8_t cmd, uint16_t& value) {
    uint8_t buf[2] = { 0, 0 };
    _connection.read(cmd, buf, 2);
    if (!_connection.ok()) return _fail(ERR_BUS);
    value = (uint16_t)(buf[0] | (buf[1] << 8));
    return true;
}

bool Veml6075Minimal::_writeWord(uint8_t cmd, uint16_t value) {
    uint8_t buf[2] = { (uint8_t)(value & 0xFF), (uint8_t)(value >> 8) };
    _connection.write(cmd, buf, 2);
    return _connection.ok() ? true : _fail(ERR_BUS);
}

bool Veml6075Minimal::_readChannels(Veml6075Channels& out) {
    return _readWord(REG_UVA_DATA, out.uva) && _readWord(REG_UVB_DATA, out.uvb) &&
           _readWord(REG_UVCOMP1_DATA, out.uvcomp1) && _readWord(REG_UVCOMP2_DATA, out.uvcomp2);
}

float Veml6075Minimal::_uvIndex(const Veml6075Channels& ch) const {
    float scale = VEML6075_RESPONSE_IT_MS / (float)_itMs;
    float uvaComp = (float)ch.uva - _a * ch.uvcomp1 - _b * ch.uvcomp2;
    float uvbComp = (float)ch.uvb - _c * ch.uvcomp1 - _d * ch.uvcomp2;
    return (uvaComp * _uvaResponse * scale + uvbComp * _uvbResponse * scale) / 2.0f;
}

bool Veml6075Minimal::init() {
    _error = ERR_NONE;
    _itMs = 100;
    uint16_t id = 0;
    if (!_readWord(REG_ID, id)) return false;
    if ((id & ID_MASK) != DEVICE_ID) return _fail(ERR_ID);
    if (!_writeWord(REG_UV_CONF, DEFAULT_UV_CONF)) return false;
    _wait(_measurementWaitMs(_itMs));
    return true;
}

bool Veml6075Minimal::read(Veml6075Reading& out) {
    Veml6075Channels ch;
    if (!_readChannels(ch)) return false;
    out.uva = ch.uva;
    out.uvb = ch.uvb;
    out.uvIndex = _uvIndex(ch);
    return true;
}

// Veml6075Full

bool Veml6075Full::_updateConf(uint16_t mask, uint16_t value) {
    uint16_t conf = 0;
    if (!_readWord(REG_UV_CONF, conf)) return false;
    conf &= (uint16_t)(CONF_MASK & ~UV_TRIG);
    return _writeWord(REG_UV_CONF, (uint16_t)((conf & ~mask) | (value & mask)));
}

float Veml6075Full::_irradiance(uint16_t counts, float responsivity) const {
    float perUwCm2 = responsivity * (float)_itMs / VEML6075_RESPONSIVITY_IT_MS;
    return (float)counts / perUwCm2 * VEML6075_UW_CM2_TO_W_M2;
}

uint16_t Veml6075Full::readUva() {
    uint16_t value = 0;
    return _readWord(REG_UVA_DATA, value) ? value : 0;
}

uint16_t Veml6075Full::readUvb() {
    uint16_t value = 0;
    return _readWord(REG_UVB_DATA, value) ? value : 0;
}

bool Veml6075Full::readComp(uint16_t& uvcomp1, uint16_t& uvcomp2) {
    return _readWord(REG_UVCOMP1_DATA, uvcomp1) && _readWord(REG_UVCOMP2_DATA, uvcomp2);
}

bool Veml6075Full::readAll(Veml6075Channels& out) {
    return _readChannels(out);
}

float Veml6075Full::readUvIndex() {
    Veml6075Channels ch;
    return _readChannels(ch) ? _uvIndex(ch) : NAN;
}

float Veml6075Full::readUvaIrradiance() {
    uint16_t value = 0;
    return _readWord(REG_UVA_DATA, value) ? _irradiance(value, VEML6075_UVA_RESPONSIVITY) : NAN;
}

float Veml6075Full::readUvbIrradiance() {
    uint16_t value = 0;
    return _readWord(REG_UVB_DATA, value) ? _irradiance(value, VEML6075_UVB_RESPONSIVITY) : NAN;
}

bool Veml6075Full::setIntegrationTime(uint16_t milliseconds) {
    for (uint16_t code = 0; code < 5; code++) {
        if (VEML6075_IT_MS[code] == milliseconds) {
            if (!_updateConf(UV_IT_MASK, (uint16_t)(code << 4))) return false;
            _itMs = milliseconds;
            return true;
        }
    }
    return _fail(ERR_ARG);
}

uint16_t Veml6075Full::getIntegrationTime() {
    uint16_t conf = 0;
    if (!_readWord(REG_UV_CONF, conf)) return 0;
    uint16_t code = (uint16_t)((conf & UV_IT_MASK) >> 4);
    if (code >= 5) { _fail(ERR_STATE); return 0; }
    _itMs = VEML6075_IT_MS[code];
    return _itMs;
}

bool Veml6075Full::setHighDynamic(bool on) { return _updateConf(HD, on ? HD : 0); }

bool Veml6075Full::powerOn() { return _updateConf(SD, 0); }

bool Veml6075Full::shutdown() { return _updateConf(SD, SD); }

bool Veml6075Full::setActiveForce(bool on) { return _updateConf(UV_AF, on ? UV_AF : 0); }

bool Veml6075Full::trigger(Veml6075Channels& out) {
    if (!_updateConf(UV_TRIG, UV_TRIG)) return false;
    _wait(_measurementWaitMs(_itMs));
    return _readChannels(out);
}

void Veml6075Full::setCompensationCoefficients(float a, float b, float c, float d, float uvaResponse, float uvbResponse) {
    _a = a;
    _b = b;
    _c = c;
    _d = d;
    _uvaResponse = uvaResponse;
    _uvbResponse = uvbResponse;
}

uint16_t Veml6075Full::deviceId() {
    uint16_t value = 0;
    return _readWord(REG_ID, value) ? value : 0;
}
