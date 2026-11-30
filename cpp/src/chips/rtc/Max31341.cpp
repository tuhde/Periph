#include "Max31341.h"

#if defined(__linux__)
#include <unistd.h>
#define DELAY_MS(ms) usleep((ms) * 1000)
#elif defined(__ZEPHYR__)
#include <zephyr/kernel.h>
#define DELAY_MS(ms) k_sleep(K_MSEC(ms))
#elif defined(ESP_PLATFORM)
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#define DELAY_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms) > 0 ? pdMS_TO_TICKS(ms) : 1)
#elif __has_include(<stm32f4xx_hal.h>)
#include <stm32f4xx_hal.h>
#define DELAY_MS(ms) HAL_Delay(ms)
#elif __has_include(<pico/time.h>)
#include <pico/time.h>
#define DELAY_MS(ms) sleep_ms(ms)
#else
#include <Arduino.h>
#define DELAY_MS(ms) delay(ms)
#endif

static const uint8_t REVID = 0x1;
static const uint32_t SET_RTC_MS = 10;

static const uint8_t POL_AIP = 0x40;
static const uint8_t POL_EIP1 = 0x20;
static const uint8_t TMR_TPAUSE = 0x20;
static const uint8_t TMR_TE = 0x10;
static const uint8_t TMR_TRPT = 0x04;
static const uint8_t SYNC_EXT_1HZ = 0x00;
static const uint8_t SYNC_EXT_FAST = 0x01;
static const uint8_t SYNC_INTERNAL = 0x02;
static const uint8_t TRICKLE_DIODE = 0x04;
static const uint8_t SOURCE_MASK = 0x37;

static uint8_t bcdToInt(uint8_t b) { return (uint8_t)((b >> 4) * 10 + (b & 0x0F)); }
static uint8_t intToBcd(uint8_t v) { return (uint8_t)(((v / 10) << 4) | (v % 10)); }

// Max31341Minimal

Max31341Minimal::Max31341Minimal(RegisterConnection& connection) : _connection(connection) {
    if ((_readReg(REG_REVID) >> 4) != REVID) return;
    _valid = true;
    uint8_t cfg1 = _readReg(REG_CONFIG1);
    if (!(cfg1 & CFG1_SWRSTN) || (cfg1 & CFG1_OSCONZ))
        _writeReg(REG_CONFIG1, (uint8_t)((cfg1 | CFG1_SWRSTN) & (uint8_t)~CFG1_OSCONZ));
    uint8_t cfg2 = _readReg(REG_CONFIG2);
    if (!(cfg2 & CFG2_RD_RTC)) _writeReg(REG_CONFIG2, (uint8_t)(cfg2 | CFG2_RD_RTC));
}

void Max31341Minimal::_delay(uint32_t ms) { DELAY_MS(ms); }

uint8_t Max31341Minimal::_readReg(uint8_t reg) {
    uint8_t value = 0;
    _connection.read(reg, &value, 1);
    return value;
}

void Max31341Minimal::_writeReg(uint8_t reg, uint8_t value) { _connection.write(reg, &value, 1); }

void Max31341Minimal::_updateReg(uint8_t reg, uint8_t clear, uint8_t set) {
    _writeReg(reg, (uint8_t)((_readReg(reg) & (uint8_t)~clear) | set));
}

void Max31341Minimal::getDatetime(DateTime& dt) {
    uint8_t b[7];
    _connection.read(REG_SECONDS, b, 7);
    dt.second = bcdToInt(b[0] & 0x7F);
    dt.minute = bcdToInt(b[1] & 0x7F);
    dt.hour = bcdToInt(b[2] & 0x3F);
    dt.weekday = b[3] & 0x07;
    dt.day = bcdToInt(b[4] & 0x3F);
    dt.month = bcdToInt(b[5] & 0x1F);
    dt.year = (uint16_t)(2000 + bcdToInt(b[6]) + ((b[5] & 0x80) ? 100 : 0));
}

