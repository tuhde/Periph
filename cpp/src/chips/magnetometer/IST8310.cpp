#include "IST8310.h"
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

static const uint8_t STAT1_DRDY = 0x01;
static const uint8_t STAT1_DOR = 0x02;
static const float LSB_PER_UT = 3.3f;
static const uint32_t TIMEOUT_MS = 50;
static const uint32_t RESET_MS = 50;

void IST8310Minimal::_delay(uint32_t ms) { DELAY_MS(ms); }

bool IST8310Minimal::_read_reg(uint8_t reg, uint8_t* buf, size_t len) {
    _connection.read(reg, buf, len);
    if (!_connection.ok()) { _error = ERR_BUS; return false; }
    return true;
}

bool IST8310Minimal::_write_reg(uint8_t reg, uint8_t value) {
    _connection.write(reg, &value, 1);
    if (!_connection.ok()) { _error = ERR_BUS; return false; }
    return true;
}

bool IST8310Minimal::_apply_defaults() {
    return _write_reg(REG_AVGCNTL, AVGCNTL_DEFAULT) && _write_reg(REG_PDCNTL, PDCNTL_NORMAL);
}

bool IST8310Minimal::init() {
    _error = 0;
    uint8_t wai = 0;
    if (!_read_reg(REG_WAI, &wai, 1)) return false;
    if (wai != WAI_VALUE) { _error = ERR_ID; return false; }
    return _apply_defaults();
}

bool IST8310Minimal::_measure_raw(int16_t raw[3]) {
    _error = 0;
    if (!_write_reg(REG_CNTL1, CNTL1_SINGLE)) return false;
    uint32_t waited = 0;
    for (;;) {
        uint8_t stat1 = 0;
        if (!_read_reg(REG_STAT1, &stat1, 1)) return false;
        if (stat1 & STAT1_DRDY) break;
        if (waited >= TIMEOUT_MS) { _error = ERR_TIMEOUT; return false; }
        _wait(1);
        waited++;
    }
    uint8_t d[6];
    if (!_read_reg(REG_DATAX_L, d, 6)) return false;
    for (int i = 0; i < 3; i++) raw[i] = (int16_t)((uint16_t)d[2 * i] | ((uint16_t)d[2 * i + 1] << 8));
    return true;
}

void IST8310Minimal::_to_ut(const int16_t raw[3], float out[3]) {
    for (int i = 0; i < 3; i++) out[i] = (float)raw[i] / LSB_PER_UT;
}

bool IST8310Minimal::read_field(float& x, float& y, float& z) {
    int16_t raw[3];
    if (!_measure_raw(raw)) return false;
    float f[3];
    _to_ut(raw, f);
    x = f[0]; y = f[1]; z = f[2];
    return true;
}

bool IST8310Full::read_field(float& x, float& y, float& z) {
    if (!IST8310Minimal::read_field(x, y, z)) return false;
    x -= _offset[0]; y -= _offset[1]; z -= _offset[2];
    return true;
}

bool IST8310Full::read_raw(int16_t& x, int16_t& y, int16_t& z) {
    int16_t raw[3];
    if (!_measure_raw(raw)) return false;
    x = raw[0]; y = raw[1]; z = raw[2];
    return true;
}

bool IST8310Full::heading(float& heading, float declinationDeg) {
    float x, y, z;
    if (!read_field(x, y, z)) return false;
    float h = atan2f(y, x) * 180.0f / 3.14159265358979f + declinationDeg + 360.0f;
    heading = fmodf(h, 360.0f);
    return true;
}

bool IST8310Full::data_ready(bool& ready) {
    _error = 0;
    uint8_t stat1 = 0;
    if (!_read_reg(REG_STAT1, &stat1, 1)) return false;
    ready = (stat1 & STAT1_DRDY) != 0;
    return true;
}

bool IST8310Full::data_overrun(bool& overrun) {
    _error = 0;
    uint8_t stat1 = 0;
    if (!_read_reg(REG_STAT1, &stat1, 1)) return false;
    overrun = (stat1 & STAT1_DOR) != 0;
    return true;
}

static int avg_code(uint8_t samples) {
    switch (samples) {
        case 1: return 0;
        case 2: return 1;
        case 4: return 2;
        case 8: return 3;
        case 16: return 4;
        default: return -1;
    }
}

bool IST8310Full::set_averaging(uint8_t xzSamples, uint8_t ySamples) {
    _error = 0;
    int xz = avg_code(xzSamples), y = avg_code(ySamples);
    if (xz < 0 || y < 0) { _error = ERR_ARG; return false; }
    return _write_reg(REG_AVGCNTL, (uint8_t)((y << 3) | xz));
}

bool IST8310Full::soft_reset() {
    _error = 0;
    if (!_write_reg(REG_CNTL2, CNTL2_SRST)) return false;
    _wait(RESET_MS);
    return _apply_defaults();
}

bool IST8310Full::reset_pin() {
    _error = 0;
    if (!_rstPin) { _error = ERR_NO_PIN; return false; }
    _rstPin->set(false);
    _wait(1);
    _rstPin->set(true);
    _wait(RESET_MS);
    return _apply_defaults();
}

bool IST8310Full::who_am_i(uint8_t& id) {
    _error = 0;
    return _read_reg(REG_WAI, &id, 1);
}

bool IST8310Full::calibrate(float seconds, float& x, float& y, float& z) {
    _offset[0] = _offset[1] = _offset[2] = 0.0f;
    float lo[3] = {0, 0, 0}, hi[3] = {0, 0, 0};
    bool any = false;
    uint32_t end = _elapsedMs + (uint32_t)(seconds * 1000.0f);
    for (;;) {
        int16_t raw[3];
        if (_measure_raw(raw)) {
            float f[3];
            _to_ut(raw, f);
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
