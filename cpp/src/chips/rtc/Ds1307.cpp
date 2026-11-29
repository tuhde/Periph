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
