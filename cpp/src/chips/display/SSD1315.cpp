#include "SSD1315.h"

namespace ssd1315_detail {
SSD1306Profile make_profile(int8_t internal_iref) {
    SSD1306Profile p;
    p.pre_reset_ms = 20;
    if (internal_iref < -1 || internal_iref > 1) {
        p.ok = false;
    } else if (internal_iref >= 0) {
        p.extra[0] = 0xAD;
        p.extra[1] = internal_iref ? 0x30 : 0x10;
        p.extra_len = 2;
    }
    return p;
}
}  // namespace ssd1315_detail

namespace {
/** Pre-charge nibble of the SSD1315: units of 2 DCLK, 1..15. */
uint8_t precharge_code(uint8_t dclk) {
    const uint8_t code = static_cast<uint8_t>((dclk + 1) / 2);
    return code < 1 ? 1 : (code > 15 ? 15 : code);
}
}  // namespace

void SSD1315Full::set_contrast(uint8_t value) { _command2(CMD_CONTRAST, value < 1 ? 1 : value); }

void SSD1315Full::set_precharge(uint8_t phase1, uint8_t phase2) {
    _command2(CMD_PRECHARGE, static_cast<uint8_t>((precharge_code(phase2) << 4) | precharge_code(phase1)));
}

void SSD1315Full::set_vcomh(uint8_t value) { _command2(CMD_VCOMH, value & 0x30); }

void SSD1315Full::set_charge_pump(bool enabled, SSD1315PumpVoltage voltage) {
    static const uint8_t codes[3] = {0x14, 0x94, 0x95};
    _command2(CMD_CHARGE_PUMP, enabled ? codes[voltage > SSD1315_PUMP_9V0 ? 0 : voltage] : 0x10);
}

void SSD1315Full::set_com_config(bool alternative, bool remap) {
    _com_alternative = alternative;
    SSD1306Full::set_com_config(alternative, remap);
}

void SSD1315Full::set_scroll_horizontal(bool right, uint8_t start_page, uint8_t end_page, uint8_t interval,
                                        uint8_t start_col, uint8_t end_col) {
    const uint8_t buf[7] = {static_cast<uint8_t>(right ? 0x26 : 0x27), 0x00, static_cast<uint8_t>(start_page & 7),
                            static_cast<uint8_t>(interval & 7), static_cast<uint8_t>(end_page & 7),
                            static_cast<uint8_t>(start_col & 0x7F), static_cast<uint8_t>(end_col & 0x7F)};
    _command(buf, 7);
}

void SSD1315Full::set_scroll_vertical(bool right, uint8_t start_page, uint8_t end_page, uint8_t interval, uint8_t rows,
                                      uint8_t columns, uint8_t start_col, uint8_t end_col) {
    const uint8_t buf[8] = {static_cast<uint8_t>(right ? 0x29 : 0x2A), static_cast<uint8_t>(columns ? 1 : 0),
                            static_cast<uint8_t>(start_page & 7), static_cast<uint8_t>(interval & 7),
                            static_cast<uint8_t>(end_page & 7), static_cast<uint8_t>(rows & 0x3F),
                            static_cast<uint8_t>(start_col & 0x7F), static_cast<uint8_t>(end_col & 0x7F)};
    _command(buf, 8);
}

void SSD1315Full::set_internal_iref(bool enabled, uint8_t microamps) {
    _command2(0xAD, static_cast<uint8_t>((enabled ? 0x10 : 0x00) | (microamps == 30 ? 0x20 : 0x00)));
}

void SSD1315Full::scroll_content(bool right, uint8_t start_page, uint8_t end_page, uint8_t start_col, uint8_t end_col) {
    const uint8_t buf[7] = {static_cast<uint8_t>(right ? 0x2C : 0x2D), 0x00, static_cast<uint8_t>(start_page & 7), 0x01,
                            static_cast<uint8_t>(end_page & 7), static_cast<uint8_t>(start_col & 0x7F),
                            static_cast<uint8_t>(end_col & 0x7F)};
    _command(buf, 7);
    _sleep_ms(20);
}

void SSD1315Full::set_fade(SSD1315FadeMode mode, uint8_t interval) {
    static const uint8_t codes[3] = {0x00, 0x20, 0x30};
    _command2(0x23, static_cast<uint8_t>(codes[mode > SSD1315_FADE_BLINK ? 0 : mode] | (interval & 0x0F)));
}

bool SSD1315Full::set_zoom(bool on) {
    if (on && !_com_alternative) return false;
    _command2(0xD6, on ? 1 : 0);
    return true;
}
