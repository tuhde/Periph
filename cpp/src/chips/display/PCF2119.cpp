#include "PCF2119.h"

#ifdef __linux__
#include <unistd.h>
static void pcf2119_sleep_us(unsigned us) { usleep(us); }
#elif defined(__ZEPHYR__)
#include <zephyr/kernel.h>
static void pcf2119_sleep_us(unsigned us) { k_usleep(us); }
#elif defined(ESP_PLATFORM)
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#include <esp_rom_sys.h>
static void pcf2119_sleep_us(unsigned us) {
    if (us >= 10000) vTaskDelay(pdMS_TO_TICKS(us / 1000) ? pdMS_TO_TICKS(us / 1000) : 1);
    else esp_rom_delay_us(us);
}
#elif __has_include(<stm32f4xx_hal.h>)
#include <stm32f4xx_hal.h>
static void pcf2119_sleep_us(unsigned us) { HAL_Delay((us + 999) / 1000); }
#elif __has_include(<pico/time.h>)
#include <pico/time.h>
static void pcf2119_sleep_us(unsigned us) { sleep_us(us); }
#else
#include <Arduino.h>
static void pcf2119_sleep_us(unsigned us) { delayMicroseconds(us); }
#endif

// Out-of-class definitions for ODR-used static constexpr members; required
// before C++17 (AVR Arduino builds as C++11), redundant but valid after.
constexpr uint8_t PCF2119Minimal::ROWS;
constexpr uint8_t PCF2119Minimal::CTRL_INSTR;
constexpr uint8_t PCF2119Minimal::CTRL_DATA;
constexpr uint8_t PCF2119Minimal::CMD_CLEAR;
constexpr uint8_t PCF2119Minimal::CMD_HOME;
constexpr uint8_t PCF2119Minimal::CMD_ENTRY;
constexpr uint8_t PCF2119Minimal::CMD_DISPLAY;
constexpr uint8_t PCF2119Minimal::CMD_SHIFT;
constexpr uint8_t PCF2119Minimal::CMD_FUNCTION;
constexpr uint8_t PCF2119Minimal::CMD_CGRAM;
constexpr uint8_t PCF2119Minimal::CMD_DDRAM;
constexpr uint8_t PCF2119Full::LAYOUT_2_LINES;
constexpr uint8_t PCF2119Full::LAYOUT_1_LINE;
constexpr uint8_t PCF2119Full::LAYOUT_1_LINE_MUX9;

static const size_t CHUNK = 96;  // data bytes per transaction
static const uint8_t TC_CODE[4] = {0, 2, 1, 3};

void PCF2119Minimal::_delay_us(unsigned us) {
    pcf2119_sleep_us(us);
}

PCF2119Minimal::PCF2119Minimal(Connection& connection, uint16_t variant, char charset, float vlcd)
    : _connection(connection) {
    _variant = (variant == 2113) ? 2113 : 2119;
    if (charset >= 'a' && charset <= 'z') charset = (char)(charset - 32);
    const char* allowed = (_variant == 2119) ? "ADFIRS" : "ADEW";
    bool ok = false;
    for (const char* p = allowed; *p; p++) if (*p == charset) ok = true;
    _charset = ok ? charset : 'A';
    _offset = (_charset == 'E' || _charset == 'F' || _charset == 'R' || _charset == 'S') ? 0x80 : 0;
    _fullcols = (_variant == 2119) ? 16 : 12;
    _nicons = (_variant == 2119) ? 160 : 120;
    _iaddr = _nicons / 5;
    _layout = 0;
    _apply_layout();
    _va = vlcd > 0.0f ? _vlcd_code(vlcd < 2.2f ? 2.2f : (vlcd > 6.5f ? 6.5f : vlcd)) : 0;
    _vb = 0;
    _stages = 4;
    _tc = 0;
    _screen = 0;
    _disp_cfg = 0;
    _icon_ctl = 0;
    _display = 0x0C;
    _entry = 0x06;
    _addr = 0;
    for (int i = 0; i < 32; i++) { _icons[i] = 0; _iblink[i] = 0; }
    _init_sequence();
}

uint8_t PCF2119Minimal::_vlcd_code(float volts) {
    int code = (int)((volts - 1.82f) / 0.08f + 0.5f);
    return (uint8_t)(code > 58 ? 58 : code);
}

void PCF2119Minimal::_apply_layout() {
    _starts[0] = 0x00;
    _starts[1] = 0x40;
    if (_layout == 1) { _columns = 2 * _fullcols; _rows = 1; }
    else if (_layout == 2) { _columns = _fullcols; _rows = 1; }
    else { _columns = _fullcols; _rows = 2; }
}

