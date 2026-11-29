#include "Vcnl4200.h"
#include <math.h>

// Out-of-class definitions for ODR-used static constexpr members; required
// before C++17 (AVR Arduino builds as C++11), redundant but valid after.
constexpr uint8_t Vcnl4200Minimal::I2C_ADDRESS;
constexpr uint16_t Vcnl4200Minimal::DEVICE_ID;
constexpr uint16_t Vcnl4200Minimal::DEVICE_ID_MASK;
constexpr uint8_t Vcnl4200Minimal::SOURCE_PS_AWAY;
constexpr uint8_t Vcnl4200Minimal::SOURCE_PS_CLOSE;
constexpr uint8_t Vcnl4200Minimal::SOURCE_ALS_HIGH;
constexpr uint8_t Vcnl4200Minimal::SOURCE_ALS_LOW;
constexpr uint8_t Vcnl4200Minimal::FLAG_SUNLIGHT_PROTECT;
constexpr uint8_t Vcnl4200Minimal::FLAG_PS_SATURATED;
constexpr int Vcnl4200Minimal::ERR_NONE;
constexpr int Vcnl4200Minimal::ERR_BUS;
constexpr int Vcnl4200Minimal::ERR_ID;
constexpr int Vcnl4200Minimal::ERR_ARG;
constexpr int Vcnl4200Minimal::ERR_MODE;
constexpr uint8_t Vcnl4200Minimal::REG_ALS_CONF;
constexpr uint8_t Vcnl4200Minimal::REG_ALS_THDH;
constexpr uint8_t Vcnl4200Minimal::REG_ALS_THDL;
constexpr uint8_t Vcnl4200Minimal::REG_PS_CONF12;
constexpr uint8_t Vcnl4200Minimal::REG_PS_CONF3_MS;
constexpr uint8_t Vcnl4200Minimal::REG_PS_CANC;
constexpr uint8_t Vcnl4200Minimal::REG_PS_THDL;
constexpr uint8_t Vcnl4200Minimal::REG_PS_THDH;
constexpr uint8_t Vcnl4200Minimal::REG_PS_DATA;
constexpr uint8_t Vcnl4200Minimal::REG_ALS_DATA;
constexpr uint8_t Vcnl4200Minimal::REG_WHITE_DATA;
constexpr uint8_t Vcnl4200Minimal::REG_INT_FLAG;
constexpr uint8_t Vcnl4200Minimal::REG_ID;
constexpr uint16_t Vcnl4200Minimal::DEFAULT_ALS_CONF;
constexpr uint16_t Vcnl4200Minimal::DEFAULT_PS_CONF12;
constexpr uint16_t Vcnl4200Minimal::DEFAULT_PS_CONF3_MS;
constexpr unsigned Vcnl4200Minimal::INIT_WAIT_MS;

constexpr uint16_t Vcnl4200Full::ALS_IT_MASK;
constexpr uint16_t Vcnl4200Full::ALS_INT_SWITCH;
constexpr uint16_t Vcnl4200Full::ALS_PERS_MASK;
constexpr uint16_t Vcnl4200Full::ALS_INT_EN;
constexpr uint16_t Vcnl4200Full::ALS_SD;
constexpr uint16_t Vcnl4200Full::PS_DUTY_MASK;
constexpr uint16_t Vcnl4200Full::PS_PERS_MASK;
constexpr uint16_t Vcnl4200Full::PS_IT_MASK;
constexpr uint16_t Vcnl4200Full::PS_SD;
constexpr uint16_t Vcnl4200Full::PS_HD;
constexpr uint16_t Vcnl4200Full::PS_INT_CLOSE;
constexpr uint16_t Vcnl4200Full::PS_INT_AWAY;
constexpr uint16_t Vcnl4200Full::PS_MPS_MASK;
constexpr uint16_t Vcnl4200Full::PS_SMART_PERS;
constexpr uint16_t Vcnl4200Full::PS_AF;
constexpr uint16_t Vcnl4200Full::PS_TRIG;
constexpr uint16_t Vcnl4200Full::PS_SC_ADV;
constexpr uint16_t Vcnl4200Full::PS_SC_EN;
constexpr uint16_t Vcnl4200Full::PS_SP;
constexpr uint16_t Vcnl4200Full::PS_SPO;
constexpr uint16_t Vcnl4200Full::PS_MS;
constexpr uint16_t Vcnl4200Full::LED_I_MASK;
constexpr unsigned Vcnl4200Full::TRIGGER_WAIT_MS;

