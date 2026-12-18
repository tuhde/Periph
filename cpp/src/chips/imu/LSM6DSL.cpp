#include "LSM6DSL.h"

#include <stdlib.h>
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

static const float G_MS2 = 9.80665f;
static const float DEG2RAD = 3.14159265358979f / 180.0f;

static const uint8_t FS_XL_CODE[4] = {0, 2, 3, 1};
static const uint16_t FF_TABLE[8] = {156, 219, 250, 312, 344, 406, 469, 500};

static const uint8_t FUNC_PEDO = 1;
static const uint8_t FUNC_TILT = 2;
static const uint8_t FUNC_SIGM = 4;
static const uint8_t FUNC_FILT = 8;

static inline int16_t le16(const uint8_t* p) {
    return static_cast<int16_t>((static_cast<uint16_t>(p[1]) << 8) | p[0]);
}

static inline int32_t iround(float v) {
    return static_cast<int32_t>(v >= 0.0f ? v + 0.5f : v - 0.5f);
}

static inline int32_t clampi(int32_t v, int32_t lo, int32_t hi) {
    return v < lo ? lo : (v > hi ? hi : v);
}

// ---------------------------------------------------------------- Minimal

LSM6DSLMinimal::LSM6DSLMinimal(RegisterConnection& connection)
    : _connection(connection) {
    _reset_and_configure();
}

void LSM6DSLMinimal::_w(uint8_t reg, uint8_t value) {
    _connection.write(reg, &value, 1);
}

uint8_t LSM6DSLMinimal::_r1(uint8_t reg) {
    uint8_t v = 0;
    _connection.read(reg, &v, 1);
    return v;
}

void LSM6DSLMinimal::_update_sens() {
    _accel_sens = 0.061f * static_cast<float>(1 << _accel_fs);
    _gyro_sens = 4.375f * static_cast<float>(1 << _gyro_fs);
}

void LSM6DSLMinimal::_soft_reset() {
    _w(REG_CTRL3_C, 0x01);                   // SW_RESET
    for (uint8_t i = 0; i < 100; i++) {
        if (!(_r1(REG_CTRL3_C) & 0x01)) break;
        DELAY_MS(1);
    }
    DELAY_MS(35);
}

void LSM6DSLMinimal::_reset_and_configure() {
    DELAY_MS(35);
    _soft_reset();
    if (_r1(REG_WHO_AM_I) != WHO_AM_I_VALUE) {
        _initialized = false;
        return;
    }
    _ctrl3 = 0x44;                           // BDU = 1, IF_INC = 1
    _w(REG_CTRL3_C, _ctrl3);
    _accel_fs = 0; _gyro_fs = 1;
    _update_sens();
    _ctrl1 = 0x40;                           // 104 Hz, ±2 g
    _ctrl2 = 0x40;                           // 104 Hz, ±250 dps
    _w(REG_CTRL1_XL, _ctrl1);
    _w(REG_CTRL2_G, _ctrl2);
    DELAY_MS(80);
}

void LSM6DSLMinimal::_vec(uint8_t reg, float sens, float scale, float& x, float& y, float& z) {
    uint8_t b[6];
    _connection.read(reg, b, 6);
    x = le16(b) * sens / 1000.0f * scale;
    y = le16(b + 2) * sens / 1000.0f * scale;
    z = le16(b + 4) * sens / 1000.0f * scale;
}

void LSM6DSLMinimal::accel(float& x, float& y, float& z) {
    if (!_initialized) { x = y = z = NAN; return; }
    _vec(REG_OUTX_L_XL, _accel_sens, G_MS2, x, y, z);
}

void LSM6DSLMinimal::gyro(float& x, float& y, float& z) {
    if (!_initialized) { x = y = z = NAN; return; }
    _vec(REG_OUTX_L_G, _gyro_sens, DEG2RAD, x, y, z);
}

// ------------------------------------------------------------------- Full

LSM6DSLFull* LSM6DSLFull::_active_instance = nullptr;

LSM6DSLFull::LSM6DSLFull(RegisterConnection& connection)
    : LSM6DSLMinimal(connection) {}

