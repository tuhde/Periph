#include "MPU6050.h"
#include <math.h>

// Out-of-class definitions for ODR-used static constexpr members; required
// before C++17 (AVR Arduino builds as C++11), redundant but valid after.
constexpr float MPU6050Minimal::ACCEL_SENSITIVITY[4];
constexpr float MPU6050Minimal::GYRO_SENSITIVITY[4];

#include <stdlib.h>

#if defined(__linux__)
#include <unistd.h>
#define DELAY_MS(ms) usleep((ms) * 1000)
#elif defined(__ZEPHYR__)
#include <zephyr/kernel.h>
#define DELAY_MS(ms) k_sleep(K_MSEC(ms))
#elif defined(ESP_PLATFORM)
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#define DELAY_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms))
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

MPU6050Minimal::MPU6050Minimal(RegisterConnection& connection)
    : _connection(connection) {
    { uint8_t v = 0x80; _connection.write(REG_PWR_MGMT_1, &v, 1); }
    DELAY_MS(100);
    { uint8_t v = 0x01; _connection.write(REG_PWR_MGMT_1, &v, 1); }
    uint8_t who = _read_reg(REG_WHO_AM_I);
    if (who != WHO_AM_I_VALUE) {
        // Match this repo's established C++ convention for a failed identity
        // check (see ENS160Minimal's PART_ID check) - the spec requires
        // raising an error here, and the Python port raises ValueError.
        // Silently returning left the device half-initialized (SLEEP already
        // cleared, but gyro/accel/DLPF/sample-rate never configured) with no
        // signal to the caller that construction failed.
        _initialized = false;
        return;
    }
    { uint8_t v = 0x00; _connection.write(REG_GYRO_CONFIG, &v, 1); }
    { uint8_t v = 0x00; _connection.write(REG_ACCEL_CONFIG, &v, 1); }
    { uint8_t v = 0x03; _connection.write(REG_CONFIG, &v, 1); }
    { uint8_t v = 0x04; _connection.write(REG_SMPLRT_DIV, &v, 1); }
    DELAY_MS(35);
}

uint8_t MPU6050Minimal::_read_reg(uint8_t reg) {
    uint8_t val;
    _connection.read(reg, &val, 1);
    return val;
}

int16_t MPU6050Minimal::_read_reg16_signed(uint8_t reg) {
    uint8_t buf[2];
    _connection.read(reg, buf, 2);
    return static_cast<int16_t>((static_cast<uint16_t>(buf[0]) << 8) | buf[1]);
}

void MPU6050Minimal::accel(float& x, float& y, float& z) {
    if (!_initialized) { x = y = z = NAN; return; }
    uint8_t buf[6];
    _connection.read(REG_ACCEL_XOUT_H, buf, 6);
    int16_t ax = static_cast<int16_t>((static_cast<uint16_t>(buf[0]) << 8) | buf[1]);
    int16_t ay = static_cast<int16_t>((static_cast<uint16_t>(buf[2]) << 8) | buf[3]);
    int16_t az = static_cast<int16_t>((static_cast<uint16_t>(buf[4]) << 8) | buf[5]);
    float sens = ACCEL_SENSITIVITY[_accel_fs];
    x = ax / sens * 9.80665f;
    y = ay / sens * 9.80665f;
    z = az / sens * 9.80665f;
}

void MPU6050Minimal::gyro(float& x, float& y, float& z) {
    if (!_initialized) { x = y = z = NAN; return; }
    uint8_t buf[6];
    _connection.read(REG_GYRO_XOUT_H, buf, 6);
    int16_t gx = static_cast<int16_t>((static_cast<uint16_t>(buf[0]) << 8) | buf[1]);
    int16_t gy = static_cast<int16_t>((static_cast<uint16_t>(buf[2]) << 8) | buf[3]);
    int16_t gz = static_cast<int16_t>((static_cast<uint16_t>(buf[4]) << 8) | buf[5]);
    float sens = GYRO_SENSITIVITY[_gyro_fs];
    x = gx / sens * 3.141592653589793f / 180.0f;
    y = gy / sens * 3.141592653589793f / 180.0f;
    z = gz / sens * 3.141592653589793f / 180.0f;
}

MPU6050Full::MPU6050Full(RegisterConnection& connection)
    : MPU6050Minimal(connection) {}

void MPU6050Full::configure_gyro(uint8_t full_scale) {
    _gyro_fs = full_scale & 0x03;
    { uint8_t v = (full_scale & 0x03) << 3; _connection.write(REG_GYRO_CONFIG, &v, 1); }
}

