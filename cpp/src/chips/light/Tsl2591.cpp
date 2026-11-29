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
constexpr uint8_t Tsl2591Minimal::SOURCE_ALS;
constexpr uint8_t Tsl2591Minimal::SOURCE_NO_PERSIST;
constexpr uint16_t Tsl2591Minimal::AUTO_GAIN_MIN_COUNT;
constexpr uint16_t Tsl2591Minimal::AUTO_GAIN_MAX_COUNT;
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
constexpr uint8_t Tsl2591Minimal::ENABLE_AIEN;
constexpr uint8_t Tsl2591Minimal::ENABLE_SAI;
constexpr uint8_t Tsl2591Minimal::ENABLE_NPIEN;
constexpr uint8_t Tsl2591Minimal::STATUS_AVALID;
constexpr unsigned Tsl2591Minimal::POLL_MS;

constexpr uint8_t Tsl2591Full::CMD_FORCE_INT;
constexpr uint8_t Tsl2591Full::CMD_CLEAR_ALS;
constexpr uint8_t Tsl2591Full::CMD_CLEAR_BOTH;
constexpr uint8_t Tsl2591Full::CMD_CLEAR_NP;
constexpr uint8_t Tsl2591Full::REG_AILTL;
constexpr uint8_t Tsl2591Full::REG_NPAILTL;
constexpr uint8_t Tsl2591Full::REG_PERSIST;
constexpr uint8_t Tsl2591Full::CONFIG_SRESET;

unsigned Tsl2591Minimal::waitPercent = 100;
Tsl2591Full* Tsl2591Full::_activeInstance = nullptr;

// Nominal gain factors of the ams formula, indexed by AGAIN (gain >> 4).
static const float TSL2591_GAIN_FACTOR[4] = { 1.0f, 25.0f, 428.0f, 9876.0f };
// Glass attenuation × device factor of the ams DN40 formula.
static const float TSL2591_LUX_DF = 408.0f;
// PERSIST.APERS code -> consecutive out-of-range cycles.
static const uint8_t TSL2591_PERSIST_CYCLES[16] = { 0, 1, 2, 3, 5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55, 60 };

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

// Tsl2591Full

bool Tsl2591Full::_writeConfig() {
    if (!_writeByte(REG_CONFIG, (uint8_t)(_gain | _atime))) return false;
    if (_enable & ENABLE_AEN) {
        // Restart the integration so AVALID only reports data taken with the new setting.
        if (!_writeByte(REG_ENABLE, (uint8_t)(_enable & ~ENABLE_AEN))) return false;
        if (!_writeEnable()) return false;
    }
    _error = ERR_NONE;
    return true;
}

bool Tsl2591Full::_command(uint8_t cmd) {
    Connection& raw = _connection;
    raw.write(&cmd, 1);
    if (!raw.ok()) return _fail(ERR_BUS);
    _error = ERR_NONE;
    return true;
}

bool Tsl2591Full::readRaw(uint16_t& ch0, uint16_t& ch1) {
    if (!_readChannels(ch0, ch1)) return false;
    _error = ERR_NONE;
    return true;
}

bool Tsl2591Full::setGain(uint8_t gain) {
    if ((gain & 0x0F) != 0 || gain > GAIN_MAX) return _fail(ERR_ARG);
    _gain = gain;
    return _writeConfig();
}

bool Tsl2591Full::setIntegrationTime(uint8_t atime) {
    if (atime > ATIME_600MS) return _fail(ERR_ARG);
    _atime = atime;
    return _writeConfig();
}

int Tsl2591Full::autoGain(uint16_t minCount, uint16_t maxCount) {
    int index = _gain >> 4;
    for (int step = 0; step < 8; step++) {
        uint16_t ch0, ch1;
        if (!_readChannels(ch0, ch1)) return -1;
        uint16_t limit = saturationCount(_atime);
        if ((ch0 > maxCount || ch0 >= limit || ch1 >= limit) && index > 0) index--;
        else if (ch0 < minCount && index < 3) index++;
        else break;
        if (!setGain((uint8_t)(index << 4))) return -1;
    }
    _error = ERR_NONE;
    return _gain;
}

bool Tsl2591Full::enable() {
    _enable |= ENABLE_PON | ENABLE_AEN;
    return _writeEnable();
}

bool Tsl2591Full::disable() {
    _enable &= (uint8_t)~(ENABLE_PON | ENABLE_AEN);
    return _writeEnable();
}

bool Tsl2591Full::dataValid() {
    uint8_t status = 0;
    if (!_readByte(REG_STATUS, status)) return false;
    return (status & STATUS_AVALID) != 0;
}

