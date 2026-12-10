#include "SSD1327.h"

#ifdef ARDUINO
#include <Arduino.h>
#elif defined(__ZEPHYR__)
#include <zephyr/kernel.h>
static inline void delay(unsigned long ms) { k_sleep(K_MSEC(ms)); }
#elif defined(ESP_PLATFORM)
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
static inline void delay(unsigned long ms) { vTaskDelay(pdMS_TO_TICKS(ms)); }
#elif __has_include(<stm32f4xx_hal.h>)
#include <stm32f4xx_hal.h>
static inline void delay(unsigned long ms) { HAL_Delay(ms); }
#elif __has_include(<pico/time.h>)
#include <pico/time.h>
static inline void delay(unsigned long ms) { sleep_ms(ms); }
#else
#include <unistd.h>
static inline void delay(unsigned long ms) { usleep(ms * 1000UL); }
#endif

constexpr uint16_t SSD1327Minimal::WIDTH;
constexpr uint16_t SSD1327Minimal::HEIGHT;
constexpr size_t   SSD1327Minimal::I2C_CHUNK;

SSD1327Minimal::SSD1327Minimal(MonoOledBus* bus, Connection* connection, uint16_t width, uint16_t height,
                               uint8_t remap)
    : _i2c(connection), _bus(bus ? *bus : static_cast<MonoOledBus&>(_i2c)), _valid(true), _width(width),
      _height(height), _row_bytes(static_cast<uint16_t>(width / 2)), _remap(remap), _deep(false),
      _second_precharge(false), _ext_vsl(false), _fb{} {
    if (width < 2 || width > WIDTH || (width & 1) || height < 16 || height > HEIGHT) {
        _valid = false;
        return;
    }
    _init_sequence();
}

void SSD1327Minimal::_command(const uint8_t* bytes, size_t len) { _bus.write_commands(bytes, len); }
void SSD1327Minimal::_command1(uint8_t a) { _command(&a, 1); }
void SSD1327Minimal::_command2(uint8_t a, uint8_t b) {
    const uint8_t buf[2] = {a, b};
    _command(buf, 2);
}

void SSD1327Minimal::_window(uint8_t col0, uint8_t col1, uint8_t row0, uint8_t row1) {
    const uint8_t buf[6] = {CMD_COLUMN, col0, col1, CMD_ROW, row0, row1};
    _command(buf, sizeof(buf));
}

void SSD1327Minimal::_init_sequence() {
    _bus.hardware_reset();
    delay(300);
    const uint8_t setup[25] = {CMD_LOCK, 0x12,
                               CMD_DISPLAY_OFF,
                               CMD_MULTIPLEX, static_cast<uint8_t>(_height - 1),
                               CMD_START_LINE, 0x00,
                               CMD_OFFSET, 0x00,
                               CMD_REMAP, _remap,
                               CMD_FUNCTION_A, 0x01,
                               CMD_CONTRAST, 0x7F,
                               CMD_PHASE, 0x74,
                               CMD_CLOCK, 0x00,
                               CMD_GRAY_LINEAR,
                               CMD_PRECHARGE_V, 0x05,
                               CMD_VCOMH, 0x05,
                               CMD_MODE_NORMAL};
    _command(setup, sizeof(setup));
    show();  // the framebuffer is still zero: this is the RAM clear
    _command1(CMD_DISPLAY_ON);
    delay(200);
}

void SSD1327Minimal::clear(uint8_t gray) {
    const uint8_t g = gray & 0x0F;
    const uint8_t v = static_cast<uint8_t>(g | (g << 4));
    const size_t n = static_cast<size_t>(_row_bytes) * _height;
    for (size_t i = 0; i < n && _valid; i++) _fb[i] = v;
}

void SSD1327Minimal::set_pixel(int16_t x, int16_t y, uint8_t gray) {
    if (!_valid || x < 0 || y < 0 || x >= _width || y >= _height) return;
    uint8_t& b = _fb[static_cast<size_t>(y) * _row_bytes + (x >> 1)];
    const uint8_t g = gray & 0x0F;
    b = (x & 1) ? static_cast<uint8_t>((b & 0x0F) | (g << 4)) : static_cast<uint8_t>((b & 0xF0) | g);
}

void SSD1327Minimal::show() {
    if (!_valid) return;
    _window(0, static_cast<uint8_t>(_row_bytes - 1), 0, static_cast<uint8_t>(_height - 1));
    _bus.write_data(_fb, static_cast<size_t>(_row_bytes) * _height);
}

// ---- Full -------------------------------------------------------------------------------------

