#include "Vcnl4040.h"
#include <math.h>

// Out-of-class definitions for ODR-used static constexpr members; required
// before C++17 (AVR Arduino builds as C++11), redundant but valid after.
constexpr uint8_t Vcnl4040Minimal::I2C_ADDRESS;
constexpr uint16_t Vcnl4040Minimal::DEVICE_ID;
constexpr uint8_t Vcnl4040Minimal::SOURCE_PS_AWAY;
constexpr uint8_t Vcnl4040Minimal::SOURCE_PS_CLOSE;
constexpr uint8_t Vcnl4040Minimal::SOURCE_ALS_HIGH;
constexpr uint8_t Vcnl4040Minimal::SOURCE_ALS_LOW;
constexpr uint8_t Vcnl4040Minimal::FLAG_PROTECTION;
constexpr int Vcnl4040Minimal::ERR_NONE;
constexpr int Vcnl4040Minimal::ERR_BUS;
constexpr int Vcnl4040Minimal::ERR_ID;
constexpr int Vcnl4040Minimal::ERR_ARG;
constexpr int Vcnl4040Minimal::ERR_MODE;
constexpr uint8_t Vcnl4040Minimal::REG_ALS_CONF;
constexpr uint8_t Vcnl4040Minimal::REG_ALS_THDH;
constexpr uint8_t Vcnl4040Minimal::REG_ALS_THDL;
constexpr uint8_t Vcnl4040Minimal::REG_PS_CONF12;
constexpr uint8_t Vcnl4040Minimal::REG_PS_CONF3_MS;
constexpr uint8_t Vcnl4040Minimal::REG_PS_CANC;
constexpr uint8_t Vcnl4040Minimal::REG_PS_THDL;
constexpr uint8_t Vcnl4040Minimal::REG_PS_THDH;
constexpr uint8_t Vcnl4040Minimal::REG_PS_DATA;
constexpr uint8_t Vcnl4040Minimal::REG_ALS_DATA;
constexpr uint8_t Vcnl4040Minimal::REG_WHITE_DATA;
constexpr uint8_t Vcnl4040Minimal::REG_INT_FLAG;
constexpr uint8_t Vcnl4040Minimal::REG_ID;
constexpr uint16_t Vcnl4040Minimal::DEFAULT_ALS_CONF;
constexpr uint16_t Vcnl4040Minimal::DEFAULT_PS_CONF12;
constexpr uint16_t Vcnl4040Minimal::DEFAULT_PS_CONF3_MS;
constexpr unsigned Vcnl4040Minimal::INIT_WAIT_MS;

constexpr uint16_t Vcnl4040Full::ALS_IT_MASK;
constexpr uint16_t Vcnl4040Full::ALS_PERS_MASK;
constexpr uint16_t Vcnl4040Full::ALS_INT_EN;
constexpr uint16_t Vcnl4040Full::ALS_SD;
constexpr uint16_t Vcnl4040Full::PS_DUTY_MASK;
constexpr uint16_t Vcnl4040Full::PS_PERS_MASK;
constexpr uint16_t Vcnl4040Full::PS_IT_MASK;
constexpr uint16_t Vcnl4040Full::PS_SD;
constexpr uint16_t Vcnl4040Full::PS_HD;
constexpr uint16_t Vcnl4040Full::PS_INT_CLOSE;
constexpr uint16_t Vcnl4040Full::PS_INT_AWAY;
constexpr uint16_t Vcnl4040Full::PS_MPS_MASK;
constexpr uint16_t Vcnl4040Full::PS_SMART_PERS;
constexpr uint16_t Vcnl4040Full::PS_AF;
constexpr uint16_t Vcnl4040Full::PS_TRIG;
constexpr uint16_t Vcnl4040Full::PS_SC_EN;
constexpr uint16_t Vcnl4040Full::WHITE_EN;
constexpr uint16_t Vcnl4040Full::PS_MS;
constexpr uint16_t Vcnl4040Full::LED_I_MASK;
constexpr unsigned Vcnl4040Full::TRIGGER_WAIT_MS;

unsigned Vcnl4040Minimal::waitPercent = 100;
Vcnl4040Full* Vcnl4040Full::_activeInstance = nullptr;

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
static const uint16_t VCNL4040_ALS_IT_MS[4] = { 80, 160, 320, 640 };
static const uint8_t VCNL4040_ALS_PERS[4] = { 1, 2, 4, 8 };
static const uint16_t VCNL4040_PS_DUTY[4] = { 40, 80, 160, 320 };
static const float VCNL4040_PS_IT[8] = { 1.0f, 1.5f, 2.0f, 2.5f, 3.0f, 3.5f, 4.0f, 8.0f };
static const uint8_t VCNL4040_PS_MPS[4] = { 1, 2, 4, 8 };
static const uint8_t VCNL4040_LED_MA[8] = { 50, 75, 100, 120, 140, 160, 180, 200 };

// Vcnl4040Minimal

void Vcnl4040Minimal::_delayMs(unsigned ms) { periph_delay_ms(ms); }

