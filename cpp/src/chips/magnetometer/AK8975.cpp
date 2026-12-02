#include "AK8975.h"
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

static const uint8_t ST1_DRDY = 0x01;
static const uint8_t ST2_HOFL = 0x08;
static const uint8_t ST2_DERR = 0x04;
static const uint8_t ASTC_SELF = 0x40;
static const uint8_t I2CDIS_KEY = 0x1B;
static const float UT_PER_COUNT = 0.3f;
static const uint32_t TIMEOUT_MS = 20;

constexpr uint8_t AK8975Minimal::REG_HXL;

void AK8975Minimal::_delay(uint32_t ms) { DELAY_MS(ms); }

bool AK8975Minimal::_read_reg(uint8_t reg, uint8_t* buf, size_t len) {
    _connection.read(reg, buf, len);
    if (!_connection.ok()) { _error = ERR_BUS; return false; }
    return true;
}

bool AK8975Minimal::_write_reg(uint8_t reg, uint8_t value) {
    _connection.write(reg, &value, 1);
    if (!_connection.ok()) { _error = ERR_BUS; return false; }
    return true;
}

bool AK8975Minimal::init() {
    _error = 0;
    uint8_t wia = 0;
    if (!_read_reg(REG_WIA, &wia, 1)) return false;
    if (wia != WIA_VALUE) { _error = ERR_ID; return false; }
    if (!_write_reg(REG_CNTL, MODE_POWER_DOWN)) return false;
    _wait(1);
    if (!_write_reg(REG_CNTL, MODE_FUSE_ROM)) return false;
    _wait(1);
    uint8_t asa[3];
    if (!_read_reg(REG_ASAX, asa, 3)) return false;
    _asa[0] = asa[0]; _asa[1] = asa[1]; _asa[2] = asa[2];
    if (!_write_reg(REG_CNTL, MODE_POWER_DOWN)) return false;
    _wait(1);
    return true;
}

bool AK8975Minimal::_wait_drdy() {
    uint32_t waited = 0;
    for (;;) {
        uint8_t st1 = 0;
        if (!_read_reg(REG_ST1, &st1, 1)) return false;
        if (st1 & ST1_DRDY) return true;
        if (waited >= TIMEOUT_MS) { _error = ERR_TIMEOUT; return false; }
        _wait(1);
        waited++;
    }
}

bool AK8975Minimal::_read_data(int16_t raw[3]) {
    uint8_t d[7];
    if (!_read_reg(REG_HXL, d, 7)) return false;
    if (d[6] & ST2_HOFL) { _error = ERR_OVERFLOW; return false; }
    if (d[6] & ST2_DERR) { _error = ERR_READ; return false; }
    for (int i = 0; i < 3; i++) raw[i] = (int16_t)((uint16_t)d[2 * i] | ((uint16_t)d[2 * i + 1] << 8));
    return true;
}

bool AK8975Minimal::_measure_raw(uint8_t mode, int16_t raw[3]) {
    _error = 0;
    if (!_write_reg(REG_CNTL, mode)) return false;
    if (!_wait_drdy()) return false;
    return _read_data(raw);
}

float AK8975Minimal::_adjust(int16_t raw, int axis) const {
    return (float)raw * (((float)_asa[axis] - 128.0f) * 0.5f / 128.0f + 1.0f);
}

void AK8975Minimal::_field(const int16_t raw[3], float out[3]) const {
    for (int i = 0; i < 3; i++) out[i] = _adjust(raw[i], i) * UT_PER_COUNT;
}

bool AK8975Minimal::read_field(float& x, float& y, float& z) {
    int16_t raw[3];
    if (!_measure_raw(MODE_SINGLE, raw)) return false;
    float f[3];
    _field(raw, f);
    x = f[0]; y = f[1]; z = f[2];
    return true;
}

AK8975Full* AK8975Full::_activeInstance = nullptr;

bool AK8975Full::read_field(float& x, float& y, float& z) {
    if (!AK8975Minimal::read_field(x, y, z)) return false;
    x -= _offset[0]; y -= _offset[1]; z -= _offset[2];
    return true;
}

bool AK8975Full::read_raw(int16_t& x, int16_t& y, int16_t& z) {
    int16_t raw[3];
    if (!_measure_raw(MODE_SINGLE, raw)) return false;
    x = raw[0]; y = raw[1]; z = raw[2];
    return true;
}

bool AK8975Full::read_status(bool& drdy, bool& hofl, bool& derr) {
    _error = 0;
    uint8_t st1 = 0, st2 = 0;
    if (!_read_reg(REG_ST1, &st1, 1) || !_read_reg(REG_ST2, &st2, 1)) return false;
    drdy = (st1 & ST1_DRDY) != 0;
    hofl = (st2 & ST2_HOFL) != 0;
    derr = (st2 & ST2_DERR) != 0;
    return true;
}

