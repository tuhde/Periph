#include "HD44780.h"

// Out-of-class definitions for ODR-used static constexpr members; required
// before C++17 (AVR Arduino builds as C++11), redundant but valid after.
constexpr uint8_t HD44780Minimal::ROM_A00;
constexpr uint8_t HD44780Minimal::ROM_A02;
constexpr uint8_t HD44780Minimal::CMD_CLEAR;
constexpr uint8_t HD44780Minimal::CMD_HOME;
constexpr uint8_t HD44780Minimal::CMD_ENTRY;
constexpr uint8_t HD44780Minimal::CMD_DISPLAY;
constexpr uint8_t HD44780Minimal::CMD_SHIFT;
constexpr uint8_t HD44780Minimal::CMD_FUNCTION;
constexpr uint8_t HD44780Minimal::CMD_CGRAM;
constexpr uint8_t HD44780Minimal::CMD_DDRAM;

namespace {

struct Mapping {
    uint16_t cp;
    uint8_t  code;
};

const Mapping A00_MAP[] = {
    {0x00A5, 0x5C}, {0x2192, 0x7E}, {0x2190, 0x7F}, {0x00B0, 0xDF}, {0x03B1, 0xE0}, {0x00E4, 0xE1},
    {0x03B2, 0xE2}, {0x00DF, 0xE2}, {0x03B5, 0xE3}, {0x00B5, 0xE4}, {0x03BC, 0xE4}, {0x03C3, 0xE5},
    {0x03C1, 0xE6}, {0x221A, 0xE8}, {0x00A2, 0xEC}, {0x00F1, 0xEE}, {0x00F6, 0xEF}, {0x03B8, 0xF2},
    {0x221E, 0xF3}, {0x03A9, 0xF4}, {0x00FC, 0xF5}, {0x03A3, 0xF6}, {0x03C0, 0xF7}, {0x00F7, 0xFD},
    {0x2588, 0xFF},
};

const Mapping A02_MAP[] = {
    {0x2302, 0x7F}, {0x2191, 0x18}, {0x2193, 0x19}, {0x2192, 0x1A}, {0x2190, 0x1B}, {0x2264, 0x1C},
    {0x2265, 0x1D}, {0x03B1, 0x90}, {0x03C0, 0x93}, {0x03A3, 0x94}, {0x03C3, 0x95}, {0x03C4, 0x97},
    {0x0398, 0x99}, {0x03A9, 0x9A}, {0x03B4, 0x9B}, {0x221E, 0x9C}, {0x2665, 0x9D}, {0x03B5, 0x9E},
    {0x0192, 0xA8}, {0x03C9, 0xB8}, {0x03BC, 0xB5},
};

bool a02_latin1(uint32_t cp) {
    return (cp >= 0xA1 && cp <= 0xA7) || (cp >= 0xA9 && cp <= 0xAB) || cp == 0xAE || (cp >= 0xB0 && cp <= 0xB3) ||
           (cp >= 0xB5 && cp <= 0xB7) || (cp >= 0xB9 && cp <= 0xFF);
}

uint8_t lookup(const Mapping* map, size_t n, uint32_t cp) {
    for (size_t i = 0; i < n; i++)
        if (map[i].cp == cp) return map[i].code;
    return '?';
}

/// Map a Unicode code point to the character code of the ROM variant ('?' if unmapped).
uint8_t char_code(uint32_t cp, uint8_t rom) {
    if (cp <= 0x0F) return static_cast<uint8_t>(cp);
    if (rom == HD44780Minimal::ROM_A00) {
        if (cp >= 0x20 && cp <= 0x7D && cp != 0x5C) return static_cast<uint8_t>(cp);
        if (cp >= 0xFF61 && cp <= 0xFF9F) return static_cast<uint8_t>(cp - 0xFEC0);
        return lookup(A00_MAP, sizeof(A00_MAP) / sizeof(A00_MAP[0]), cp);
    }
    if ((cp >= 0x20 && cp <= 0x7E) || a02_latin1(cp)) return static_cast<uint8_t>(cp);
    return lookup(A02_MAP, sizeof(A02_MAP) / sizeof(A02_MAP[0]), cp);
}

/// Decode one UTF-8 sequence at *p and advance p; a malformed byte yields U+FFFD.
uint32_t next_code_point(const uint8_t*& p) {
    uint8_t lead = *p++;
    if (lead < 0x80) return lead;
    int extra;
    uint32_t cp;
    if ((lead & 0xE0) == 0xC0)      { extra = 1; cp = lead & 0x1F; }
    else if ((lead & 0xF0) == 0xE0) { extra = 2; cp = lead & 0x0F; }
    else if ((lead & 0xF8) == 0xF0) { extra = 3; cp = lead & 0x07; }
    else return 0xFFFD;
    for (int i = 0; i < extra; i++) {
        if ((*p & 0xC0) != 0x80) return 0xFFFD;
        cp = (cp << 6) | (*p++ & 0x3F);
    }
    return cp;
}

}  // namespace

