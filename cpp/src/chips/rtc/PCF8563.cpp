#include "PCF8563.h"

// PCF8563Minimal

PCF8563Minimal::PCF8563Minimal(RegisterConnection& connection) : _connection(connection) {
    uint8_t buf[2];
    _readRegs(REG_CONTROL_STATUS_1, buf, 2);  // presence check (no identity register)
}

void PCF8563Minimal::_writeReg(uint8_t reg, uint8_t value) {
    _connection.write(reg, &value, 1);
}

uint8_t PCF8563Minimal::_readReg(uint8_t reg) {
    uint8_t buf[1];
    _connection.read(reg, buf, 1);
    return buf[0];
}

void PCF8563Minimal::_writeRegs(uint8_t startReg, const uint8_t* data, size_t len) {
    _connection.write(startReg, data, len);
}

void PCF8563Minimal::_readRegs(uint8_t startReg, uint8_t* buf, size_t len) {
    _connection.read(startReg, buf, len);
}

uint8_t PCF8563Minimal::_bcdToInt(uint8_t bcd) { return (uint8_t)(((bcd >> 4) & 0x0F) * 10 + (bcd & 0x0F)); }

uint8_t PCF8563Minimal::_intToBcd(uint8_t value) { return (uint8_t)(((value / 10) << 4) | (value % 10)); }

void PCF8563Minimal::getDatetime(DateTime& dt) {
    uint8_t buf[7];
    _readRegs(REG_VL_SECONDS, buf, 7);
    dt.second  = _bcdToInt((uint8_t)(buf[0] & 0x7F));
    dt.minute  = _bcdToInt((uint8_t)(buf[1] & 0x7F));
    dt.hour    = _bcdToInt((uint8_t)(buf[2] & 0x3F));
    dt.day     = _bcdToInt((uint8_t)(buf[3] & 0x3F));
    dt.weekday = (uint8_t)(buf[4] & 0x07);
    dt.month   = _bcdToInt((uint8_t)(buf[5] & 0x1F));
    dt.year    = (uint16_t)(2000 + _bcdToInt(buf[6]));
}

bool PCF8563Minimal::setDatetime(const DateTime& dt) {
    if (dt.year < 2000 || dt.year > 2099) return false;
    uint8_t buf[7];
    buf[0] = (uint8_t)(_intToBcd(dt.second) & 0x7F);  // VL = 0
    buf[1] = (uint8_t)(_intToBcd(dt.minute) & 0x7F);
    buf[2] = (uint8_t)(_intToBcd(dt.hour) & 0x3F);
    buf[3] = (uint8_t)(_intToBcd(dt.day) & 0x3F);
    buf[4] = (uint8_t)(dt.weekday & 0x07);
    buf[5] = (uint8_t)(_intToBcd(dt.month) & 0x1F);   // C = 0
    buf[6] = _intToBcd((uint8_t)(dt.year - 2000));
    _writeRegs(REG_VL_SECONDS, buf, 7);
    return true;
}

// PCF8563Full

PCF8563Full* PCF8563Full::_activeInstance = nullptr;

PCF8563Full::PCF8563Full(RegisterConnection& connection) : PCF8563Minimal(connection) {}

void PCF8563Full::_updateControl1(uint8_t clearMask, uint8_t setBits) {
    // Keep STOP and TESTC; TEST1 and the N bits are written 0.
    uint8_t reg = (uint8_t)(_readReg(REG_CONTROL_STATUS_1) & (CS1_STOP | CS1_TESTC));
    _writeReg(REG_CONTROL_STATUS_1, (uint8_t)((reg & (uint8_t)~clearMask) | setBits));
}

void PCF8563Full::_updateControl2(uint8_t clearMask, uint8_t setBits, uint8_t clearFlags) {
    // AF and TF are written 1 (unchanged) unless listed in clearFlags.
    uint8_t reg = (uint8_t)(_readReg(REG_CONTROL_STATUS_2) & CS2_CONFIG);
    uint8_t value = (uint8_t)((reg & (uint8_t)~clearMask) | setBits);
    _writeReg(REG_CONTROL_STATUS_2, (uint8_t)(value | (CS2_FLAGS & (uint8_t)~clearFlags)));
}

bool PCF8563Full::clockValid() { return (_readReg(REG_VL_SECONDS) & VL) == 0; }

void PCF8563Full::clearVl() {
    uint8_t sec = _readReg(REG_VL_SECONDS);
    _writeReg(REG_VL_SECONDS, (uint8_t)(sec & 0x7F));
}

void PCF8563Full::stop() { _updateControl1(0, CS1_STOP); }

void PCF8563Full::start() { _updateControl1(CS1_STOP, 0); }

void PCF8563Full::setAlarm(const Alarm& alarm) {
    uint8_t buf[4];
    buf[0] = alarm.minute == ALARM_DISABLED ? ALARM_AE : (uint8_t)(_intToBcd(alarm.minute) & 0x7F);
    buf[1] = alarm.hour == ALARM_DISABLED ? ALARM_AE : (uint8_t)(_intToBcd(alarm.hour) & 0x3F);
    buf[2] = alarm.day == ALARM_DISABLED ? ALARM_AE : (uint8_t)(_intToBcd(alarm.day) & 0x3F);
    buf[3] = alarm.weekday == ALARM_DISABLED ? ALARM_AE : (uint8_t)(alarm.weekday & 0x07);
    _writeRegs(REG_MINUTE_ALARM, buf, 4);
    _updateControl2(0, 0, CS2_AF);
}