bool Max31341Minimal::setDatetime(const DateTime& dt) {
    if (dt.year < 2000 || dt.year > 2199 || dt.month < 1 || dt.month > 12 || dt.day < 1 || dt.day > 31 ||
        dt.weekday < 1 || dt.weekday > 7 || dt.hour > 23 || dt.minute > 59 || dt.second > 59)
        return false;
    uint8_t b[7] = {intToBcd(dt.second), intToBcd(dt.minute), intToBcd(dt.hour), dt.weekday,
                    intToBcd(dt.day), (uint8_t)((dt.year >= 2100 ? 0x80 : 0x00) | intToBcd(dt.month)),
                    intToBcd((uint8_t)(dt.year % 100))};
    _connection.write(REG_SECONDS, b, 7);
    uint8_t cfg2 = (uint8_t)(_readReg(REG_CONFIG2) & (uint8_t)~CFG2_SET_RTC);
    _writeReg(REG_CONFIG2, (uint8_t)(cfg2 | CFG2_SET_RTC));
    _delay(SET_RTC_MS);
    _writeReg(REG_CONFIG2, cfg2);
    return true;
}

// Max31341Full

Max31341Full* Max31341Full::_activeInstance = nullptr;

uint8_t Max31341Full::_readStatus() {
    _pending |= _readReg(REG_INT_STATUS);
    return _pending;
}

bool Max31341Full::_takeFlag(uint8_t mask) {
    bool flag = (_readStatus() & mask) != 0;
    _pending &= (uint8_t)~mask;
    return flag;
}

bool Max31341Full::oscillatorStopped() { return _takeFlag(STATUS_OSC_STOP); }

void Max31341Full::startOscillator() { _updateReg(REG_CONFIG1, CFG1_OSCONZ, 0); }

void Max31341Full::stopOscillator() { _updateReg(REG_CONFIG1, 0, CFG1_OSCONZ); }

void Max31341Full::softReset() {
    uint8_t cfg1 = _readReg(REG_CONFIG1);
    _writeReg(REG_CONFIG1, (uint8_t)(cfg1 & (uint8_t)~CFG1_SWRSTN));
    _writeReg(REG_CONFIG1, (uint8_t)(cfg1 | CFG1_SWRSTN));
}

bool Max31341Full::setAlarm(uint8_t index, const Alarm& alarm) {
    if (index != 1 && index != 2) return false;
    if (index == 2 && alarm.second != ANY) return false;
    if (alarm.day != ANY && alarm.date != ANY) return false;
    if ((alarm.second != ANY && (alarm.second < 0 || alarm.second > 59)) ||
        (alarm.minute != ANY && (alarm.minute < 0 || alarm.minute > 59)) ||
        (alarm.hour != ANY && (alarm.hour < 0 || alarm.hour > 23)) ||
        (alarm.day != ANY && (alarm.day < 1 || alarm.day > 7)) ||
        (alarm.date != ANY && (alarm.date < 1 || alarm.date > 31)))
        return false;
    int8_t daydate = alarm.day != ANY ? alarm.day : alarm.date;
    int8_t fields[4] = {alarm.second, alarm.minute, alarm.hour, daydate};
    const int8_t* f = index == 1 ? fields : fields + 1;
    uint8_t n = index == 1 ? 4 : 3;
    bool masked = false;
    for (uint8_t i = 0; i < n; i++) {
        if (f[i] == ANY) masked = true;
        else if (masked) return false;  // fields must be given from the lowest up
    }
    uint8_t regs[4];
    for (uint8_t i = 0; i < n; i++) {
        if (f[i] == ANY) regs[i] = 0x80;
        else if (i == n - 1) regs[i] = (uint8_t)((alarm.day != ANY ? 0x40 : 0x00) | intToBcd((uint8_t)f[i]));
        else regs[i] = intToBcd((uint8_t)f[i]);
    }
    _connection.write(index == 1 ? REG_ALM1_SEC : REG_ALM2_MIN, regs, n);
    _updateReg(REG_INT_EN, 0, index == 1 ? SOURCE_ALARM1 : SOURCE_ALARM2);
    return true;
}

