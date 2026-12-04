#include "MAG3110.h"
#include <math.h>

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

static const float UT_PER_COUNT = 0.1f;
static const uint32_t TIMEOUT_MS = 100;
static const int32_t OFFSET_LIMIT = 10000;

MAG3110Full* MAG3110Full::_activeInstance = nullptr;

void MAG3110Minimal::_delay(uint32_t ms) { DELAY_MS(ms); }

bool MAG3110Minimal::_read_reg(uint8_t reg, uint8_t* buf, size_t len) {
    _connection.read(reg, buf, len);
    if (!_connection.ok()) { _error = ERR_BUS; return false; }
    return true;
}

bool MAG3110Minimal::_write_reg(uint8_t reg, uint8_t value) {
    _connection.write(reg, &value, 1);
    if (!_connection.ok()) { _error = ERR_BUS; return false; }
    return true;
}

bool MAG3110Minimal::init() {
    _error = 0;
    uint8_t id = 0;
    if (!_read_reg(REG_WHO_AM_I, &id, 1)) return false;
    if (id != WHO_AM_I_VALUE) { _error = ERR_ID; return false; }
    if (!_write_reg(REG_CTRL_REG2, CTRL2_AUTO_MRST_EN)) return false;
    uint8_t c = 0;
    if (!_read_reg(REG_CTRL_REG1, &c, 1)) return false;
    if (!_write_reg(REG_CTRL_REG1, (uint8_t)(c & ~CTRL1_AC))) return false;
    _fast = false;
    _rawMode = false;
    _timeoutMs = TIMEOUT_MS;
    return _write_reg(REG_CTRL_REG1, CTRL1_DEFAULT);
}

bool MAG3110Minimal::_wait_ready() {
    uint32_t waited = 0;
    for (;;) {
        uint8_t s = 0;
        if (!_read_reg(REG_DR_STATUS, &s, 1)) return false;
        if (s & DR_ZYXDR) return true;
        if (waited >= _timeoutMs) { _error = ERR_TIMEOUT; return false; }
        _delay(1);
        waited++;
    }
}

bool MAG3110Minimal::_read_data(int16_t raw[3]) {
    uint8_t d[6];
    if (_fast) {
        if (!_read_reg(REG_OUT_X_MSB, d, 3)) return false;
        for (int i = 0; i < 3; i++) raw[i] = (int16_t)((int8_t)d[i] * 256);
        return true;
    }
    if (!_read_reg(REG_OUT_X_MSB, d, 6)) return false;
    for (int i = 0; i < 3; i++) raw[i] = (int16_t)(((uint16_t)d[2 * i] << 8) | d[2 * i + 1]);
    return true;
}

bool MAG3110Minimal::_read_raw(int16_t raw[3]) {
    return _wait_ready() && _read_data(raw);
}

void MAG3110Minimal::_to_ut(const int16_t raw[3], float out[3]) {
    for (int i = 0; i < 3; i++) out[i] = (float)raw[i] * UT_PER_COUNT;
}

bool MAG3110Minimal::read_raw(int16_t& x, int16_t& y, int16_t& z) {
    _error = 0;
    int16_t raw[3];
    if (!_read_raw(raw)) return false;
    x = raw[0]; y = raw[1]; z = raw[2];
    return true;
}

bool MAG3110Minimal::read_field(float& x, float& y, float& z) {
    _error = 0;
    int16_t raw[3];
    if (!_read_raw(raw)) return false;
    float f[3];
    _to_ut(raw, f);
    x = f[0]; y = f[1]; z = f[2];
    return true;
}

bool MAG3110Full::_write_ctrl1(uint8_t value) {
    uint8_t c = 0;
    if (!_read_reg(REG_CTRL_REG1, &c, 1)) return false;
    if ((c & CTRL1_AC) && !_write_reg(REG_CTRL_REG1, (uint8_t)(c & ~CTRL1_AC))) return false;
    return _write_reg(REG_CTRL_REG1, value);
}

bool MAG3110Full::_write_ctrl2(uint8_t extra) {
    return _write_reg(REG_CTRL_REG2, (uint8_t)(CTRL2_AUTO_MRST_EN | (_rawMode ? CTRL2_RAW : 0) | extra));
}

static float odr_of(uint8_t dr, uint8_t os) { return 80.0f / (float)(1u << (dr + os)); }

