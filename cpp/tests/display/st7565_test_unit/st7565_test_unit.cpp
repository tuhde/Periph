#include <stdio.h>
#include <string.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "DisplayConnectionMock.h"
#include "ST7565.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

typedef std::vector<uint8_t> Bytes;
typedef DisplayConnectionMock::Event Event;

static Bytes cmds(const DisplayConnectionMock& c, size_t from = 0) {
    Bytes out;
    for (size_t i = from; i < c.events().size(); i++)
        if (c.events()[i].kind == Event::kCommand) out.push_back(c.events()[i].cmd);
    return out;
}

static std::vector<Bytes> datas(const DisplayConnectionMock& c, size_t from = 0) {
    std::vector<Bytes> out;
    for (size_t i = from; i < c.events().size(); i++)
        if (c.events()[i].kind == Event::kData) out.push_back(c.events()[i].bytes);
    return out;
}

static Bytes head(const Bytes& b, size_t n) {
    return b.size() < n ? b : Bytes(b.begin(), b.begin() + static_cast<long>(n));
}

int main() {
    // ---- ST7565 Minimal: initialization (SPI) -----------------------------------------
    DisplayConnectionMock c;
    ST7565Minimal<DisplayConnectionMock> lcd(c);
    const Bytes setup = {0xAE, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0xF8, 0x00, 0x27, 0x81, 22};
    check_true(lcd.valid() && lcd.width() == 128 && lcd.height() == 64, "geometry_128x64");
    check_true(c.events()[0].kind == Event::kReset, "init_reset_first");
    Bytes all = cmds(c);
    check_true(head(all, 12) == setup, "init_setup_stream");
    check_true(all[12] == 0x2C && all[13] == 0x2E && all[14] == 0x2F, "init_power_sequence");
    check_true(all[15] == 0xB0 && all[16] == 0x10 && all[17] == 0x00 && all[39] == 0xB8, "init_clears_pages_0_to_8");
    std::vector<Bytes> d = datas(c);
    check_true(d.size() == 9 && d[0] == Bytes(132, 0) && d[8] == Bytes(132, 0), "init_clear_data");
    check_true(all.back() == 0xAF, "init_display_on_last");

    // ---- pixels and show --------------------------------------------------------------
    size_t n0 = c.events().size();
    lcd.set_pixel(3, 10);
    lcd.set_pixel(127, 63);
    lcd.set_pixel(128, 0);
    check_true(c.events().size() == n0, "set_pixel_framebuffer_only");
    lcd.show();
    d = datas(c, n0);
    check_true(head(cmds(c, n0), 3) == Bytes({0xB0, 0x10, 0x04}), "show_page0_column_offset_4");
    check_true(d.size() == 8 && d[0].size() == 128, "show_8_pages");
    check_true(d[1][3] == 0x04 && d[7][127] == 0x80, "show_pixels");

    // ---- options and validation -------------------------------------------------------
    DisplayConnectionMock o;
    ST7565Minimal<DisplayConnectionMock> lcd2(o, 128, 64, 4, 7, 3.0f, 0, 6, true, false);
    check_true(head(cmds(o), 12) == Bytes({0xAE, 0xA3, 0xA1, 0xC0, 0x40, 0xA6, 0xA4, 0xF8, 0x03, 0x20, 0x81, 0x00}),
               "options_setup_stream");
    n0 = o.events().size();
    lcd2.show();
    check_true(head(cmds(o, n0), 3) == Bytes({0xB0, 0x10, 0x00}), "seg_reverse_column_132_minus_width_minus_offset");
    DisplayConnectionMock bad;
    check_true(!ST7565Minimal<DisplayConnectionMock>(bad, 133).valid(), "invalid_width");
    check_true(!ST7565Minimal<DisplayConnectionMock>(bad, 128, 60).valid(), "invalid_height");
    check_true(!ST7565Minimal<DisplayConnectionMock>(bad, 128, 64, 5).valid(), "invalid_offset");
    check_true(!ST7565Minimal<DisplayConnectionMock>(bad, 128, 64, 4, 8).valid(), "invalid_bias");
    check_true(!ST7565Minimal<DisplayConnectionMock>(bad, 128, 64, 4, 9, 4.2f).valid(), "invalid_ratio_step");
    check_true(!ST7565Minimal<DisplayConnectionMock>(bad, 128, 64, 4, 9, 6.5f, 64).valid(), "invalid_contrast");
    check_true(!ST7565Minimal<DisplayConnectionMock>(bad, 128, 64, 4, 9, 6.5f, 22, 3).valid(), "invalid_booster");
    check_true(!ST7567SpiMinimal<DisplayConnectionMock>(bad, 128, 64, 0, 9, 5.0f, 32, 6).valid(),
               "st7567_booster_6_invalid");
    check_true(bad.events().empty(), "invalid_arguments_send_nothing");

    // ---- ST7567 (I²C) -----------------------------------------------------------------
    I2CConnectionMock ic;
    ST7567Minimal g(ic);
    check_true(ic.writes()[0] == Bytes({0x00, 0xE2}), "i2c_software_reset_first");
    check_true(ic.writes()[1] == Bytes({0x00, 0xAE, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0xF8, 0x00, 0x24, 0x81, 32}),
               "i2c_setup_stream");
    check_true(ic.writes()[2] == Bytes({0x00, 0x2C, 0x2E, 0x2F}), "i2c_power_sequence");
    check_true(ic.writes()[3] == Bytes({0x00, 0xB0, 0x10, 0x00}), "i2c_clear_page0_address");
    check_true(ic.writes().size() == 3 + 9 * 6 + 1 && ic.writes().back() == Bytes({0x00, 0xAF}), "i2c_init_length");
    n0 = ic.writes().size();
    g.show();
    check_true(ic.writes()[n0] == Bytes({0x00, 0xB0, 0x10, 0x00}), "i2c_show_column_offset_0");
    bool short_writes = true;
    for (const Bytes& w : ic.writes()) short_writes = short_writes && w.size() <= 32;
    check_true(short_writes, "i2c_writes_at_most_32_bytes");

    // ---- Full -------------------------------------------------------------------------
    DisplayConnectionMock fc;
    ST7565Full<DisplayConnectionMock> full(fc);
    size_t k = fc.events().size();
    auto sent = [&]() { Bytes out = cmds(fc, k); k = fc.events().size(); return out; };
    check_true(full.set_contrast(63) && sent() == Bytes({0x81, 63}), "set_contrast");
    check_true(!full.set_contrast(64) && sent().empty(), "set_contrast_range");
    check_true(full.set_regulation_ratio(5.5f) && sent() == Bytes({0x25}), "set_regulation_ratio");
    check_true(!full.set_regulation_ratio(5.25f) && sent().empty(), "set_regulation_ratio_step");
    check_true(full.set_bias(7) && sent() == Bytes({0xA3}), "set_bias_7");
    check_true(full.set_bias(9) && sent() == Bytes({0xA2}), "set_bias_9");
    check_true(full.set_booster(6) && sent() == Bytes({0xF8, 0x03}), "set_booster_6");
    check_true(!full.set_booster(7) && sent().empty(), "set_booster_invalid");
    full.set_power(true, false, true);
    check_true(sent() == Bytes({0x2D}), "set_power");
    full.set_power(true, true, true);
    sent();
    full.set_display(false);
    check_true(sent() == Bytes({0xAE}), "display_off");
    full.set_display(true);
    check_true(sent() == Bytes({0xAF}), "display_on");
    full.sleep();
    check_true(sent() == Bytes({0xAE, 0xA5}), "sleep");
    full.wake();
    check_true(sent() == Bytes({0xA4, 0xAF}), "wake");
    full.set_all_on(true);
    full.sleep();
    sent();
    full.wake();
    check_true(sent() == Bytes({0xA5, 0xAF}), "wake_keeps_all_on");
    full.set_all_on(false);
    check_true(sent() == Bytes({0xA4}), "all_on_off");
    full.set_invert(true);
    check_true(sent() == Bytes({0xA7}), "invert_on");
    full.set_invert(false);
    check_true(sent() == Bytes({0xA6}), "invert_off");
    full.set_start_line(40);
    check_true(sent() == Bytes({0x68}), "start_line");
    full.set_start_line(0);
    sent();
    full.set_flip(true, true);
    check_true(head(sent(), 5) == Bytes({0xA1, 0xC0, 0xB0, 0x10, 0x00}), "flip_both");
    full.set_flip(false, false);
    check_true(head(sent(), 5) == Bytes({0xA0, 0xC8, 0xB0, 0x10, 0x04}), "flip_none");
    const uint8_t nops[2] = {0xE3, 0xE3};
    full.send_command(nops, 2);
    check_true(sent() == Bytes({0xE3, 0xE3}), "send_command_raw");
    full.show_page(2);
    check_true(sent() == Bytes({0xB2, 0x10, 0x04}), "show_page_2");
    full.show_page(8);
    check_true(sent().empty(), "show_page_out_of_range_ignored");

    uint8_t icons[128];
    for (int i = 0; i < 128; i++) icons[i] = i % 2 ? 0x02 : 0xFF;
    k = fc.events().size();
    check_true(full.write_icons(icons, 128), "write_icons_ok");
    d = datas(fc, k);
    check_true(d.size() == 1 && d[0][0] == 1 && d[0][1] == 0, "write_icons_bit0_only");
    check_true(sent() == Bytes({0xB8, 0x10, 0x04}), "write_icons_address");
    check_true(!full.write_icons(icons, 10), "write_icons_length");

    full.set_contrast(10);
    full.set_invert(true);
    full.set_start_line(3);
    full.set_display(false);
    sent();
    full.refresh();
    Bytes stream = sent();
    check_true(head(stream, 13) == Bytes({0xE2, 0xA2, 0xA0, 0xC8, 0x43, 0xA7, 0xA4, 0xF8, 0x03, 0x25, 0x81, 10, 0x2F}),
               "refresh_resends_settings");
    check_true(stream.back() == 0xAE, "refresh_restores_display_off");
    full.sleep();
    sent();
    full.refresh();
    stream = sent();
    check_true(stream[6] == 0xA5 && stream.back() == 0xAE, "refresh_keeps_power_save");

    // ---- framebuffer drawing ----------------------------------------------------------
    full.fill(true);
    check_true(full.get_pixel(0, 0) && full.get_pixel(127, 63), "fill_on");
    full.fill(false);
    full.draw_line(0, 0, 9, 9);
    check_true(full.get_pixel(5, 5) && !full.get_pixel(5, 6), "draw_line_diagonal");
    full.fill(false);
    full.draw_rect(10, 20, 3, 3, true, true);
    check_true(full.get_pixel(12, 22) && !full.get_pixel(13, 22), "draw_rect_filled");
    full.fill(false);
    const uint8_t bitmap[2] = {0xFF, 0x01};
    check_true(full.blit(4, 8, bitmap, 2) && full.get_pixel(4, 15) && full.get_pixel(5, 8) && !full.get_pixel(5, 9),
               "blit");
    check_true(!full.blit(4, 3, bitmap, 2), "blit_unaligned_y");

    // ---- ST7567 Full, I²C and SPI -----------------------------------------------------
    I2CConnectionMock gc;
    ST7567Full gf(gc);
    check_true(gf.set_n_line(13) && gc.writes().back() == Bytes({0x00, 0x85, 12}), "n_line_on");
    gf.set_high_power(true);
    check_true(gc.writes().back() == Bytes({0x00, 0xFF, 0x6B, 0xFE}), "high_power_on");
    k = gc.writes().size();
    gf.refresh();
    bool has_nline = false, has_high = false;
    for (size_t i = k; i < gc.writes().size(); i++) {
        has_nline = has_nline || gc.writes()[i] == Bytes({0x00, 0x85, 12});
        has_high = has_high || gc.writes()[i] == Bytes({0x00, 0xFF, 0x6B, 0xFE});
    }
    check_true(has_nline && has_high, "refresh_resends_st7567a_settings");
    gf.set_high_power(false);
    check_true(gc.writes().back() == Bytes({0x00, 0xFF, 0x64, 0xFE}), "high_power_off");
    gf.set_n_line(0);
    check_true(gc.writes().back() == Bytes({0x00, 0x84}), "n_line_off");
    check_true(!gf.set_n_line(33), "n_line_range");
    check_true(!gf.set_booster(6), "i2c_booster_6_invalid");

    DisplayConnectionMock sc;
    ST7567SpiFull<DisplayConnectionMock> sf(sc);
    check_true(sc.events()[0].kind == Event::kReset &&
               head(cmds(sc), 12) == Bytes({0xAE, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0xF8, 0x00, 0x24, 0x81, 32}),
               "spi_st7567_reset_and_setup");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