void LSM6DSLFull::_set_ctrl1(uint8_t v) { _ctrl1 = v; _w(REG_CTRL1_XL, v); }
void LSM6DSLFull::_set_ctrl2(uint8_t v) { _ctrl2 = v; _w(REG_CTRL2_G, v); }
void LSM6DSLFull::_set_ctrl3(uint8_t v) { _ctrl3 = v | 0x44; _w(REG_CTRL3_C, _ctrl3); }
void LSM6DSLFull::_set_ctrl4(uint8_t v) { _ctrl4 = v; _w(REG_CTRL4_C, v); }
void LSM6DSLFull::_set_ctrl6(uint8_t v) { _ctrl6 = v; _w(REG_CTRL6_C, v); }
void LSM6DSLFull::_set_ctrl7(uint8_t v) { _ctrl7 = v; _w(REG_CTRL7_G, v); }
void LSM6DSLFull::_set_ctrl8(uint8_t v) { _ctrl8 = v; _w(REG_CTRL8_XL, v); }
void LSM6DSLFull::_set_ctrl10(uint8_t v) { _ctrl10 = v; _w(REG_CTRL10_C, v); }
void LSM6DSLFull::_set_tap_cfg(uint8_t v) { _tap_cfg = v; _w(REG_TAP_CFG, v); }

void LSM6DSLFull::_basic_ints() {
    if (!(_tap_cfg & 0x80)) _set_tap_cfg(_tap_cfg | 0x80);
}

void LSM6DSLFull::_func(uint8_t user, bool on) {
    if (on) _func_users |= user; else _func_users &= ~user;
    if (_func_users) _set_ctrl10(_ctrl10 | 0x04);
    else _set_ctrl10(_ctrl10 & ~0x04);
}

void LSM6DSLFull::_bank_a_write(const uint8_t regs[], const uint8_t vals[], uint8_t n) {
    uint8_t c1 = _ctrl1, c2 = _ctrl2;
    _w(REG_CTRL1_XL, c1 & 0x0F);
    _w(REG_CTRL2_G, c2 & 0x0F);
    _w(REG_FUNC_CFG_ACCESS, 0x80);
    for (uint8_t i = 0; i < n; i++) _w(regs[i], vals[i]);
    _w(REG_FUNC_CFG_ACCESS, 0x00);
    _w(REG_CTRL1_XL, c1);
    _w(REG_CTRL2_G, c2);
    DELAY_MS(80);
}

uint8_t LSM6DSLFull::_full_scale_g() const {
    return static_cast<uint8_t>(2 << _accel_fs);
}

void LSM6DSLFull::accel_raw(int16_t& x, int16_t& y, int16_t& z) {
    if (!_initialized) { x = y = z = 0; return; }
    uint8_t b[6];
    _connection.read(REG_OUTX_L_XL, b, 6);
    x = le16(b); y = le16(b + 2); z = le16(b + 4);
}

void LSM6DSLFull::gyro_raw(int16_t& x, int16_t& y, int16_t& z) {
    if (!_initialized) { x = y = z = 0; return; }
    uint8_t b[6];
    _connection.read(REG_OUTX_L_G, b, 6);
    x = le16(b); y = le16(b + 2); z = le16(b + 4);
}

void LSM6DSLFull::read_all(float accel[3], float gyro[3], float& temp_c) {
    if (!_initialized) { for (int i_ = 0; i_ < 3; i_++) accel[i_] = gyro[i_] = NAN; temp_c = NAN; return; }
    uint8_t b[14];
    _connection.read(REG_OUT_TEMP_L, b, 14);
    temp_c = 25.0f + le16(b) / 256.0f;
    for (uint8_t i = 0; i < 3; i++) {
        gyro[i] = le16(b + 2 + 2 * i) * _gyro_sens / 1000.0f * DEG2RAD;
        accel[i] = le16(b + 8 + 2 * i) * _accel_sens / 1000.0f * G_MS2;
    }
}

float LSM6DSLFull::temperature() {
    if (!_initialized) { return NAN; }
    uint8_t b[2];
    _connection.read(REG_OUT_TEMP_L, b, 2);
    return 25.0f + le16(b) / 256.0f;
}

void LSM6DSLFull::data_ready(bool& accel, bool& gyro, bool& temp) {
    uint8_t v = _r1(REG_STATUS);
    accel = (v & 0x01) != 0;
    gyro = (v & 0x02) != 0;
    temp = (v & 0x04) != 0;
}

