#include <stdio.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "DisplayConnectionMock.h"
#include "SSD1309.h"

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

int main() {
    I2CConnectionMock c;
    SSD1309Minimal lcd(c);
    const Bytes setup = {0x00, 0xAE, 0xD5, 0x70, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x20, 0x02, 0xA0, 0xC0, 0xDA, 0x12, 0x81, 0x7F,
                         0xD9, 0x22, 0xDB, 0x34, 0xA4, 0xA6};
    check_true(lcd.valid() && lcd.width() == 128 && lcd.height() == 64, "geometry_128x64");
    check_true(c.writes()[0] == setup, "init_setup_stream_no_charge_pump");
    check_true(c.writes().size() == 1 + 8 * 6 + 1, "init_clears_8_pages");
    check_true(eq(last(c), {0x00, 0xAF}), "init_display_on_last");
    I2CConnectionMock cb;
    SSD1309Minimal lb(cb, 128, 64, false);
    check_true(!lb.valid(), "external_vcc_false_invalid");

    I2CConnectionMock fc;
    SSD1309Full f(fc);
    size_t n = mark(fc);
    f.set_contrast(0);     check_true(one_cmd(fc, n, {0x81, 0x00}), "contrast_inherited");
    n = mark(fc); f.set_precharge(2, 5); check_true(one_cmd(fc, n, {0xD9, 0x52}), "precharge_inherited");
    n = mark(fc); f.set_vcomh(0xFF);     check_true(one_cmd(fc, n, {0xDB, 0x3C}), "vcomh_masked");
    n = mark(fc);
    check_true(f.set_charge_pump(false) && mark(fc) == n, "pump_off_noop");
    check_true(!f.set_charge_pump(true) && mark(fc) == n, "pump_on_unsupported");
    f.set_scroll_horizontal(true, 0, 7, 7); check_true(one_cmd(fc, n, {0x26, 0x00, 0, 7, 7, 0x00, 0x00, 0x7F}), "scroll_h_right");
    n = mark(fc); f.set_scroll_horizontal(false, 1, 3, 4, 8, 120); check_true(one_cmd(fc, n, {0x27, 0x00, 1, 4, 3, 0x00, 8, 120}), "scroll_h_left_window");
    n = mark(fc); f.set_scroll_vertical(true, 0, 7, 6, 5); check_true(one_cmd(fc, n, {0x29, 0x01, 0, 6, 7, 5, 0x00, 0x7F}), "scroll_diagonal");
    n = mark(fc); f.set_scroll_vertical(false, 2, 4, 0, 1, 0, 4, 100); check_true(one_cmd(fc, n, {0x2A, 0x00, 2, 0, 4, 1, 4, 100}), "scroll_diagonal_window");
    n = mark(fc); f.scroll_content(false, 2, 5, 8, 120); check_true(one_cmd(fc, n, {0x2D, 0x00, 2, 0x01, 5, 0x00, 8, 120}), "content_scroll_left");
    n = mark(fc); f.scroll_content(true, 0, 7, 0, 127);  check_true(one_cmd(fc, n, {0x2C, 0x00, 0, 0x01, 7, 0x00, 0, 127}), "content_scroll_right");
    n = mark(fc); f.set_gpio(3);   check_true(one_cmd(fc, n, {0xDC, 0x03}), "gpio_high");
    n = mark(fc); f.set_command_lock(true);  check_true(one_cmd(fc, n, {0xFD, 0x16}), "command_lock");
    n = mark(fc); f.set_command_lock(false); check_true(one_cmd(fc, n, {0xFD, 0x12}), "command_unlock");
    n = mark(fc); f.set_display(true); check_true(one_cmd(fc, n, {0xAF}), "inherited_display_on");

    // ---- SPI --------------------------------------------------------------------------
    DisplayConnectionMock sm;
    SSD1309SpiMinimal<DisplayConnectionMock> spi(sm, 128, 64, true);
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
    SSD1309SpiFull<DisplayConnectionMock> sf(sm2, 128, 64, true);
    sf.set_gpio(2);
    const auto& ev = sm2.events();
    check_true(ev[ev.size() - 2].cmd == 0xDC && ev[ev.size() - 1].cmd == 0x02, "spi_full_new_command");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