bool MAG3110Full::set_rate(float odrHz, uint8_t oversampling) {
    _error = 0;
    uint8_t os;
    switch (oversampling) {
        case 16: os = 0; break;
        case 32: os = 1; break;
        case 64: os = 2; break;
        case 128: os = 3; break;
        default: _error = ERR_ARG; return false;
    }
    if (!(odrHz > 0.0f)) { _error = ERR_ARG; return false; }
    uint8_t best = 0;
    for (uint8_t dr = 1; dr < 8; dr++) {
        if (fabsf(odr_of(dr, os) - odrHz) < fabsf(odr_of(best, os) - odrHz)) best = dr;
    }
    uint8_t c = 0;
    if (!_read_reg(REG_CTRL_REG1, &c, 1)) return false;
    if (!_write_ctrl1((uint8_t)((best << 5) | (os << 3) | (c & (CTRL1_FR | CTRL1_AC))))) return false;
    uint32_t t = (uint32_t)(2000.0f / odr_of(best, os));
    _timeoutMs = t > TIMEOUT_MS ? t : TIMEOUT_MS;
    return true;
}

bool MAG3110Full::get_rate(float& odrHz, uint8_t& oversampling) {
    _error = 0;
    uint8_t c = 0;
    if (!_read_reg(REG_CTRL_REG1, &c, 1)) return false;
    uint8_t dr = c >> 5, os = (c >> 3) & 0x03;
    odrHz = odr_of(dr, os);
    oversampling = (uint8_t)(16u << os);
    return true;
}

bool MAG3110Full::standby() {
    _error = 0;
    uint8_t c = 0;
    if (!_read_reg(REG_CTRL_REG1, &c, 1)) return false;
    return _write_reg(REG_CTRL_REG1, (uint8_t)(c & ~(CTRL1_AC | CTRL1_TM)));
}

bool MAG3110Full::active() {
    _error = 0;
    uint8_t c = 0;
    if (!_read_reg(REG_CTRL_REG1, &c, 1)) return false;
    return _write_reg(REG_CTRL_REG1, (uint8_t)((c & ~CTRL1_TM) | CTRL1_AC));
}

bool MAG3110Full::trigger(float& x, float& y, float& z) {
    if (!standby()) return false;
    int16_t raw[3];
    if (!_read_data(raw)) return false;  // clear a stale ZYXDR
    uint8_t c = 0;
    if (!_read_reg(REG_CTRL_REG1, &c, 1)) return false;
    if (!_write_reg(REG_CTRL_REG1, (uint8_t)((c & ~CTRL1_AC) | CTRL1_TM))) return false;
    return read_field(x, y, z);
}

bool MAG3110Full::set_fast_read(bool on) {
    _error = 0;
    uint8_t c = 0;
    if (!_read_reg(REG_CTRL_REG1, &c, 1)) return false;
    c &= (uint8_t)~(CTRL1_TM | CTRL1_FR);
    if (on) c |= CTRL1_FR;
    if (!_write_ctrl1(c)) return false;
    _fast = on;
    return true;
}

bool MAG3110Full::set_raw_mode(bool raw) {
    _error = 0;
    _rawMode = raw;
    return _write_ctrl2(0);
}

bool MAG3110Full::_set_offsets(const int32_t off[3]) {
    uint8_t d[6];
    for (int i = 0; i < 3; i++) {
        if (off[i] < -OFFSET_LIMIT || off[i] > OFFSET_LIMIT) { _error = ERR_ARG; return false; }
        uint16_t w = (uint16_t)((uint16_t)(int16_t)off[i] << 1);
        d[2 * i] = (uint8_t)(w >> 8);
        d[2 * i + 1] = (uint8_t)w;
    }
    _connection.write(REG_OFF_X_MSB, d, 6);
    if (!_connection.ok()) { _error = ERR_BUS; return false; }
    return true;
}

bool MAG3110Full::set_offsets(int16_t x, int16_t y, int16_t z) {
    _error = 0;
    const int32_t off[3] = {x, y, z};
    return _set_offsets(off);
}

bool MAG3110Full::get_offsets(int16_t& x, int16_t& y, int16_t& z) {
    _error = 0;
    uint8_t d[6];
    if (!_read_reg(REG_OFF_X_MSB, d, 6)) return false;
    int16_t o[3];
    for (int i = 0; i < 3; i++) o[i] = (int16_t)((int16_t)(((uint16_t)d[2 * i] << 8) | d[2 * i + 1]) >> 1);
    x = o[0]; y = o[1]; z = o[2];
    return true;
}