uint8_t SSD1327Full::get_pixel(int16_t x, int16_t y) const {
    if (!_valid || x < 0 || y < 0 || x >= _width || y >= _height) return 0;
    return (_fb[static_cast<size_t>(y) * _row_bytes + (x >> 1)] >> (4 * (x & 1))) & 0x0F;
}

void SSD1327Full::draw_line(int16_t x0, int16_t y0, int16_t x1, int16_t y1, uint8_t gray) {
    int dx = x1 > x0 ? x1 - x0 : x0 - x1;
    int dy = -(y1 > y0 ? y1 - y0 : y0 - y1);
    int sx = x0 < x1 ? 1 : -1;
    int sy = y0 < y1 ? 1 : -1;
    int err = dx + dy;
    for (;;) {
        set_pixel(x0, y0, gray);
        if (x0 == x1 && y0 == y1) break;
        int e2 = 2 * err;
        if (e2 >= dy) { err += dy; x0 = static_cast<int16_t>(x0 + sx); }
        if (e2 <= dx) { err += dx; y0 = static_cast<int16_t>(y0 + sy); }
    }
}

void SSD1327Full::draw_rect(int16_t x, int16_t y, int16_t w, int16_t h, uint8_t gray, bool fill) {
    if (w <= 0 || h <= 0) return;
    if (fill) {
        for (int16_t yy = y; yy < y + h; yy++)
            for (int16_t xx = x; xx < x + w; xx++) set_pixel(xx, yy, gray);
        return;
    }
    draw_line(x, y, static_cast<int16_t>(x + w - 1), y, gray);
    draw_line(x, static_cast<int16_t>(y + h - 1), static_cast<int16_t>(x + w - 1), static_cast<int16_t>(y + h - 1), gray);
    draw_line(x, y, x, static_cast<int16_t>(y + h - 1), gray);
    draw_line(static_cast<int16_t>(x + w - 1), y, static_cast<int16_t>(x + w - 1), static_cast<int16_t>(y + h - 1), gray);
}

bool SSD1327Full::blit(int16_t x, int16_t y, const uint8_t* data, size_t len, int16_t w, int16_t h, uint8_t gray) {
    if (w < 0 || h < 0 || data == nullptr) return false;
    const size_t stride = static_cast<size_t>(w + 7) / 8;
    if (len < stride * static_cast<size_t>(h)) return false;
    for (int16_t j = 0; j < h; j++)
        for (int16_t i = 0; i < w; i++)
            if (data[j * stride + (i >> 3)] & (0x80 >> (i & 7))) set_pixel(static_cast<int16_t>(x + i), static_cast<int16_t>(y + j), gray);
    return true;
}

bool SSD1327Full::blit_gray(int16_t x, int16_t y, const uint8_t* data, size_t len, int16_t w, int16_t h) {
    if (w < 0 || h < 0 || data == nullptr) return false;
    const size_t stride = static_cast<size_t>(w + 1) / 2;
    if (len < stride * static_cast<size_t>(h)) return false;
    for (int16_t j = 0; j < h; j++)
        for (int16_t i = 0; i < w; i++)
            set_pixel(static_cast<int16_t>(x + i), static_cast<int16_t>(y + j),
                      (data[j * stride + (i >> 1)] >> (4 * (i & 1))) & 0x0F);
    return true;
}

void SSD1327Full::show_region(int16_t x, int16_t y, int16_t w, int16_t h) {
    if (!_valid) return;
    int x0 = (x < 0 ? 0 : x) & ~1;
    int xe = x + w < _width ? x + w : _width;
    int x1 = (xe + 1) & ~1;
    int y0 = y < 0 ? 0 : y;
    int y1 = y + h < _height ? y + h : _height;
    if (x1 <= x0 || y1 <= y0) return;
    _window(static_cast<uint8_t>(x0 >> 1), static_cast<uint8_t>((x1 >> 1) - 1), static_cast<uint8_t>(y0), static_cast<uint8_t>(y1 - 1));
    const size_t n = static_cast<size_t>((x1 - x0) / 2);
    for (int r = y0; r < y1; r++) _bus.write_data(&_fb[static_cast<size_t>(r) * _row_bytes + (x0 >> 1)], n);
}

void SSD1327Full::set_contrast(uint8_t value) { _command2(CMD_CONTRAST, value); }
void SSD1327Full::set_display(bool on) { _command1(on ? CMD_DISPLAY_ON : CMD_DISPLAY_OFF); }

void SSD1327Full::sleep(bool deep) {
    _command1(CMD_DISPLAY_OFF);
    if (deep) {
        _command2(CMD_FUNCTION_A, 0x00);
        _deep = true;
    }
}