HD44780Minimal::HD44780Minimal(CharLcdConnection& connection, uint8_t columns, uint8_t rows, uint8_t rom)
    : _connection(connection), _columns(columns), _rows(rows), _rom(rom) {
    _init(false);
}

HD44780Minimal::HD44780Minimal(CharLcdConnection& connection, uint8_t columns, uint8_t rows, uint8_t rom,
                               bool tallFont)
    : _connection(connection), _columns(columns), _rows(rows), _rom(rom) {
    _init(tallFont);
}

void HD44780Minimal::_init(bool tallFont) {
    _valid = (_rows == 1 || _rows == 2 || _rows == 4) && _columns >= 1 &&
             static_cast<uint16_t>(_columns) * _rows <= 80 && (_rom == ROM_A00 || _rom == ROM_A02);
    if (!_valid) return;
    _tall = tallFont && _rows == 1;
    _connection.reset_interface();
    _connection.set_backlight(true);
    uint8_t function = CMD_FUNCTION;
    if (_connection.interface_bits() == 8) function |= 0x10;
    if (_rows > 1) function |= 0x08;
    if (_tall) function |= 0x04;
    _command(function);
    _command(CMD_DISPLAY);
    _connection.write(CMD_CLEAR, false);
    _connection.delay_ms(10);
    _command(CMD_ENTRY | 0x02);
    _command(_display);
}

void HD44780Minimal::_command(uint8_t value) {
    if (!_valid) return;
    _connection.write(value, false);
    if (value <= 0x03) _connection.delay_ms(5);
    else _connection.delay_us(100);
}

void HD44780Minimal::_data(uint8_t value) {
    if (!_valid) return;
    _connection.write(value, true);
    _connection.delay_us(100);
}

void HD44780Minimal::_step(bool forward) {
    int address = _address + (forward ? 1 : -1);
    if (_rows > 1) {
        if (address == 0x28) address = 0x40;
        else if (address == 0x68 || address < 0) address = forward ? 0x00 : 0x67;
        else if (address == 0x3F) address = 0x27;
    } else if (address >= 0x50) {
        address = 0x00;
    } else if (address < 0) {
        address = 0x4F;
    }
    _address = static_cast<uint8_t>(address);
}

void HD44780Minimal::clear() {
    _command(CMD_CLEAR);
    _address = 0;
    _increment = true;
}

void HD44780Minimal::home() {
    _command(CMD_HOME);
    _address = 0;
}

void HD44780Minimal::set_cursor(int col, int row) {
    if (col < 0 || row < 0 || col >= _columns || row >= _rows) return;
    const int start = (row & 1 ? 0x40 : 0x00) + (row >= 2 ? _columns : 0);
    _address = static_cast<uint8_t>(start + col);
    _command(CMD_DDRAM | _address);
}

void HD44780Minimal::write(const char* text) {
    const uint8_t* p = reinterpret_cast<const uint8_t*>(text);
    while (*p) write_char(char_code(next_code_point(p), _rom));
}

void HD44780Minimal::write_char(uint8_t code) {
    _data(code);
    _step(_increment);
}

void HD44780Minimal::print_at(int col, int row, const char* text) {
    set_cursor(col, row);
    write(text);
}

void HD44780Full::display(bool on) {
    _display = on ? (_display | 0x04) : (_display & ~0x04);
    _command(_display);
}

void HD44780Full::cursor(bool on, bool blink) {
    _display = static_cast<uint8_t>((_display & 0x0C) | (on ? 0x02 : 0) | (blink ? 0x01 : 0));
    _command(_display);
}

void HD44780Full::backlight(bool on) {
    _connection.set_backlight(on);
}

void HD44780Full::set_entry_mode(bool increment, bool shift) {
    _increment = increment;
    _command(static_cast<uint8_t>(CMD_ENTRY | (increment ? 0x02 : 0) | (shift ? 0x01 : 0)));
}

void HD44780Full::shift_cursor(bool right) {
    _command(static_cast<uint8_t>(CMD_SHIFT | (right ? 0x04 : 0)));
    _step(right);
}

void HD44780Full::shift_display(bool right) {
    _command(static_cast<uint8_t>(CMD_SHIFT | 0x08 | (right ? 0x04 : 0)));
}

void HD44780Full::set_ddram_address(uint8_t address) {
    _address = address & 0x7F;
    _command(CMD_DDRAM | _address);
}

bool HD44780Full::create_char(uint8_t index, const uint8_t* rows) {
    const uint8_t count = _tall ? 10 : 8;
    if (index >= (_tall ? 4 : 8)) return false;
    const uint8_t base = static_cast<uint8_t>(index * (_tall ? 16 : 8));
    // With a decrementing address counter the pattern is written from its last row.
    _command(static_cast<uint8_t>(CMD_CGRAM | (base + (_increment ? 0 : count - 1))));
    for (uint8_t i = 0; i < count; i++) _data(rows[_increment ? i : count - 1 - i] & 0x1F);
    _command(CMD_DDRAM | _address);
    return true;
}

void HD44780Full::send_command(uint8_t value) {
    _command(value);
}

void HD44780Full::send_data(uint8_t value) {
    _data(value);
}
