#include "STDS75.h"

namespace {
const float TEMP_LSB_C = 1.0f / 256.0f;
const float LIMIT_LSB_C = 0.0625f;
const float LIMIT_MIN_C = -55.0f;
const float LIMIT_MAX_C = 125.0f;
const uint8_t FAULTS[4] = { 1, 2, 4, 6 };
const float CONVERSION_TIMES_S[4] = { 0.15f, 0.3f, 0.6f, 1.2f };

int16_t signExtend(uint16_t value, uint8_t bits) {
    uint16_t sign = (uint16_t)1u << (bits - 1);
    return (int16_t)((value ^ sign) - sign);
}
}  // namespace

// STDS75Minimal

STDS75Minimal::STDS75Minimal(RegisterConnection& connection) : _connection(connection) {}

uint16_t STDS75Minimal::_readWord(uint8_t reg) {
    uint8_t buf[2];
    _connection.read(reg, buf, 2);
    return (uint16_t)((buf[0] << 8) | buf[1]);
}

void STDS75Minimal::_writeWord(uint8_t reg, uint16_t value) {
    uint8_t buf[2] = { (uint8_t)(value >> 8), (uint8_t)(value & 0xFF) };
    _connection.write(reg, buf, 2);
}

int16_t STDS75Minimal::_readRaw() {
    return (int16_t)_readWord(REG_TEMP);
}

float STDS75Minimal::readTemperature() {
    return (float)_readRaw() * TEMP_LSB_C;
}

// STDS75Full

STDS75Full* STDS75Full::_activeInstance = nullptr;

STDS75Full::STDS75Full(RegisterConnection& connection) : STDS75Minimal(connection) {}

void STDS75Full::init() { readConfig(); }

int16_t STDS75Full::readRaw() { return _readRaw(); }

uint8_t STDS75Full::readConfig() {
    uint8_t value = 0;
    _connection.read(REG_CONF, &value, 1);
    _conf = (uint8_t)(value & CONF_WRITABLE);
    _confValid = true;
    return value;
}

void STDS75Full::writeConfig(uint8_t value) {
    uint8_t v = (uint8_t)(value & CONF_WRITABLE);
    _connection.write(REG_CONF, &v, 1);
    _conf = v;
    _confValid = true;
}

void STDS75Full::_updateConf(uint8_t clear, uint8_t set) {
    if (!_confValid) readConfig();
    writeConfig((uint8_t)((_conf & ~clear) | set));
}

uint16_t STDS75Full::_encodeLimit(float celsius) {
    if (celsius < LIMIT_MIN_C) celsius = LIMIT_MIN_C;
    if (celsius > LIMIT_MAX_C) celsius = LIMIT_MAX_C;
    float steps = celsius / LIMIT_LSB_C;
    int32_t counts = steps >= 0 ? (int32_t)(steps + 0.5f) : -(int32_t)(-steps + 0.5f);
    return (uint16_t)((counts & 0xFFF) << 4);
}

float STDS75Full::_getLimit(uint8_t reg) {
    return (float)signExtend((uint16_t)(_readWord(reg) >> 4), 12) * LIMIT_LSB_C;
}

void STDS75Full::setTos(float celsius) { _writeWord(REG_TOS, _encodeLimit(celsius)); }

float STDS75Full::getTos() { return _getLimit(REG_TOS); }

void STDS75Full::setThys(float celsius) { _writeWord(REG_THYS, _encodeLimit(celsius)); }

float STDS75Full::getThys() { return _getLimit(REG_THYS); }

bool STDS75Full::setResolution(uint8_t bits) {
    if (bits < 9 || bits > 12) return false;
    _updateConf(CONF_RC_MASK, (uint8_t)((bits - 9) << CONF_RC_SHIFT));
    return true;
}

uint8_t STDS75Full::getResolution() {
    return (uint8_t)(9 + ((readConfig() & CONF_RC_MASK) >> CONF_RC_SHIFT));
}

float STDS75Full::conversionTime() {
    return CONVERSION_TIMES_S[(_conf & CONF_RC_MASK) >> CONF_RC_SHIFT];
}

bool STDS75Full::setFaultTolerance(uint8_t count) {
    for (uint8_t i = 0; i < 4; i++) {
        if (FAULTS[i] == count) {
            _updateConf(CONF_FT_MASK, (uint8_t)(i << CONF_FT_SHIFT));
            return true;
        }
    }
    return false;
}

void STDS75Full::setPolarity(bool activeHigh) {
    _updateConf(CONF_POL, activeHigh ? CONF_POL : 0);
}

void STDS75Full::setThermostatMode(bool interrupt) {
    _updateConf(CONF_M, interrupt ? CONF_M : 0);
}

void STDS75Full::shutdown() { _updateConf(0, CONF_SHUTDOWN); }

void STDS75Full::wake() { _updateConf(CONF_SHUTDOWN, 0); }

bool STDS75Full::isShutdown() { return (readConfig() & CONF_SHUTDOWN) != 0; }

bool STDS75Full::pollInterrupt() {
    float t = readTemperature();
    if (t > getTos()) {
        _alertActive = true;
    } else if (t <= getThys()) {
        _alertActive = false;
    }
    return _alertActive;
}

void STDS75Full::onInterrupt(void (*callback)(float temperatureC), InputPin* intPin) {
    _callback = callback;
    InputPin* pin = intPin ? intPin : _connection.intPin();
    _intPinUsed = pin;
    if (!pin) return;
    _activeInstance = this;
    if (!_confValid) readConfig();
    bool activeHigh = (_conf & CONF_POL) != 0;
    pin->onEdge(&STDS75Full::_edgeTrampoline, activeHigh ? InputPin::kRising : InputPin::kFalling);
}

void STDS75Full::offInterrupt() {
    if (_intPinUsed) {
        _intPinUsed->offEdge(&STDS75Full::_edgeTrampoline);
        _intPinUsed = nullptr;
    }
    _callback = nullptr;
}

void STDS75Full::_edgeTrampoline() {
    if (_activeInstance) _activeInstance->_handleEdge();
}

void STDS75Full::_handleEdge() {
    float t = readTemperature();
    if (_callback) _callback(t);
}