void LSM6DSLFull::configure_accel(uint8_t full_scale, uint8_t odr, bool low_power) {
    if (full_scale > 3 || odr > 11) return;
    _accel_fs = full_scale;
    _update_sens();
    _set_ctrl6((_ctrl6 & ~0x10) | ((low_power || odr == 11) ? 0x10 : 0));
    _set_ctrl1((odr << 4) | (FS_XL_CODE[full_scale] << 2) | (_ctrl1 & 0x03));
}

void LSM6DSLFull::configure_gyro(uint8_t full_scale, uint8_t odr, bool low_power) {
    if (full_scale > 4 || odr > 10) return;
    _gyro_fs = full_scale;
    _update_sens();
    _set_ctrl7((_ctrl7 & ~0x80) | (low_power ? 0x80 : 0));
    uint8_t fs = (full_scale == 0) ? 0x02 : static_cast<uint8_t>((full_scale - 1) << 2);
    _set_ctrl2((odr << 4) | fs);
}

void LSM6DSLFull::configure_accel_filters(bool lpf1_odr_div4, bool analog_bw_400hz, bool lpf2,
                                          uint8_t cutoff, bool high_pass, bool low_noise) {
    if (cutoff > 3) return;
    _set_ctrl1((_ctrl1 & ~0x03) | (lpf1_odr_div4 ? 0x02 : 0) | (analog_bw_400hz ? 0x01 : 0));
    _set_ctrl8((_ctrl8 & 0x11) | (lpf2 ? 0x80 : 0) | (cutoff << 5) |
               (low_noise ? 0x08 : 0) | (high_pass ? 0x04 : 0));
    _func(FUNC_FILT, lpf2 || high_pass);
}

void LSM6DSLFull::configure_gyro_filters(bool lpf1, uint8_t bandwidth, bool high_pass,
                                         uint8_t hp_cutoff) {
    if (bandwidth > 3 || hp_cutoff > 3) return;
    _set_ctrl4((_ctrl4 & ~0x02) | (lpf1 ? 0x02 : 0));
    _set_ctrl6((_ctrl6 & ~0x03) | bandwidth);
    _set_ctrl7((_ctrl7 & ~0x70) | (high_pass ? 0x40 : 0) | (hp_cutoff << 4));
}

void LSM6DSLFull::set_gyro_sleep(bool enabled) {
    _set_ctrl4((_ctrl4 & ~0x40) | (enabled ? 0x40 : 0));
}

uint32_t LSM6DSLFull::timestamp() {
    uint8_t b[3];
    _connection.read(REG_TIMESTAMP0, b, 3);
    return static_cast<uint32_t>(b[0]) | (static_cast<uint32_t>(b[1]) << 8) |
           (static_cast<uint32_t>(b[2]) << 16);
}

void LSM6DSLFull::enable_timestamp(bool enabled, bool high_resolution) {
    _wake_dur = (_wake_dur & ~0x10) | (high_resolution ? 0x10 : 0);
    _w(REG_WAKE_UP_DUR, _wake_dur);
    _set_ctrl10((_ctrl10 & ~0x20) | (enabled ? 0x20 : 0));
}

void LSM6DSLFull::reset_timestamp() {
    _w(REG_TIMESTAMP2, 0xAA);
}

void LSM6DSLFull::set_accel_offset(float x, float y, float z) {
    float vals[3] = {x, y, z};
    int32_t fine[3];
    int32_t maxabs = 0;
    for (uint8_t i = 0; i < 3; i++) {
        fine[i] = iround(vals[i] / G_MS2 * 1024.0f);
        int32_t a = fine[i] < 0 ? -fine[i] : fine[i];
        if (a > maxabs) maxabs = a;
    }
    bool coarse = maxabs > 127;
    int32_t codes[3];
    for (uint8_t i = 0; i < 3; i++) {
        codes[i] = coarse ? iround(vals[i] / G_MS2 * 64.0f) : fine[i];
        codes[i] = clampi(codes[i], -127, 127);
    }
    codes[2] = -codes[2];
    _set_ctrl6((_ctrl6 & ~0x08) | (coarse ? 0x08 : 0));
    for (uint8_t i = 0; i < 3; i++) _w(REG_X_OFS_USR + i, static_cast<uint8_t>(codes[i] & 0xFF));
}