bool Max31341Full::getAlarm(uint8_t index, Alarm& alarm) {
    if (index != 1 && index != 2) return false;
    uint8_t b[4] = {0x80, 0, 0, 0};
    if (index == 1) _connection.read(REG_ALM1_SEC, b, 4);
    else _connection.read(REG_ALM2_MIN, b + 1, 3);
    alarm.second = (b[0] & 0x80) ? ANY : (int8_t)bcdToInt(b[0] & 0x7F);
    alarm.minute = (b[1] & 0x80) ? ANY : (int8_t)bcdToInt(b[1] & 0x7F);
    alarm.hour = (b[2] & 0x80) ? ANY : (int8_t)bcdToInt(b[2] & 0x3F);
    int8_t dd = (b[3] & 0x80) ? ANY : (int8_t)bcdToInt(b[3] & 0x3F);
    bool dy = (b[3] & 0x40) != 0;
    alarm.day = dy ? dd : ANY;
    alarm.date = dy ? ANY : dd;
    return true;
}

bool Max31341Full::disableAlarm(uint8_t index) {
    if (index != 1 && index != 2) return false;
    _updateReg(REG_INT_EN, index == 1 ? SOURCE_ALARM1 : SOURCE_ALARM2, 0);
    return true;
}

bool Max31341Full::alarmFlag(uint8_t index) {
    if (index != 1 && index != 2) return false;
    return _takeFlag(index == 1 ? SOURCE_ALARM1 : SOURCE_ALARM2);
}

uint8_t Max31341Full::clearFlags() {
    uint8_t status = _readStatus();
    _pending = 0;
    return status;
}

bool Max31341Full::setSquareWave(uint32_t frequencyHz) {
    uint8_t rs;
    switch (frequencyHz) {
        case 0:     _updateReg(REG_CONFIG1, 0, CFG1_INTCN); return true;
        case 1:     rs = 0x00; break;
        case 4096:  rs = 0x02; break;
        case 8192:  rs = 0x04; break;
        case 32768: rs = 0x06; break;
        default:    return false;
    }
    _updateReg(REG_CONFIG1, CFG1_INTCN | CFG1_RS, rs);
    return true;
}

bool Max31341Full::setExternalClock(uint32_t frequencyHz) {
    uint8_t clksel;
    switch (frequencyHz) {
        case 0:
            _updateReg(REG_CONFIG1, CFG1_ECLK, 0);
            _writeReg(REG_CLOCK_SYNC, SYNC_INTERNAL);
            return true;
        case 1:     clksel = 0x00; break;
        case 50:    clksel = 0x10; break;
        case 60:    clksel = 0x20; break;
        case 32768: clksel = 0x30; break;
        default:    return false;
    }
    _writeReg(REG_CLOCK_SYNC, frequencyHz == 1 ? SYNC_EXT_1HZ : SYNC_EXT_FAST);
    _updateReg(REG_CONFIG1, CFG1_CLKSEL, (uint8_t)(CFG1_ECLK | clksel));
    return true;
}

bool Max31341Full::setTimer(uint8_t count, uint16_t frequencyHz, bool repeat) {
    uint8_t tfs;
    switch (frequencyHz) {
        case 1024: tfs = 0x00; break;
        case 256:  tfs = 0x01; break;
        case 64:   tfs = 0x02; break;
        case 16:   tfs = 0x03; break;
        default:   return false;
    }
    if (count < 1) return false;
    uint8_t cfg = (uint8_t)(tfs | (repeat ? TMR_TRPT : 0));
    _writeReg(REG_TIMER_CONFIG, cfg);
    _writeReg(REG_TIMER_INIT, count);
    _writeReg(REG_TIMER_CONFIG, (uint8_t)(cfg | TMR_TE));
    return true;
}

void Max31341Full::pauseTimer() { _updateReg(REG_TIMER_CONFIG, 0, TMR_TPAUSE); }

void Max31341Full::resumeTimer() { _updateReg(REG_TIMER_CONFIG, TMR_TPAUSE, 0); }

void Max31341Full::stopTimer() { _updateReg(REG_TIMER_CONFIG, TMR_TE | TMR_TPAUSE, 0); }

uint8_t Max31341Full::readTimer() { return _readReg(REG_TIMER_COUNT); }

bool Max31341Full::setComparator(float thresholdV, bool rising) {
    static const float volts[4] = {1.3f, 1.7f, 2.0f, 2.2f};
    int found = -1;
    for (int i = 0; i < 4; i++) {
        float d = thresholdV - volts[i];
        if (d > -0.05f && d < 0.05f) found = i;
    }
    if (found < 0) return false;
    _updateReg(REG_PWR_MGMT, 0x03, 0x00);
    _updateReg(REG_CONFIG2, CFG2_BREF, (uint8_t)(found << 4));
    _updateReg(REG_INT_POLARITY, POL_AIP, rising ? POL_AIP : 0);
    return true;
}

