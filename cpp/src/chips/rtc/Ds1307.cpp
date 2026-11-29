#include "Ds1307.h"

// Ds1307Minimal

Ds1307Minimal::Ds1307Minimal(RegisterConnection& connection) : _connection(connection) {
    uint8_t buf[1];
    _connection.read(REG_SECONDS, buf, 1);  // presence check (no identity register)
}

uint8_t Ds1307Minimal::_bcdToInt(uint8_t bcd) { return (uint8_t)(((bcd >> 4) & 0x0F) * 10 + (bcd & 0x0F)); }

uint8_t Ds1307Minimal::_intToBcd(uint8_t value) { return (uint8_t)(((value / 10) << 4) | (value % 10)); }

uint8_t Ds1307Minimal::_decodeHour(uint8_t raw) {
    if (raw & HOURS_12) {
        return (uint8_t)(_bcdToInt((uint8_t)(raw & 0x1F)) % 12 + ((raw & HOURS_PM) ? 12 : 0));
    }
    return _bcdToInt((uint8_t)(raw & 0x3F));
}

uint8_t Ds1307Minimal::_encodeHour(uint8_t hour, bool hour12) {
    if (!hour12) return _intToBcd(hour);
    uint8_t h12 = (uint8_t)(hour % 12);
    if (h12 == 0) h12 = 12;
    return (uint8_t)(HOURS_12 | (hour >= 12 ? HOURS_PM : 0) | _intToBcd(h12));
}

bool Ds1307Minimal::_timeValid(uint8_t hour, uint8_t minute, uint8_t second) {
    return hour <= 23 && minute <= 59 && second <= 59;
}

bool Ds1307Minimal::_dateValid(uint16_t year, uint8_t month, uint8_t day, uint8_t weekday) {
    return year >= 2000 && year <= 2099 && month >= 1 && month <= 12 && day >= 1 && day <= 31 &&
           weekday >= 1 && weekday <= 7;
}

void Ds1307Minimal::_encodeDate(uint8_t* buf, uint16_t year, uint8_t month, uint8_t day, uint8_t weekday) {
    buf[0] = weekday;
    buf[1] = _intToBcd(day);
    buf[2] = _intToBcd(month);
    buf[3] = _intToBcd((uint8_t)(year - 2000));
}

void Ds1307Minimal::getDatetime(DateTime& dt) {
    uint8_t buf[7];
    _connection.read(REG_SECONDS, buf, 7);
    dt.second  = _bcdToInt((uint8_t)(buf[0] & 0x7F));
    dt.minute  = _bcdToInt((uint8_t)(buf[1] & 0x7F));
    dt.hour    = _decodeHour(buf[2]);
    dt.weekday = (uint8_t)(buf[3] & 0x07);
    dt.day     = _bcdToInt((uint8_t)(buf[4] & 0x3F));
    dt.month   = _bcdToInt((uint8_t)(buf[5] & 0x1F));
    dt.year    = (uint16_t)(2000 + _bcdToInt(buf[6]));
}

bool Ds1307Minimal::setDatetime(const DateTime& dt) {
    if (!_dateValid(dt.year, dt.month, dt.day, dt.weekday) || !_timeValid(dt.hour, dt.minute, dt.second)) {
        return false;
    }
    uint8_t buf[7];
    buf[0] = _intToBcd(dt.second);  // CH = 0
    buf[1] = _intToBcd(dt.minute);
    buf[2] = _intToBcd(dt.hour);    // 24-hour mode
    _encodeDate(buf + 3, dt.year, dt.month, dt.day, dt.weekday);
    _connection.write(REG_SECONDS, buf, 7);
    return true;
}

// Ds1307Full

void Ds1307Full::_writeReg(uint8_t reg, uint8_t value) { _connection.write(reg, &value, 1); }

uint8_t Ds1307Full::_readReg(uint8_t reg) {
    uint8_t buf[1];
    _connection.read(reg, buf, 1);
    return buf[0];
}

bool Ds1307Full::isRunning() { return (_readReg(REG_SECONDS) & SECONDS_CH) == 0; }

void Ds1307Full::halt() { _writeReg(REG_SECONDS, (uint8_t)(_readReg(REG_SECONDS) | SECONDS_CH)); }

