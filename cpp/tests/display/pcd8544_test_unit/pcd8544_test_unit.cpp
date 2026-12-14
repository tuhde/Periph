#include <stdio.h>
#include <vector>
#include "DisplayConnectionMock.h"
#include "PCD8544.h"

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

static Bytes joined(const DisplayConnectionMock& c, size_t from = 0) {
    Bytes out;
    for (size_t i = from; i < c.events().size(); i++)
        if (c.events()[i].kind == Event::kData)
            out.insert(out.end(), c.events()[i].bytes.begin(), c.events()[i].bytes.end());
    return out;
}

int main() {
    // ---- Minimal: initialization ------------------------------------------------------
    DisplayConnectionMock c;
    PCD8544Minimal<DisplayConnectionMock> lcd(c);
    check_true(lcd.valid(), "init_valid");
    check_true(c.events()[0].kind == Event::kReset, "init_reset_first");
    check_true(cmds(c) == Bytes({0x21, 0x04, 0x13, 0xBC, 0x20, 0x40, 0x80, 0x0C}), "init_commands");
    check_true(joined(c) == Bytes(504, 0), "init_clears_504_bytes");
    check_true(c.events().back().kind == Event::kCommand && c.events().back().cmd == 0x0C, "init_normal_mode_last");

    // ---- pixels and show --------------------------------------------------------------
    size_t n0 = c.events().size();
    lcd.set_pixel(3, 10);
    lcd.set_pixel(83, 47);
    lcd.set_pixel(84, 0);
    lcd.set_pixel(0, 48);
    lcd.set_pixel(-1, 5);
    check_true(c.events().size() == n0, "set_pixel_framebuffer_only");
    lcd.show();
    Bytes frame = joined(c, n0);
    check_true(cmds(c, n0) == Bytes({0x40, 0x80}), "show_address");
    check_true(frame.size() == 504 && frame[87] == 0x04 && frame[503] == 0x80, "show_pixels");
    lcd.clear();
    n0 = c.events().size();
    lcd.show();
    check_true(joined(c, n0) == Bytes(504, 0), "clear_zeroes_framebuffer");

    // ---- options and validation -------------------------------------------------------
    DisplayConnectionMock o;
    PCD8544Minimal<DisplayConnectionMock> lcd2(o, 90, 7, 3);
    Bytes opt = cmds(o);
    check_true(Bytes(opt.begin(), opt.begin() + 5) == Bytes({0x21, 0x07, 0x17, 0xDA, 0x20}), "options_commands");
    DisplayConnectionMock bad;
    check_true(!PCD8544Minimal<DisplayConnectionMock>(bad, 91).valid(), "invalid_contrast");
    check_true(!PCD8544Minimal<DisplayConnectionMock>(bad, 60, 8).valid(), "invalid_bias");
    check_true(!PCD8544Minimal<DisplayConnectionMock>(bad, 60, 3, 4).valid(), "invalid_tc");
    check_true(bad.events().empty(), "invalid_arguments_send_nothing");

    // ---- Full -------------------------------------------------------------------------
    DisplayConnectionMock fc;
    PCD8544Full<DisplayConnectionMock> full(fc);
    size_t mark = 0;
    auto start = [&]() { mark = fc.events().size(); };
    auto sent = [&](const Bytes& expected) { return cmds(fc, mark) == expected; };

    start(); check_true(full.set_contrast(90) && sent({0x21, 0xDA, 0x20}), "set_contrast");
    check_true(!full.set_contrast(91), "set_contrast_range");
    start(); check_true(full.set_bias(4) && sent({0x21, 0x14, 0x20}), "set_bias");
    check_true(!full.set_bias(8), "set_bias_range");
    start(); check_true(full.set_temp_coefficient(2) && sent({0x21, 0x06, 0x20}), "set_tc");
    check_true(!full.set_temp_coefficient(4), "set_tc_range");

    start(); full.set_invert(true);    check_true(sent({0x0D}), "invert_on");
    start(); full.set_all_on(true);    check_true(sent({0x09}), "all_on_wins_over_invert");
    start(); full.set_invert(true);    check_true(sent({}), "invert_while_all_on_cached");
    start(); full.set_display(false);  check_true(sent({0x08}), "display_off_blank");
    start(); full.set_invert(false);   check_true(sent({}), "invert_while_off_cached");
    start(); full.set_all_on(true);    check_true(sent({}), "all_on_while_off_cached");
    start(); full.set_display(true);   check_true(sent({0x09}), "display_on_restores_all_on");
    full.set_invert(true);
    start(); full.set_all_on(false);   check_true(sent({0x0D}), "all_on_off_restores_inverse");
    start(); full.set_invert(false);   check_true(sent({0x0C}), "invert_off");

    full.fill(true);
    start(); full.sleep();
    check_true(sent({0x08, 0x40, 0x80, 0x24}), "sleep_commands");
    check_true(joined(fc, mark) == Bytes(504, 0), "sleep_blanks_ram");
    check_true(full.get_pixel(0, 0), "sleep_keeps_framebuffer");
    start(); full.wake();
    check_true(sent({0x20, 0x40, 0x80, 0x0C}), "wake_commands");
    check_true(joined(fc, mark) == Bytes(504, 0xFF), "wake_rewrites_ram");

    full.set_contrast(10);
    full.set_invert(true);
    start(); full.refresh();
    check_true(fc.events()[mark].kind == Event::kReset, "refresh_reset_first");
    check_true(sent({0x21, 0x06, 0x14, 0x8A, 0x20, 0x40, 0x80, 0x0D}), "refresh_commands");
    check_true(joined(fc, mark) == Bytes(504, 0xFF), "refresh_picture");
    const uint8_t raw[2] = {0x00, 0x00};
    start(); full.send_command(raw, 2);
    check_true(sent({0x00, 0x00}), "send_command_raw");

    start(); full.show_page(2);
    check_true(sent({0x42, 0x80}) && joined(fc, mark).size() == 84, "show_page_2");
    start(); full.show_page(6);
    check_true(fc.events().size() == mark, "show_page_out_of_range_ignored");

    // ---- framebuffer drawing ----------------------------------------------------------
    full.fill(false);
    check_true(!full.get_pixel(0, 0) && !full.get_pixel(83, 47), "fill_off");
    full.draw_line(0, 0, 9, 9);
    check_true(full.get_pixel(5, 5) && !full.get_pixel(5, 6), "draw_line_diagonal");
    full.fill(false);
    full.draw_rect(10, 20, 3, 3, true, true);
    check_true(full.get_pixel(12, 22) && !full.get_pixel(13, 22), "draw_rect_filled");
    full.fill(false);
    const uint8_t bitmap[2] = {0xFF, 0x01};
    check_true(full.blit(4, 8, bitmap, 2) && full.get_pixel(4, 15) && full.get_pixel(5, 8) && !full.get_pixel(5, 9),
               "blit");
    check_true(!full.blit(0, 3, bitmap, 2), "blit_unaligned");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
