#include "LM75B.h"

namespace {
const float TEMP_LSB_C = 0.125f;
const float LIMIT_LSB_C = 0.5f;
const float LIMIT_MIN_C = -55.0f;
const float LIMIT_MAX_C = 125.0f;
const uint8_t FAULTS[4] = { 1, 2, 4, 6 };

int16_t signExtend(uint16_t value, uint8_t bits) {
    uint16_t sign = (uint16_t)1u << (bits - 1);
    return (int16_t)((value ^ sign) - sign);
}
}  // namespace

// LM75BMinimal

LM75BMinimal::LM75BMinimal(RegisterConnection& connection) : _connection(connection) {}

uint16_t LM75BMinimal::_readWord(uint8_t reg) {
    uint8_t buf[2];
    _connection.read(reg, buf, 2);
    return (uint16_t)((buf[0] << 8) | buf[1]);
}

void LM75BMinimal::_writeWord(uint8_t reg, uint16_t value) {
    uint8_t buf[2] = { (uint8_t)(value >> 8), (uint8_t)(value & 0xFF) };
    _connection.write(reg, buf, 2);
}

int16_t LM75BMinimal::_readRaw() {
    return signExtend((uint16_t)(_readWord(REG_TEMP) >> 5), 11);
}

float LM75BMinimal::readTemperature() {
    return (float)_readRaw() * TEMP_LSB_C;
}

// LM75BFull

LM75BFull* LM75BFull::_activeInstance = nullptr;

LM75BFull::LM75BFull(RegisterConnection& connection) : LM75BMinimal(connection) {}

void LM75BFull::init() { readConfig(); }

int16_t LM75BFull::readRaw() { return _readRaw(); }

uint8_t LM75BFull::readConfig() {
    uint8_t value = 0;
    _connection.read(REG_CONF, &value, 1);
    _conf = (uint8_t)(value & CONF_WRITABLE);
    _confValid = true;
    return value;
}

void LM75BFull::writeConfig(uint8_t value) {
    uint8_t v = (uint8_t)(value & CONF_WRITABLE);
    _connection.write(REG_CONF, &v, 1);
    _conf = v;
    _confValid = true;
}

void LM75BFull::_updateConf(uint8_t clear, uint8_t set) {
    if (!_confValid) readConfig();
    writeConfig((uint8_t)((_conf & ~clear) | set));
}

uint16_t LM75BFull::_encodeLimit(float celsius) {
    if (celsius < LIMIT_MIN_C) celsius = LIMIT_MIN_C;
    if (celsius > LIMIT_MAX_C) celsius = LIMIT_MAX_C;
    float steps = celsius / LIMIT_LSB_C;
    int32_t counts = steps >= 0 ? (int32_t)(steps + 0.5f) : -(int32_t)(-steps + 0.5f);
    return (uint16_t)((counts & 0x1FF) << 7);
}

float LM75BFull::_getLimit(uint8_t reg) {
    return (float)signExtend((uint16_t)(_readWord(reg) >> 7), 9) * LIMIT_LSB_C;
}

void LM75BFull::setTos(float celsius) { _writeWord(REG_TOS, _encodeLimit(celsius)); }

float LM75BFull::getTos() { return _getLimit(REG_TOS); }

void LM75BFull::setThyst(float celsius) { _writeWord(REG_THYST, _encodeLimit(celsius)); }

float LM75BFull::getThyst() { return _getLimit(REG_THYST); }

bool LM75BFull::setFaultQueue(uint8_t count) {
    for (uint8_t i = 0; i < 4; i++) {
        if (FAULTS[i] == count) {
            _updateConf(CONF_OS_F_QUE_MASK, (uint8_t)(i << CONF_OS_F_QUE_SHIFT));
            return true;
        }
    }
    return false;
}

void LM75BFull::setOsPolarity(bool activeHigh) {
    _updateConf(CONF_OS_POL, activeHigh ? CONF_OS_POL : 0);
}

void LM75BFull::setOsMode(bool interrupt) {
    _updateConf(CONF_OS_COMP_INT, interrupt ? CONF_OS_COMP_INT : 0);
}

void LM75BFull::shutdown() { _updateConf(0, CONF_SHUTDOWN); }

void LM75BFull::wake() { _updateConf(CONF_SHUTDOWN, 0); }

bool LM75BFull::isShutdown() { return (readConfig() & CONF_SHUTDOWN) != 0; }

bool LM75BFull::pollInterrupt() {
    float t = readTemperature();
    if (t > getTos()) {
        _osActive = true;
    } else if (t <= getThyst()) {
        _osActive = false;
    }
    return _osActive;
}

void LM75BFull::onInterrupt(void (*callback)(float temperatureC), InputPin* intPin) {
    _callback = callback;
    InputPin* pin = intPin ? intPin : _connection.intPin();
    _intPinUsed = pin;
    if (!pin) return;
    _activeInstance = this;
    if (!_confValid) readConfig();
    bool activeHigh = (_conf & CONF_OS_POL) != 0;
    pin->onEdge(&LM75BFull::_edgeTrampoline, activeHigh ? InputPin::kRising : InputPin::kFalling);
}

void LM75BFull::offInterrupt() {
    if (_intPinUsed) {
        _intPinUsed->offEdge(&LM75BFull::_edgeTrampoline);
        _intPinUsed = nullptr;
    }
    _callback = nullptr;
}

void LM75BFull::_edgeTrampoline() {
    if (_activeInstance) _activeInstance->_handleEdge();
}

void LM75BFull::_handleEdge() {
    float t = readTemperature();
    if (_callback) _callback(t);
}