void Vcnl4040Minimal::_wait(unsigned ms) {
    unsigned scaled = (unsigned)((unsigned long)ms * waitPercent / 100);
    if (scaled) _delayMs(scaled);
}

bool Vcnl4040Minimal::_readWord(uint8_t cmd, uint16_t& value) {
    uint8_t buf[2] = { 0, 0 };
    _connection.read(cmd, buf, 2);
    if (!_connection.ok()) return _fail(ERR_BUS);
    value = (uint16_t)(buf[0] | (buf[1] << 8));
    return true;
}

bool Vcnl4040Minimal::_writeWord(uint8_t cmd, uint16_t value) {
    uint8_t buf[2] = { (uint8_t)(value & 0xFF), (uint8_t)(value >> 8) };
    _connection.write(cmd, buf, 2);
    return _connection.ok() ? true : _fail(ERR_BUS);
}

float Vcnl4040Minimal::alsSensitivity(uint16_t milliseconds) {
    switch (milliseconds) {
        case 80: return 0.1f;
        case 160: return 0.05f;
        case 320: return 0.025f;
        case 640: return 0.0125f;
        default: return NAN;
    }
}

bool Vcnl4040Minimal::init() {
    _error = ERR_NONE;
    _alsItMs = 80;
    _psBits = 16;
    uint16_t id = 0;
    if (!_readWord(REG_ID, id)) return false;
    if (id != DEVICE_ID) return _fail(ERR_ID);
    if (!_writeWord(REG_ALS_CONF, DEFAULT_ALS_CONF)) return false;
    if (!_writeWord(REG_PS_CONF12, DEFAULT_PS_CONF12)) return false;
    if (!_writeWord(REG_PS_CONF3_MS, DEFAULT_PS_CONF3_MS)) return false;
    _wait(INIT_WAIT_MS);
    return true;
}

uint16_t Vcnl4040Minimal::readProximity() {
    uint16_t value = 0;
    return _readWord(REG_PS_DATA, value) ? value : 0;
}

float Vcnl4040Minimal::readLux() {
    uint16_t value = 0;
    if (!_readWord(REG_ALS_DATA, value)) return NAN;
    return (float)value * alsSensitivity(_alsItMs);
}

// Vcnl4040Full

bool Vcnl4040Full::_update(uint8_t cmd, uint16_t mask, uint16_t value) {
    uint16_t word = 0;
    if (!_readWord(cmd, word)) return false;
    return _writeWord(cmd, (uint16_t)((word & ~mask) | (value & mask)));
}

uint16_t Vcnl4040Full::readAls() {
    uint16_t value = 0;
    return _readWord(REG_ALS_DATA, value) ? value : 0;
}

uint16_t Vcnl4040Full::readWhite() {
    uint16_t value = 0;
    return _readWord(REG_WHITE_DATA, value) ? value : 0;
}

bool Vcnl4040Full::setAlsIntegrationTime(uint16_t milliseconds) {
    for (uint8_t code = 0; code < 4; code++) {
        if (VCNL4040_ALS_IT_MS[code] == milliseconds) {
            if (!_update(REG_ALS_CONF, ALS_IT_MASK, (uint16_t)(code << 6))) return false;
            _alsItMs = milliseconds;
            return true;
        }
    }
    return _fail(ERR_ARG);
}

uint16_t Vcnl4040Full::getAlsIntegrationTime() {
    uint16_t word = 0;
    if (!_readWord(REG_ALS_CONF, word)) return 0;
    _alsItMs = VCNL4040_ALS_IT_MS[(word & ALS_IT_MASK) >> 6];
    return _alsItMs;
}

bool Vcnl4040Full::setAlsPersistence(uint8_t count) {
    for (uint8_t code = 0; code < 4; code++)
        if (VCNL4040_ALS_PERS[code] == count) return _update(REG_ALS_CONF, ALS_PERS_MASK, (uint16_t)(code << 2));
    return _fail(ERR_ARG);
}

bool Vcnl4040Full::alsEnable() { return _setBit(REG_ALS_CONF, ALS_SD, false); }

bool Vcnl4040Full::alsDisable() { return _setBit(REG_ALS_CONF, ALS_SD, true); }

bool Vcnl4040Full::setAlsThresholds(uint16_t low, uint16_t high) {
    return _writeWord(REG_ALS_THDL, low) && _writeWord(REG_ALS_THDH, high);
}

bool Vcnl4040Full::getAlsThresholds(uint16_t& low, uint16_t& high) {
    return _readWord(REG_ALS_THDL, low) && _readWord(REG_ALS_THDH, high);
}

bool Vcnl4040Full::psEnable() { return _setBit(REG_PS_CONF12, PS_SD, false); }

bool Vcnl4040Full::psDisable() { return _setBit(REG_PS_CONF12, PS_SD, true); }

bool Vcnl4040Full::setPsResolution(uint8_t bits) {
    if (bits != 12 && bits != 16) return _fail(ERR_ARG);
    if (!_setBit(REG_PS_CONF12, PS_HD, bits == 16)) return false;
    _psBits = bits;
    return true;
}