bool MAG3110Full::calibrate_offsets(uint16_t samples, int16_t& x, int16_t& y, int16_t& z) {
    _error = 0;
    if (samples == 0) { _error = ERR_ARG; return false; }
    bool wasRaw = _rawMode;
    _rawMode = true;
    if (!_write_ctrl2(0)) { _rawMode = wasRaw; return false; }
    int32_t lo[3] = {32767, 32767, 32767}, hi[3] = {-32768, -32768, -32768};
    bool ok = true;
    for (uint16_t n = 0; n < samples && ok; n++) {
        int16_t raw[3];
        ok = _read_raw(raw);
        if (!ok) break;
        for (int i = 0; i < 3; i++) {
            if (raw[i] < lo[i]) lo[i] = raw[i];
            if (raw[i] > hi[i]) hi[i] = raw[i];
        }
    }
    int savedError = _error;
    _rawMode = wasRaw;
    bool restored = _write_ctrl2(0);
    if (!ok) { _error = savedError; return false; }
    if (!restored) return false;
    int32_t off[3];
    for (int i = 0; i < 3; i++) {
        int32_t v = (lo[i] + hi[i]) / 2;
        off[i] = v > OFFSET_LIMIT ? OFFSET_LIMIT : (v < -OFFSET_LIMIT ? -OFFSET_LIMIT : v);
    }
    if (!_set_offsets(off)) return false;
    x = (int16_t)off[0]; y = (int16_t)off[1]; z = (int16_t)off[2];
    return true;
}

bool MAG3110Full::read_temperature(float& celsius) {
    _error = 0;
    uint8_t t = 0;
    if (!_read_reg(REG_DIE_TEMP, &t, 1)) return false;
    celsius = (float)(int8_t)t;
    return true;
}

bool MAG3110Full::read_status(uint8_t& status) {
    _error = 0;
    return _read_reg(REG_DR_STATUS, &status, 1);
}

bool MAG3110Full::sensor_reset() {
    _error = 0;
    if (!_write_ctrl2(CTRL2_MAG_RST)) return false;
    uint32_t waited = 0;
    for (;;) {
        uint8_t c = 0;
        if (!_read_reg(REG_CTRL_REG2, &c, 1)) return false;
        if (!(c & CTRL2_MAG_RST)) return true;
        if (waited >= TIMEOUT_MS) { _error = ERR_TIMEOUT; return false; }
        _delay(1);
        waited++;
    }
}

bool MAG3110Full::who_am_i(uint8_t& id) {
    _error = 0;
    return _read_reg(REG_WHO_AM_I, &id, 1);
}

bool MAG3110Full::heading(float& heading) {
    float x, y, z;
    if (!read_field(x, y, z)) return false;
    heading = fmodf(atan2f(y, x) * 180.0f / 3.14159265358979f + 360.0f, 360.0f);
    return true;
}

bool MAG3110Full::poll_interrupt() {
    _error = 0;
    uint8_t s = 0;
    if (!_read_reg(REG_DR_STATUS, &s, 1)) return false;
    return (s & DR_ZYXDR) != 0;
}

void MAG3110Full::on_interrupt(void (*callback)(float, float, float), InputPin* intPin) {
    InputPin* pin = intPin ? intPin : _connection.intPin();
    if (!pin) return;  // INT1 not wired: the caller polls poll_interrupt()
    _callback = callback;
    _intPinUsed = pin;
    _activeInstance = this;
    pin->onEdge(&MAG3110Full::_edgeTrampoline, InputPin::kRising);
    int16_t raw[3];
    _read_data(raw);  // clear a pending INT1
}

void MAG3110Full::off_interrupt() {
    if (_intPinUsed) {
        _intPinUsed->offEdge(&MAG3110Full::_edgeTrampoline);
        _intPinUsed = nullptr;
    }
    _callback = nullptr;
    if (_activeInstance == this) _activeInstance = nullptr;
}

void MAG3110Full::_edgeTrampoline() {
    if (_activeInstance) _activeInstance->_handleEdge();
}

void MAG3110Full::_handleEdge() {
    int16_t raw[3];
    if (!_read_data(raw) || !_callback) return;
    float f[3];
    _to_ut(raw, f);
    _callback(f[0], f[1], f[2]);
}
