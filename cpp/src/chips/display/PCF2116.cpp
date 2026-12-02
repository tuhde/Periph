#include "PCF2116.h"

#ifdef __linux__
#include <unistd.h>
static void pcf2116_sleep_us(unsigned us) { usleep(us); }
#elif defined(__ZEPHYR__)
#include <zephyr/kernel.h>
static void pcf2116_sleep_us(unsigned us) { k_usleep(us); }
#elif defined(ESP_PLATFORM)
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#include <esp_rom_sys.h>
static void pcf2116_sleep_us(unsigned us) {
    if (us >= 10000) vTaskDelay(pdMS_TO_TICKS(us / 1000) ? pdMS_TO_TICKS(us / 1000) : 1);
    else esp_rom_delay_us(us);
}
#elif __has_include(<stm32f4xx_hal.h>)
#include <stm32f4xx_hal.h>
static void pcf2116_sleep_us(unsigned us) { HAL_Delay((us + 999) / 1000); }
#elif __has_include(<pico/time.h>)
#include <pico/time.h>
static void pcf2116_sleep_us(unsigned us) { sleep_us(us); }
#else
#include <Arduino.h>
static void pcf2116_sleep_us(unsigned us) { delayMicroseconds(us); }
#endif

// Out-of-class definitions for ODR-used static constexpr members; required
// before C++17 (AVR Arduino builds as C++11), redundant but valid after.
constexpr uint8_t PCF2116Minimal::COLUMNS;
constexpr uint8_t PCF2116Minimal::ROWS;
constexpr uint8_t PCF2116Minimal::CTRL_INSTR;
constexpr uint8_t PCF2116Minimal::CTRL_DATA;
constexpr uint8_t PCF2116Minimal::CMD_CLEAR;
constexpr uint8_t PCF2116Minimal::CMD_HOME;
constexpr uint8_t PCF2116Minimal::CMD_ENTRY;
constexpr uint8_t PCF2116Minimal::CMD_DISPLAY;
constexpr uint8_t PCF2116Minimal::CMD_SHIFT;
constexpr uint8_t PCF2116Minimal::CMD_FUNCTION;
constexpr uint8_t PCF2116Minimal::CMD_CGRAM;
constexpr uint8_t PCF2116Minimal::CMD_DDRAM;
constexpr uint8_t PCF2116Full::LAYOUT_1X24;
constexpr uint8_t PCF2116Full::LAYOUT_2X12;
constexpr uint8_t PCF2116Full::LAYOUT_2X24;
constexpr uint8_t PCF2116Full::LAYOUT_4X12;

static const size_t CHUNK = 96;  // data bytes per transaction

void PCF2116Minimal::_delay_us(unsigned us) {
    pcf2116_sleep_us(us);
}

PCF2116Minimal::PCF2116Minimal(Connection& connection)
    : PCF2116Minimal(connection, 2, false) {}

PCF2116Minimal::PCF2116Minimal(Connection& connection, uint8_t layout, bool generator)
    : _connection(connection), _display(0x0C), _entry(0x06) {
    _set_layout(layout, generator);
    _init_sequence();
}

void PCF2116Minimal::_set_layout(uint8_t layout, bool generator) {
    _g = generator ? 1 : 0;
    switch (layout) {
        case 0: _n = 0; _m = 0; _columns = 24; _lines = 1;
                _starts[0] = 0x00; break;
        case 1: _n = 0; _m = 0; _columns = 12; _lines = 2;
                _starts[0] = 0x00; _starts[1] = 0x40; break;
        case 3: _n = 1; _m = 1; _columns = 12; _lines = 4;
                _starts[0] = 0x00; _starts[1] = 0x20; _starts[2] = 0x40; _starts[3] = 0x60; break;
        default: _n = 1; _m = 0; _columns = 24; _lines = 2;
                _starts[0] = 0x00; _starts[1] = 0x40; break;
    }
}

uint8_t PCF2116Minimal::_function_byte() const {
    return CMD_FUNCTION | (_n << 3) | (_m << 2) | (_g << 1);
}

void PCF2116Minimal::_instr(uint8_t byte, unsigned wait_us) {
    uint8_t buf[2] = {CTRL_INSTR, byte};
    _connection.write(buf, 2);
    _delay_us(wait_us);
}