void LSM6DSLFull::configure_fifo(uint8_t mode, uint8_t odr, uint8_t gyro_decimation,
                                 uint8_t accel_decimation, uint16_t watermark,
                                 bool stop_on_threshold, bool temperature) {
    if (!(mode == 0 || mode == 1 || mode == 3 || mode == 4 || mode == 6)) return;
    if (odr > 10 || gyro_decimation > 7 || accel_decimation > 7 || watermark > 2047) return;
    _w(REG_FIFO_CTRL5, 0x00);
    _w(REG_FIFO_CTRL1, watermark & 0xFF);
    _w(REG_FIFO_CTRL2, ((watermark >> 8) & 0x07) | (temperature ? 0x08 : 0));
    _w(REG_FIFO_CTRL3, (gyro_decimation << 3) | accel_decimation);
    _w(REG_FIFO_CTRL4, (stop_on_threshold ? 0x80 : 0) | (temperature ? 0x08 : 0));
    _fifo_mode_odr = (mode == 0) ? 0 : static_cast<uint8_t>((odr << 3) | mode);
    _w(REG_FIFO_CTRL5, _fifo_mode_odr);
}

uint8_t LSM6DSLFull::fifo_status() {
    return _r1(REG_FIFO_STATUS2);
}

uint16_t LSM6DSLFull::fifo_count() {
    uint8_t b[2];
    _connection.read(REG_FIFO_STATUS1, b, 2);
    return static_cast<uint16_t>(((b[1] & 0x07) << 8) | b[0]);
}

uint16_t LSM6DSLFull::fifo_pattern() {
    uint8_t b[2];
    _connection.read(REG_FIFO_STATUS3, b, 2);
    return static_cast<uint16_t>(((b[1] & 0x03) << 8) | b[0]);
}

uint16_t LSM6DSLFull::read_fifo(uint8_t* buf, uint16_t words) {
    if (!_initialized) { return 0; }
    uint16_t n = fifo_count();
    if (n > words) n = words;
    for (uint16_t i = 0; i < n; i++) _connection.read(REG_FIFO_DATA, buf + 2 * i, 2);
    return n;
}

void LSM6DSLFull::reset_fifo() {
    _w(REG_FIFO_CTRL5, 0x00);
    _w(REG_FIFO_CTRL5, _fifo_mode_odr);
}

void LSM6DSLFull::configure_wake_up(float threshold_g, uint8_t duration, bool slope_filter) {
    int32_t code = clampi(iround(threshold_g / (_full_scale_g() / 64.0f)), 0, 63);
    _wake_ths = (_wake_ths & 0x80) | static_cast<uint8_t>(code);
    _w(REG_WAKE_UP_THS, _wake_ths);
    _wake_dur = (_wake_dur & ~0x60) | ((duration & 3) << 5);
    _w(REG_WAKE_UP_DUR, _wake_dur);
    _set_tap_cfg((_tap_cfg & ~0x10) | (slope_filter ? 0 : 0x10) | 0x80);
}

void LSM6DSLFull::configure_free_fall(uint16_t threshold_mg, uint8_t duration) {
    uint8_t best = 0;
    int32_t best_d = 100000;
    for (uint8_t i = 0; i < 8; i++) {
        int32_t d = static_cast<int32_t>(FF_TABLE[i]) - static_cast<int32_t>(threshold_mg);
        if (d < 0) d = -d;
        if (d < best_d) { best_d = d; best = i; }
    }
    if (duration > 63) duration = 63;
    _w(REG_FREE_FALL, ((duration & 0x1F) << 3) | best);
    _wake_dur = (_wake_dur & ~0x80) | ((duration & 0x20) ? 0x80 : 0);
    _w(REG_WAKE_UP_DUR, _wake_dur);
    _basic_ints();
}

void LSM6DSLFull::configure_tap(float threshold_g, uint8_t axes, uint8_t shock, uint8_t quiet,
                                uint8_t duration, bool double_tap) {
    int32_t code = clampi(iround(threshold_g / (_full_scale_g() / 32.0f)), 0, 31);
    _tap_ths = (_tap_ths & 0xE0) | static_cast<uint8_t>(code);
    _w(REG_TAP_THS_6D, _tap_ths);
    uint8_t cfg = _tap_cfg & ~0x0E;
    cfg |= ((axes & 1) ? 0x08 : 0) | ((axes & 2) ? 0x04 : 0) | ((axes & 4) ? 0x02 : 0);
    _set_tap_cfg(cfg | 0x80);
    _w(REG_INT_DUR2, ((duration & 0x0F) << 4) | ((quiet & 3) << 2) | (shock & 3));
    _wake_ths = (_wake_ths & 0x3F) | (double_tap ? 0x80 : 0);
    _w(REG_WAKE_UP_THS, _wake_ths);
}

