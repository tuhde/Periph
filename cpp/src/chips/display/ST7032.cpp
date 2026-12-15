#include "ST7032.h"

ST7032Minimal::ST7032Minimal(CharLcdConnection& connection) : ST7032Minimal(connection, 2, 16, 0, -1) {}

ST7032Minimal::ST7032Minimal(CharLcdConnection& connection, uint8_t lines, uint8_t columns, uint8_t supply, int contrast)
    : _connection(connection) {
    if ((lines != 1 && lines != 2) || (columns != 8 && columns != 16) || supply > 1 || contrast > 63) return;
    _valid = true;
    _lines = lines;
    _columns = columns;
    _physN = (lines == 2) ? 1 : 0;
    _n = _physN;
    if (supply == 0) { _bon = 1; _contrast = 40; }   // 3.3 V: booster on
    else             { _bon = 0; _contrast = 9; }    // 5 V: booster off
    if (contrast >= 0) _contrast = static_cast<uint8_t>(contrast & 0x3F);

    _connection.reset_interface();
    _instr(_function(1));
    _instr(_bias_byte());
    _instr(static_cast<uint8_t>(CMD_CONTRAST | (_contrast & 0x0F)));
    _instr(_power_byte());
    _instr(static_cast<uint8_t>(CMD_FOLLOWER | (_fon << 3) | _rab));
    _connection.delay_ms(200);                       // booster / V0 settle
    _instr(_function(0));
    _instr(_display);
    _instr(CMD_CLEAR, 2000);
    _instr(_entry);
    _addr = 0;
}

void ST7032Minimal::_instr(uint8_t value, uint32_t waitUs) {
    if (!_valid) return;
    _connection.write(value, false);
    if (waitUs >= 1000) _connection.delay_ms((waitUs + 999) / 1000);
    else                _connection.delay_us(waitUs);
}

void ST7032Minimal::_data(uint8_t value) {
    if (!_valid) return;
    _connection.write(value, true);
    _connection.delay_us(30);
}

void ST7032Minimal::_set_ddram(uint8_t address) {
    _addr = address & 0x7F;
    _instr(static_cast<uint8_t>(CMD_DDRAM | _addr));
}

uint8_t ST7032Minimal::_function(uint8_t table) const {
    return static_cast<uint8_t>(CMD_FUNCTION | 0x10 | (_n << 3) | (_dh << 2) | (table & 1));
}

uint8_t ST7032Minimal::_power_byte() const {
    return static_cast<uint8_t>(CMD_POWER | (_ion << 3) | (_bon << 2) | ((_contrast >> 4) & 3));
}

uint8_t ST7032Minimal::_bias_byte() const {
    return static_cast<uint8_t>(CMD_BIAS | (_bs << 3) | _f);
}

void ST7032Minimal::clear() {
    _instr(CMD_CLEAR, 2000);
    _addr = 0;
}

void ST7032Minimal::home() {
    _instr(CMD_HOME, 2000);
    _addr = 0;
}

void ST7032Minimal::set_cursor(int col, int row) {
    uint8_t rows = _dh ? 1 : _lines;
    if (col < 0 || row < 0 || col >= _columns || row >= rows) return;
    _set_ddram(static_cast<uint8_t>(row * 0x40 + col));
}

void ST7032Minimal::write(const char* text) {
    if (text == nullptr) return;
    for (; *text != '\0'; text++) {
        uint8_t c = static_cast<uint8_t>(*text);
        write_char((c >= 0x20 && c <= 0x7D) ? c : static_cast<uint8_t>('?'));
    }
}

void ST7032Minimal::write_char(uint8_t code) {
    _data(code);
    _addr = static_cast<uint8_t>((_addr + 1) & 0x7F);
}

void ST7032Minimal::print_at(int col, int row, const char* text) {
    set_cursor(col, row);
    write(text);
}

// ---- Full ---------------------------------------------------------------------------------

void ST7032Full::_set_display_bit(uint8_t mask, bool on) {
    _display = static_cast<uint8_t>(on ? (_display | mask) : (_display & ~mask));
    _display = static_cast<uint8_t>((_display & 0x07) | CMD_DISPLAY);
    _instr(_display);
}

void ST7032Full::_ext_begin() { _instr(_function(1)); }
void ST7032Full::_ext_end()   { _instr(_function(0)); }

void ST7032Full::display(bool on) { _set_display_bit(0x04, on); }

void ST7032Full::cursor(bool on, bool blink) {
    _set_display_bit(0x02, on);
    _set_display_bit(0x01, blink);
}

void ST7032Full::set_entry_mode(bool increment, bool shift) {
    _entry = static_cast<uint8_t>(CMD_ENTRY | (increment ? 2 : 0) | (shift ? 1 : 0));
    _instr(_entry);
}

void ST7032Full::shift_cursor(bool right) { _instr(static_cast<uint8_t>(CMD_SHIFT | (right ? 0x04 : 0))); }

void ST7032Full::shift_display(bool right) { _instr(static_cast<uint8_t>(CMD_SHIFT | 0x08 | (right ? 0x04 : 0))); }

void ST7032Full::set_ddram_address(uint8_t address) { _set_ddram(address); }

void ST7032Full::set_contrast(uint8_t value) {
    _contrast = value & 0x3F;
    _ext_begin();
    _instr(_power_byte());
    _instr(static_cast<uint8_t>(CMD_CONTRAST | (_contrast & 0x0F)));
    _ext_end();
}

void ST7032Full::set_booster(bool on) {
    _bon = on ? 1 : 0;
    _ext_begin();
    _instr(_power_byte());
    _ext_end();
}

void ST7032Full::set_follower(bool on, uint8_t ratio) {
    _fon = on ? 1 : 0;
    _rab = ratio & 7;
    _ext_begin();
    _instr(static_cast<uint8_t>(CMD_FOLLOWER | (_fon << 3) | _rab));
    _ext_end();
}

void ST7032Full::set_bias(bool quarter) {
    _bs = quarter ? 1 : 0;
    _ext_begin();
    _instr(_bias_byte());
    _ext_end();
}

void ST7032Full::set_osc_frequency(uint8_t value) {
    _f = value & 7;
    _ext_begin();
    _instr(_bias_byte());
    _ext_end();
}

void ST7032Full::create_char(uint8_t index, const uint8_t rows[8]) {
    uint8_t saved = _addr;
    _instr(static_cast<uint8_t>(CMD_CGRAM | ((index & 7) << 3)));
    for (uint8_t i = 0; i < 8; i++) _data(rows[i] & 0x1F);
    _set_ddram(saved);
}

void ST7032Full::set_double_height(bool on) {
    if (on) { _n = 0; _dh = 1; }
    else    { _n = _physN; _dh = 0; }
    _instr(_function(0));
    _set_ddram(0);
}

void ST7032Full::icon(bool on) {
    _ion = on ? 1 : 0;
    _ext_begin();
    _instr(_power_byte());
    _ext_end();
}

void ST7032Full::write_icon(uint8_t address, uint8_t value) {
    uint8_t saved = _addr;
    _ext_begin();
    _instr(static_cast<uint8_t>(CMD_ICONADDR | (address & 0x0F)));
    _data(value);
    _ext_end();
    _set_ddram(saved);
}

void ST7032Full::send_command(uint8_t value) {
    _instr(value, (value >= 0x01 && value <= 0x03) ? 2000 : 30);
}

void ST7032Full::send_data(uint8_t value) { write_char(value); }