unsigned Vcnl4200Minimal::waitPercent = 100;
Vcnl4200Full* Vcnl4200Full::_activeInstance = nullptr;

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

// Lookup tables: register code -> setting.
static const uint16_t VCNL4200_ALS_IT_MS[4] = { 50, 100, 200, 400 };
static const uint8_t VCNL4200_ALS_PERS[4] = { 1, 2, 4, 8 };
static const uint16_t VCNL4200_PS_DUTY[4] = { 160, 320, 640, 1280 };
static const float VCNL4200_PS_IT[6] = { 1.0f, 1.5f, 2.0f, 4.0f, 8.0f, 9.0f };
static const uint8_t VCNL4200_PS_MPS[4] = { 1, 2, 4, 8 };
static const uint8_t VCNL4200_LED_MA[8] = { 50, 75, 100, 120, 140, 160, 180, 200 };

// Vcnl4200Minimal

void Vcnl4200Minimal::_delayMs(unsigned ms) { periph_delay_ms(ms); }

void Vcnl4200Minimal::_wait(unsigned ms) {
    unsigned scaled = (unsigned)((unsigned long)ms * waitPercent / 100);
    if (scaled) _delayMs(scaled);
}

bool Vcnl4200Minimal::_readWord(uint8_t cmd, uint16_t& value) {
    uint8_t buf[2] = { 0, 0 };
    _connection.read(cmd, buf, 2);
    if (!_connection.ok()) return _fail(ERR_BUS);
    value = (uint16_t)(buf[0] | (buf[1] << 8));
    return true;
}

bool Vcnl4200Minimal::_writeWord(uint8_t cmd, uint16_t value) {
    uint8_t buf[2] = { (uint8_t)(value & 0xFF), (uint8_t)(value >> 8) };
    _connection.write(cmd, buf, 2);
    return _connection.ok() ? true : _fail(ERR_BUS);
}

float Vcnl4200Minimal::alsSensitivity(uint16_t milliseconds) {
    switch (milliseconds) {
        case 50: return 0.024f;
        case 100: return 0.012f;
        case 200: return 0.006f;
        case 400: return 0.003f;
        default: return NAN;
    }
}

float Vcnl4200Minimal::alsMaxRange(uint16_t milliseconds) {
    switch (milliseconds) {
        case 50: return 1573.0f;
        case 100: return 786.0f;
        case 200: return 393.0f;
        case 400: return 197.0f;
        default: return NAN;
    }
}

bool Vcnl4200Minimal::init() {
    _error = ERR_NONE;
    _alsItMs = 50;
    _psBits = 16;
    uint16_t id = 0;
    if (!_readWord(REG_ID, id)) return false;
    if ((id & DEVICE_ID_MASK) != DEVICE_ID) return _fail(ERR_ID);
    if (!_writeWord(REG_ALS_CONF, DEFAULT_ALS_CONF)) return false;
    if (!_writeWord(REG_PS_CONF12, DEFAULT_PS_CONF12)) return false;
    if (!_writeWord(REG_PS_CONF3_MS, DEFAULT_PS_CONF3_MS)) return false;
    _wait(INIT_WAIT_MS);
    return true;
}

uint16_t Vcnl4200Minimal::readProximity() {
    uint16_t value = 0;
    return _readWord(REG_PS_DATA, value) ? value : 0;
}

float Vcnl4200Minimal::readLux() {
    uint16_t value = 0;
    if (!_readWord(REG_ALS_DATA, value)) return NAN;
    return (float)value * alsSensitivity(_alsItMs);
}

// Vcnl4200Full

bool Vcnl4200Full::_update(uint8_t cmd, uint16_t mask, uint16_t value) {
    uint16_t word = 0;
    if (!_readWord(cmd, word)) return false;
    return _writeWord(cmd, (uint16_t)((word & ~mask) | (value & mask)));
}

uint16_t Vcnl4200Full::readAls() {
    uint16_t value = 0;
    return _readWord(REG_ALS_DATA, value) ? value : 0;
}