bool Vcnl4040Full::setPsDuty(uint16_t ratio) {
    for (uint8_t code = 0; code < 4; code++)
        if (VCNL4040_PS_DUTY[code] == ratio) return _update(REG_PS_CONF12, PS_DUTY_MASK, (uint16_t)(code << 6));
    return _fail(ERR_ARG);
}

bool Vcnl4040Full::setPsIntegrationTime(float t) {
    for (uint8_t code = 0; code < 8; code++)
        if (VCNL4040_PS_IT[code] == t) return _update(REG_PS_CONF12, PS_IT_MASK, (uint16_t)(code << 1));
    return _fail(ERR_ARG);
}

bool Vcnl4040Full::setPsPersistence(uint8_t count) {
    if (count < 1 || count > 4) return _fail(ERR_ARG);
    return _update(REG_PS_CONF12, PS_PERS_MASK, (uint16_t)((count - 1) << 4));
}

bool Vcnl4040Full::setPsMultiPulse(uint8_t count) {
    for (uint8_t code = 0; code < 4; code++)
        if (VCNL4040_PS_MPS[code] == count) return _update(REG_PS_CONF3_MS, PS_MPS_MASK, (uint16_t)(code << 5));
    return _fail(ERR_ARG);
}

bool Vcnl4040Full::setLedCurrent(uint8_t milliamperes) {
    for (uint8_t code = 0; code < 8; code++)
        if (VCNL4040_LED_MA[code] == milliamperes) return _update(REG_PS_CONF3_MS, LED_I_MASK, (uint16_t)(code << 8));
    return _fail(ERR_ARG);
}

bool Vcnl4040Full::setPsThresholds(uint16_t low, uint16_t high) {
    uint16_t limit = _psBits == 12 ? 4095 : 65535;
    if (low > limit || high > limit) return _fail(ERR_ARG);
    return _writeWord(REG_PS_THDL, low) && _writeWord(REG_PS_THDH, high);
}

bool Vcnl4040Full::getPsThresholds(uint16_t& low, uint16_t& high) {
    return _readWord(REG_PS_THDL, low) && _readWord(REG_PS_THDH, high);
}

bool Vcnl4040Full::setPsCancellation(uint16_t level) { return _writeWord(REG_PS_CANC, level); }

bool Vcnl4040Full::setPsSunlightCancel(bool on) { return _setBit(REG_PS_CONF3_MS, PS_SC_EN, on); }

bool Vcnl4040Full::setWhiteChannel(bool on) { return _setBit(REG_PS_CONF3_MS, WHITE_EN, !on); }

bool Vcnl4040Full::setPsSmartPersistence(bool on) { return _setBit(REG_PS_CONF3_MS, PS_SMART_PERS, on); }

bool Vcnl4040Full::setPsActiveForce(bool on) { return _setBit(REG_PS_CONF3_MS, PS_AF, on); }

uint16_t Vcnl4040Full::triggerPs() {
    if (!_setBit(REG_PS_CONF3_MS, PS_TRIG, true)) return 0;
    _wait(TRIGGER_WAIT_MS);
    return readProximity();
}

bool Vcnl4040Full::setPsLogicOutput(bool on) {
    if (!_setBit(REG_PS_CONF3_MS, PS_MS, on)) return false;
    _logicOutput = on;
    return true;
}

uint16_t Vcnl4040Full::deviceId() {
    uint16_t value = 0;
    return _readWord(REG_ID, value) ? value : 0;
}

uint8_t Vcnl4040Full::status() {
    uint16_t value = 0;
    return _readWord(REG_INT_FLAG, value) ? (uint8_t)(value >> 8) : 0;
}

bool Vcnl4040Full::_setSources(uint8_t source, bool on) {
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

bool Vcnl4040Full::enableInterrupt(uint8_t source) { return _setSources(source, true); }

bool Vcnl4040Full::disableInterrupt(uint8_t source) { return _setSources(source, false); }

void Vcnl4040Full::onInterrupt(void (*callback)(uint8_t), InputPin* intPin) {
    _callback = callback;
    InputPin* pin = intPin ? intPin : _connection.intPin();
    _intPinUsed = pin;
    if (!pin) return;
    _activeInstance = this;
    pin->onEdge(&Vcnl4040Full::_edgeTrampoline, InputPin::kFalling);
}

void Vcnl4040Full::offInterrupt() {
    if (_intPinUsed) {
        _intPinUsed->offEdge(&Vcnl4040Full::_edgeTrampoline);
        _intPinUsed = nullptr;
    }
    _callback = nullptr;
}

void Vcnl4040Full::_edgeTrampoline() {
    if (_activeInstance) _activeInstance->_handleEdge();
}

void Vcnl4040Full::_handleEdge() {
    uint8_t flags = pollInterrupt();
    if (flags && _callback) _callback(flags);
}

void Vcnl4040Full::service() {
    if (!_callback) return;
    uint8_t flags = pollInterrupt();
    if (flags) _callback(flags);
}