void AK8975Full::read_sensitivity(uint8_t& asax, uint8_t& asay, uint8_t& asaz) const {
    asax = _asa[0]; asay = _asa[1]; asaz = _asa[2];
}

bool AK8975Full::heading(float& heading, float declinationDeg) {
    float x, y, z;
    if (!read_field(x, y, z)) return false;
    float h = atan2f(y, x) * 180.0f / 3.14159265358979f + declinationDeg + 360.0f;
    heading = fmodf(h, 360.0f);
    return true;
}

bool AK8975Full::self_test(bool& passed, float& x, float& y, float& z) {
    _error = 0;
    if (!_write_reg(REG_CNTL, MODE_POWER_DOWN)) return false;
    _wait(1);
    if (!_write_reg(REG_ASTC, ASTC_SELF)) return false;
    int16_t raw[3];
    bool ok = _measure_raw(MODE_SELF_TEST, raw);
    int err = _error;
    _write_reg(REG_ASTC, 0x00);
    if (!ok) { _error = err; return false; }
    x = _adjust(raw[0], 0); y = _adjust(raw[1], 1); z = _adjust(raw[2], 2);
    passed = x >= -100.0f && x <= 100.0f && y >= -100.0f && y <= 100.0f && z >= -1000.0f && z <= -300.0f;
    return true;
}

bool AK8975Full::power_down() {
    _error = 0;
    return _write_reg(REG_CNTL, MODE_POWER_DOWN);
}

bool AK8975Full::who_am_i(uint8_t& id) {
    _error = 0;
    return _read_reg(REG_WIA, &id, 1);
}

bool AK8975Full::info(uint8_t& info) {
    _error = 0;
    return _read_reg(REG_INFO, &info, 1);
}

bool AK8975Full::calibrate(float seconds, float& x, float& y, float& z) {
    _offset[0] = _offset[1] = _offset[2] = 0.0f;
    float lo[3] = {0, 0, 0}, hi[3] = {0, 0, 0};
    bool any = false;
    uint32_t end = _elapsedMs + (uint32_t)(seconds * 1000.0f);
    for (;;) {
        int16_t raw[3];
        if (_measure_raw(MODE_SINGLE, raw)) {
            float f[3];
            _field(raw, f);
            for (int i = 0; i < 3; i++) {
                if (!any || f[i] < lo[i]) lo[i] = f[i];
                if (!any || f[i] > hi[i]) hi[i] = f[i];
            }
            any = true;
        }
        if (_elapsedMs >= end) break;
        _wait(10);
    }
    if (any) for (int i = 0; i < 3; i++) _offset[i] = (lo[i] + hi[i]) / 2.0f;
    x = _offset[0]; y = _offset[1]; z = _offset[2];
    return any;
}

bool AK8975Full::disable_i2c(bool confirm) {
    _error = 0;
    if (!confirm) { _error = ERR_ARG; return false; }
    return _write_reg(REG_I2CDIS, I2CDIS_KEY);
}

bool AK8975Full::poll_interrupt() {
    _error = 0;
    uint8_t st1 = 0;
    if (!_read_reg(REG_ST1, &st1, 1)) return false;
    return (st1 & ST1_DRDY) != 0;
}

void AK8975Full::on_interrupt(void (*callback)(float, float, float), InputPin* intPin) {
    InputPin* pin = intPin ? intPin : _connection.intPin();
    if (!pin) return;  // no DRDY line wired: the caller polls poll_interrupt()
    _callback = callback;
    _intPinUsed = pin;
    _activeInstance = this;
    _write_reg(REG_CNTL, MODE_SINGLE);
    pin->onEdge(&AK8975Full::_edgeTrampoline, InputPin::kRising);
}

void AK8975Full::off_interrupt() {
    if (_intPinUsed) {
        _intPinUsed->offEdge(&AK8975Full::_edgeTrampoline);
        _intPinUsed = nullptr;
    }
    _callback = nullptr;
    _write_reg(REG_CNTL, MODE_POWER_DOWN);
}

void AK8975Full::_edgeTrampoline() {
    if (_activeInstance) _activeInstance->_handleEdge();
}

void AK8975Full::_handleEdge() {
    int16_t raw[3];
    bool ok = _read_data(raw);
    _write_reg(REG_CNTL, MODE_SINGLE);
    if (!ok || !_callback) return;
    float f[3];
    _field(raw, f);
    _callback(f[0] - _offset[0], f[1] - _offset[1], f[2] - _offset[2]);
}
