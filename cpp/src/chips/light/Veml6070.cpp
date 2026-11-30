#include "Veml6070.h"

static const float INTEGRATION_TIMES[4] = {0.5f, 1.0f, 2.0f, 4.0f};

// --- Minimal ---

VEML6070Minimal::VEML6070Minimal(Connection& connection, Connection& connectionMsb)
    : _connection(connection), _connectionMsb(connectionMsb) {}

bool VEML6070Minimal::_writeCommand(uint8_t cmd) {
    cmd = (uint8_t)((cmd & 0x3D) | CMD_RESERVED);  // bits 7:6 = 0, bit 1 = 1
    _connection.write(&cmd, 1);
    if (!_connection.ok()) return false;
    _command = cmd;
    return true;
}

bool VEML6070Minimal::init() {
    return _writeCommand(CMD_DEFAULT);
}

bool VEML6070Minimal::readUva(uint16_t& steps) {
    uint8_t msb = 0, lsb = 0;
    _connectionMsb.read(&msb, 1);
    if (!_connectionMsb.ok()) return false;
    _connection.read(&lsb, 1);
    if (!_connection.ok()) return false;
    steps = (uint16_t)((msb << 8) | lsb);
    return true;
}

// --- Full ---

VEML6070Full* VEML6070Full::_activeInstance = nullptr;

VEML6070Full::VEML6070Full(Connection& connection, Connection& connectionMsb, Connection* araConnection)
    : VEML6070Minimal(connection, connectionMsb), _ara(araConnection) {}

bool VEML6070Full::init() {
    if (_ara) {
        uint8_t b = 0;
        _ara->read(&b, 1);  // a NACK only means no device was alerting
    }
    return VEML6070Minimal::init();
}

float VEML6070Full::refreshTime(float rsetKohm) const {
    if (!(rsetKohm > 0.0f)) return 0.0f;
    return rsetKohm / 2.4f * getIntegrationTime() / 1000.0f;
}

bool VEML6070Full::readIrradiance(float& irradiance, float rsetKohm) {
    float refreshMs = refreshTime(rsetKohm) * 1000.0f;
    if (refreshMs <= 0.0f) return false;
    uint16_t steps = 0;
    if (!readUva(steps)) return false;
    irradiance = (float)steps * 0.05f * (100.0f / refreshMs);
    return true;
}

bool VEML6070Full::setIntegrationTime(float factor) {
    for (uint8_t code = 0; code < 4; code++) {
        if (factor == INTEGRATION_TIMES[code]) {
            return _writeCommand((uint8_t)((_command & ~IT_MASK) | (code << IT_SHIFT)));
        }
    }
    return false;
}

float VEML6070Full::getIntegrationTime() const {
    return INTEGRATION_TIMES[(_command & IT_MASK) >> IT_SHIFT];
}

bool VEML6070Full::shutdown() { return _writeCommand((uint8_t)(_command | BIT_SD)); }

bool VEML6070Full::wake() { return _writeCommand((uint8_t)(_command & ~BIT_SD)); }

bool VEML6070Full::setAck(bool enabled, uint16_t thresholdSteps) {
    if (thresholdSteps != 102 && thresholdSteps != 145) return false;
    uint8_t cmd = (uint8_t)(_command & ~(BIT_ACK | BIT_ACK_THD));
    if (enabled) cmd |= BIT_ACK;
    if (thresholdSteps == 145) cmd |= BIT_ACK_THD;
    return _writeCommand(cmd);
}

uint8_t VEML6070Full::command() const { return _command; }

bool VEML6070Full::onInterrupt(void (*callback)(uint8_t status), InputPin* intPin) {
    InputPin* pin = intPin ? intPin : _connection.intPin();
    if (!pin) return false;
    _callback = callback;
    _intPinUsed = pin;
    _activeInstance = this;
    pin->onEdge(&VEML6070Full::_edgeTrampoline, InputPin::kFalling);
    return true;
}

void VEML6070Full::offInterrupt() {
    if (_intPinUsed) {
        _intPinUsed->offEdge(&VEML6070Full::_edgeTrampoline);
        _intPinUsed = nullptr;
    }
    _callback = nullptr;
    if (_activeInstance == this) _activeInstance = nullptr;
}

int VEML6070Full::pollInterrupt() {
    if (!_ara) return -1;
    uint8_t b = 0;
    _ara->read(&b, 1);
    return _ara->ok() ? 1 : 0;
}

bool VEML6070Full::enableInterrupt(uint16_t thresholdSteps) { return setAck(true, thresholdSteps); }

bool VEML6070Full::disableInterrupt() { return _writeCommand((uint8_t)(_command & ~BIT_ACK)); }

void VEML6070Full::_edgeTrampoline() {
    if (_activeInstance) _activeInstance->_handleEdge();
}

void VEML6070Full::_handleEdge() {
    int status = _ara ? pollInterrupt() : 1;
    if (status > 0 && _callback) _callback((uint8_t)status);
}
