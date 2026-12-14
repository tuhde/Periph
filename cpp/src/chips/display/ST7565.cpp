#include "ST7565.h"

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

constexpr uint16_t ST756xCore::WIDTH;
constexpr uint16_t ST756xCore::HEIGHT;
constexpr uint8_t  ST756xCore::ICON_PAGE;

ST756xCore::ST756xCore(MonoOledBus& bus, ST756xVariant variant, uint16_t width, uint16_t height,
                       uint8_t column_offset, uint8_t bias, uint8_t rr, uint8_t contrast, uint8_t booster,
                       bool seg_reverse, bool com_reverse)
    : _bus(bus), _variant(variant), _valid(true), _width(width), _height(height),
      _pages(static_cast<uint8_t>(height / 8)), _offset(column_offset), _bias(bias), _rr(rr),
      _contrast(contrast), _booster(booster), _seg_reverse(seg_reverse), _com_reverse(com_reverse),
      _mx(seg_reverse), _my(com_reverse), _start_line(0), _invert(false), _all_on(false), _display_on(false),
      _sleeping(false), _power(0x07), _n_line(0), _high_power(false), _apc0(0x90), _fb{},
      _canvas(_fb, width < 1 || width > WIDTH ? WIDTH : width,
              height < 8 || height > HEIGHT ? HEIGHT : static_cast<uint16_t>(height - height % 8)) {
    if (width < 1 || width > WIDTH || height < 8 || height > HEIGHT || (height % 8) != 0 ||
        static_cast<uint16_t>(column_offset) + width > WIDTH || (bias != 7 && bias != 9) ||
        rr > 7 || contrast > 63 || !_drive_ok(rr, contrast) || _booster_code(booster) == 0xFF) {
        _valid = false;
        return;
    }
    _init_sequence();
}

uint8_t ST756xCore::_ratio_code(float ratio) {
    if (!(ratio >= 3.0f && ratio <= 6.5f)) return 0xFF;
    const float steps = (ratio - 3.0f) * 2.0f;
    const uint8_t whole = static_cast<uint8_t>(steps + 0.5f);
    const float error = steps - whole;
    if (error > 0.001f || error < -0.001f) return 0xFF;
    return whole;
}

bool ST756xCore::_drive_ok(uint8_t rr, uint8_t contrast) const {
    if (_variant != ST756xVariant::UC1701) return true;
    if (rr == 5) return contrast <= 62;
    if (rr == 6) return contrast <= 48;
    if (rr == 7) return contrast <= 37;
    return true;
}

uint8_t ST756xCore::_booster_code(uint8_t level) const {
    if (level == 4) return 0x00;
    if (level == 5) return 0x01;
    if (level == 6 && _variant != ST756xVariant::ST7567) return 0x03;
    return 0xFF;
}

size_t ST756xCore::_drive_stream(uint8_t* out) const {
    size_t n = 0;
    if (_variant == ST756xVariant::ST7565 || _variant == ST756xVariant::ST7567) {
        out[n++] = CMD_BOOSTER;
        out[n++] = _booster_code(_booster);
    }
    out[n++] = static_cast<uint8_t>(CMD_RATIO | _rr);
    out[n++] = CMD_VOLUME;
    out[n++] = _contrast;
    if (_variant == ST756xVariant::UC1701) {
        out[n++] = CMD_APC0;
        out[n++] = _apc0;
    }
    return n;
}

void ST756xCore::_sleep_ms(uint32_t ms) {
    delay(ms);
}

void ST756xCore::_command(const uint8_t* bytes, size_t len) {
    _bus.write_commands(bytes, len);
}

void ST756xCore::_command1(uint8_t a) {
    _command(&a, 1);
}

void ST756xCore::_command2(uint8_t a, uint8_t b) {
    const uint8_t buf[2] = {a, b};
    _command(buf, 2);
}

uint8_t ST756xCore::_ram_column() const {
    return static_cast<uint8_t>(_mx ? WIDTH - _width - _offset : _offset);
}

uint8_t ST756xCore::_bias_command() const {
    return static_cast<uint8_t>(CMD_BIAS | (_bias == 7 ? 1 : 0));
}

