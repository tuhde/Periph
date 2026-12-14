#include "PCD8544.h"

constexpr uint16_t PCD8544Core::WIDTH;
constexpr uint16_t PCD8544Core::HEIGHT;
constexpr uint8_t  PCD8544Core::PAGES;

// ---- PCD8544Core ----------------------------------------------------------------------

PCD8544Core::PCD8544Core(MonoOledBus& bus, uint8_t contrast, uint8_t bias, uint8_t temp_coefficient)
    : _bus(bus), _valid(contrast <= 90 && bias <= 7 && temp_coefficient <= 3), _contrast(contrast),
      _bias(bias), _tc(temp_coefficient), _display_on(true), _invert(false), _all_on(false), _fb{},
      _canvas(_fb, WIDTH, HEIGHT) {
    if (!_valid) return;
    _bus.hardware_reset();
    _send_settings();
    _set_address(0);
    _write_data(nullptr, sizeof(_fb));
    _command1(CMD_NORMAL);
}

void PCD8544Core::_command(const uint8_t* bytes, size_t len) {
    if (_valid) _bus.write_commands(bytes, len);
}

void PCD8544Core::_command1(uint8_t a) {
    _command(&a, 1);
}

void PCD8544Core::_extended(uint8_t value) {
    const uint8_t stream[3] = {CMD_EXTENDED, value, CMD_FUNCTION};
    _command(stream, 3);
}

void PCD8544Core::_set_address(uint8_t page) {
    const uint8_t address[2] = {static_cast<uint8_t>(CMD_Y | page), CMD_X};
    _command(address, 2);
}

void PCD8544Core::_write_data(const uint8_t* data, size_t len) {
    if (_valid) _bus.write_data(data, len);
}

void PCD8544Core::_send_settings() {
    const uint8_t stream[5] = {CMD_EXTENDED, static_cast<uint8_t>(CMD_TEMP | _tc),
                               static_cast<uint8_t>(CMD_BIAS | _bias),
                               static_cast<uint8_t>(CMD_VOP | _contrast), CMD_FUNCTION};
    _command(stream, 5);
}

uint8_t PCD8544Core::_mode() const {
    if (!_display_on) return CMD_BLANK;
    if (_all_on) return CMD_ALL_ON;
    return _invert ? CMD_INVERSE : CMD_NORMAL;
}

void PCD8544Core::clear() {
    _canvas.clear();
}

void PCD8544Core::set_pixel(int16_t x, int16_t y, bool on) {
    _canvas.set_pixel(x, y, on);
}

void PCD8544Core::show() {
    _set_address(0);
    _write_data(_fb, sizeof(_fb));
}

// ---- PCD8544FullCore ------------------------------------------------------------------

bool PCD8544FullCore::get_pixel(int16_t x, int16_t y) const {
    return _canvas.get_pixel(x, y);
}

void PCD8544FullCore::fill(bool on) {
    _canvas.fill(on);
}

void PCD8544FullCore::draw_line(int16_t x0, int16_t y0, int16_t x1, int16_t y1, bool on) {
    _canvas.draw_line(x0, y0, x1, y1, on);
}

void PCD8544FullCore::draw_rect(int16_t x, int16_t y, int16_t w, int16_t h, bool on, bool fill) {
    _canvas.draw_rect(x, y, w, h, on, fill);
}

bool PCD8544FullCore::blit(int16_t x, int16_t y, const uint8_t* columns, size_t len, uint8_t height_pages) {
    return _canvas.blit(x, y, columns, len, height_pages);
}

void PCD8544FullCore::show_page(uint8_t page) {
    if (page >= PAGES) return;
    _set_address(page);
    _write_data(_canvas.page(page), WIDTH);
}

bool PCD8544FullCore::set_contrast(uint8_t value) {
    if (value > 90) return false;
    _contrast = value;
    _extended(static_cast<uint8_t>(CMD_VOP | value));
    return true;
}

bool PCD8544FullCore::set_bias(uint8_t bias) {
    if (bias > 7) return false;
    _bias = bias;
    _extended(static_cast<uint8_t>(CMD_BIAS | bias));
    return true;
}

bool PCD8544FullCore::set_temp_coefficient(uint8_t tc) {
    if (tc > 3) return false;
    _tc = tc;
    _extended(static_cast<uint8_t>(CMD_TEMP | tc));
    return true;
}

void PCD8544FullCore::set_display(bool on) {
    _display_on = on;
    _command1(_mode());
}

void PCD8544FullCore::set_invert(bool on) {
    _invert = on;
    if (_display_on && !_all_on) _command1(_mode());
}

void PCD8544FullCore::set_all_on(bool on) {
    _all_on = on;
    if (_display_on) _command1(_mode());
}

void PCD8544FullCore::sleep() {
    _command1(CMD_BLANK);
    _set_address(0);
    _write_data(nullptr, sizeof(_fb));
    _command1(CMD_POWER_DOWN);
}

void PCD8544FullCore::wake() {
    _command1(CMD_FUNCTION);
    show();
    _command1(_mode());
}

void PCD8544FullCore::refresh() {
    if (!_valid) return;
    _bus.hardware_reset();
    _send_settings();
    show();
    _command1(_mode());
}

void PCD8544FullCore::send_command(const uint8_t* bytes, size_t len) {
    _command(bytes, len);
}
