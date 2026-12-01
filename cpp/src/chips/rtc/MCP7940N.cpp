#include "MCP7940N.h"

static const uint8_t CTRL_OUT = 0x80;
static const uint8_t CTRL_SQWEN = 0x40;
static const uint8_t CTRL_ALM1EN = 0x20;
static const uint8_t CTRL_ALM0EN = 0x10;
static const uint8_t CTRL_EXTOSC = 0x08;
static const uint8_t CTRL_CRSTRIM = 0x04;
static const uint8_t CTRL_SQWFS = 0x03;

static const uint8_t ALMPOL = 0x80;
static const uint8_t ALMMSK = 0x70;
static const uint8_t ALMIF = 0x08;
static const uint8_t TRIM_SIGN = 0x80;

static uint8_t bcdToInt(uint8_t b) { return (uint8_t)((b >> 4) * 10 + (b & 0x0F)); }
static uint8_t intToBcd(uint8_t v) { return (uint8_t)(((v / 10) << 4) | (v % 10)); }

static uint8_t hourFromReg(uint8_t b) {
    if (b & 0x40) return (uint8_t)(bcdToInt(b & 0x1F) % 12 + ((b & 0x20) ? 12 : 0));  // 12-hour, bit 5 = PM
    return bcdToInt(b & 0x3F);
}

static uint8_t weekdayFromReg(uint8_t b) { return (uint8_t)(((b & 0x07) + 6) % 7); }

// MCP7940NMinimal

MCP7940NMinimal::MCP7940NMinimal(RegisterConnection& connection) : _connection(connection) {
    _readReg(REG_RTCSEC);
    bool ok = _connection.ok();
    _readReg(REG_RTCWKDAY);
    _valid = ok && _connection.ok();
}

uint8_t MCP7940NMinimal::_readReg(uint8_t reg) {
    uint8_t value = 0;
    _connection.read(reg, &value, 1);
    return value;
}

void MCP7940NMinimal::_writeReg(uint8_t reg, uint8_t value) { _connection.write(reg, &value, 1); }

void MCP7940NMinimal::_updateReg(uint8_t reg, uint8_t clear, uint8_t set) {
    _writeReg(reg, (uint8_t)((_readReg(reg) & (uint8_t)~clear) | set));
}

void MCP7940NMinimal::getDatetime(DateTime& dt) {
    uint8_t b[7];
    _connection.read(REG_RTCSEC, b, 7);
    dt.second = bcdToInt(b[0] & 0x7F);
    dt.minute = bcdToInt(b[1] & 0x7F);
    dt.hour = hourFromReg(b[2]);
    dt.weekday = weekdayFromReg(b[3]);
    dt.day = bcdToInt(b[4] & 0x3F);
    dt.month = bcdToInt(b[5] & 0x1F);
    dt.year = (uint16_t)(2000 + bcdToInt(b[6]));
}

bool MCP7940NMinimal::setDatetime(const DateTime& dt) {
    if (dt.year < 2000 || dt.year > 2099 || dt.month < 1 || dt.month > 12 || dt.day < 1 || dt.day > 31 ||
        dt.weekday > 6 || dt.hour > 23 || dt.minute > 59 || dt.second > 59)
        return false;
    uint8_t vbaten = _readReg(REG_RTCWKDAY) & BIT_VBATEN;
    uint8_t b[7] = {
        (uint8_t)(BIT_ST | intToBcd(dt.second)), intToBcd(dt.minute), intToBcd(dt.hour),
        (uint8_t)(vbaten | (dt.weekday + 1)), intToBcd(dt.day), intToBcd(dt.month),
        intToBcd((uint8_t)(dt.year - 2000)),
    };
    _connection.write(REG_RTCSEC, b, 7);
    return true;
}

// MCP7940NFull

MCP7940NFull* MCP7940NFull::_activeInstance = nullptr;

bool MCP7940NFull::oscillatorRunning() { return (_readReg(REG_RTCWKDAY) & BIT_OSCRUN) != 0; }

void MCP7940NFull::startOscillator() { _updateReg(REG_RTCSEC, 0, BIT_ST); }

void MCP7940NFull::stopOscillator() { _updateReg(REG_RTCSEC, BIT_ST, 0); }

void MCP7940NFull::enableBattery(bool on) {
    _updateReg(REG_RTCWKDAY, BIT_VBATEN | BIT_PWRFAIL, on ? BIT_VBATEN : 0);
}

bool MCP7940NFull::powerFailed() { return (_readReg(REG_RTCWKDAY) & BIT_PWRFAIL) != 0; }