void LSM6DSLFull::tap_status(uint8_t& count, uint8_t& axes, bool& negative) {
    uint8_t v = _r1(REG_WAKE_UP_SRC + 1);
    count = (v & 0x10) ? 2 : ((v & 0x20) ? 1 : 0);
    axes = ((v & 0x04) ? 1 : 0) | ((v & 0x02) ? 2 : 0) | ((v & 0x01) ? 4 : 0);
    negative = (v & 0x08) != 0;
}

void LSM6DSLFull::configure_orientation(uint8_t threshold_deg, bool four_d) {
    uint8_t code = 0;
    if (threshold_deg < 55) code = 3;
    else if (threshold_deg < 65) code = 2;
    else if (threshold_deg < 75) code = 1;
    _tap_ths = (_tap_ths & 0x1F) | (code << 5) | (four_d ? 0x80 : 0);
    _w(REG_TAP_THS_6D, _tap_ths);
    _basic_ints();
}

uint8_t LSM6DSLFull::orientation() {
    return _r1(REG_WAKE_UP_SRC + 2);
}

void LSM6DSLFull::configure_inactivity(uint8_t mode, uint8_t sleep_duration) {
    if (mode > 3) return;
    _wake_dur = (_wake_dur & ~0x0F) | (sleep_duration & 0x0F);
    _w(REG_WAKE_UP_DUR, _wake_dur);
    _set_tap_cfg((_tap_cfg & ~0x60) | (mode << 5) | 0x80);
}

void LSM6DSLFull::enable_basic_interrupts(bool enabled) {
    _set_tap_cfg((_tap_cfg & ~0x80) | (enabled ? 0x80 : 0));
}

void LSM6DSLFull::configure_pedometer(uint8_t threshold, bool use_4g, uint8_t debounce_time,
                                      uint8_t debounce_steps) {
    const uint8_t regs[2] = {BANKA_PEDO_THS, BANKA_PEDO_DEB};
    const uint8_t vals[2] = {
        static_cast<uint8_t>((use_4g ? 0x80 : 0) | (threshold & 0x1F)),
        static_cast<uint8_t>(((debounce_time & 0x1F) << 3) | (debounce_steps & 0x07))};
    _bank_a_write(regs, vals, 2);
}

void LSM6DSLFull::enable_pedometer(bool enabled) {
    _set_ctrl10((_ctrl10 & ~0x10) | (enabled ? 0x10 : 0));
    _func(FUNC_PEDO, enabled);
}

uint16_t LSM6DSLFull::step_count() {
    uint8_t b[2];
    _connection.read(REG_STEP_COUNTER, b, 2);
    return static_cast<uint16_t>(b[0] | (b[1] << 8));
}

void LSM6DSLFull::reset_step_count() {
    _w(REG_CTRL10_C, _ctrl10 | 0x02);
    _w(REG_CTRL10_C, _ctrl10);
}

void LSM6DSLFull::enable_tilt(bool enabled) {
    _set_ctrl10((_ctrl10 & ~0x08) | (enabled ? 0x08 : 0));
    _func(FUNC_TILT, enabled);
}

void LSM6DSLFull::configure_significant_motion(uint8_t threshold) {
    const uint8_t regs[1] = {BANKA_SM_THS};
    const uint8_t vals[1] = {threshold};
    _bank_a_write(regs, vals, 1);
}

void LSM6DSLFull::enable_significant_motion(bool enabled) {
    _set_ctrl10((_ctrl10 & ~0x01) | (enabled ? 0x01 : 0));
    _func(FUNC_SIGM, enabled);
}

bool LSM6DSLFull::_wait_sample(uint8_t mask) {
    for (uint16_t i = 0; i < 500; i++) {
        if (_r1(REG_STATUS) & mask) return true;
        DELAY_MS(1);
    }
    return false;
}