void PCF8563Full::getAlarm(Alarm& alarm) {
    uint8_t buf[4];
    _readRegs(REG_MINUTE_ALARM, buf, 4);
    alarm.minute  = (buf[0] & 0x80) ? ALARM_DISABLED : _bcdToInt((uint8_t)(buf[0] & 0x7F));
    alarm.hour    = (buf[1] & 0x80) ? ALARM_DISABLED : _bcdToInt((uint8_t)(buf[1] & 0x3F));
    alarm.day     = (buf[2] & 0x80) ? ALARM_DISABLED : _bcdToInt((uint8_t)(buf[2] & 0x3F));
    alarm.weekday = (buf[3] & 0x80) ? ALARM_DISABLED : (uint8_t)(buf[3] & 0x07);
}

void PCF8563Full::disableAlarm() {
    const uint8_t buf[4] = {ALARM_AE, ALARM_AE, ALARM_AE, ALARM_AE};
    _writeRegs(REG_MINUTE_ALARM, buf, 4);
    _updateControl2(CS2_AIE, 0);
}

bool PCF8563Full::configureTimer(uint8_t value, SourceClock sourceClock, bool pulsed) {
    if (value == 0) return false;
    uint8_t td = (uint8_t)sourceClock & 0x03;
    _writeReg(REG_TIMER_CONTROL, td);
    _writeReg(REG_TIMER, value);
    _updateControl2(CS2_TI_TP, pulsed ? CS2_TI_TP : 0);
    _writeReg(REG_TIMER_CONTROL, (uint8_t)(TIMER_TE | td));
    return true;
}

void PCF8563Full::disableTimer() { _writeReg(REG_TIMER_CONTROL, TIMER_TD_1_60HZ); }

uint8_t PCF8563Full::readTimer() {
    uint8_t prev = _readReg(REG_TIMER);
    for (;;) {
        uint8_t cur = _readReg(REG_TIMER);
        if (cur == prev) return cur;
        prev = cur;
    }
}

bool PCF8563Full::setClockOutput(uint32_t frequencyHz) {
    uint8_t fd;
    switch (frequencyHz) {
        case 0:     _writeReg(REG_CLKOUT_CONTROL, 0x00); return true;
        case 32768: fd = 0x00; break;
        case 1024:  fd = 0x01; break;
        case 32:    fd = 0x02; break;
        case 1:     fd = 0x03; break;
        default:    return false;
    }
    _writeReg(REG_CLKOUT_CONTROL, (uint8_t)(CLKOUT_FE | fd));
    return true;
}

void PCF8563Full::setCentury(uint8_t value) {
    uint8_t reg = (uint8_t)(_readReg(REG_CENTURY_MONTHS) & 0x1F);
    _writeReg(REG_CENTURY_MONTHS, (uint8_t)(reg | (value ? CENTURY : 0)));
}

bool PCF8563Full::alarmFlag() { return (_readReg(REG_CONTROL_STATUS_2) & CS2_AF) != 0; }

bool PCF8563Full::timerFlag() { return (_readReg(REG_CONTROL_STATUS_2) & CS2_TF) != 0; }

void PCF8563Full::clearAlarmFlag() { _updateControl2(0, 0, CS2_AF); }

void PCF8563Full::clearTimerFlag() { _updateControl2(0, 0, CS2_TF); }

void PCF8563Full::onInterrupt(void (*callback)(uint8_t flags), InputPin* intPin) {
    _callback = callback;
    InputPin* pin = intPin ? intPin : _connection.intPin();
    _intPinUsed = pin;
    if (!pin) return;
    _activeInstance = this;
    pin->onEdge(&PCF8563Full::_edgeTrampoline, InputPin::kFalling);
}

void PCF8563Full::offInterrupt() {
    if (_intPinUsed) {
        _intPinUsed->offEdge(&PCF8563Full::_edgeTrampoline);
        _intPinUsed = nullptr;
    }
    _callback = nullptr;
}

uint8_t PCF8563Full::pollInterrupt() {
    uint8_t reg = _readReg(REG_CONTROL_STATUS_2);
    uint8_t flags = (uint8_t)(reg & CS2_FLAGS);
    if (flags) {
        // Write 0 only to the flags seen set, 1 to the other, so a flag that
        // sets between the read and this write is not lost.
        _writeReg(REG_CONTROL_STATUS_2, (uint8_t)((reg & CS2_CONFIG) | (CS2_FLAGS & (uint8_t)~flags)));
    }
    return flags;
}

uint8_t PCF8563Full::_enableBits(uint8_t source) {
    return (uint8_t)(((source & SOURCE_ALARM) ? CS2_AIE : 0) | ((source & SOURCE_TIMER) ? CS2_TIE : 0));
}

void PCF8563Full::enableInterrupt(uint8_t source) { _updateControl2(0, _enableBits(source)); }

void PCF8563Full::disableInterrupt(uint8_t source) { _updateControl2(_enableBits(source), 0); }

void PCF8563Full::_edgeTrampoline() {
    if (_activeInstance) _activeInstance->_handleEdge();
}

void PCF8563Full::_handleEdge() {
    uint8_t flags = pollInterrupt();
    if (flags && _callback) _callback(flags);
}
