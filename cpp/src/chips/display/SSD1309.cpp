#include "SSD1309.h"

namespace ssd1309_detail {
SSD1306Profile make_profile() {
    SSD1306Profile p;
    p.pump_on = -1;
    p.pump_off = -1;
    p.clock = 0x70;
    p.vcomh = 0x34;
    p.require_external_vcc = true;
    return p;
}
}  // namespace ssd1309_detail

void SSD1309Full::set_vcomh(uint8_t value) { _command2(CMD_VCOMH, value & 0x3C); }

void SSD1309Full::set_scroll_horizontal(bool right, uint8_t start_page, uint8_t end_page, uint8_t interval,
                                        uint8_t start_col, uint8_t end_col) {
    const uint8_t buf[8] = {static_cast<uint8_t>(right ? 0x26 : 0x27), 0x00, static_cast<uint8_t>(start_page & 7),
                            static_cast<uint8_t>(interval & 7), static_cast<uint8_t>(end_page & 7), 0x00,
                            static_cast<uint8_t>(start_col & 0x7F), static_cast<uint8_t>(end_col & 0x7F)};
    _command(buf, 8);
}

void SSD1309Full::set_scroll_vertical(bool right, uint8_t start_page, uint8_t end_page, uint8_t interval, uint8_t rows,
                                      uint8_t columns, uint8_t start_col, uint8_t end_col) {
    const uint8_t buf[8] = {static_cast<uint8_t>(right ? 0x29 : 0x2A), static_cast<uint8_t>(columns ? 1 : 0),
                            static_cast<uint8_t>(start_page & 7), static_cast<uint8_t>(interval & 7),
                            static_cast<uint8_t>(end_page & 7), static_cast<uint8_t>(rows & 0x3F),
                            static_cast<uint8_t>(start_col & 0x7F), static_cast<uint8_t>(end_col & 0x7F)};
    _command(buf, 8);
}

void SSD1309Full::scroll_content(bool right, uint8_t start_page, uint8_t end_page, uint8_t start_col, uint8_t end_col) {
    const uint8_t buf[8] = {static_cast<uint8_t>(right ? 0x2C : 0x2D), 0x00, static_cast<uint8_t>(start_page & 7), 0x01,
                            static_cast<uint8_t>(end_page & 7), 0x00, static_cast<uint8_t>(start_col & 0x7F),
                            static_cast<uint8_t>(end_col & 0x7F)};
    _command(buf, 8);
    _sleep_ms(20);
}

void SSD1309Full::set_gpio(uint8_t mode) { _command2(0xDC, mode & 3); }

void SSD1309Full::set_command_lock(bool lock) { _command2(0xFD, lock ? 0x16 : 0x12); }