bool LSM6DSLFull::_avg(uint8_t reg, uint8_t mask, float out[3]) {
    float acc[3] = {0, 0, 0};
    for (uint8_t n = 0; n < 5; n++) {
        if (!_wait_sample(mask)) return false;
        uint8_t b[6];
        _connection.read(reg, b, 6);
        for (uint8_t i = 0; i < 3; i++) acc[i] += le16(b + 2 * i);
    }
    for (uint8_t i = 0; i < 3; i++) out[i] = acc[i] / 5.0f;
    return true;
}

bool LSM6DSLFull::_self_test(uint8_t ctrl_reg, uint8_t ctrl_val, uint8_t st_val, uint8_t data_reg,
                             uint8_t mask, uint8_t saved, float lo, float hi, float lsb,
                             float scale, float out[3]) {
    float off[3] = {0, 0, 0}, on[3] = {0, 0, 0};
    uint8_t b[6];
    bool ok = true;
    _w(REG_CTRL5_C, 0x00);
    _w(ctrl_reg, ctrl_val);
    DELAY_MS(100);
    ok = ok && _wait_sample(mask);
    _connection.read(data_reg, b, 6);        // discard
    ok = ok && _avg(data_reg, mask, off);
    _w(REG_CTRL5_C, st_val);
    DELAY_MS(100);
    ok = ok && _wait_sample(mask);
    _connection.read(data_reg, b, 6);
    ok = ok && _avg(data_reg, mask, on);
    _w(REG_CTRL5_C, 0x00);
    _w(ctrl_reg, saved);
    DELAY_MS(80);
    for (uint8_t i = 0; i < 3; i++) {
        float d = fabsf(on[i] - off[i]) * lsb;
        if (d < lo || d > hi) ok = false;
        out[i] = d / 1000.0f * scale;
    }
    return ok;
}

bool LSM6DSLFull::self_test_accel(float xyz[3]) {
    if (!_initialized) { return false; }
    return _self_test(REG_CTRL1_XL, 0x30, 0x01, REG_OUTX_L_XL, 0x01, _ctrl1,
                      90.0f, 1700.0f, 0.061f, G_MS2, xyz);
}

bool LSM6DSLFull::self_test_gyro(float xyz[3]) {
    if (!_initialized) { return false; }
    return _self_test(REG_CTRL2_G, 0x5C, 0x04, REG_OUTX_L_G, 0x02, _ctrl2,
                      150000.0f, 700000.0f, 70.0f, DEG2RAD, xyz);
}

void LSM6DSLFull::reset() {
    _soft_reset();
    _ctrl1 = _ctrl2 = _ctrl4 = _ctrl6 = _ctrl7 = _ctrl8 = _ctrl10 = 0;
    _ctrl3 = 0x04;
    _tap_cfg = _tap_ths = _wake_ths = _wake_dur = 0;
    _int1 = _int2 = _md1 = _md2 = 0;
    _fifo_mode_odr = 0;
    _func_users = 0;
    _accel_fs = 0; _gyro_fs = 1;
    _update_sens();
}

void LSM6DSLFull::configure_interrupt_pins(bool active_low, bool open_drain, bool latched,
                                           bool pulsed_data_ready, bool all_on_int1) {
    _set_ctrl3((_ctrl3 & ~0x30) | (active_low ? 0x20 : 0) | (open_drain ? 0x10 : 0));
    _set_tap_cfg((_tap_cfg & ~0x01) | (latched ? 0x01 : 0));
    _w(REG_DRDY_PULSE, pulsed_data_ready ? 0x80 : 0x00);
    _set_ctrl4((_ctrl4 & ~0x20) | (all_on_int1 ? 0x20 : 0));
}

// ctrl_bit: INTx_CTRL bit (0 if routed via MDx_CFG), md_bit: MDx_CFG bit,
// pins: bit 0 = INT1 allowed, bit 1 = INT2 allowed
static bool route_info(uint16_t source, uint8_t& ctrl_bit, uint8_t& md_bit, uint8_t& pins) {
    ctrl_bit = 0; md_bit = 0; pins = 3;
    switch (source) {
        case 0x0001: ctrl_bit = 0x01; return true;
        case 0x0002: ctrl_bit = 0x02; return true;
        case 0x0004: ctrl_bit = 0x04; pins = 2; return true;
        case 0x0008: ctrl_bit = 0x08; return true;
        case 0x0010: ctrl_bit = 0x10; return true;
        case 0x0020: ctrl_bit = 0x20; return true;
        case 0x0040: md_bit = 0x20; return true;
        case 0x0080: md_bit = 0x10; return true;
        case 0x0100: md_bit = 0x80; return true;
        case 0x0200: md_bit = 0x40; return true;
        case 0x0400: md_bit = 0x08; return true;
        case 0x0800: md_bit = 0x04; return true;
        case 0x1000: md_bit = 0x02; return true;
        case 0x2000: ctrl_bit = 0x80; pins = 1; return true;
        case 0x4000: ctrl_bit = 0x40; pins = 1; return true;
        case 0x8000: ctrl_bit = 0x40; pins = 2; return true;
        default: return false;
    }
}

