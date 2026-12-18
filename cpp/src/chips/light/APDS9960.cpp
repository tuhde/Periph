#include "APDS9960.h"

#ifdef __linux__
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

APDS9960Minimal::APDS9960Minimal(RegisterConnection& connection)
    : _connection(connection) {
    DELAY_MS(6);
    uint8_t id = _read_reg(REG_ID);
    if (id != 0xAB) {
        _initialized = false;
        return;
    }
    { uint8_t v = 0x00; _connection.write(REG_ENABLE, &v, 1); }
    { uint8_t v = ATIME_DEFAULT; _connection.write(REG_ATIME, &v, 1); }
    { uint8_t v = CONTROL_DEFAULT; _connection.write(REG_CONTROL, &v, 1); }
    { uint8_t v = CONFIG2_DEFAULT; _connection.write(REG_CONFIG2, &v, 1); }
    { uint8_t v = 0x03; _connection.write(REG_ENABLE, &v, 1); }
    DELAY_MS(210);
}

uint8_t APDS9960Minimal::_read_reg(uint8_t reg) {
    uint8_t val;
    _connection.read(reg, &val, 1);
    return val;
}

uint16_t APDS9960Minimal::_read_reg16_le(uint8_t reg) {
    uint8_t buf[2];
    _connection.read(reg, buf, 2);
    return (uint16_t)buf[0] | ((uint16_t)buf[1] << 8);
}

uint16_t APDS9960Minimal::color_clear() {
    if (!_initialized) { return 0; }
    return _read_reg16_le(REG_CDATAL);
}

uint16_t APDS9960Minimal::color_red() {
    if (!_initialized) { return 0; }
    uint8_t buf[8];
    _connection.read(REG_CDATAL, buf, 8);
    return (uint16_t)buf[2] | ((uint16_t)buf[3] << 8);
}

uint16_t APDS9960Minimal::color_green() {
    if (!_initialized) { return 0; }
    uint8_t buf[8];
    _connection.read(REG_CDATAL, buf, 8);
    return (uint16_t)buf[4] | ((uint16_t)buf[5] << 8);
}

uint16_t APDS9960Minimal::color_blue() {
    if (!_initialized) { return 0; }
    uint8_t buf[8];
    _connection.read(REG_CDATAL, buf, 8);
    return (uint16_t)buf[6] | ((uint16_t)buf[7] << 8);
}

void APDS9960Minimal::color(uint16_t& clear, uint16_t& red, uint16_t& green, uint16_t& blue) {
    if (!_initialized) { clear = red = green = blue = 0; return; }
    uint8_t buf[8];
    _connection.read(REG_CDATAL, buf, 8);
    clear = (uint16_t)buf[0] | ((uint16_t)buf[1] << 8);
    red   = (uint16_t)buf[2] | ((uint16_t)buf[3] << 8);
    green = (uint16_t)buf[4] | ((uint16_t)buf[5] << 8);
    blue  = (uint16_t)buf[6] | ((uint16_t)buf[7] << 8);
}

// APDS9960Full

APDS9960Full::APDS9960Full(RegisterConnection& connection)
    : APDS9960Minimal(connection) {}

void APDS9960Full::enable_proximity(bool enabled) {
    uint8_t val = _read_reg(REG_ENABLE);
    if (enabled) val |= 0x04;
    else         val &= ~0x04;
    { uint8_t v = val; _connection.write(REG_ENABLE, &v, 1); }
}

uint8_t APDS9960Full::proximity() {
    if (!_initialized) { return 0; }
    return _read_reg(REG_PDATA);
}

void APDS9960Full::enable_wait(bool enabled) {
    uint8_t val = _read_reg(REG_ENABLE);
    if (enabled) val |= 0x08;
    else         val &= ~0x08;
    { uint8_t v = val; _connection.write(REG_ENABLE, &v, 1); }
}