uint8_t PCF2119Minimal::_function_byte(uint8_t h) const {
    uint8_t m = (_layout == 1) ? 0 : 1;
    uint8_t sl = (_layout == 2) ? 1 : 0;
    return CMD_FUNCTION | 0x10 | (m << 2) | (sl << 1) | h;
}

void PCF2119Minimal::_instr(uint8_t byte, unsigned wait_us) {
    uint8_t buf[2] = {CTRL_INSTR, byte};
    _connection.write(buf, 2);
    _delay_us(wait_us);
}

void PCF2119Minimal::_data(const uint8_t* codes, size_t len) {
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

void PCF2119Minimal::_ext_restore() {
    _instr(0x02 | _screen);
    _instr(0x04 | _disp_cfg);
    _instr(0x08 | _icon_ctl);
    _instr(0x10 | TC_CODE[_tc]);
    _instr(0x40 | (_stages - 2));
    _instr(0x80 | _va);
    _instr(0xC0 | _vb);
}

void PCF2119Minimal::_init_sequence() {
    _delay_us(2000);
    _instr(0x30, 2000);
    _instr(0x30, 2000);
    _instr(0x30);
    _instr(_function_byte(1));
    _ext_restore();
    _instr(_function_byte(0));
    _instr(CMD_DISPLAY);
    _instr(CMD_DDRAM);
    _instr(CMD_CGRAM);
    uint8_t zeros[128];
    for (int i = 0; i < 128; i++) zeros[i] = 0;
    _data(zeros, 128);
    _entry = 0x06;
    _clear_display();
    _instr(_entry);
    _display = 0x0C;
    _instr(_display);
}

void PCF2119Minimal::_clear_display() {
    if (_charset == 'R') {
        // Clear display would leave the 0x20 glyph; fill the DDRAM with the blank 0xA0.
        uint8_t blanks[80];
        for (int i = 0; i < 80; i++) blanks[i] = 0xA0;
        _instr(0x06);
        _instr(CMD_DDRAM);
        _data(blanks, 80);
        _instr(CMD_HOME, 2000);
        _entry = 0x06 | (_entry & 1);
        _instr(_entry);
    } else {
        _instr(CMD_CLEAR, 2000);
    }
    _addr = 0;
}

void PCF2119Minimal::_advance(size_t n) {
    _addr = (uint8_t)((_entry & 2) ? (_addr + n) : (_addr - n)) & 0x7F;
}

void PCF2119Minimal::clear() { _clear_display(); }

void PCF2119Minimal::home() { _instr(CMD_HOME, 2000); _addr = 0; }

void PCF2119Minimal::set_cursor(int col, int row) {
    if (col < 0 || row < 0 || col >= _columns || row >= _rows) return;
    _addr = _starts[row] + col;
    _instr(CMD_DDRAM | _addr);
}

void PCF2119Minimal::write(const char* text) {
    uint8_t buf[CHUNK];
    size_t n = 0;
    for (const char* p = text; *p; p++) {
        uint8_t c = (uint8_t)*p;
        buf[n++] = ((c >= 0x20 && c <= 0x7E) ? c : 0x3F) | _offset;
        if (n == CHUNK) { _data(buf, n); _advance(n); n = 0; }
    }
    if (n) { _data(buf, n); _advance(n); }
}

void PCF2119Minimal::write_char(uint8_t code) { _data(&code, 1); _advance(1); }

void PCF2119Minimal::print_at(int col, int row, const char* text) {
    set_cursor(col, row);
    write(text);
}

PCF2119Full::PCF2119Full(Connection& connection, uint16_t variant, char charset, float vlcd)
    : PCF2119Minimal(connection, variant, charset, vlcd) {}

bool PCF2119Full::configure(uint8_t layout) {
    if (layout > LAYOUT_1_LINE_MUX9) return false;
    _layout = layout;
    _apply_layout();
    _instr(_function_byte(0));
    return true;
}

void PCF2119Full::reset_by_instruction() {
    for (int i = 0; i < 32; i++) { _icons[i] = 0; _iblink[i] = 0; }
    _init_sequence();
}

void PCF2119Full::_set_display_bit(uint8_t mask, bool on) {
    _display = on ? (_display | mask) : (_display & ~mask);
    _display = (_display & 0x07) | CMD_DISPLAY;
    _instr(_display);
}

void PCF2119Full::display(bool on) { _set_display_bit(0x04, on); }

void PCF2119Full::cursor(bool on, bool blink) {
    _set_display_bit(0x02, on);
    _set_display_bit(0x01, blink);
}

void PCF2119Full::set_entry_mode(bool increment, bool shift) {
    _entry = CMD_ENTRY | (increment ? 2 : 0) | (shift ? 1 : 0);
    _instr(_entry);
}

void PCF2119Full::shift_display(bool right) { _instr(CMD_SHIFT | 0x08 | (right ? 0x04 : 0)); }

void PCF2119Full::shift_cursor(bool right) {
    _addr = (uint8_t)(right ? _addr + 1 : _addr - 1) & 0x7F;
    _instr(CMD_SHIFT | (right ? 0x04 : 0));
}

void PCF2119Full::_ext(const uint8_t* instructions, size_t n) {
    _instr(_function_byte(1));
    for (size_t i = 0; i < n; i++) _instr(instructions[i]);
    _instr(_function_byte(0));
}

bool PCF2119Full::set_vlcd(float volts) {
    if (volts != 0.0f && (volts < 2.2f || volts > 6.5f)) return false;
    _va = volts == 0.0f ? 0 : _vlcd_code(volts);
    uint8_t b = 0x80 | _va;
    _ext(&b, 1);
    return true;
}

bool PCF2119Full::set_icon_vlcd(float volts) {
    if (volts != 0.0f && (volts < 2.2f || volts > 6.5f)) return false;
    _vb = volts == 0.0f ? 0 : _vlcd_code(volts);
    uint8_t b = 0xC0 | _vb;
    _ext(&b, 1);
    return true;
}

bool PCF2119Full::set_voltage_multiplier(uint8_t stages) {
    if (stages < 2 || stages > 4) return false;
    _stages = stages;
    uint8_t b = 0x40 | (stages - 2);
    _ext(&b, 1);
    return true;
}

bool PCF2119Full::set_temperature_coefficient(uint8_t level) {
    if (level > 3) return false;
    _tc = level;
    uint8_t b = 0x10 | TC_CODE[level];
    _ext(&b, 1);
    return true;
}

void PCF2119Full::set_orientation(bool mirror_columns, bool mirror_rows) {
    _disp_cfg = (mirror_columns ? 2 : 0) | (mirror_rows ? 1 : 0);
    uint8_t b = 0x04 | _disp_cfg;
    _ext(&b, 1);
}

void PCF2119Full::set_screen(bool mirrored) {
    _screen = mirrored ? 1 : 0;
    uint8_t b = 0x02 | _screen;
    _ext(&b, 1);
}

void PCF2119Full::_cgram_write(uint8_t address, const uint8_t* data, size_t len) {
    bool fix = (_entry & 3) != 2;
    if (fix) _instr(0x06);
    _instr(CMD_DDRAM | (address & 0x40));
    _instr(CMD_CGRAM | (address & 0x3F));
    _data(data, len);
    _instr(CMD_DDRAM | _addr);
    if (fix) _instr(_entry);
}

void PCF2119Full::_write_odd_phase(uint8_t start, uint8_t count) {
    uint8_t buf[32];
    for (uint8_t i = 0; i < count; i++)
        buf[i] = _icons[start + i] & ~_iblink[start + i] & 0x1F;
    _cgram_write(32 + start, buf, count);
}

bool PCF2119Full::create_char(uint8_t index, const uint8_t rows[8]) {
    if (index > 15) return false;
    uint8_t buf[8];
    for (int i = 0; i < 8; i++) buf[i] = rows[i] & 0x1F;
    _cgram_write(index * 8, buf, 8);
    return true;
}

void PCF2119Full::set_icon_mode(bool icons_only, bool blink, bool direct) {
    bool was_blinking = (_icon_ctl & 2) != 0;
    _icon_ctl = (icons_only ? 4 : 0) | (blink ? 2 : 0) | (direct ? 1 : 0);
    uint8_t b = 0x08 | _icon_ctl;
    _ext(&b, 1);
    if (blink && !was_blinking) _write_odd_phase(0, _iaddr);
}

bool PCF2119Full::set_icon(uint8_t index, bool on, bool blink) {
    if (index >= _nicons) return false;
    uint8_t a = index / 5;
    uint8_t bit = 1 << (4 - index % 5);
    if (on) _icons[a] |= bit; else _icons[a] &= ~bit;
    if (on && blink) _iblink[a] |= bit; else _iblink[a] &= ~bit;
    _cgram_write(a, &_icons[a], 1);
    if (_icon_ctl & 2) _write_odd_phase(a, 1);
    return true;
}

void PCF2119Full::clear_icons() {
    for (int i = 0; i < 32; i++) { _icons[i] = 0; _iblink[i] = 0; }
    _cgram_write(0, _icons, _iaddr);
    if (_icon_ctl & 2) _write_odd_phase(0, _iaddr);
}

void PCF2119Full::write_chars(const uint8_t* codes, size_t len) {
    _data(codes, len);
    _advance(len);
}

bool PCF2119Full::read_busy(bool& busy, uint8_t& address) {
    uint8_t ctrl = 0x00;
    uint8_t value = 0;
    _connection.write_read(&ctrl, 1, &value, 1);
    busy = (value & 0x80) != 0;
    address = value & 0x7F;
    return _connection.ok();
}