void LSM6DSLFull::_route(uint16_t source, uint8_t pin, bool on) {
    uint8_t ctrl_bit, md_bit, pins;
    if (!route_info(source, ctrl_bit, md_bit, pins)) return;
    if (pin < 1 || pin > 2 || !(pins & (1 << (pin - 1)))) return;
    if (ctrl_bit) {
        uint8_t& r = (pin == 1) ? _int1 : _int2;
        r = on ? (r | ctrl_bit) : (r & ~ctrl_bit);
        _w(pin == 1 ? REG_INT1_CTRL : REG_INT2_CTRL, r);
    } else {
        uint8_t& r = (pin == 1) ? _md1 : _md2;
        r = on ? (r | md_bit) : (r & ~md_bit);
        _w(pin == 1 ? REG_MD1_CFG : REG_MD2_CFG, r);
    }
}

void LSM6DSLFull::enable_interrupt(uint16_t source, uint8_t pin) {
    _route(source, pin, true);
    uint8_t ctrl_bit, md_bit, pins;
    if (route_info(source, ctrl_bit, md_bit, pins) && md_bit) _basic_ints();
}

void LSM6DSLFull::disable_interrupt(uint16_t source, uint8_t pin) {
    _route(source, pin, false);
    if (!(_md1 || _md2)) enable_basic_interrupts(false);
}

uint16_t LSM6DSLFull::poll_interrupt() {
    uint8_t src[4];                           // WAKE_UP_SRC, TAP_SRC, D6D_SRC, STATUS_REG
    _connection.read(REG_WAKE_UP_SRC, src, 4);
    uint8_t fifo = _r1(REG_FIFO_STATUS2);
    uint8_t func = _r1(REG_FUNC_SRC1);
    uint8_t wu = src[0], tap = src[1], d6d = src[2], st = src[3];
    uint16_t status = st & 0x07;
    if (fifo & 0x80) status |= SOURCE_FIFO_THRESHOLD;
    if (fifo & 0x40) status |= SOURCE_FIFO_OVERRUN;
    if (fifo & 0x20) status |= SOURCE_FIFO_FULL;
    if (wu & 0x08) status |= SOURCE_WAKE_UP;
    if (wu & 0x20) status |= SOURCE_FREE_FALL;
    if (wu & 0x10) status |= SOURCE_SLEEP;
    if (tap & 0x20) status |= SOURCE_SINGLE_TAP;
    if (tap & 0x10) status |= SOURCE_DOUBLE_TAP;
    if (d6d & 0x40) status |= SOURCE_ORIENTATION;
    if (func & 0x20) status |= SOURCE_TILT;
    if (func & 0x10) status |= SOURCE_STEP_DETECTED;
    if (func & 0x40) status |= SOURCE_SIGNIFICANT_MOTION;
    if (func & 0x08) status |= SOURCE_STEP_OVERFLOW;
    return status;
}

void LSM6DSLFull::on_interrupt(void (*callback)(uint16_t status)) {
    _int_callback = callback;
    _int_pin = _connection.intPin();
    _active_instance = this;
    if (_int_pin) _int_pin->onEdge(&_edge_trampoline, InputPin::kRising);
}

void LSM6DSLFull::off_interrupt() {
    if (_int_pin) _int_pin->offEdge(&_edge_trampoline);
    _int_pin = nullptr;
    _int_callback = nullptr;
    if (_active_instance == this) _active_instance = nullptr;
}

void LSM6DSLFull::_edge_trampoline() {
    if (_active_instance) _active_instance->_handle_edge();
}

void LSM6DSLFull::_handle_edge() {
    if (!_int_callback) return;
    uint16_t status = poll_interrupt();
    if (status) _int_callback(status);
}
