#include "TMP007.h"
#include <math.h>

#ifdef ARDUINO
#include <Arduino.h>
#elif defined(__ZEPHYR__)
#include <zephyr/kernel.h>
static inline void delay(unsigned long ms) { k_sleep(K_MSEC(ms)); }
#elif defined(ESP_PLATFORM)
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
static inline void delay(unsigned long ms) { vTaskDelay(pdMS_TO_TICKS(ms)); }
#elif __has_include(<stm32f4xx_hal.h>)
#include <stm32f4xx_hal.h>
static inline void delay(unsigned long ms) { HAL_Delay(ms); }
#elif __has_include(<pico/time.h>)
#include <pico/time.h>
static inline void delay(unsigned long ms) { sleep_ms(ms); }
#else
#include <unistd.h>
static inline void delay(unsigned long ms) { usleep(ms * 1000UL); }
#endif

namespace {
const uint16_t DEVICE_ID = 0x0078;
const float TEMP_LSB_C = 0.03125f;
const float VOLTAGE_LSB_V = 156.25e-9f;
const float LIMIT_LSB_C = 0.5f;

const uint16_t CONFIG_RST = 0x8000;
const uint16_t CONFIG_MOD = 0x1000;
const uint16_t CONFIG_CR_MASK = 0x0E00;
const uint8_t CONFIG_CR_SHIFT = 9;
const uint16_t CONFIG_TC = 0x0040;
const uint16_t CONFIG_COMP = 0x0020;

const uint16_t STATUS_CRTF = 0x4000;
const uint16_t STATUS_ALRTEN = 0x8000;
const uint16_t SOURCE_MASK = 0x7F00;

const float CONVERSION_TIMES_S[8] = { 0.26f, 0.51f, 1.01f, 2.01f, 4.01f, 1.0f, 4.0f, 4.0f };

struct CoeffInfo { uint8_t reg; float lsb; bool isSigned; uint8_t shift; uint8_t bits; };
const CoeffInfo COEFFS[9] = {
    { 0x0A, 4.5475e-18f, false, 0, 16 },  // S0
    { 0x0B, 3.815e-06f,  true,  0, 16 },  // A1
    { 0x0C, 5.96e-08f,   true,  0, 16 },  // A2
    { 0x0D, 1.5625e-07f, true,  0, 16 },  // B0
    { 0x0E, 6.1035e-10f, true,  0, 16 },  // B1
    { 0x0F, 9.5367e-12f, true,  0, 16 },  // B2
    { 0x10, 4.768e-02f,  true,  4, 12 },  // C2
    { 0x11, 5e-06f,      true,  0, 16 },  // TC0
    { 0x12, 3.125e-02f,  true,  0, 16 },  // TC1
};

int32_t signExtend(uint32_t value, uint8_t bits) {
    uint32_t sign = (uint32_t)1u << (bits - 1);
    return (int32_t)((value ^ sign) - sign);
}

int16_t counts14(uint16_t word) { return (int16_t)((int16_t)word >> 2); }
}  // namespace

// TMP007Minimal

TMP007Minimal::TMP007Minimal(RegisterConnection& connection) : _connection(connection) {}

uint16_t TMP007Minimal::_readWord(uint8_t reg) {
    uint8_t buf[2] = { 0, 0 };
    _connection.read(reg, buf, 2);
    return (uint16_t)((buf[0] << 8) | buf[1]);
}

void TMP007Minimal::_writeWord(uint8_t reg, uint16_t value) {
    uint8_t buf[2] = { (uint8_t)(value >> 8), (uint8_t)(value & 0xFF) };
    _connection.write(reg, buf, 2);
}

bool TMP007Minimal::init() {
    _ready = false;
    return _readWord(REG_DEVICE_ID) == DEVICE_ID;
}

void TMP007Minimal::_waitReady() {
    // After power-up, reset or a CONFIG write the first result appears after
    // one conversion time; STATUS[CRTF] flags it. Give up after 4.5 s.
    if (_ready) return;
    for (int i = 0; i < 450; i++) {
        if (_readWord(REG_STATUS) & STATUS_CRTF) break;
        delay(10);
    }
    _ready = true;
}

float TMP007Minimal::objectTemperature() {
    _waitReady();
    uint16_t word = _readWord(REG_TOBJ);
    if (word & 0x0001) return NAN;
    return (float)counts14(word) * TEMP_LSB_C;
}

float TMP007Minimal::dieTemperature() {
    _waitReady();
    return (float)counts14(_readWord(REG_TDIE)) * TEMP_LSB_C;
}

// TMP007Full

TMP007Full* TMP007Full::_activeInstance = nullptr;

TMP007Full::TMP007Full(RegisterConnection& connection) : TMP007Minimal(connection) {}

void TMP007Full::_updateConfig(uint16_t clear, uint16_t set) {
    uint16_t value = (uint16_t)((_readWord(REG_CONFIG) & ~(clear | CONFIG_RST)) | set);
    _writeWord(REG_CONFIG, value);
    _ready = false;  // a CONFIG write restarts the conversion
}

bool TMP007Full::setConversionRate(uint8_t rate) {
    if (rate > 7) return false;
    _updateConfig(CONFIG_CR_MASK, (uint16_t)(rate << CONFIG_CR_SHIFT));
    return true;
}

float TMP007Full::conversionTime() {
    return CONVERSION_TIMES_S[(_readWord(REG_CONFIG) & CONFIG_CR_MASK) >> CONFIG_CR_SHIFT];
}

void TMP007Full::setTransientCorrection(bool enable) {
    _updateConfig(CONFIG_TC, enable ? CONFIG_TC : 0);
}

void TMP007Full::powerDown() { _updateConfig(CONFIG_MOD, 0); }

