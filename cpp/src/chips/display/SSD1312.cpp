#include "SSD1312.h"

namespace ssd1312_detail {
SSD1306Profile make_profile(bool internal_iref) {
    SSD1306Profile p;
    p.pump_on = 0x12;
    p.pre_reset_ms = 20;
    if (internal_iref) {
        p.extra[0] = 0xAD;
        p.extra[1] = 0x50;
        p.extra_len = 2;
    }
    return p;
}
}  // namespace ssd1312_detail

namespace {
/** Pre-charge nibble of the SSD1312: units of 2 DCLK, 1..15. */
uint8_t precharge_code(uint8_t dclk) {
    const uint8_t code = static_cast<uint8_t>((dclk + 1) / 2);
    return code < 1 ? 1 : (code > 15 ? 15 : code);
}
}  // namespace

bool SSD1312Full::show() {
    if (_mode == MODE_SEG_PAGE) return false;
    return SSD1306Minimal::show();
}

bool SSD1312Full::show_page(uint8_t page) {
    if (_mode == MODE_SEG_PAGE) return false;
    return SSD1306Full::show_page(page);
}

void SSD1312Full::set_contrast(uint8_t value) { _command2(CMD_CONTRAST, value < 1 ? 1 : value); }

void SSD1312Full::set_precharge(uint8_t phase1, uint8_t phase2) {
    _command2(CMD_PRECHARGE, static_cast<uint8_t>((precharge_code(phase2) << 4) | precharge_code(phase1)));
}

void SSD1312Full::set_vcomh(uint8_t value) { _command2(CMD_VCOMH, value & 0x30); }

void SSD1312Full::set_charge_pump(bool enabled, SSD1312PumpVoltage voltage) {
    static const uint8_t codes[4] = {0x12, 0x52, 0x72, 0x92};
    _command2(CMD_CHARGE_PUMP, enabled ? codes[voltage > SSD1312_PUMP_10V0 ? 0 : voltage] : 0x10);
}

void SSD1312Full::set_com_config(bool alternative, bool swap) {
    _command2(CMD_COM, static_cast<uint8_t>((alternative ? 0x10 : 0) | (swap ? 0x20 : 0)));
}

void SSD1312Full::set_addressing_mode(SSD1312Addressing mode) {
    switch (mode) {
        case SSD1312_ADDR_VERTICAL: _mode = ADDR_VERTICAL; _command2(CMD_ADDR_MODE, 0x01); break;
        case SSD1312_ADDR_SEG_PAGE: _mode = MODE_SEG_PAGE; _command2(CMD_ADDR_MODE, 0x09); break;
        default: _mode = ADDR_PAGE; _command2(CMD_ADDR_MODE, 0x02); break;
    }
}

void SSD1312Full::set_internal_iref(bool enabled) { _command2(0xAD, enabled ? 0x50 : 0x40); }

void SSD1312Full::set_command_lock(bool lock) { _command2(0xFD, lock ? 0x16 : 0x12); }
