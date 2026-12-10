#include <stdio.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "DisplayConnectionMock.h"
#include "SSD1327.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

typedef std::vector<uint8_t> Bytes;

static bool eq(const Bytes& a, std::initializer_list<uint8_t> b) { return a == Bytes(b); }
static size_t mark(const I2CConnectionMock& c) { return c.writes().size(); }
static const Bytes& last(const I2CConnectionMock& c) { return c.writes().back(); }

/** Total data bytes (control byte 0x40 stripped) of the writes from index @p from. */
static size_t data_bytes(const I2CConnectionMock& c, size_t from, size_t to) {
    size_t n = 0;
    for (size_t i = from; i < to; i++)
        if (c.writes()[i][0] == 0x40) n += c.writes()[i].size() - 1;
    return n;
}

int main() {
    const Bytes setup = {0x00, 0xFD, 0x12, 0xAE, 0xA8, 0x7F, 0xA1, 0x00, 0xA2, 0x00, 0xA0, 0x00,
                         0xAB, 0x01, 0x81, 0x7F, 0xB1, 0x74, 0xB3, 0x00, 0xB9, 0xBC, 0x05, 0xBE, 0x05, 0xA4};

    // ---- Minimal: initialization -----------------------------------------------------
    I2CConnectionMock c;
    SSD1327Minimal lcd(c);
    check_true(lcd.valid() && lcd.width() == 128 && lcd.height() == 128, "geometry_128x128");
    check_true(c.writes()[0] == setup, "init_setup_stream");
    check_true(eq(c.writes()[1], {0x00, 0x15, 0x00, 0x3F, 0x75, 0x00, 0x7F}), "init_window");
    check_true(data_bytes(c, 2, c.writes().size()) == 8192, "init_clears_8192_bytes");
    bool zero = true;
    for (size_t i = 2; i + 1 < c.writes().size(); i++)
        for (size_t k = 1; k < c.writes()[i].size(); k++) if (c.writes()[i][k]) zero = false;
    check_true(zero, "init_ram_zero");
    check_true(eq(last(c), {0x00, 0xAF}), "init_display_on_last");

    // ---- Minimal: pixels and show -----------------------------------------------------
    size_t n0 = mark(c);
    lcd.set_pixel(0, 0, 5);
    lcd.set_pixel(1, 0, 9);
    lcd.set_pixel(127, 127, 15);
    lcd.set_pixel(128, 0, 15);
    lcd.set_pixel(-1, 5, 15);
    check_true(mark(c) == n0, "set_pixel_framebuffer_only");
    lcd.show();
    check_true(eq(c.writes()[n0], {0x00, 0x15, 0x00, 0x3F, 0x75, 0x00, 0x7F}), "show_window");
    check_true(data_bytes(c, n0 + 1, c.writes().size()) == 8192, "show_8192_bytes");
    check_true(c.writes()[n0 + 1][1] == 0x95, "show_two_pixels_per_byte_low_nibble_left");
    check_true(c.writes().back().back() == 0xF0, "show_last_pixel_high_nibble");
    lcd.clear(0);
    n0 = mark(c);
    lcd.show();
    zero = true;
    for (size_t i = n0 + 1; i < c.writes().size(); i++)
        for (size_t k = 1; k < c.writes()[i].size(); k++) if (c.writes()[i][k]) zero = false;
    check_true(zero, "clear_zeroes_framebuffer");

    // ---- Minimal: options and validation ----------------------------------------------
    I2CConnectionMock o;
    SSD1327Minimal small(o, 128, 96, 0x51);
    check_true(o.writes()[0][5] == 0x5F && o.writes()[0][11] == 0x51, "custom_height_and_remap");
    check_true(data_bytes(o, 2, o.writes().size()) == 6144, "custom_geometry_bytes");
    I2CConnectionMock bad;
    check_true(!SSD1327Minimal(bad, 127, 128).valid(), "invalid_odd_width");
    check_true(!SSD1327Minimal(bad, 130, 128).valid(), "invalid_width_max");
    check_true(!SSD1327Minimal(bad, 128, 8).valid(), "invalid_height_min");
    check_true(!SSD1327Minimal(bad, 128, 129).valid(), "invalid_height_max");
    check_true(bad.writes().empty(), "invalid_arguments_no_bus_traffic");

    // ---- Full -------------------------------------------------------------------------
    I2CConnectionMock fc;
    SSD1327Full f(fc);
    f.set_contrast(0x55);                       check_true(eq(last(fc), {0x00, 0x81, 0x55}), "set_contrast");
    f.set_display(false);                       check_true(eq(last(fc), {0x00, 0xAE}), "display_off");
    f.set_display(true);                        check_true(eq(last(fc), {0x00, 0xAF}), "display_on");
    f.set_invert(true);                         check_true(eq(last(fc), {0x00, 0xA7}), "invert_on");
    f.set_invert(false);                        check_true(eq(last(fc), {0x00, 0xA4}), "invert_off");
    f.set_all_on(1);                            check_true(eq(last(fc), {0x00, 0xA5}), "all_on_1");
    f.set_all_on(2);                            check_true(eq(last(fc), {0x00, 0xA6}), "all_on_2");
    check_true(!f.set_all_on(3), "all_on_invalid");
    f.set_flip(true, false);                    check_true(eq(last(fc), {0x00, 0xA0, 0x03}), "flip_h");
    f.set_flip(false, true);                    check_true(eq(last(fc), {0x00, 0xA0, 0x10}), "flip_v");
    f.set_flip(true, true);                     check_true(eq(last(fc), {0x00, 0xA0, 0x13}), "flip_hv");
    f.set_remap(0x51);                          check_true(eq(last(fc), {0x00, 0xA0, 0x51}), "set_remap");
    f.set_flip(false, false);                   check_true(eq(last(fc), {0x00, 0xA0, 0x40}), "flip_keeps_other_bits");
    f.set_start_line(20);                       check_true(eq(last(fc), {0x00, 0xA1, 20}), "start_line");
    f.set_display_offset(16);                   check_true(eq(last(fc), {0x00, 0xA2, 16}), "display_offset");
    check_true(f.set_multiplex(96) && eq(last(fc), {0x00, 0xA8, 95}), "multiplex");
    check_true(!f.set_multiplex(8), "multiplex_invalid");
    check_true(f.set_clock(2, 9) && eq(last(fc), {0x00, 0xB3, 0x91}), "clock");
    check_true(!f.set_clock(17, 0), "clock_invalid");
    check_true(f.set_phase_length(3, 5) && eq(last(fc), {0x00, 0xB1, 0x53}), "phase_length");
    check_true(!f.set_phase_length(0, 1), "phase_invalid");
    check_true(f.set_second_precharge(true, 6) && eq(last(fc), {0x00, 0xB6, 6}), "second_precharge");
    check_true(eq(fc.writes()[fc.writes().size() - 2], {0x00, 0xD5, 0x62}), "second_precharge_function_b");
    f.set_external_vsl(true);                   check_true(eq(last(fc), {0x00, 0xD5, 0x63}), "external_vsl");
    check_true(f.set_precharge_voltage(7) && eq(last(fc), {0x00, 0xBC, 7}), "precharge_voltage");
    check_true(!f.set_precharge_voltage(9), "precharge_voltage_invalid");
    check_true(f.set_vcomh(4) && eq(last(fc), {0x00, 0xBE, 4}), "vcomh");
    check_true(!f.set_vcomh(8), "vcomh_invalid");
    const uint8_t table[15] = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15};
    check_true(f.set_gray_table(table) &&
               eq(last(fc), {0x00, 0xB8, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15}), "gray_table");
    const uint8_t flat[15] = {0};
    const uint8_t big[15] = {50, 51, 52, 53, 54, 55, 56, 57, 58, 59, 60, 61, 62, 63, 64};
    check_true(!f.set_gray_table(flat) && !f.set_gray_table(big), "gray_table_invalid");
    check_true(f.set_gray_table(nullptr) && eq(last(fc), {0x00, 0xB9}), "gray_table_linear");
    f.set_vdd_regulator(false);                 check_true(eq(last(fc), {0x00, 0xAB, 0x00}), "vdd_external");
    f.set_vdd_regulator(true);                  check_true(eq(last(fc), {0x00, 0xAB, 0x01}), "vdd_internal");
    check_true(f.set_gpio(3) && eq(last(fc), {0x00, 0xB5, 3}), "gpio");
    check_true(!f.set_gpio(4), "gpio_invalid");
    f.set_command_lock(true);                   check_true(eq(last(fc), {0x00, 0xFD, 0x16}), "lock");
    f.set_command_lock(false);                  check_true(eq(last(fc), {0x00, 0xFD, 0x12}), "unlock");
    check_true(f.set_scroll_horizontal(true, 0, 127, 2) && eq(last(fc), {0x00, 0x26, 0, 0, 2, 127, 0, 63, 0}), "scroll_right");
    check_true(f.set_scroll_horizontal(false, 8, 40, 4, 2, 30) && eq(last(fc), {0x00, 0x27, 0, 8, 4, 40, 2, 30, 0}), "scroll_left");
    check_true(!f.set_scroll_horizontal(true, 0, 1, 8), "scroll_invalid_interval");
    f.scroll_start();                           check_true(eq(last(fc), {0x00, 0x2F}), "scroll_start");
    const uint8_t raw[2] = {0x84, 0x85};
    f.send_command(raw, 2);                     check_true(eq(last(fc), {0x00, 0x84, 0x85}), "send_command");

    // ---- Full: drawing ----------------------------------------------------------------
    f.clear(0);
    f.set_pixel(10, 4, 7);
    check_true(f.get_pixel(10, 4) == 7 && f.get_pixel(-1, 0) == 0 && f.get_pixel(9, 4) == 0, "get_pixel");
    f.fill(15);
    check_true(f.get_pixel(127, 127) == 15 && f.get_pixel(0, 0) == 15, "fill");
    f.clear(0);
    f.draw_line(0, 0, 3, 3, 9);
    check_true(f.get_pixel(0, 0) == 9 && f.get_pixel(3, 3) == 9 && f.get_pixel(1, 2) == 0, "draw_line");
    f.clear(0);
    f.draw_rect(2, 2, 4, 3, 8);
    f.draw_rect(10, 10, 3, 3, 6, true);
    check_true(f.get_pixel(2, 2) == 8 && f.get_pixel(5, 4) == 8 && f.get_pixel(3, 3) == 0 && f.get_pixel(11, 11) == 6, "draw_rect");
    f.clear(0);
    const uint8_t bm[1] = {0xA0};
    const uint8_t bg[2] = {0x21, 0x03};
    check_true(f.blit(0, 0, bm, 1, 3, 1, 12) && f.blit_gray(4, 0, bg, 2, 3, 1), "blit_ok");
    check_true(f.get_pixel(0, 0) == 12 && f.get_pixel(1, 0) == 0 && f.get_pixel(2, 0) == 12, "blit_pixels");
    check_true(f.get_pixel(4, 0) == 1 && f.get_pixel(5, 0) == 2 && f.get_pixel(6, 0) == 3, "blit_gray_pixels");
    check_true(!f.blit(0, 0, bm, 0, 8, 1, 1), "blit_short_data");

    // ---- Full: partial update, scroll stop, sleep -------------------------------------
    f.clear(0);
    f.set_pixel(5, 2, 15);
    n0 = mark(fc);
    f.show_region(5, 2, 2, 1);
    check_true(eq(fc.writes()[n0], {0x00, 0x15, 0x02, 0x03, 0x75, 0x02, 0x02}), "show_region_window");
    check_true(eq(fc.writes()[n0 + 1], {0x40, 0xF0, 0x00}), "show_region_data");
    n0 = mark(fc);
    f.scroll_stop();
    check_true(eq(fc.writes()[n0], {0x00, 0x2E}), "scroll_stop_command");
    check_true(data_bytes(fc, n0 + 1, fc.writes().size()) == 8192, "scroll_stop_rewrites_ram");
    f.sleep();
    check_true(eq(fc.writes()[fc.writes().size() - 2], {0x00, 0xAE}) && eq(last(fc), {0x00, 0xAB, 0x00}), "deep_sleep");
    f.wake();
    check_true(eq(fc.writes()[fc.writes().size() - 2], {0x00, 0xAB, 0x01}) && eq(last(fc), {0x00, 0xAF}), "wake_after_deep");
    f.sleep(false);
    f.wake();
    check_true(eq(fc.writes()[fc.writes().size() - 2], {0x00, 0xAE}) && eq(last(fc), {0x00, 0xAF}), "light_sleep_wake");

    // ---- SPI ----------------------------------------------------------------------------
    DisplayConnectionMock sm;
    SSD1327SpiMinimal<DisplayConnectionMock> spi(sm);
    std::vector<uint8_t> cmds;
    size_t total = 0;
    bool data_ok = true;
    for (const auto& e : sm.events()) {
        if (e.kind == DisplayConnectionMock::Event::kCommand) cmds.push_back(e.cmd);
        if (e.kind == DisplayConnectionMock::Event::kData) { total += e.bytes.size(); if (e.bytes.size() > 128) data_ok = false; }
    }
    check_true(sm.events()[0].kind == DisplayConnectionMock::Event::kReset, "spi_reset_first");
    bool setup_ok = cmds.size() >= 31;
    for (size_t i = 0; i < 25 && setup_ok; i++) if (cmds[i] != setup[i + 1]) setup_ok = false;
    check_true(setup_ok, "spi_setup_commands");
    check_true(cmds.size() == 32 && cmds[25] == 0x15 && cmds[26] == 0x00 && cmds[27] == 0x3F && cmds[28] == 0x75 &&
               cmds[29] == 0x00 && cmds[30] == 0x7F && cmds[31] == 0xAF, "spi_window_and_display_on");
    check_true(total == 8192 && data_ok, "spi_clear_8192_bytes");
    DisplayConnectionMock sm2;
    SSD1327SpiFull<DisplayConnectionMock> sf(sm2);
    size_t e0 = sm2.events().size();
    sf.set_scroll_horizontal(true, 0, 127, 0);
    check_true(sm2.events().size() - e0 == 8 && sm2.events()[e0].cmd == 0x26 && sm2.events()[e0 + 6].cmd == 63, "spi_full_scroll_commands");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