void MCP7940NFull::readPowerFailTimes(PowerFailTime& powerDown, PowerFailTime& powerUp) {
    uint8_t b[8];
    _connection.read(REG_PWRDN, b, 8);
    PowerFailTime* stamps[2] = {&powerDown, &powerUp};
    for (uint8_t i = 0; i < 2; i++) {
        const uint8_t* r = b + 4 * i;
        stamps[i]->minute = bcdToInt(r[0] & 0x7F);
        stamps[i]->hour = hourFromReg(r[1]);
        stamps[i]->day = bcdToInt(r[2] & 0x3F);
        stamps[i]->month = bcdToInt(r[3] & 0x1F);
    }
}

void MCP7940NFull::clearPowerFail() { _updateReg(REG_RTCWKDAY, BIT_PWRFAIL, 0); }

bool MCP7940NFull::isLeapYear() { return (_readReg(REG_RTCMTH) & BIT_LPYR) != 0; }

bool MCP7940NFull::setAlarm(uint8_t index, const Alarm& a) {
    if (index > 1 || a.second > 59 || a.minute > 59 || a.hour > 23 || a.weekday > 6 || a.date < 1 ||
        a.date > 31 || a.month < 1 || a.month > 12 || (a.match > MATCH_DATE && a.match != MATCH_ALL))
        return false;
    uint8_t pol = a.activeHigh ? ALMPOL : 0;
    uint8_t wkday = (uint8_t)((a.match << 4) | (a.weekday + 1));
    if (index == 0)
        wkday |= pol;
    else
        _updateReg(REG_ALM0 + 3, ALMPOL, pol);
    uint8_t b[6] = {intToBcd(a.second), intToBcd(a.minute), intToBcd(a.hour), wkday, intToBcd(a.date),
                    intToBcd(a.month)};
    _connection.write(index == 0 ? REG_ALM0 : REG_ALM1, b, 6);
    _updateReg(REG_CONTROL, CTRL_SQWEN, index == 0 ? CTRL_ALM0EN : CTRL_ALM1EN);
    return true;
}

bool MCP7940NFull::getAlarm(uint8_t index, Alarm& a) {
    if (index > 1) return false;
    uint8_t b[6];
    _connection.read(index == 0 ? REG_ALM0 : REG_ALM1, b, 6);
    uint8_t ctrl = _readReg(REG_CONTROL);
    a.second = bcdToInt(b[0] & 0x7F);
    a.minute = bcdToInt(b[1] & 0x7F);
    a.hour = hourFromReg(b[2]);
    a.weekday = weekdayFromReg(b[3]);
    a.date = bcdToInt(b[4] & 0x3F);
    a.month = bcdToInt(b[5] & 0x1F);
    a.match = (uint8_t)((b[3] & ALMMSK) >> 4);
    a.activeHigh = (b[3] & ALMPOL) != 0;
    a.flag = (b[3] & ALMIF) != 0;
    a.enabled = (ctrl & (index == 0 ? CTRL_ALM0EN : CTRL_ALM1EN)) != 0;
    return true;
}

bool MCP7940NFull::disableAlarm(uint8_t index) {
    if (index > 1) return false;
    _updateReg(REG_CONTROL, index == 0 ? CTRL_ALM0EN : CTRL_ALM1EN, 0);
    return true;
}

bool MCP7940NFull::alarmFlag(uint8_t index) {
    if (index > 1) return false;
    return (_readReg((uint8_t)((index == 0 ? REG_ALM0 : REG_ALM1) + 3)) & ALMIF) != 0;
}

bool MCP7940NFull::clearAlarmFlag(uint8_t index) {
    if (index > 1) return false;
    _updateReg((uint8_t)((index == 0 ? REG_ALM0 : REG_ALM1) + 3), ALMIF, 0);
    return true;
}

bool MCP7940NFull::setSquareWave(uint32_t frequencyHz) {
    uint8_t bits;
    switch (frequencyHz) {
        case 0: _updateReg(REG_CONTROL, CTRL_SQWEN, 0); return true;
        case 1: bits = CTRL_SQWEN | 0x00; break;
        case 4096: bits = CTRL_SQWEN | 0x01; break;
        case 8192: bits = CTRL_SQWEN | 0x02; break;
        case 32768: bits = CTRL_SQWEN | 0x03; break;
        case 64: bits = CTRL_SQWEN | CTRL_CRSTRIM; break;
        default: return false;
    }
    _updateReg(REG_CONTROL, CTRL_SQWEN | CTRL_ALM0EN | CTRL_ALM1EN | CTRL_CRSTRIM | CTRL_SQWFS, bits);
    return true;
}