uint16_t Vcnl4200Full::readWhite() {
    uint16_t value = 0;
    return _readWord(REG_WHITE_DATA, value) ? value : 0;
}

bool Vcnl4200Full::setAlsIntegrationTime(uint16_t milliseconds) {
    for (uint8_t code = 0; code < 4; code++) {
        if (VCNL4200_ALS_IT_MS[code] == milliseconds) {
            if (!_update(REG_ALS_CONF, ALS_IT_MASK, (uint16_t)(code << 6))) return false;
            _alsItMs = milliseconds;
            return true;
        }
    }
    return _fail(ERR_ARG);
}

uint16_t Vcnl4200Full::getAlsIntegrationTime() {
    uint16_t word = 0;
    if (!_readWord(REG_ALS_CONF, word)) return 0;
    _alsItMs = VCNL4200_ALS_IT_MS[(word & ALS_IT_MASK) >> 6];
    return _alsItMs;
}

bool Vcnl4200Full::setAlsPersistence(uint8_t count) {
    for (uint8_t code = 0; code < 4; code++)
        if (VCNL4200_ALS_PERS[code] == count) return _update(REG_ALS_CONF, ALS_PERS_MASK, (uint16_t)(code << 2));
    return _fail(ERR_ARG);
}

bool Vcnl4200Full::setAlsInterruptChannel(bool white) { return _setBit(REG_ALS_CONF, ALS_INT_SWITCH, white); }

bool Vcnl4200Full::alsEnable() { return _setBit(REG_ALS_CONF, ALS_SD, false); }

bool Vcnl4200Full::alsDisable() { return _setBit(REG_ALS_CONF, ALS_SD, true); }

bool Vcnl4200Full::setAlsThresholds(uint16_t low, uint16_t high) {
    return _writeWord(REG_ALS_THDL, low) && _writeWord(REG_ALS_THDH, high);
}

bool Vcnl4200Full::getAlsThresholds(uint16_t& low, uint16_t& high) {
    return _readWord(REG_ALS_THDL, low) && _readWord(REG_ALS_THDH, high);
}

bool Vcnl4200Full::psEnable() { return _setBit(REG_PS_CONF12, PS_SD, false); }

bool Vcnl4200Full::psDisable() { return _setBit(REG_PS_CONF12, PS_SD, true); }

bool Vcnl4200Full::setPsResolution(uint8_t bits) {
    if (bits != 12 && bits != 16) return _fail(ERR_ARG);
    if (!_setBit(REG_PS_CONF12, PS_HD, bits == 16)) return false;
    _psBits = bits;
    return true;
}

bool Vcnl4200Full::setPsDuty(uint16_t ratio) {
    for (uint8_t code = 0; code < 4; code++)
        if (VCNL4200_PS_DUTY[code] == ratio) return _update(REG_PS_CONF12, PS_DUTY_MASK, (uint16_t)(code << 6));
    return _fail(ERR_ARG);
}

bool Vcnl4200Full::setPsIntegrationTime(float t) {
    for (uint8_t code = 0; code < 6; code++)
        if (VCNL4200_PS_IT[code] == t) return _update(REG_PS_CONF12, PS_IT_MASK, (uint16_t)(code << 1));
    return _fail(ERR_ARG);
}

bool Vcnl4200Full::setPsPersistence(uint8_t count) {
    if (count < 1 || count > 4) return _fail(ERR_ARG);
    return _update(REG_PS_CONF12, PS_PERS_MASK, (uint16_t)((count - 1) << 4));
}

bool Vcnl4200Full::setPsMultiPulse(uint8_t count) {
    for (uint8_t code = 0; code < 4; code++)
        if (VCNL4200_PS_MPS[code] == count) return _update(REG_PS_CONF3_MS, PS_MPS_MASK, (uint16_t)(code << 5));
    return _fail(ERR_ARG);
}

bool Vcnl4200Full::setLedCurrent(uint8_t milliamperes) {
    for (uint8_t code = 0; code < 8; code++)
        if (VCNL4200_LED_MA[code] == milliamperes) return _update(REG_PS_CONF3_MS, LED_I_MASK, (uint16_t)(code << 8));
    return _fail(ERR_ARG);
}