void SSD1327Full::wake() {
    if (_deep) {
        _command2(CMD_FUNCTION_A, 0x01);
        _deep = false;
        delay(1);
    }
    _command1(CMD_DISPLAY_ON);
    delay(200);
}

void SSD1327Full::set_invert(bool on) { _command1(on ? 0xA7 : CMD_MODE_NORMAL); }

bool SSD1327Full::set_all_on(uint8_t mode) {
    if (mode > 2) return false;
    _command1(static_cast<uint8_t>(CMD_MODE_NORMAL + mode));
    return true;
}

void SSD1327Full::set_flip(bool horizontal, bool vertical) {
    uint8_t r = _remap & ~0x13;
    if (horizontal) r |= 0x03;
    if (vertical) r |= 0x10;
    set_remap(r);
}

void SSD1327Full::set_remap(uint8_t value) {
    _remap = value;
    _command2(CMD_REMAP, value);
}

void SSD1327Full::set_start_line(uint8_t line) { _command2(CMD_START_LINE, line & 0x7F); }
void SSD1327Full::set_display_offset(uint8_t offset) { _command2(CMD_OFFSET, offset & 0x7F); }

bool SSD1327Full::set_multiplex(uint8_t ratio) {
    if (ratio < 16 || ratio > 128) return false;
    _command2(CMD_MULTIPLEX, static_cast<uint8_t>(ratio - 1));
    return true;
}

bool SSD1327Full::set_clock(uint8_t divide, uint8_t osc) {
    if (divide < 1 || divide > 16 || osc > 15) return false;
    _command2(CMD_CLOCK, static_cast<uint8_t>((osc << 4) | (divide - 1)));
    return true;
}

bool SSD1327Full::set_phase_length(uint8_t phase1, uint8_t phase2) {
    if (phase1 < 1 || phase1 > 15 || phase2 < 1 || phase2 > 15) return false;
    _command2(CMD_PHASE, static_cast<uint8_t>((phase2 << 4) | phase1));
    return true;
}

void SSD1327Full::_function_b() {
    _command2(CMD_FUNCTION_B, static_cast<uint8_t>(0x60 | (_second_precharge ? 0x02 : 0) | (_ext_vsl ? 0x01 : 0)));
}

bool SSD1327Full::set_second_precharge(bool enable, uint8_t period) {
    if (period < 1 || period > 15) return false;
    _second_precharge = enable;
    _function_b();
    _command2(CMD_PRECHARGE2, period);
    return true;
}

bool SSD1327Full::set_precharge_voltage(uint8_t value) {
    if (value > 8) return false;
    _command2(CMD_PRECHARGE_V, value);
    return true;
}

bool SSD1327Full::set_vcomh(uint8_t value) {
    if (value > 7) return false;
    _command2(CMD_VCOMH, value);
    return true;
}

bool SSD1327Full::set_gray_table(const uint8_t* widths) {
    if (widths == nullptr) {
        _command1(CMD_GRAY_LINEAR);
        return true;
    }
    uint8_t stream[16];
    stream[0] = CMD_GRAY_TABLE;
    uint8_t prev = 0;
    for (int i = 0; i < 15; i++) {
        if (widths[i] <= prev || widths[i] > 63) return false;
        prev = widths[i];
        stream[i + 1] = widths[i];
    }
    _command(stream, sizeof(stream));
    return true;
}

void SSD1327Full::set_vdd_regulator(bool internal) { _command2(CMD_FUNCTION_A, internal ? 1 : 0); }

void SSD1327Full::set_external_vsl(bool external) {
    _ext_vsl = external;
    _function_b();
}

bool SSD1327Full::set_gpio(uint8_t mode) {
    if (mode > 3) return false;
    _command2(CMD_GPIO, mode);
    return true;
}

void SSD1327Full::set_command_lock(bool lock) { _command2(CMD_LOCK, lock ? 0x16 : 0x12); }

bool SSD1327Full::set_scroll_horizontal(bool right, uint8_t start_row, uint8_t end_row, uint8_t interval,
                                        uint8_t start_col, uint8_t end_col) {
    if (interval > 7) return false;
    const uint8_t buf[8] = {static_cast<uint8_t>(right ? 0x26 : 0x27), 0x00, start_row, interval, end_row,
                            start_col, end_col, 0x00};
    _command(buf, sizeof(buf));
    return true;
}

void SSD1327Full::scroll_start() { _command1(0x2F); }

void SSD1327Full::scroll_stop() {
    _command1(0x2E);
    show();
}

void SSD1327Full::send_command(const uint8_t* bytes, size_t len) { _command(bytes, len); }