void MCP7940NFull::setOutput(bool level) { _updateReg(REG_CONTROL, CTRL_OUT, level ? CTRL_OUT : 0); }

bool MCP7940NFull::setTrim(float ppm, bool coarse) {
    float step = coarse ? TRIM_COARSE_PPM : TRIM_FINE_PPM;
    float steps = (ppm < 0 ? -ppm : ppm) / step + 0.5f;
    if (!(steps < 128.0f)) return false;
    uint8_t n = (uint8_t)steps;
    _writeReg(REG_OSCTRIM, (uint8_t)((ppm > 0 ? TRIM_SIGN : 0) | n));
    _updateReg(REG_CONTROL, CTRL_CRSTRIM, coarse ? CTRL_CRSTRIM : 0);
    return true;
}

float MCP7940NFull::getTrim() {
    uint8_t t = _readReg(REG_OSCTRIM);
    float step = (_readReg(REG_CONTROL) & CTRL_CRSTRIM) ? TRIM_COARSE_PPM : TRIM_FINE_PPM;
    return ((t & TRIM_SIGN) ? 1.0f : -1.0f) * (float)(t & 0x7F) * step;
}

void MCP7940NFull::useExternalClock(bool on) { _updateReg(REG_CONTROL, CTRL_EXTOSC, on ? CTRL_EXTOSC : 0); }

bool MCP7940NFull::readSram(uint8_t address, uint8_t* data, uint8_t length) {
    if (address >= SRAM_SIZE || length == 0 || length > SRAM_SIZE - address) return false;
    _connection.read((uint8_t)(REG_SRAM + address), data, length);
    return true;
}

bool MCP7940NFull::writeSram(uint8_t address, const uint8_t* data, uint8_t length) {
    if (address >= SRAM_SIZE || length == 0 || length > SRAM_SIZE - address) return false;
    _connection.write((uint8_t)(REG_SRAM + address), data, length);
    return true;
}

void MCP7940NFull::onInterrupt(void (*callback)(uint8_t flags), InputPin* intPin) {
    _callback = callback;
    InputPin* pin = intPin ? intPin : _connection.intPin();
    _intPinUsed = pin;
    if (!pin) return;
    _activeInstance = this;
    bool rising = (_readReg(REG_ALM0 + 3) & ALMPOL) != 0;
    pin->onEdge(&MCP7940NFull::_edgeTrampoline, rising ? InputPin::kRising : InputPin::kFalling);
}

void MCP7940NFull::offInterrupt() {
    if (_intPinUsed) {
        _intPinUsed->offEdge(&MCP7940NFull::_edgeTrampoline);
        _intPinUsed = nullptr;
    }
    _callback = nullptr;
}

uint8_t MCP7940NFull::pollInterrupt() {
    uint8_t flags = 0;
    const uint8_t regs[2] = {REG_ALM0 + 3, REG_ALM1 + 3};
    for (uint8_t i = 0; i < 2; i++) {
        uint8_t value = _readReg(regs[i]);
        if (value & ALMIF) {
            flags |= (uint8_t)(1u << i);
            _writeReg(regs[i], (uint8_t)(value & (uint8_t)~ALMIF));
        }
    }
    return flags;
}

static uint8_t enableBits(uint8_t source) {
    return (uint8_t)(((source & MCP7940NFull::SOURCE_ALARM0) ? CTRL_ALM0EN : 0) |
                     ((source & MCP7940NFull::SOURCE_ALARM1) ? CTRL_ALM1EN : 0));
}

bool MCP7940NFull::enableInterrupt(uint8_t source) {
    if (source == 0 || (source & (uint8_t)~(SOURCE_ALARM0 | SOURCE_ALARM1))) return false;
    _updateReg(REG_CONTROL, CTRL_SQWEN, enableBits(source));
    return true;
}

bool MCP7940NFull::disableInterrupt(uint8_t source) {
    if (source == 0 || (source & (uint8_t)~(SOURCE_ALARM0 | SOURCE_ALARM1))) return false;
    _updateReg(REG_CONTROL, (uint8_t)(CTRL_SQWEN | enableBits(source)), 0);
    return true;
}

void MCP7940NFull::_edgeTrampoline() {
    if (_activeInstance) _activeInstance->_handleEdge();
}

void MCP7940NFull::_handleEdge() {
    uint8_t flags = pollInterrupt();
    if (flags && _callback) _callback(flags);
}