bool Vcnl4200Full::setPsThresholds(uint16_t low, uint16_t high) {
    uint16_t limit = _psBits == 12 ? 4095 : 65535;
    if (low > limit || high > limit) return _fail(ERR_ARG);
    return _writeWord(REG_PS_THDL, low) && _writeWord(REG_PS_THDH, high);
}

bool Vcnl4200Full::getPsThresholds(uint16_t& low, uint16_t& high) {
    return _readWord(REG_PS_THDL, low) && _readWord(REG_PS_THDH, high);
}

bool Vcnl4200Full::setPsCancellation(uint16_t level) { return _writeWord(REG_PS_CANC, level); }

bool Vcnl4200Full::setPsSunlight(bool cancel, bool doubleImmunity, bool capability1_5x, bool outputFF) {
    uint16_t bits = (uint16_t)((cancel ? PS_SC_EN : 0) | (doubleImmunity ? PS_SC_ADV : 0) |
                               (capability1_5x ? PS_SP : 0) | (outputFF ? PS_SPO : 0));
    return _update(REG_PS_CONF3_MS, (uint16_t)(PS_SC_EN | PS_SC_ADV | PS_SP | PS_SPO), bits);
}

bool Vcnl4200Full::setPsSmartPersistence(bool on) { return _setBit(REG_PS_CONF3_MS, PS_SMART_PERS, on); }

bool Vcnl4200Full::setPsActiveForce(bool on) { return _setBit(REG_PS_CONF3_MS, PS_AF, on); }

uint16_t Vcnl4200Full::triggerPs() {
    if (!_setBit(REG_PS_CONF3_MS, PS_TRIG, true)) return 0;
    _wait(TRIGGER_WAIT_MS);
    return readProximity();
}

bool Vcnl4200Full::setPsLogicOutput(bool on) {
    if (!_setBit(REG_PS_CONF3_MS, PS_MS, on)) return false;
    _logicOutput = on;
    return true;
}

uint16_t Vcnl4200Full::deviceId() {
    uint16_t value = 0;
    return _readWord(REG_ID, value) ? value : 0;
}

uint8_t Vcnl4200Full::status() {
    uint16_t value = 0;
    return _readWord(REG_INT_FLAG, value) ? (uint8_t)(value >> 8) : 0;
}

bool Vcnl4200Full::_setSources(uint8_t source, bool on) {
    const uint8_t als = SOURCE_ALS_HIGH | SOURCE_ALS_LOW;
    const uint8_t ps = SOURCE_PS_AWAY | SOURCE_PS_CLOSE;
    if (source == 0 || (source & (uint8_t)~(als | ps))) return _fail(ERR_ARG);
    if (on && (source & als) && _logicOutput) return _fail(ERR_MODE);
    if ((source & als) && !_setBit(REG_ALS_CONF, ALS_INT_EN, on)) return false;
    uint16_t bits = 0;
    if (source & SOURCE_PS_CLOSE) bits |= PS_INT_CLOSE;
    if (source & SOURCE_PS_AWAY) bits |= PS_INT_AWAY;
    if (bits && !_update(REG_PS_CONF12, bits, on ? bits : 0)) return false;
    return true;
}

bool Vcnl4200Full::enableInterrupt(uint8_t source) { return _setSources(source, true); }

bool Vcnl4200Full::disableInterrupt(uint8_t source) { return _setSources(source, false); }

void Vcnl4200Full::onInterrupt(void (*callback)(uint8_t), InputPin* intPin) {
    _callback = callback;
    InputPin* pin = intPin ? intPin : _connection.intPin();
    _intPinUsed = pin;
    if (!pin) return;
    _activeInstance = this;
    pin->onEdge(&Vcnl4200Full::_edgeTrampoline, InputPin::kFalling);
}

void Vcnl4200Full::offInterrupt() {
    if (_intPinUsed) {
        _intPinUsed->offEdge(&Vcnl4200Full::_edgeTrampoline);
        _intPinUsed = nullptr;
    }
    _callback = nullptr;
}

void Vcnl4200Full::_edgeTrampoline() {
    if (_activeInstance) _activeInstance->_handleEdge();
}

void Vcnl4200Full::_handleEdge() {
    uint8_t flags = pollInterrupt();
    if (flags && _callback) _callback(flags);
}

void Vcnl4200Full::service() {
    if (!_callback) return;
    uint8_t flags = pollInterrupt();
    if (flags) _callback(flags);
}