/** `data == nullptr` writes zeros. */
void ST756xCore::_write_page(uint8_t page, uint8_t column, const uint8_t* data, size_t len) {
    const uint8_t address[3] = {static_cast<uint8_t>(CMD_PAGE | page),
                                static_cast<uint8_t>(CMD_COL_HI | (column >> 4)),
                                static_cast<uint8_t>(CMD_COL_LO | (column & 0x0F))};
    _command(address, 3);
    _bus.write_data(data, len);
}

void ST756xCore::_send_settings() {
    uint8_t stream[13] = {_bias_command(),
                          static_cast<uint8_t>(CMD_SEG | (_mx ? 1 : 0)),
                          static_cast<uint8_t>(CMD_COM | (_my ? 8 : 0)),
                          static_cast<uint8_t>(CMD_START_LINE | _start_line),
                          static_cast<uint8_t>(CMD_INVERT | (_invert ? 1 : 0)),
                          static_cast<uint8_t>(CMD_ALL_ON | (_all_on || _sleeping ? 1 : 0))};
    _command(stream, 6 + _drive_stream(stream + 6));
}

/** Reset, setup stream, power circuits, 100 ms, RAM clear, display on. */
void ST756xCore::_init_sequence() {
    if (_bus.can_read()) {   // I²C: no reset line
        _command1(CMD_RESET);
    } else {
        _bus.hardware_reset();
        _sleep_ms(_variant == ST756xVariant::UC1701 ? 120 : 1);
    }
    uint8_t setup[14] = {CMD_DISPLAY,
                         _bias_command(),
                         static_cast<uint8_t>(CMD_SEG | (_mx ? 1 : 0)),
                         static_cast<uint8_t>(CMD_COM | (_my ? 8 : 0)),
                         CMD_START_LINE,
                         CMD_INVERT,
                         CMD_ALL_ON};
    _command(setup, 7 + _drive_stream(setup + 7));
    const uint8_t power[3] = {CMD_POWER | 0x04, CMD_POWER | 0x06, CMD_POWER | 0x07};
    _command(power, sizeof(power));
    _sleep_ms(100);
    for (uint8_t page = 0; page <= ICON_PAGE; page++) _write_page(page, 0, nullptr, WIDTH);
    _display_on = true;
    _command1(CMD_DISPLAY | 1);
}

void ST756xCore::_show_page(uint8_t page) {
    _write_page(page, _ram_column(), _canvas.page(page), _width);
}

void ST756xCore::clear() {
    _canvas.clear();
}

void ST756xCore::set_pixel(int16_t x, int16_t y, bool on) {
    if (_valid) _canvas.set_pixel(x, y, on);
}

void ST756xCore::show() {
    if (!_valid) return;
    for (uint8_t page = 0; page < _pages; page++) _show_page(page);
}

// ---- ST756xFullCore -------------------------------------------------------------------

bool ST756xFullCore::get_pixel(int16_t x, int16_t y) const {
    return _canvas.get_pixel(x, y);
}

void ST756xFullCore::fill(bool on) {
    _canvas.fill(on);
}

void ST756xFullCore::draw_line(int16_t x0, int16_t y0, int16_t x1, int16_t y1, bool on) {
    _canvas.draw_line(x0, y0, x1, y1, on);
}

void ST756xFullCore::draw_rect(int16_t x, int16_t y, int16_t w, int16_t h, bool on, bool fill) {
    _canvas.draw_rect(x, y, w, h, on, fill);
}

bool ST756xFullCore::blit(int16_t x, int16_t y, const uint8_t* columns, size_t len, uint8_t height_pages) {
    return _canvas.blit(x, y, columns, len, height_pages);
}

void ST756xFullCore::show_page(uint8_t page) {
    if (_valid && page < _pages) _show_page(page);
}

bool ST756xFullCore::write_icons(const uint8_t* columns, size_t len) {
    if (!_valid || len != _width) return false;
    uint8_t line[WIDTH];
    for (size_t i = 0; i < len; i++) line[i] = columns[i] & 0x01;
    _write_page(ICON_PAGE, _ram_column(), line, len);
    return true;
}

