#include "PCF8573.h"

// PCF8573Minimal

PCF8573Minimal::PCF8573Minimal(RegisterConnection& connection) : _connection(connection) {}

uint8_t PCF8573Minimal::_bcdToInt(uint8_t bcd) { return (uint8_t)(((bcd >> 4) & 0x0F) * 10 + (bcd & 0x0F)); }

uint8_t PCF8573Minimal::_intToBcd(uint8_t value) { return (uint8_t)(((value / 10) << 4) | (value % 10)); }

void PCF8573Minimal::_command(uint8_t modePointer) {
    // Controls other than execute address are a single mode-pointer byte.
    uint8_t none = 0;
    _connection.write(modePointer, &none, 0);
}

bool PCF8573Minimal::_valid(const Time& time) {
    return time.month >= 1 && time.month <= 12 && time.day >= 1 && time.day <= 31
        && time.hour <= 23 && time.minute <= 59;
}

void PCF8573Minimal::_readTime(uint8_t modePointer, Time& time) {
    uint8_t buf[4];
    _connection.read(modePointer, buf, 4);  // hours, minutes, days, months
    time.hour   = _bcdToInt((uint8_t)(buf[0] & 0x3F));
    time.minute = _bcdToInt((uint8_t)(buf[1] & 0x7F));
    time.day    = _bcdToInt((uint8_t)(buf[2] & 0x3F));
    time.month  = _bcdToInt((uint8_t)(buf[3] & 0x1F));
}

bool PCF8573Minimal::_writeTime(uint8_t modePointer, const Time& time) {
    if (!_valid(time)) return false;
    uint8_t buf[4] = {_intToBcd(time.hour), _intToBcd(time.minute),
                      _intToBcd(time.day), _intToBcd(time.month)};
    _connection.write(modePointer, buf, 4);
    return true;
}

void PCF8573Minimal::getTime(Time& time) { _readTime(MP_TIME, time); }

bool PCF8573Minimal::setTime(const Time& time) {
    if (!_writeTime(MP_TIME, time)) return false;
    _command(MP_RESET_PRESCALER);
    return true;
}

// PCF8573Full

PCF8573Full* PCF8573Full::_activeInstance = nullptr;

PCF8573Full::PCF8573Full(RegisterConnection& connection) : PCF8573Minimal(connection) {}

uint8_t PCF8573Full::_readFlagsByte() {
    uint8_t buf[1];
    _connection.read(MP_FLAGS, buf, 1);
    return buf[0];
}

bool PCF8573Full::powerFailed() { return (_readFlagsByte() & FLAG_POWF) != 0; }

void PCF8573Full::clearPowerFailed() {
    uint8_t buf[4];
    _connection.read(MP_TIME, buf, 4);
    _connection.write(MP_TIME, buf, 4);
}

void PCF8573Full::readFlags(Flags& flags) {
    uint8_t f = _readFlagsByte();
    flags.noda     = (f & FLAG_NODA) != 0;
    flags.comp     = (f & FLAG_COMP) != 0;
    flags.powf     = (f & FLAG_POWF) != 0;
    flags.secLevel = (f & FLAG_SEC) != 0;
    flags.minLevel = (f & FLAG_MIN) != 0;
}

bool PCF8573Full::setAlarm(const Time& alarm) { return _writeTime(MP_ALARM, alarm); }

void PCF8573Full::getAlarm(Time& alarm) { _readTime(MP_ALARM, alarm); }

void PCF8573Full::setCompareDate(bool compareDate) { _command(compareDate ? MP_RESET_NODA : MP_SET_NODA); }

bool PCF8573Full::alarmFlag() { return (_readFlagsByte() & FLAG_COMP) != 0; }

void PCF8573Full::clearAlarmFlag() { _command(MP_RESET_COMP); }

void PCF8573Full::adjustTime() { _command(MP_TIME_ADJUST); }

void PCF8573Full::resetPrescaler() { _command(MP_RESET_PRESCALER); }

bool PCF8573Full::setDay(uint8_t day) {
    if (day < 1 || day > 31) return false;
    uint8_t value = _intToBcd(day);
    _connection.write(MP_TIME_DAYS, &value, 1);
    return true;
}

void PCF8573Full::onInterrupt(void (*callback)(uint8_t flags), InputPin* intPin) {
    _callback = callback;
    InputPin* pin = intPin ? intPin : _connection.intPin();
    _intPinUsed = pin;
    if (!pin) return;
    _activeInstance = this;
    pin->onEdge(&PCF8573Full::_edgeTrampoline, InputPin::kRising);
}

void PCF8573Full::offInterrupt() {
    if (_intPinUsed) {
        _intPinUsed->offEdge(&PCF8573Full::_edgeTrampoline);
        _intPinUsed = nullptr;
    }
    _callback = nullptr;
}

uint8_t PCF8573Full::_pollFlags() {
    uint8_t flags = _readFlagsByte();
    if (!(flags & FLAG_COMP)) return 0;
    _command(MP_RESET_COMP);
    return flags;
}

bool PCF8573Full::pollInterrupt() { return _pollFlags() != 0; }

void PCF8573Full::_edgeTrampoline() {
    if (_activeInstance) _activeInstance->_handleEdge();
}

void PCF8573Full::_handleEdge() {
    uint8_t flags = _pollFlags();
    if (flags && _callback) _callback(flags);
}