void APDS9960Full::configure_wait(uint8_t wtime, bool wlong) {
    { uint8_t v = wtime; _connection.write(REG_WTIME, &v, 1); }
    uint8_t c1 = _read_reg(REG_CONFIG1);
    if (wlong) c1 |= 0x02;
    else       c1 &= ~0x02;
    c1 = (c1 & 0x03) | 0x60;
    { uint8_t v = c1; _connection.write(REG_CONFIG1, &v, 1); }
}

void APDS9960Full::configure_als(uint8_t atime, uint8_t again) {
    { uint8_t v = atime; _connection.write(REG_ATIME, &v, 1); }
    uint8_t ctrl = _read_reg(REG_CONTROL);
    ctrl = (ctrl & 0xFC) | (again & 0x03);
    { uint8_t v = ctrl; _connection.write(REG_CONTROL, &v, 1); }
}

void APDS9960Full::configure_proximity_led(uint8_t ldrive, uint8_t pgain, uint8_t ppulse, uint8_t pplen) {
    uint8_t ctrl = _read_reg(REG_CONTROL);
    ctrl = ((ldrive & 0x03) << 6) | ((pgain & 0x03) << 2) | (ctrl & 0x03);
    { uint8_t v = ctrl; _connection.write(REG_CONTROL, &v, 1); }
    { uint8_t v = ((pplen & 0x03) << 6) | (ppulse & 0x3F); _connection.write(REG_PPULSE, &v, 1); }
}

void APDS9960Full::set_led_boost(uint8_t boost) {
    uint8_t c2 = _read_reg(REG_CONFIG2);
    c2 = (c2 & 0xCF) | ((boost & 0x03) << 4) | 0x01;
    { uint8_t v = c2; _connection.write(REG_CONFIG2, &v, 1); }
}

void APDS9960Full::als_threshold(uint16_t low, uint16_t high) {
    { uint8_t v = low & 0xFF; _connection.write(REG_AILTL, &v, 1); }
    { uint8_t v = (low >> 8) & 0xFF; _connection.write(REG_AILTH, &v, 1); }
    { uint8_t v = high & 0xFF; _connection.write(REG_AIHTL, &v, 1); }
    { uint8_t v = (high >> 8) & 0xFF; _connection.write(REG_AIHTH, &v, 1); }
}

void APDS9960Full::proximity_threshold(uint8_t low, uint8_t high) {
    { uint8_t v = low; _connection.write(REG_PILT, &v, 1); }
    { uint8_t v = high; _connection.write(REG_PIHT, &v, 1); }
}

void APDS9960Full::set_persistence(uint8_t ppers, uint8_t apers) {
    { uint8_t v = ((ppers & 0x0F) << 4) | (apers & 0x0F); _connection.write(REG_PERS, &v, 1); }
}

void APDS9960Full::enable_als_interrupt(bool enabled) {
    uint8_t val = _read_reg(REG_ENABLE);
    if (enabled) val |= 0x10;
    else         val &= ~0x10;
    { uint8_t v = val; _connection.write(REG_ENABLE, &v, 1); }
}

void APDS9960Full::enable_proximity_interrupt(bool enabled) {
    uint8_t val = _read_reg(REG_ENABLE);
    if (enabled) val |= 0x20;
    else         val &= ~0x20;
    { uint8_t v = val; _connection.write(REG_ENABLE, &v, 1); }
}

void APDS9960Full::clear_proximity_interrupt() {
    uint8_t reg = REG_PICLEAR;
    _connection.write(&reg, 1);
}

void APDS9960Full::clear_als_interrupt() {
    uint8_t reg = REG_CICLEAR;
    _connection.write(&reg, 1);
}

void APDS9960Full::clear_all_interrupts() {
    uint8_t reg = REG_AICLEAR;
    _connection.write(&reg, 1);
}

void APDS9960Full::set_proximity_offset(int8_t ur, int8_t dl) {
    auto encode = [](int8_t v) -> uint8_t {
        if (v < 0) return 0x80 | ((-v) & 0x7F);
        return v & 0x7F;
    };
    { uint8_t v = encode(ur); _connection.write(REG_POFFSET_UR, &v, 1); }
    { uint8_t v = encode(dl); _connection.write(REG_POFFSET_DL, &v, 1); }
}

