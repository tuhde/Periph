#include "PCF8577C.h"

PCF8577CMinimal::PCF8577CMinimal(Connection& connection)
    : _connection(connection), _mode(0), _bank(0), _sub(0) {
    _masks[0] = 0;
    _masks[1] = 0;
    _write_direct(0, 0);
}

uint8_t PCF8577CMinimal::_control(uint8_t reg) const {
    return (uint8_t)(_mode | (_bank << 6) | (_sub << 3) | (reg & 0x07));
}

void PCF8577CMinimal::_write_direct(uint8_t bank, uint32_t bits) {
    _masks[bank] = bits;
    uint8_t buf[5] = {_control(bank), (uint8_t)bits, (uint8_t)(bits >> 8), (uint8_t)(bits >> 16), (uint8_t)(bits >> 24)};
    _connection.write(buf, sizeof(buf));
}

void PCF8577CMinimal::_write_duplex(uint32_t bp1, uint32_t bp2) {
    _masks[0] = bp1;
    _masks[1] = bp2;
    uint8_t buf[9];
    buf[0] = _control(0);
    for (int i = 0; i < 4; i++) {
        buf[1 + 2 * i] = (uint8_t)(bp1 >> (8 * i));
        buf[2 + 2 * i] = (uint8_t)(bp2 >> (8 * i));
    }
    _connection.write(buf, sizeof(buf));
}

uint32_t PCF8577CMinimal::_shown_mask() const {
    return _mode ? _masks[0] : _masks[_bank];
}

void PCF8577CMinimal::write_segments(uint32_t bits) {
    if (_mode) _write_duplex(bits, _masks[1]);
    else       _write_direct(_bank, bits);
}

void PCF8577CMinimal::clear() {
    write_segments(0);
}

bool PCF8577CMinimal::set_segment(uint8_t segment, bool on) {
    if (segment < 1 || segment > SEGMENTS) return false;
    uint32_t bit = (uint32_t)1 << (segment - 1);
    uint32_t bits = _shown_mask();
    write_segments(on ? (bits | bit) : (bits & ~bit));
    return true;
}

bool PCF8577CMinimal::write_raw(const uint8_t* data, size_t len) {
    if (len < 1 || len > 4) return false;
    uint8_t buf[5];
    buf[0] = _control(0);
    for (size_t i = 0; i < len; i++) {
        _masks[0] = (_masks[0] & ~((uint32_t)0xFF << (8 * i))) | ((uint32_t)data[i] << (8 * i));
        buf[1 + i] = data[i];
    }
    _connection.write(buf, 1 + len);
    return true;
}

PCF8577CFull::PCF8577CFull(Connection& connection) : PCF8577CMinimal(connection) {}

void PCF8577CFull::set_mode(bool duplex) {
    _mode = duplex ? MODE_BIT : 0;
    uint8_t c = _control(0);
    _connection.write(&c, 1);
}

void PCF8577CFull::write_duplex(uint32_t bp1, uint32_t bp2) {
    if (!_mode) {
        _write_direct(0, bp1);
        _write_direct(1, bp2);
    } else {
        _write_duplex(bp1, bp2);
    }
}

bool PCF8577CFull::set_segment_duplex(uint8_t segment, uint8_t backplane, bool on) {
    if (segment < 1 || segment > SEGMENTS || backplane < 1 || backplane > 2) return false;
    uint32_t bit = (uint32_t)1 << (segment - 1);
    uint32_t masks[2] = {_masks[0], _masks[1]};
    uint32_t& m = masks[backplane - 1];
    m = on ? (m | bit) : (m & ~bit);
    write_duplex(masks[0], masks[1]);
    return true;
}

bool PCF8577CFull::write_bank(uint8_t bank, uint32_t bits) {
    if (bank > 1) return false;
    if (_mode) {
        uint32_t masks[2] = {_masks[0], _masks[1]};
        masks[bank] = bits;
        _write_duplex(masks[0], masks[1]);
    } else {
        _write_direct(bank, bits);
    }
    return true;
}

bool PCF8577CFull::show_bank(uint8_t bank) {
    if (bank > 1) return false;
    _bank = bank;
    uint8_t c = _control(0);
    _connection.write(&c, 1);
    return true;
}

bool PCF8577CFull::set_subaddress(uint8_t subaddress) {
    if (subaddress > 7) return false;
    _sub = subaddress;
    return true;
}

bool PCF8577CFull::write_raw_at(uint8_t sbv, const uint8_t* data, size_t len) {
    if (sbv > 63 || len > MAX_DATA) return false;
    uint8_t buf[1 + MAX_DATA];
    buf[0] = (uint8_t)(_mode | (_bank << 6) | sbv);
    for (size_t i = 0; i < len; i++) buf[1 + i] = data[i];
    _connection.write(buf, 1 + len);
    return true;
}

void PCF8577CFull::output_expander(uint32_t bits) {
    write_segments(bits);
}