void PCF2116Minimal::_data(const uint8_t* codes, size_t len) {
    uint8_t buf[1 + CHUNK];
    buf[0] = CTRL_DATA;
    while (len > 0) {
        size_t n = len > CHUNK ? CHUNK : len;
        for (size_t i = 0; i < n; i++) buf[1 + i] = codes[i];
        _connection.write(buf, 1 + n);
        _delay_us(40);
        codes += n;
        len -= n;
    }
}

void PCF2116Minimal::_init_sequence() {
    _delay_us(2000);
    _instr(_function_byte());
    _instr(_display);
    _instr(CMD_CLEAR, 2000);
    _instr(_entry);
}

void PCF2116Minimal::clear() { _instr(CMD_CLEAR, 2000); }

void PCF2116Minimal::home() { _instr(CMD_HOME, 2000); }

void PCF2116Minimal::set_cursor(int col, int row) {
    if (col < 0 || row < 0 || col >= _columns || row >= _lines) return;
    _instr(CMD_DDRAM | (_starts[row] + col));
}

void PCF2116Minimal::write(const char* text) {
    uint8_t buf[CHUNK];
    size_t n = 0;
    for (const char* p = text; *p; p++) {
        uint8_t c = (uint8_t)*p;
        buf[n++] = (c >= 0x20 && c <= 0x7E) ? c : 0x3F;
        if (n == CHUNK) { _data(buf, n); n = 0; }
    }
    if (n) _data(buf, n);
}

void PCF2116Minimal::write_char(uint8_t code) { _data(&code, 1); }

void PCF2116Minimal::print_at(int col, int row, const char* text) {
    set_cursor(col, row);
    write(text);
}

PCF2116Full::PCF2116Full(Connection& connection, uint8_t layout, bool generator)
    : PCF2116Minimal(connection, layout <= LAYOUT_4X12 ? layout : LAYOUT_2X24, generator) {
    for (size_t i = 0; i < sizeof(_cgram); i++) _cgram[i] = 0;
}

bool PCF2116Full::configure(uint8_t layout, bool generator) {
    if (layout > LAYOUT_4X12) return false;
    _set_layout(layout, generator);
    _instr(_function_byte());
    return true;
}

void PCF2116Full::reset_by_instruction() {
    _delay_us(2000);
    _instr(0x30, 2000);
    _instr(0x30);
    _instr(0x30);
    _init_sequence();
}

void PCF2116Full::_set_display_bit(uint8_t mask, bool on) {
    _display = on ? (_display | mask) : (_display & ~mask);
    _display = (_display & 0x07) | CMD_DISPLAY;
    _instr(_display);
}

void PCF2116Full::display(bool on) { _set_display_bit(0x04, on); }

void PCF2116Full::cursor(bool on, bool blink) {
    _set_display_bit(0x02, on);
    _set_display_bit(0x01, blink);
}

void PCF2116Full::set_entry_mode(bool increment, bool shift) {
    _entry = CMD_ENTRY | (increment ? 2 : 0) | (shift ? 1 : 0);
    _instr(_entry);
}

void PCF2116Full::shift_display(bool right) { _instr(CMD_SHIFT | 0x08 | (right ? 0x04 : 0)); }

void PCF2116Full::shift_cursor(bool right) { _instr(CMD_SHIFT | (right ? 0x04 : 0)); }

bool PCF2116Full::create_char(uint8_t index, const uint8_t rows[8]) {
    if (index > 15) return false;
    size_t base = (size_t)index * 8;
    for (int i = 0; i < 8; i++) _cgram[base + i] = rows[i] & 0x1F;
    if (index < 8) {
        _instr(CMD_CGRAM | base);
        _data(&_cgram[base], 8);
    } else {
        _instr(CMD_CGRAM);
        _data(_cgram, base + 8);
    }
    _instr(CMD_DDRAM);
    return true;
}

void PCF2116Full::write_chars(const uint8_t* codes, size_t len) { _data(codes, len); }

bool PCF2116Full::read_busy(bool& busy, uint8_t& address) {
    uint8_t ctrl = 0x20;
    uint8_t value = 0;
    _connection.write(&ctrl, 1);
    _connection.read(&value, 1);
    busy = (value & 0x80) != 0;
    address = value & 0x7F;
    return _connection.ok();
}