bool Max31341Full::setPowerManagement(int8_t supply) {
    uint8_t value;
    switch (supply) {
        case SUPPLY_AUTO:   value = 0x01; break;
        case SUPPLY_VCC:    value = 0x05; break;
        case SUPPLY_BACKUP: value = 0x0D; break;
        default:            return false;
    }
    _writeReg(REG_PWR_MGMT, value);
    return true;
}

bool Max31341Full::setTrickleCharger(uint8_t resistorKohm, bool diode) {
    uint8_t value;
    switch (resistorKohm) {
        case 0:  _writeReg(REG_TRICKLE, 0x00); return true;
        case 3:  value = 0x08; break;
        case 6:  value = 0x0A; break;
        case 11: value = 0x0B; break;
        default: return false;
    }
    _writeReg(REG_TRICKLE, (uint8_t)(value | (diode ? TRICKLE_DIODE : 0)));
    return true;
}

void Max31341Full::setDigitalInterruptPolarity(bool rising) {
    _updateReg(REG_INT_POLARITY, POL_EIP1, rising ? POL_EIP1 : 0);
}

void Max31341Full::setTimeout(bool enabled) {
    _updateReg(REG_CONFIG2, CFG2_I2C_TIMEOUT, enabled ? CFG2_I2C_TIMEOUT : 0);
}

void Max31341Full::enterDataRetention() {
    _updateReg(REG_CONFIG2, 0, CFG2_DATA_RETEN);
    _updateReg(REG_CONFIG1, 0, CFG1_OSCONZ);
}

void Max31341Full::exitDataRetention() {
    _updateReg(REG_CONFIG2, CFG2_DATA_RETEN, 0);
    _updateReg(REG_CONFIG1, CFG1_OSCONZ, 0);
}

bool Max31341Full::readRam(uint8_t address, uint8_t* data, uint8_t length) {
    if (address >= RAM_SIZE || length < 1 || length > RAM_SIZE - address) return false;
    _connection.read((uint8_t)(REG_RAM + address), data, length);
    return true;
}

bool Max31341Full::writeRam(uint8_t address, const uint8_t* data, uint8_t length) {
    if (address >= RAM_SIZE || length < 1 || length > RAM_SIZE - address) return false;
    _connection.write((uint8_t)(REG_RAM + address), data, length);
    return true;
}

uint8_t Max31341Full::revision() { return (uint8_t)(_readReg(REG_REVID) >> 4); }

void Max31341Full::onInterrupt(void (*callback)(uint8_t status), InputPin* intPin) {
    _callback = callback;
    InputPin* pin = intPin ? intPin : _connection.intPin();
    _intPinUsed = pin;
    if (!pin) return;
    _activeInstance = this;
    pin->onEdge(&Max31341Full::_edgeTrampoline, InputPin::kFalling);
}

void Max31341Full::offInterrupt() {
    if (_intPinUsed) {
        _intPinUsed->offEdge(&Max31341Full::_edgeTrampoline);
        _intPinUsed = nullptr;
    }
    _callback = nullptr;
}

uint8_t Max31341Full::pollInterrupt() { return clearFlags(); }

bool Max31341Full::enableInterrupt(uint8_t source) {
    if (source == 0 || (source & (uint8_t)~SOURCE_MASK)) return false;
    _updateReg(REG_INT_EN, 0, source);
    _updateReg(REG_CONFIG1, 0, CFG1_INTCN);
    return true;
}

bool Max31341Full::disableInterrupt(uint8_t source) {
    if (source == 0 || (source & (uint8_t)~SOURCE_MASK)) return false;
    _updateReg(REG_INT_EN, source, 0);
    return true;
}

void Max31341Full::_edgeTrampoline() {
    if (_activeInstance) _activeInstance->_handleEdge();
}

void Max31341Full::_handleEdge() {
    uint8_t status = pollInterrupt();
    if (status && _callback) _callback(status);
}