void MPU6050Full::configure_accel(uint8_t full_scale) {
    _accel_fs = full_scale & 0x03;
    { uint8_t v = (full_scale & 0x03) << 3; _connection.write(REG_ACCEL_CONFIG, &v, 1); }
}

void MPU6050Full::configure_dlpf(uint8_t dlpf) {
    { uint8_t v = dlpf & 0x07; _connection.write(REG_CONFIG, &v, 1); }
}

void MPU6050Full::configure_sample_rate(uint8_t divider) {
    { uint8_t v = divider; _connection.write(REG_SMPLRT_DIV, &v, 1); }
}

float MPU6050Full::temperature() {
    if (!_initialized) { return NAN; }
    int16_t raw = _read_reg16_signed(REG_TEMP_OUT_H);
    return raw / 340.0f + 36.53f;
}

void MPU6050Full::accel_raw(int16_t& x, int16_t& y, int16_t& z) {
    if (!_initialized) { x = y = z = 0; return; }
    uint8_t buf[6];
    _connection.read(REG_ACCEL_XOUT_H, buf, 6);
    x = static_cast<int16_t>((static_cast<uint16_t>(buf[0]) << 8) | buf[1]);
    y = static_cast<int16_t>((static_cast<uint16_t>(buf[2]) << 8) | buf[3]);
    z = static_cast<int16_t>((static_cast<uint16_t>(buf[4]) << 8) | buf[5]);
}

void MPU6050Full::gyro_raw(int16_t& x, int16_t& y, int16_t& z) {
    if (!_initialized) { x = y = z = 0; return; }
    uint8_t buf[6];
    _connection.read(REG_GYRO_XOUT_H, buf, 6);
    x = static_cast<int16_t>((static_cast<uint16_t>(buf[0]) << 8) | buf[1]);
    y = static_cast<int16_t>((static_cast<uint16_t>(buf[2]) << 8) | buf[3]);
    z = static_cast<int16_t>((static_cast<uint16_t>(buf[4]) << 8) | buf[5]);
}

bool MPU6050Full::data_ready() {
    return (_read_reg(REG_INT_STATUS) & 0x01) != 0;
}

void MPU6050Full::set_sleep(bool sleep) {
    uint8_t val = _read_reg(REG_PWR_MGMT_1);
    if (sleep) {
        val |= 0x40;
    } else {
        val &= ~0x40;
    }
    { uint8_t v = val; _connection.write(REG_PWR_MGMT_1, &v, 1); }
}

void MPU6050Full::set_standby(bool xa, bool ya, bool za, bool xg, bool yg, bool zg) {
    uint8_t val = ((xa ? 1 : 0) << 5) | ((ya ? 1 : 0) << 4) | ((za ? 1 : 0) << 3) |
                  ((xg ? 1 : 0) << 2) | ((yg ? 1 : 0) << 1) | (zg ? 1 : 0);
    { uint8_t v = val; _connection.write(REG_PWR_MGMT_2, &v, 1); }
}

uint16_t MPU6050Full::fifo_count() {
    uint8_t buf[2];
    _connection.read(REG_FIFO_COUNTH, buf, 2);
    return ((static_cast<uint16_t>(buf[0]) & 0x1F) << 8) | buf[1];
}

uint16_t MPU6050Full::read_fifo(uint8_t* buf, uint16_t len) {
    if (!_initialized) { return 0; }
    uint16_t count = fifo_count();
    if (count == 0) return 0;
    uint16_t to_read = (count < len) ? count : len;
    _connection.read(REG_FIFO_R_W, buf, to_read);
    return to_read;
}

void MPU6050Full::enable_fifo(bool gyro, bool accel, bool temp) {
    uint8_t fifo_en = ((accel ? 1 : 0) << 3) | ((temp ? 1 : 0) << 2) | ((gyro ? 1 : 0) << 4);
    { uint8_t v = fifo_en; _connection.write(REG_FIFO_EN, &v, 1); }
    uint8_t user_ctrl = _read_reg(REG_USER_CTRL);
    { uint8_t v = user_ctrl | 0x40; _connection.write(REG_USER_CTRL, &v, 1); }
}

void MPU6050Full::reset_fifo() {
    uint8_t user_ctrl = _read_reg(REG_USER_CTRL);
    { uint8_t v = user_ctrl | 0x04; _connection.write(REG_USER_CTRL, &v, 1); }
}

uint8_t MPU6050Full::who_am_i() {
    return _read_reg(REG_WHO_AM_I);
}
