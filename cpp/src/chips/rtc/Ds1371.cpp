#include "Ds1371.h"

// Ds1371Minimal

Ds1371Minimal::Ds1371Minimal(RegisterConnection& connection) : _connection(connection) {
    uint8_t buf[1];
    _connection.read(REG_STATUS, buf, 1);  // presence check (no identity register)
}

uint8_t Ds1371Minimal::_readReg(uint8_t reg) {
    uint8_t value = 0;
    _connection.read(reg, &value, 1);
    return value;
}

void Ds1371Minimal::_writeReg(uint8_t reg, uint8_t value) { _connection.write(reg, &value, 1); }

uint32_t Ds1371Minimal::getSeconds() {
    uint8_t b[4];
    _connection.read(REG_TOD0, b, 4);
    return (uint32_t)b[0] | ((uint32_t)b[1] << 8) | ((uint32_t)b[2] << 16) | ((uint32_t)b[3] << 24);
}

void Ds1371Minimal::setSeconds(uint32_t seconds) {
    uint8_t b[4] = {(uint8_t)seconds, (uint8_t)(seconds >> 8), (uint8_t)(seconds >> 16),
                    (uint8_t)(seconds >> 24)};
    _connection.write(REG_TOD0, b, 4);
    _writeReg(REG_STATUS, STAT_AF);  // OSF <- 0; writing AF = 1 leaves AF unchanged
}

void Ds1371Minimal::getDatetime(DateTime& dt) { secondsToDatetime(getSeconds(), dt); }

bool Ds1371Minimal::setDatetime(const DateTime& dt) {
    uint32_t seconds;
    if (dt.weekday < 1 || dt.weekday > 7) return false;
    if (!datetimeToSeconds(dt, seconds)) return false;
    setSeconds(seconds);
    return true;
}

void Ds1371Minimal::secondsToDatetime(uint32_t seconds, DateTime& dt) {
    uint32_t days = seconds / 86400UL;
    uint32_t rem = seconds % 86400UL;
    // Civil-from-days (H. Hinnant), shifted to start at 0000-03-01; all values are non-negative.
    uint32_t z = days + 719468UL;
    uint32_t era = z / 146097UL;
    uint32_t doe = z - era * 146097UL;
    uint32_t yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
    uint32_t doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    uint32_t mp = (5 * doy + 2) / 153;
    uint8_t month = (uint8_t)(mp < 10 ? mp + 3 : mp - 9);
    dt.day = (uint8_t)(doy - (153 * mp + 2) / 5 + 1);
    dt.month = month;
    dt.year = (uint16_t)(yoe + era * 400 + (month <= 2 ? 1 : 0));
    dt.weekday = (uint8_t)((days + 3) % 7 + 1);  // 1970-01-01 was a Thursday
    dt.hour = (uint8_t)(rem / 3600);
    dt.minute = (uint8_t)((rem / 60) % 60);
    dt.second = (uint8_t)(rem % 60);
}

bool Ds1371Minimal::datetimeToSeconds(const DateTime& dt, uint32_t& seconds) {
    static const uint8_t daysInMonth[12] = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
    if (dt.year < 1970 || dt.year > 2106 || dt.month < 1 || dt.month > 12) return false;
    bool leap = (dt.year % 4 == 0) && (dt.year % 100 != 0 || dt.year % 400 == 0);
    uint8_t dim = (dt.month == 2 && leap) ? 29 : daysInMonth[dt.month - 1];
    if (dt.day < 1 || dt.day > dim || dt.hour > 23 || dt.minute > 59 || dt.second > 59) return false;
    uint32_t y = dt.year - (dt.month <= 2 ? 1 : 0);
    uint32_t era = y / 400;
    uint32_t yoe = y - era * 400;
    uint32_t doy = (153 * (dt.month > 2 ? dt.month - 3 : dt.month + 9) + 2) / 5 + dt.day - 1;
    uint32_t doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    uint32_t days = era * 146097UL + doe - 719468UL;
    uint64_t total = (uint64_t)days * 86400ULL + (uint32_t)dt.hour * 3600UL + (uint32_t)dt.minute * 60UL + dt.second;
    if (total > 0xFFFFFFFFULL) return false;
    seconds = (uint32_t)total;
    return true;
}

// Ds1371Full

Ds1371Full* Ds1371Full::_activeInstance = nullptr;

void Ds1371Full::_writeCounter(uint32_t value) {
    uint8_t b[3] = {(uint8_t)value, (uint8_t)(value >> 8), (uint8_t)(value >> 16)};
    _connection.write(REG_WDALM0, b, 3);
}

bool Ds1371Full::oscillatorStopped() { return (_readReg(REG_STATUS) & STAT_OSF) != 0; }

void Ds1371Full::clearOscillatorFlag() { _writeReg(REG_STATUS, STAT_AF); }

void Ds1371Full::startOscillator() {
    _writeReg(REG_CONTROL, (uint8_t)(_readReg(REG_CONTROL) & (uint8_t)~CTRL_EOSC));
}

void Ds1371Full::stopOscillator() { _writeReg(REG_CONTROL, (uint8_t)(_readReg(REG_CONTROL) | CTRL_EOSC)); }