void TMP007Full::powerUp() { _updateConfig(0, CONFIG_MOD); }

bool TMP007Full::reset() {
    _writeWord(REG_CONFIG, CONFIG_RST);
    delay(50);
    _ready = false;
    return _readWord(REG_DEVICE_ID) == DEVICE_ID;
}

float TMP007Full::sensorVoltage() {
    return (float)(int16_t)_readWord(REG_SENSOR_VOLTAGE) * VOLTAGE_LSB_V;
}

int16_t TMP007Full::objectTemperatureRaw() { return counts14(_readWord(REG_TOBJ)); }

int16_t TMP007Full::dieTemperatureRaw() { return counts14(_readWord(REG_TDIE)); }

bool TMP007Full::dataReady() { return (_readWord(REG_STATUS) & STATUS_CRTF) != 0; }

bool TMP007Full::dataValid() { return (_readWord(REG_TOBJ) & 0x0001) == 0; }

uint16_t TMP007Full::readStatus() { return _readWord(REG_STATUS); }

uint16_t TMP007Full::_encodeLimit(float celsius) {
    if (celsius < -256.0f) celsius = -256.0f;
    if (celsius > 255.5f) celsius = 255.5f;
    float steps = celsius / LIMIT_LSB_C;
    int32_t counts = steps >= 0 ? (int32_t)(steps + 0.5f) : -(int32_t)(-steps + 0.5f);
    return (uint16_t)((counts & 0x3FF) << 6);
}

float TMP007Full::_getLimit(uint8_t reg) {
    return (float)((int16_t)_readWord(reg) >> 6) * LIMIT_LSB_C;
}

void TMP007Full::setObjectLimits(float low, float high) {
    _writeWord(REG_TOBJ_LOW, _encodeLimit(low));
    _writeWord(REG_TOBJ_HIGH, _encodeLimit(high));
}

void TMP007Full::getObjectLimits(float& low, float& high) {
    low = _getLimit(REG_TOBJ_LOW);
    high = _getLimit(REG_TOBJ_HIGH);
}

void TMP007Full::setDieLimits(float low, float high) {
    _writeWord(REG_TDIE_LOW, _encodeLimit(low));
    _writeWord(REG_TDIE_HIGH, _encodeLimit(high));
}

void TMP007Full::getDieLimits(float& low, float& high) {
    low = _getLimit(REG_TDIE_LOW);
    high = _getLimit(REG_TDIE_HIGH);
}

void TMP007Full::setAlertMode(bool comparator) {
    _updateConfig(CONFIG_COMP, comparator ? CONFIG_COMP : 0);
}

uint16_t TMP007Full::deviceId() { return _readWord(REG_DEVICE_ID); }

void TMP007Full::getCoefficients(Coefficients& out) {
    float* dst = &out.s0;
    for (uint8_t i = 0; i < 9; i++) {
        const CoeffInfo& c = COEFFS[i];
        uint32_t word = (uint32_t)(_readWord(c.reg) >> c.shift);
        float counts = c.isSigned ? (float)signExtend(word, c.bits) : (float)word;
        dst[i] = counts * c.lsb;
    }
}

bool TMP007Full::setCoefficient(Coefficient which, float value) {
    if ((uint8_t)which > COEFF_TC1) return false;
    const CoeffInfo& c = COEFFS[which];
    float steps = value / c.lsb;
    int32_t counts = steps >= 0 ? (int32_t)(steps + 0.5f) : -(int32_t)(-steps + 0.5f);
    int32_t lo = c.isSigned ? -((int32_t)1 << (c.bits - 1)) : 0;
    int32_t hi = c.isSigned ? ((int32_t)1 << (c.bits - 1)) - 1 : ((int32_t)1 << c.bits) - 1;
    if (counts < lo) counts = lo;
    if (counts > hi) counts = hi;
    uint16_t word = (uint16_t)((((uint32_t)counts) & (((uint32_t)1 << c.bits) - 1)) << c.shift);
    _writeWord(c.reg, word);
    return true;
}

void TMP007Full::setCoefficients(const Coefficients& coeffs) {
    const float* src = &coeffs.s0;
    for (uint8_t i = 0; i < 9; i++) setCoefficient((Coefficient)i, src[i]);
}

bool TMP007Full::enableInterrupt(uint16_t source) {
    if (source == 0 || (source & ~SOURCE_MASK)) return false;
    _writeWord(REG_STATUS_MASK, (uint16_t)(_readWord(REG_STATUS_MASK) | STATUS_ALRTEN | source));
    return true;
}

bool TMP007Full::disableInterrupt(uint16_t source) {
    if (source == 0 || (source & ~SOURCE_MASK)) return false;
    _writeWord(REG_STATUS_MASK, (uint16_t)(_readWord(REG_STATUS_MASK) & ~source));
    return true;
}

uint16_t TMP007Full::pollInterrupt() { return _readWord(REG_STATUS); }

void TMP007Full::onInterrupt(void (*callback)(uint16_t status), InputPin* intPin) {
    _callback = callback;
    InputPin* pin = intPin ? intPin : _connection.intPin();
    _intPinUsed = pin;
    if (!pin) return;
    _activeInstance = this;
    pin->onEdge(&TMP007Full::_edgeTrampoline, InputPin::kFalling);
}

void TMP007Full::offInterrupt() {
    if (_intPinUsed) {
        _intPinUsed->offEdge(&TMP007Full::_edgeTrampoline);
        _intPinUsed = nullptr;
    }
    _callback = nullptr;
}

void TMP007Full::_edgeTrampoline() {
    if (_activeInstance) _activeInstance->_handleEdge();
}

void TMP007Full::_handleEdge() {
    uint16_t status = pollInterrupt();
    if (_callback) _callback(status);
}