bool ST756xFullCore::set_contrast(uint8_t value) {
    if (value > 63 || !_drive_ok(_rr, value)) return false;
    _contrast = value;
    _command2(CMD_VOLUME, value);
    return true;
}

bool ST756xFullCore::_set_ratio_code(uint8_t rr) {
    if (rr > 7 || !_drive_ok(rr, _contrast)) return false;
    _rr = rr;
    _command1(static_cast<uint8_t>(CMD_RATIO | _rr));
    return true;
}

bool ST756xFullCore::set_bias(uint8_t bias) {
    if (bias != 7 && bias != 9) return false;
    _bias = bias;
    _command1(_bias_command());
    return true;
}

void ST756xFullCore::set_power(bool booster, bool regulator, bool follower) {
    _power = static_cast<uint8_t>((booster ? 4 : 0) | (regulator ? 2 : 0) | (follower ? 1 : 0));
    _command1(static_cast<uint8_t>(CMD_POWER | _power));
}

void ST756xFullCore::set_display(bool on) {
    _display_on = on;
    _command1(static_cast<uint8_t>(CMD_DISPLAY | (on ? 1 : 0)));
}

void ST756xFullCore::sleep() {
    _display_on = false;
    _sleeping = true;
    _command2(CMD_DISPLAY, CMD_ALL_ON | 1);
}

void ST756xFullCore::wake() {
    _display_on = true;
    _sleeping = false;
    _command2(static_cast<uint8_t>(CMD_ALL_ON | (_all_on ? 1 : 0)), CMD_DISPLAY | 1);
    _sleep_ms(100);
}

void ST756xFullCore::set_invert(bool on) {
    _invert = on;
    _command1(static_cast<uint8_t>(CMD_INVERT | (on ? 1 : 0)));
}

void ST756xFullCore::set_all_on(bool on) {
    _all_on = on;
    _command1(static_cast<uint8_t>(CMD_ALL_ON | (on ? 1 : 0)));
}

void ST756xFullCore::set_flip(bool horizontal, bool vertical) {
    _mx = _seg_reverse != horizontal;
    _my = _com_reverse != vertical;
    _command2(static_cast<uint8_t>(CMD_SEG | (_mx ? 1 : 0)), static_cast<uint8_t>(CMD_COM | (_my ? 8 : 0)));
    show();
}

void ST756xFullCore::set_start_line(uint8_t line) {
    _start_line = line & 0x3F;
    _command1(static_cast<uint8_t>(CMD_START_LINE | _start_line));
}

void ST756xFullCore::refresh() {
    if (!_valid) return;
    _command1(CMD_RESET);
    if (_variant == ST756xVariant::UC1701 || _variant == ST756xVariant::NT7534) _sleep_ms(10);
    _send_settings();
    if (_n_line) _command2(0x85, static_cast<uint8_t>(_n_line - 1));
    if (_high_power) {
        const uint8_t high[3] = {0xFF, 0x6B, 0xFE};
        _command(high, 3);
    }
    _command1(static_cast<uint8_t>(CMD_POWER | _power));
    show();
    _command1(static_cast<uint8_t>(CMD_DISPLAY | (_display_on ? 1 : 0)));
}

void ST756xFullCore::send_command(const uint8_t* bytes, size_t len) {
    _command(bytes, len);
}

// ---- ST7565FullCore -------------------------------------------------------------------

bool ST7565FullCore::set_regulation_ratio(float ratio) {
    return _set_ratio_code(_ratio_code(ratio));
}

bool ST7565FullCore::set_booster(uint8_t level) {
    if (_booster_code(level) == 0xFF) return false;
    _booster = level;
    _command2(CMD_BOOSTER, _booster_code(level));
    return true;
}

// ---- ST7567FullCore -------------------------------------------------------------------

bool ST7567FullCore::set_n_line(uint8_t lines) {
    if (lines > 32) return false;
    _n_line = lines;
    if (lines) _command2(0x85, static_cast<uint8_t>(lines - 1));
    else       _command1(0x84);
    return true;
}

void ST7567FullCore::set_high_power(bool on) {
    _high_power = on;
    const uint8_t stream[3] = {0xFF, static_cast<uint8_t>(on ? 0x6B : 0x64), 0xFE};
    _command(stream, 3);
}