void APDS9960Full::set_proximity_mask(bool u, bool d, bool l, bool r) {
    uint8_t c3 = _read_reg(REG_CONFIG3) & 0xF0;
    if (u) c3 |= 0x08;
    if (d) c3 |= 0x04;
    if (l) c3 |= 0x02;
    if (r) c3 |= 0x01;
    { uint8_t v = c3; _connection.write(REG_CONFIG3, &v, 1); }
}

void APDS9960Full::enable_gesture(bool enabled) {
    uint8_t val = _read_reg(REG_ENABLE);
    if (enabled) {
        val |= 0x40;
        { uint8_t v = val; _connection.write(REG_ENABLE, &v, 1); }
        uint8_t g4 = _read_reg(REG_GCONF4);
        g4 |= 0x01;
        { uint8_t v = g4; _connection.write(REG_GCONF4, &v, 1); }
    } else {
        val &= ~0x40;
        { uint8_t v = val; _connection.write(REG_ENABLE, &v, 1); }
        uint8_t g4 = _read_reg(REG_GCONF4);
        g4 &= ~0x01;
        { uint8_t v = g4; _connection.write(REG_GCONF4, &v, 1); }
    }
}

void APDS9960Full::configure_gesture(uint8_t ggain, uint8_t gldrive, uint8_t gpulse,
                                      uint8_t gplen, uint8_t gwtime, uint8_t gpenth, uint8_t gexth) {
    { uint8_t v = gpenth; _connection.write(REG_GPENTH, &v, 1); }
    { uint8_t v = gexth; _connection.write(REG_GEXTH, &v, 1); }
    uint8_t g2 = ((ggain & 0x03) << 5) | ((gldrive & 0x03) << 3) | (gwtime & 0x07);
    { uint8_t v = g2; _connection.write(REG_GCONF2, &v, 1); }
    { uint8_t v = ((gplen & 0x03) << 6) | (gpulse & 0x3F); _connection.write(REG_GPULSE, &v, 1); }
}

bool APDS9960Full::gesture_available() {
    return (_read_reg(REG_GSTATUS) & 0x01) != 0;
}

uint8_t APDS9960Full::read_gesture_fifo(uint8_t* buf, uint8_t max_len) {
    if (!_initialized) { return 0; }
    uint8_t level = _read_reg(REG_GFLVL);
    if (level == 0) return 0;
    if (level > max_len) level = max_len;
    for (uint8_t i = 0; i < level; i++) {
        _connection.read(REG_GFIFO_U, buf + i * 4, 4);
    }
    return level;
}

uint8_t APDS9960Full::gesture_fifo_level() {
    return _read_reg(REG_GFLVL);
}

void APDS9960Full::clear_gesture_fifo() {
    uint8_t g4 = _read_reg(REG_GCONF4);
    g4 |= 0x04;
    { uint8_t v = g4; _connection.write(REG_GCONF4, &v, 1); }
}

void APDS9960Full::enable_gesture_interrupt(bool enabled) {
    uint8_t g4 = _read_reg(REG_GCONF4);
    if (enabled) g4 |= 0x02;
    else         g4 &= ~0x02;
    { uint8_t v = g4; _connection.write(REG_GCONF4, &v, 1); }
}

uint8_t APDS9960Full::status() {
    return _read_reg(REG_STATUS);
}

bool APDS9960Full::is_als_valid() {
    return (_read_reg(REG_STATUS) & 0x01) != 0;
}

bool APDS9960Full::is_proximity_valid() {
    return (_read_reg(REG_STATUS) & 0x02) != 0;
}

bool APDS9960Full::is_als_saturated() {
    return (_read_reg(REG_STATUS) & 0x80) != 0;
}

bool APDS9960Full::is_proximity_saturated() {
    return (_read_reg(REG_STATUS) & 0x40) != 0;
}

uint8_t APDS9960Full::chip_id() {
    return _read_reg(REG_ID);
}
