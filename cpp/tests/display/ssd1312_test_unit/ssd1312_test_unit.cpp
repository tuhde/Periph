#include <stdio.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "DisplayConnectionMock.h"
#include "SSD1312.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

typedef std::vector<uint8_t> Bytes;

static bool eq(const Bytes& a, std::initializer_list<uint8_t> b) {
    return a == Bytes(b);
}

static size_t mark(const I2CConnectionMock& c) { return c.writes().size(); }
static const Bytes& last(const I2CConnectionMock& c) { return c.writes().back(); }

/** True when exactly one write happened since @p n and it equals {0x00, want...}. */
static bool one_cmd(const I2CConnectionMock& c, size_t n, std::initializer_list<uint8_t> want) {
    if (c.writes().size() != n + 1) return false;
    Bytes w = {0x00};
    w.insert(w.end(), want.begin(), want.end());
    return last(c) == w;
}

static Bytes setup_of(bool ext, bool iref) {
    Bytes b = {0x00, 0xAE, 0xD5, 0x80, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x8D, (uint8_t)(ext ? 0x10 : 0x12), 0x20, 0x02, 0xA0, 0xC0,
               0xDA, 0x12, 0x81, 0x7F, 0xD9, 0x22, 0xDB, 0x20};
    if (iref) { b.push_back(0xAD); b.push_back(0x50); }
    b.push_back(0xA4);
    b.push_back(0xA6);
    return b;
}

int main() {
    I2CConnectionMock c;
    SSD1312Minimal lcd(c);
    const Bytes setup = setup_of(false, false);
    check_true(lcd.valid() && lcd.width() == 128 && lcd.height() == 64, "geometry_128x64");
    check_true(c.writes()[0] == setup, "init_setup_stream_pump_0x12");
    check_true(c.writes().size() == 1 + 8 * 6 + 1, "init_clears_8_pages");
    check_true(eq(last(c), {0x00, 0xAF}), "init_display_on_last");
    I2CConnectionMock ci;
    SSD1312Minimal li(ci, 128, 64, false, true);
    check_true(ci.writes()[0] == setup_of(false, true), "init_internal_iref");
    I2CConnectionMock cx;
    SSD1312Minimal lx(cx, 128, 64, true, false);
    check_true(cx.writes()[0] == setup_of(true, false), "init_external_vcc_pump_off");

    I2CConnectionMock fc;
    SSD1312Full f(fc);
    size_t n = mark(fc);
    f.set_contrast(0);     check_true(one_cmd(fc, n, {0x81, 0x01}), "contrast_zero_raised");
    n = mark(fc); f.set_precharge(4, 10); check_true(one_cmd(fc, n, {0xD9, 0x52}), "precharge_dclk_units");
    n = mark(fc); f.set_vcomh(0xFF);      check_true(one_cmd(fc, n, {0xDB, 0x30}), "vcomh_masked");
    n = mark(fc); f.set_charge_pump(true);  check_true(one_cmd(fc, n, {0x8D, 0x12}), "pump_7v5");
    n = mark(fc); f.set_charge_pump(true, SSD1312_PUMP_8V0);  check_true(one_cmd(fc, n, {0x8D, 0x52}), "pump_8v0");
    n = mark(fc); f.set_charge_pump(true, SSD1312_PUMP_9V0);  check_true(one_cmd(fc, n, {0x8D, 0x72}), "pump_9v0");
    n = mark(fc); f.set_charge_pump(true, SSD1312_PUMP_10V0); check_true(one_cmd(fc, n, {0x8D, 0x92}), "pump_10v0");
    n = mark(fc); f.set_charge_pump(false); check_true(one_cmd(fc, n, {0x8D, 0x10}), "pump_off");
    n = mark(fc); f.set_com_config(true, false);  check_true(one_cmd(fc, n, {0xDA, 0x10}), "seg_default");
    n = mark(fc); f.set_com_config(false, false); check_true(one_cmd(fc, n, {0xDA, 0x00}), "seg_sequential");
    n = mark(fc); f.set_com_config(true, true);   check_true(one_cmd(fc, n, {0xDA, 0x30}), "seg_swap");
    n = mark(fc); f.set_addressing_mode(SSD1312_ADDR_VERTICAL); check_true(one_cmd(fc, n, {0x20, 0x01}), "addr_com_page");
    n = mark(fc); check_true(f.show(), "show_vertical");
    check_true(eq(fc.writes()[n], {0x00, 0x21, 0, 127, 0x22, 0, 7}), "show_vertical_ranges");
    n = mark(fc); f.set_addressing_mode(SSD1312_ADDR_SEG_PAGE); check_true(one_cmd(fc, n, {0x20, 0x09}), "addr_seg_page");
    n = mark(fc); check_true(!f.show() && !f.show_page(0) && mark(fc) == n, "show_refused_in_seg_page");
    n = mark(fc); f.set_addressing_mode(SSD1312_ADDR_PAGE); check_true(one_cmd(fc, n, {0x20, 0x02}), "addr_page");
    n = mark(fc);
    check_true(!f.set_scroll_horizontal(true, 0, 7, 0) && !f.set_scroll_vertical(true, 0, 7, 0, 1) && !f.set_scroll_area(0, 8) &&
               !f.scroll_start() && !f.scroll_stop() && mark(fc) == n, "scroll_unsupported_nothing_sent");
    n = mark(fc); f.set_internal_iref(true);  check_true(one_cmd(fc, n, {0xAD, 0x50}), "iref_internal");
    n = mark(fc); f.set_internal_iref(false); check_true(one_cmd(fc, n, {0xAD, 0x40}), "iref_external");
    n = mark(fc); f.set_command_lock(true);   check_true(one_cmd(fc, n, {0xFD, 0x16}), "command_lock");
    n = mark(fc); f.set_command_lock(false);  check_true(one_cmd(fc, n, {0xFD, 0x12}), "command_unlock");

    // ---- SPI --------------------------------------------------------------------------
    DisplayConnectionMock sm;
    SSD1312SpiMinimal<DisplayConnectionMock> spi(sm, 128, 64, false, false);
    Bytes cmds;
    for (const auto& e : sm.events())
        if (e.kind == DisplayConnectionMock::Event::kCommand) cmds.push_back(e.cmd);
    check_true(sm.events()[0].kind == DisplayConnectionMock::Event::kReset, "spi_reset_first");
    check_true(cmds.size() >= setup.size() - 1 && Bytes(cmds.begin(), cmds.begin() + (setup.size() - 1)) == Bytes(setup.begin() + 1, setup.end()),
               "spi_setup_stream");
    check_true(cmds.back() == 0xAF, "spi_display_on_last_command");
    spi.set_pixel(5, 0);
    check_true(spi.show(), "spi_show");
    DisplayConnectionMock sm2;
    SSD1312SpiFull<DisplayConnectionMock> sf(sm2, 128, 64, false, false);
    sf.set_command_lock(true);
    const auto& ev = sm2.events();
    check_true(ev[ev.size() - 2].cmd == 0xFD && ev[ev.size() - 1].cmd == 0x16, "spi_full_new_command");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