bool Ds1371Full::setSquareWave(uint32_t frequencyHz) {
    uint8_t rs;
    switch (frequencyHz) {
        case 0: {
            uint8_t control = _readReg(REG_CONTROL);
            _writeReg(REG_CONTROL, (uint8_t)((control | CTRL_INTCN) & (uint8_t)~CTRL_AIE));
            return true;
        }
        case 1:     rs = 0x00; break;
        case 4096:  rs = 0x02; break;
        case 8192:  rs = 0x04; break;
        case 32768: rs = 0x06; break;
        default:    return false;
    }
    uint8_t control = _readReg(REG_CONTROL);
    _writeReg(REG_CONTROL, (uint8_t)((control & (uint8_t)~(CTRL_INTCN | CTRL_RS)) | rs));
    return true;
}

bool Ds1371Full::setAlarm(uint32_t seconds, bool enableInterrupt) {
    if (seconds < 1 || seconds > COUNTER_MAX) return false;
    uint8_t control = (uint8_t)(_readReg(REG_CONTROL) & (uint8_t)~(CTRL_WACE | CTRL_WDALM));
    _writeReg(REG_CONTROL, control);
    _writeCounter(seconds);
    control |= CTRL_WACE;
    if (enableInterrupt) control |= CTRL_INTCN | CTRL_AIE;
    else control &= (uint8_t)~CTRL_AIE;
    _writeReg(REG_CONTROL, control);
    return true;
}

bool Ds1371Full::setWatchdog(uint32_t ticks) {
    if (ticks < 1 || ticks > COUNTER_MAX) return false;
    uint8_t control = (uint8_t)((_readReg(REG_CONTROL) & (uint8_t)~CTRL_WACE) | CTRL_WDALM);
    _writeReg(REG_CONTROL, control);
    _writeCounter(ticks);
    _writeReg(REG_CONTROL, (uint8_t)(control | CTRL_WACE | CTRL_INTCN | CTRL_AIE));
    return true;
}

void Ds1371Full::feedWatchdog() { (void)_readReg(REG_WDALM0); }

uint32_t Ds1371Full::getWatchdog() {
    uint8_t b[3];
    _connection.read(REG_WDALM0, b, 3);
    return (uint32_t)b[0] | ((uint32_t)b[1] << 8) | ((uint32_t)b[2] << 16);
}

void Ds1371Full::disableAlarm() {
    _writeReg(REG_CONTROL, (uint8_t)(_readReg(REG_CONTROL) & (uint8_t)~(CTRL_WACE | CTRL_AIE)));
}

bool Ds1371Full::alarmFlag() { return (_readReg(REG_STATUS) & STAT_AF) != 0; }

void Ds1371Full::clearAlarmFlag() { _writeReg(REG_STATUS, (uint8_t)(_readReg(REG_STATUS) & STAT_OSF)); }

void Ds1371Full::readRam(uint8_t* data) { _connection.read(REG_WDALM0, data, RAM_SIZE); }

void Ds1371Full::writeRam(const uint8_t* data) { _connection.write(REG_WDALM0, data, RAM_SIZE); }

uint8_t Ds1371Full::getControl() { return _readReg(REG_CONTROL); }

void Ds1371Full::onInterrupt(void (*callback)(uint8_t status), InputPin* intPin) {
    _callback = callback;
    InputPin* pin = intPin ? intPin : _connection.intPin();
    _intPinUsed = pin;
    if (!pin) return;
    _activeInstance = this;
    pin->onEdge(&Ds1371Full::_edgeTrampoline, InputPin::kFalling);
}

void Ds1371Full::offInterrupt() {
    if (_intPinUsed) {
        _intPinUsed->offEdge(&Ds1371Full::_edgeTrampoline);
        _intPinUsed = nullptr;
    }
    _callback = nullptr;
}

uint8_t Ds1371Full::pollInterrupt() {
    uint8_t status = _readReg(REG_STATUS);
    if (status & STAT_AF) _writeReg(REG_STATUS, (uint8_t)(status & STAT_OSF));
    return status;
}

bool Ds1371Full::enableInterrupt(uint8_t source) {
    if (source != SOURCE_ALARM && source != SOURCE_WATCHDOG) return false;
    uint8_t control = (uint8_t)(_readReg(REG_CONTROL) & (uint8_t)~(CTRL_WACE | CTRL_WDALM));
    if (source == SOURCE_WATCHDOG) control |= CTRL_WDALM;
    _writeReg(REG_CONTROL, control);
    _writeReg(REG_CONTROL, (uint8_t)(control | CTRL_WACE | CTRL_INTCN | CTRL_AIE));
    return true;
}

bool Ds1371Full::disableInterrupt(uint8_t source) {
    if (source != SOURCE_ALARM && source != SOURCE_WATCHDOG) return false;
    _writeReg(REG_CONTROL, (uint8_t)(_readReg(REG_CONTROL) & (uint8_t)~(CTRL_AIE | CTRL_WACE | CTRL_INTCN)));
    return true;
}

void Ds1371Full::_edgeTrampoline() {
    if (_activeInstance) _activeInstance->_handleEdge();
}

void Ds1371Full::_handleEdge() {
    uint8_t status = pollInterrupt();
    if ((status & STAT_AF) && _callback) _callback(status);
}