void Ds1307Full::start() { _writeReg(REG_SECONDS, (uint8_t)(_readReg(REG_SECONDS) & (uint8_t)~SECONDS_CH)); }

bool Ds1307Full::valid() { return isRunning(); }

void Ds1307Full::getTime(uint8_t& hour, uint8_t& minute, uint8_t& second) {
    uint8_t buf[3];
    _connection.read(REG_SECONDS, buf, 3);
    second = _bcdToInt((uint8_t)(buf[0] & 0x7F));
    minute = _bcdToInt((uint8_t)(buf[1] & 0x7F));
    hour   = _decodeHour(buf[2]);
}

void Ds1307Full::getDate(uint16_t& year, uint8_t& month, uint8_t& day, uint8_t& weekday) {
    uint8_t buf[4];
    _connection.read(REG_DAY, buf, 4);
    weekday = (uint8_t)(buf[0] & 0x07);
    day     = _bcdToInt((uint8_t)(buf[1] & 0x3F));
    month   = _bcdToInt((uint8_t)(buf[2] & 0x1F));
    year    = (uint16_t)(2000 + _bcdToInt(buf[3]));
}

bool Ds1307Full::setTime(uint8_t hour, uint8_t minute, uint8_t second) {
    if (!_timeValid(hour, minute, second)) return false;
    uint8_t buf[3];
    _connection.read(REG_SECONDS, buf, 3);
    buf[0] = (uint8_t)((buf[0] & SECONDS_CH) | _intToBcd(second));
    buf[1] = _intToBcd(minute);
    buf[2] = _encodeHour(hour, (buf[2] & HOURS_12) != 0);
    _connection.write(REG_SECONDS, buf, 3);
    return true;
}

bool Ds1307Full::setDate(uint16_t year, uint8_t month, uint8_t day, uint8_t weekday) {
    if (!_dateValid(year, month, day, weekday)) return false;
    uint8_t buf[4];
    _encodeDate(buf, year, month, day, weekday);
    _connection.write(REG_DAY, buf, 4);
    return true;
}

void Ds1307Full::setHourMode(bool hour12) {
    uint8_t hour = _decodeHour(_readReg(REG_HOURS));
    _writeReg(REG_HOURS, _encodeHour(hour, hour12));
}

bool Ds1307Full::setSquareWave(uint32_t frequencyHz) {
    uint8_t rs;
    switch (frequencyHz) {
        case 0:     rs = 0xFF; break;
        case 1:     rs = 0x00; break;
        case 4096:  rs = 0x01; break;
        case 8192:  rs = 0x02; break;
        case 32768: rs = 0x03; break;
        default:    return false;
    }
    uint8_t control = _readReg(REG_CONTROL);
    if (rs == 0xFF) {
        control = (uint8_t)(control & (uint8_t)~CONTROL_SQWE);
    } else {
        control = (uint8_t)((control & (uint8_t)~CONTROL_RS) | CONTROL_SQWE | rs);
    }
    _writeReg(REG_CONTROL, control);
    return true;
}

void Ds1307Full::setOutput(bool level) {
    uint8_t control = (uint8_t)(_readReg(REG_CONTROL) & (uint8_t)~(CONTROL_SQWE | CONTROL_OUT));
    _writeReg(REG_CONTROL, (uint8_t)(control | (level ? CONTROL_OUT : 0)));
}

uint8_t Ds1307Full::getControl() { return _readReg(REG_CONTROL); }

bool Ds1307Full::_ramRange(uint8_t address, size_t length) {
    return address < RAM_SIZE && length >= 1 && length <= (size_t)(RAM_SIZE - address);
}

bool Ds1307Full::readRam(uint8_t address, uint8_t* buf, size_t length) {
    if (!_ramRange(address, length)) return false;
    _connection.read((uint8_t)(REG_RAM + address), buf, length);
    return true;
}

bool Ds1307Full::writeRam(uint8_t address, const uint8_t* data, size_t length) {
    if (!_ramRange(address, length)) return false;
    _connection.write((uint8_t)(REG_RAM + address), data, length);
    return true;
}