bool Tsl2591Full::setThresholds(uint16_t low, uint16_t high, bool noPersist) {
    uint8_t buf[4] = { (uint8_t)(low & 0xFF), (uint8_t)(low >> 8), (uint8_t)(high & 0xFF), (uint8_t)(high >> 8) };
    _connection.write(CMD | (noPersist ? REG_NPAILTL : REG_AILTL), buf, 4);
    if (!_connection.ok()) return _fail(ERR_BUS);
    _error = ERR_NONE;
    return true;
}

bool Tsl2591Full::setPersistence(uint8_t cycles) {
    if (cycles > 60) return _fail(ERR_ARG);
    uint8_t best = 0;
    for (uint8_t code = 0; code < 16; code++) {
        int d = (int)TSL2591_PERSIST_CYCLES[code] - cycles;
        int bestD = (int)TSL2591_PERSIST_CYCLES[best] - cycles;
        if ((d < 0 ? -d : d) < (bestD < 0 ? -bestD : bestD)) best = code;
    }
    return _writeByte(REG_PERSIST, best);
}

bool Tsl2591Full::setSleepAfterInterrupt(bool enabled) {
    if (enabled) _enable |= ENABLE_SAI;
    else _enable &= (uint8_t)~ENABLE_SAI;
    return _writeEnable();
}

bool Tsl2591Full::forceInterrupt() { return _command(CMD_FORCE_INT); }

bool Tsl2591Full::clearInterrupt(bool noPersist, bool both) {
    return _command(both ? CMD_CLEAR_BOTH : noPersist ? CMD_CLEAR_NP : CMD_CLEAR_ALS);
}

Tsl2591Full::Status Tsl2591Full::status() {
    Status st = { false, false, false };
    uint8_t value = 0;
    if (!_readByte(REG_STATUS, value)) return st;
    st.avalid = (value & STATUS_AVALID) != 0;
    st.aint = (value & SOURCE_ALS) != 0;
    st.npintr = (value & SOURCE_NO_PERSIST) != 0;
    _error = ERR_NONE;
    return st;
}

int Tsl2591Full::deviceId() {
    uint8_t id = 0;
    if (!_readByte(REG_ID, id)) return -1;
    _error = ERR_NONE;
    return id;
}

bool Tsl2591Full::reset() {
    uint8_t value = CONFIG_SRESET;
    _connection.write(CMD | REG_CONFIG, &value, 1);  // the chip may not acknowledge the reset
    _wait(10);
    return _applyDefaults();
}

bool Tsl2591Full::enableInterrupt(uint8_t source) {
    if (source & SOURCE_ALS) _enable |= ENABLE_AIEN;
    if (source & SOURCE_NO_PERSIST) _enable |= ENABLE_NPIEN;
    return _writeEnable();
}

bool Tsl2591Full::disableInterrupt(uint8_t source) {
    if (source & SOURCE_ALS) _enable &= (uint8_t)~ENABLE_AIEN;
    if (source & SOURCE_NO_PERSIST) _enable &= (uint8_t)~ENABLE_NPIEN;
    return _writeEnable();
}

uint8_t Tsl2591Full::pollInterrupt() {
    uint8_t value = 0;
    if (!_readByte(REG_STATUS, value)) return 0;
    uint8_t sources = value & (SOURCE_ALS | SOURCE_NO_PERSIST);
    if (sources == (SOURCE_ALS | SOURCE_NO_PERSIST)) clearInterrupt(false, true);
    else if (sources == SOURCE_NO_PERSIST) clearInterrupt(true, false);
    else if (sources == SOURCE_ALS) clearInterrupt(false, false);
    return sources;
}

void Tsl2591Full::onInterrupt(void (*callback)(uint8_t), InputPin* intPin) {
    _callback = callback;
    InputPin* pin = intPin ? intPin : _connection.intPin();
    _intPinUsed = pin;
    if (!pin) return;
    _activeInstance = this;
    pin->onEdge(&Tsl2591Full::_edgeTrampoline, InputPin::kFalling);
}

void Tsl2591Full::offInterrupt() {
    if (_intPinUsed) {
        _intPinUsed->offEdge(&Tsl2591Full::_edgeTrampoline);
        _intPinUsed = nullptr;
    }
    _callback = nullptr;
}

void Tsl2591Full::_edgeTrampoline() {
    if (_activeInstance) _activeInstance->_handleEdge();
}

void Tsl2591Full::_handleEdge() {
    uint8_t sources = pollInterrupt();
    if (sources && _callback) _callback(sources);
}

void Tsl2591Full::service() {
    if (!_callback) return;
    uint8_t sources = pollInterrupt();
    if (sources) _callback(sources);
}
