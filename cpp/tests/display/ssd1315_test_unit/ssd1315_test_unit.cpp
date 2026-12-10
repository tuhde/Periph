#include <stdio.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "DisplayConnectionMock.h"
#include "SSD1315.h"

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

static Bytes setup_of(bool ext, std::initializer_list<uint8_t> iref) {
    Bytes b = {0x00, 0xAE, 0xD5, 0x80, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x8D, (uint8_t)(ext ? 0x10 : 0x14), 0x20, 0x02, 0xA0, 0xC0,
               0xDA, 0x12, 0x81, 0x7F, 0xD9, 0x22, 0xDB, 0x20};
    b.insert(b.end(), iref.begin(), iref.end());
    b.push_back(0xA4);
    b.push_back(0xA6);
    return b;
}

int main() {
    I2CConnectionMock c;
    SSD1315Minimal lcd(c);
    const Bytes setup = setup_of(false, {});
    check_true(lcd.valid() && lcd.width() == 128 && lcd.height() == 64, "geometry_128x64");
    check_true(c.writes()[0] == setup, "init_setup_stream");
    check_true(c.writes().size() == 1 + 8 * 6 + 1, "init_clears_8_pages");
    check_true(eq(last(c), {0x00, 0xAF}), "init_display_on_last");
    I2CConnectionMock c19;
    SSD1315Minimal l19(c19, 128, 64, false, 0);
    check_true(c19.writes()[0] == setup_of(false, {0xAD, 0x10}), "init_internal_iref_19");
    I2CConnectionMock c30;
    SSD1315Minimal l30(c30, 128, 64, false, 1);
    check_true(c30.writes()[0] == setup_of(false, {0xAD, 0x30}), "init_internal_iref_30");
    I2CConnectionMock cx;
    SSD1315Minimal lx(cx, 128, 64, true, -1);
    check_true(cx.writes()[0] == setup_of(true, {}), "init_external_vcc_pump_off");
    I2CConnectionMock cb;
    SSD1315Minimal lb(cb, 128, 64, false, 5);
    check_true(!lb.valid(), "bad_iref_invalid");
    SSD1315Minimal lw(cb, 129, 64, false, -1);
    check_true(!lw.valid(), "bad_width_invalid");

    I2CConnectionMock fc;
    SSD1315Full f(fc);
    size_t n = mark(fc);
    f.set_contrast(0x55);   check_true(one_cmd(fc, n, {0x81, 0x55}), "contrast");
    n = mark(fc); f.set_contrast(0);   check_true(one_cmd(fc, n, {0x81, 0x01}), "contrast_zero_raised");
    n = mark(fc); f.set_precharge(4, 10); check_true(one_cmd(fc, n, {0xD9, 0x52}), "precharge_dclk_units");
    n = mark(fc); f.set_precharge(3, 5);  check_true(one_cmd(fc, n, {0xD9, 0x32}), "precharge_odd_rounds_up");
    n = mark(fc); f.set_precharge(30, 30); check_true(one_cmd(fc, n, {0xD9, 0xFF}), "precharge_max");
    n = mark(fc); f.set_vcomh(0xFF);   check_true(one_cmd(fc, n, {0xDB, 0x30}), "vcomh_masked");
    n = mark(fc); f.set_charge_pump(true);  check_true(one_cmd(fc, n, {0x8D, 0x14}), "pump_7v5");
    n = mark(fc); f.set_charge_pump(true, SSD1315_PUMP_8V5); check_true(one_cmd(fc, n, {0x8D, 0x94}), "pump_8v5");
    n = mark(fc); f.set_charge_pump(true, SSD1315_PUMP_9V0); check_true(one_cmd(fc, n, {0x8D, 0x95}), "pump_9v0");
    n = mark(fc); f.set_charge_pump(false); check_true(one_cmd(fc, n, {0x8D, 0x10}), "pump_off");
    n = mark(fc); f.set_scroll_horizontal(true, 0, 7, 7); check_true(one_cmd(fc, n, {0x26, 0x00, 0, 7, 7, 0x00, 0x7F}), "scroll_h_right");
    n = mark(fc); f.set_scroll_horizontal(false, 1, 3, 4, 8, 120); check_true(one_cmd(fc, n, {0x27, 0x00, 1, 4, 3, 8, 120}), "scroll_h_left_window");
    n = mark(fc); f.set_scroll_vertical(true, 0, 7, 6, 5); check_true(one_cmd(fc, n, {0x29, 0x01, 0, 6, 7, 5, 0x00, 0x7F}), "scroll_diagonal");
    n = mark(fc); f.set_scroll_vertical(false, 2, 4, 0, 1, 0, 4, 100); check_true(one_cmd(fc, n, {0x2A, 0x00, 2, 0, 4, 1, 4, 100}), "scroll_diagonal_window");
    n = mark(fc); f.set_internal_iref(true, 19); check_true(one_cmd(fc, n, {0xAD, 0x10}), "iref_19");
    n = mark(fc); f.set_internal_iref(true, 30); check_true(one_cmd(fc, n, {0xAD, 0x30}), "iref_30");
    n = mark(fc); f.set_internal_iref(false);    check_true(one_cmd(fc, n, {0xAD, 0x00}), "iref_external");
    n = mark(fc); f.scroll_content(false, 2, 5, 8, 120); check_true(one_cmd(fc, n, {0x2D, 0x00, 2, 0x01, 5, 8, 120}), "content_scroll_left");
    n = mark(fc); f.scroll_content(true, 0, 7, 0, 127);  check_true(one_cmd(fc, n, {0x2C, 0x00, 0, 0x01, 7, 0, 127}), "content_scroll_right");
    n = mark(fc); f.set_fade(SSD1315_FADE_FADE, 3);  check_true(one_cmd(fc, n, {0x23, 0x23}), "fade");
    n = mark(fc); f.set_fade(SSD1315_FADE_BLINK, 15); check_true(one_cmd(fc, n, {0x23, 0x3F}), "blink");
    n = mark(fc); f.set_fade(SSD1315_FADE_OFF);      check_true(one_cmd(fc, n, {0x23, 0x00}), "fade_off");
    n = mark(fc); check_true(f.set_zoom(true) && one_cmd(fc, n, {0xD6, 0x01}), "zoom_on");
    n = mark(fc); check_true(f.set_zoom(false) && one_cmd(fc, n, {0xD6, 0x00}), "zoom_off");
    n = mark(fc); f.set_com_config(false); check_true(one_cmd(fc, n, {0xDA, 0x02}), "com_sequential");
    n = mark(fc); check_true(!f.set_zoom(true) && mark(fc) == n, "zoom_refused_with_sequential_com");
    f.set_com_config(true);
    n = mark(fc); check_true(f.set_zoom(true) && one_cmd(fc, n, {0xD6, 0x01}), "zoom_after_alternative");
    I2CConnectionMock c32;
    SSD1315Full f32(c32, 128, 32);
    check_true(!f32.set_zoom(true), "zoom_refused_32_rows");
    n = mark(fc); f.set_display(true); check_true(one_cmd(fc, n, {0xAF}), "inherited_display_on");
    f.set_pixel(3, 10);
    check_true(f.get_pixel(3, 10) && !f.get_pixel(4, 10), "inherited_framebuffer");

    // ---- SPI --------------------------------------------------------------------------
    DisplayConnectionMock sm;
    SSD1315SpiMinimal<DisplayConnectionMock> spi(sm, 128, 64, false, -1);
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
    SSD1315SpiFull<DisplayConnectionMock> sf(sm2, 128, 64, false, -1);
    sf.set_zoom(true);
    const auto& ev = sm2.events();
    check_true(ev[ev.size() - 2].cmd == 0xD6 && ev[ev.size() - 1].cmd == 0x01, "spi_full_new_command");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
