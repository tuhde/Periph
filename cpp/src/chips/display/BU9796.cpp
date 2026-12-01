#include "BU9796.h"
#include <string.h>

unsigned BU9796Minimal::waitPercent = 100;

#ifdef __linux__
#include <unistd.h>
static void periph_delay_ms(unsigned ms) { usleep(ms * 1000); }
#elif defined(__ZEPHYR__)
#include <zephyr/kernel.h>
static void periph_delay_ms(unsigned ms) { k_sleep(K_MSEC(ms)); }
#elif defined(ESP_PLATFORM)
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
static void periph_delay_ms(unsigned ms) { vTaskDelay(pdMS_TO_TICKS(ms) ? pdMS_TO_TICKS(ms) : 1); }
#elif __has_include(<stm32f4xx_hal.h>)
#include <stm32f4xx_hal.h>
static void periph_delay_ms(unsigned ms) { HAL_Delay(ms); }
#elif __has_include(<pico/time.h>)
#include <pico/time.h>
static void periph_delay_ms(unsigned ms) { sleep_ms(ms); }
#else
#include <Arduino.h>
static void periph_delay_ms(unsigned ms) { delay(ms); }
#endif

// Frame frequency (Hz) with its DISCTL P3 P2 code and FRSEL bit.
struct BU9796Rate { uint16_t hz; uint8_t code; uint8_t frsel; };
static const BU9796Rate BU9796_RATES[8] = {
    { 80, 0, 0 }, { 71, 1, 0 }, { 64, 2, 0 }, { 50, 3, 0 },
    { 233, 0, 1 }, { 197, 1, 1 }, { 160, 2, 1 }, { 122, 3, 1 },
};

static const BU9796Rate* bu9796Rate(uint16_t hz) {
    for (const BU9796Rate& r : BU9796_RATES) if (r.hz == hz) return &r;
    return nullptr;
}

// BU9796Minimal

void BU9796Minimal::_wait(unsigned ms) {
    unsigned scaled = (unsigned)((unsigned long)ms * waitPercent / 100);
    if (scaled) periph_delay_ms(scaled);
}

uint8_t BU9796Minimal::_icset() const {
    return ICSET | (_frameInversion ? ICSET_FRAME_INV : 0) | (_display ? ICSET_DISPLAY_ON : 0);
}

void BU9796Minimal::_resetState() {
    _display = false;
    _frameInversion = true;
    _evr = 0;
    _duty8 = true;
    _hz = 80;
}

bool BU9796Minimal::_writeData(uint8_t address, const uint8_t* data, size_t len) {
    uint8_t buf[1 + SEGMENTS];
    buf[0] = address;  // ADSET with C = 0: display data follows
    memcpy(buf + 1, data, len);
    _connection.write(buf, 1 + len);
    return _connection.ok();
}

bool BU9796Minimal::init() {
    memset(_shadow, 0, sizeof(_shadow));
    _resetState();
    _display = true;
    uint8_t seq[5 + SEGMENTS] = { ICSET_RESET, DISCTL, EVRSET, MODESET, 0x00 };
    _connection.write(seq, sizeof(seq));
    if (!_connection.ok()) return false;
    uint8_t on = _icset();
    _connection.write(&on, 1);
    if (!_connection.ok()) return false;
    _wait(_frameWaitMs(_hz));
    return true;
}

bool BU9796Minimal::clear() {
    memset(_shadow, 0, sizeof(_shadow));
    return _writeData(0, _shadow, SEGMENTS);
}

bool BU9796Minimal::writeRaw(uint8_t address, const uint8_t* data, size_t len) {
    if (address >= SEGMENTS || address + len > SEGMENTS) return false;
    memcpy(_shadow + address, data, len);
    return _writeData(address, data, len);
}

bool BU9796Minimal::setSegment(uint8_t seg, uint8_t com, bool on) {
    if (seg >= SEGMENTS || com >= COMMONS) return false;
    if (on) _shadow[seg] |= (uint8_t)(1u << com);
    else _shadow[seg] &= (uint8_t)~(1u << com);
    return _writeData(seg, &_shadow[seg], 1);
}

bool BU9796Minimal::update() {
    return _writeData(0, _shadow, SEGMENTS);
}

// BU9796Full

bool BU9796Full::_command(uint8_t cmd) {
    _connection.write(&cmd, 1);
    return _connection.ok();
}

uint8_t BU9796Full::_modeset() const {
    return MODESET | (uint8_t)(bu9796Rate(_hz)->frsel << 1) | (_duty8 ? 0 : 1);
}

bool BU9796Full::displayOn() {
    _display = true;
    if (!_command(_icset())) return false;
    _wait(_frameWaitMs(_hz));
    return true;
}

bool BU9796Full::displayOff() {
    _display = false;
    return _command(_icset());
}

bool BU9796Full::setContrast(uint8_t evr) {
    if (evr > 31) return false;
    _evr = evr;
    return _command(EVRSET | evr);
}

bool BU9796Full::setDuty(bool duty8) {
    _duty8 = duty8;
    return _command(_modeset());
}

bool BU9796Full::setFrameRate(uint16_t hz) {
    const BU9796Rate* r = bu9796Rate(hz);
    if (!r) return false;
    _hz = hz;
    uint8_t cmds[2] = { (uint8_t)(DISCTL | (r->code << 2)), _modeset() };
    _connection.write(cmds, 2);
    return _connection.ok();
}

bool BU9796Full::setInversion(bool line) {
    _frameInversion = !line;
    return _command(_icset());
}

bool BU9796Full::allPixels(AllPixels mode) {
    if (mode != PIXELS_NORMAL && mode != PIXELS_ON && mode != PIXELS_OFF) return false;
    return _command(APCTL | mode);
}

bool BU9796Full::softwareReset() {
    if (!_command(ICSET_RESET)) return false;
    _resetState();
    return true;
}

int BU9796Full::readRegister(uint8_t which) {
    if (which != 1 && which != 2) return -1;
    if (!_command(ADSET_READ | (which == 1 ? 0x0F : 0x10))) return -1;
    uint8_t value = 0;
    _connection.read(&value, 1);
    return _connection.ok() ? value : -1;
}

bool BU9796Full::getPixel(uint8_t seg, uint8_t com) const {
    if (seg >= SEGMENTS || com >= COMMONS) return false;
    return (_shadow[seg] >> com) & 1;
}
