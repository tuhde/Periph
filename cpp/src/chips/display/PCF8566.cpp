#include "PCF8566.h"
#include <string.h>

constexpr uint8_t PCF8566Minimal::SEVEN_SEG[10];

uint8_t PCF8566Minimal::_mode_code(uint8_t backplanes) {
    // M1:M0: static 01, 1:2 10, 1:3 11, 1:4 00
    return backplanes == 4 ? 0x00 : backplanes;
}

uint8_t PCF8566Minimal::_columns_per_byte(uint8_t backplanes) {
    switch (backplanes) {
        case 1: return 8;
        case 2: return 4;
        case 3: return 3;
        default: return 2;
    }
}

PCF8566Minimal::PCF8566Minimal(Connection& connection)
    : _connection(connection), _backplanes(4) {
    uint8_t buf[2 + 12];
    memset(buf, 0, sizeof(buf));
    buf[0] = CONTINUE | CMD_MODE_SET | MODE_E | _mode_code(4);
    buf[1] = CMD_LOAD_PTR;
    _connection.write(buf, sizeof(buf));
}

void PCF8566Minimal::_write_cmd(uint8_t cmd) {
    _connection.write(&cmd, 1);
}

void PCF8566Minimal::clear() {
    uint8_t buf[1 + 12];
    memset(buf, 0, sizeof(buf));
    uint8_t cpb = _columns_per_byte(_backplanes);
    size_t n = (COLUMNS + cpb - 1) / cpb;
    buf[0] = CMD_LOAD_PTR;
    _connection.write(buf, 1 + n);
}

bool PCF8566Minimal::write_raw(uint8_t address, const uint8_t* data, size_t len) {
    if (address >= COLUMNS || len > MAX_DATA) return false;
    if (len == 0) return true;
    uint8_t buf[1 + MAX_DATA];
    buf[0] = CMD_LOAD_PTR | address;
    memcpy(buf + 1, data, len);
    _connection.write(buf, 1 + len);
    return true;
}

bool PCF8566Minimal::set_digit_7seg(uint8_t position, uint8_t segments) {
    if (position >= COLUMNS / 2) return false;
    return write_raw(position * 2, &segments, 1);
}

PCF8566Full::PCF8566Full(Connection& connection)
    : PCF8566Minimal(connection), _enabled(true), _power_saving(false), _bias(BIAS_1_3) {}

void PCF8566Full::_send_mode() {
    uint8_t mode = CMD_MODE_SET | _mode_code(_backplanes);
    if (_power_saving) mode |= MODE_LP;
    if (_enabled) mode |= MODE_E;
    if (_bias == BIAS_1_2) mode |= MODE_B;
    _write_cmd(mode);
}

void PCF8566Full::enable() {
    _enabled = true;
    _send_mode();
}

void PCF8566Full::disable() {
    _enabled = false;
    _send_mode();
}

bool PCF8566Full::set_mode(uint8_t backplanes, uint8_t bias) {
    if (backplanes < 1 || backplanes > 4 || bias > 1) return false;
    _backplanes = backplanes;
    _bias = bias;
    _send_mode();
    return true;
}

void PCF8566Full::set_power_saving(bool on) {
    _power_saving = on;
    _send_mode();
}

bool PCF8566Full::set_blink(uint8_t frequency, bool alternate_bank) {
    if (frequency > 3) return false;
    _write_cmd(CMD_BLINK | (alternate_bank ? 0x04 : 0x00) | frequency);
    return true;
}

bool PCF8566Full::set_bank(uint8_t input_bank, uint8_t output_bank) {
    if (input_bank > 1 || output_bank > 1) return false;
    _write_cmd(CMD_BANK_SELECT | (input_bank << 1) | output_bank);
    return true;
}

bool PCF8566Full::device_select(uint8_t subaddress) {
    if (subaddress > 7) return false;
    _write_cmd(CMD_DEVICE_SELECT | subaddress);
    return true;
}

uint8_t PCF8566Full::columns_per_byte() const {
    return _columns_per_byte(_backplanes);
}
