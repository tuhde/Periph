// Unit test for the SSD1351 driver against DisplayConnectionMock — no hardware.
#include <stdio.h>
#include <stdint.h>
#include <string>
#include <vector>
#include "DisplayConnectionMock.h"
#include "SSD1351.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char* label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else      { printf("FAIL %s\n", label); failed++; }
}

typedef DisplayConnectionMock::Event Event;
typedef SSD1351Minimal<DisplayConnectionMock> Mini;
typedef SSD1351Full<DisplayConnectionMock> Full;

static std::string hexbyte(uint8_t b) {
    static const char* hex = "0123456789ABCDEF";
    std::string s;
    s += hex[b >> 4];
    s += hex[b & 15];
    return s;
}

// A command is "CC" or "CC(p1 p2 ...)"; Write RAM (5C) shows "5C[n]"; data "D<n>"; R reset; "d<ms>" delay.
static std::string trace(const DisplayConnectionMock& m, size_t from = 0) {
    std::string s;
    const std::vector<Event>& ev = m.events();
    for (size_t i = from; i < ev.size(); i++) {
        if (!s.empty()) s += ' ';
        const Event& e = ev[i];
        switch (e.kind) {
            case Event::kReset:   s += "R"; break;
            case Event::kCommand:
                s += hexbyte(e.cmd);
                if (e.cmd == 0x5C) { s += "[" + std::to_string(e.bytes.size()) + "]"; break; }
                if (!e.bytes.empty()) {
                    s += "(";
                    for (size_t k = 0; k < e.bytes.size(); k++) { if (k) s += ' '; s += hexbyte(e.bytes[k]); }
                    s += ")";
                }
                break;
            case Event::kData:    s += "D" + std::to_string(e.bytes.size()); break;
            case Event::kDelay:   s += "d" + std::to_string(e.timeoutMs); break;
            default:              s += "?"; break;
        }
    }
    return s;
}

static size_t ramBytes(const DisplayConnectionMock& m, size_t from = 0) {
    size_t n = 0;
    for (size_t i = from; i < m.events().size(); i++) {
        const Event& e = m.events()[i];
        if (e.kind == Event::kData || (e.kind == Event::kCommand && e.cmd == 0x5C)) n += e.bytes.size();
    }
    return n;
}

int main() {
    static uint8_t fb[128 * 128 * 2];

    // ---- initialisation ---------------------------------------------------------------------------
    {
        DisplayConnectionMock m;
        Mini chip(m, fb, sizeof(fb));
        check_true(chip.valid(), "init_valid");
        std::string t = trace(m);
        const std::string head = "R d100 FD(12) FD(B1) AE CA(7F) A1(00) A2(00) A0(44) B9 C1(8A 51 8A) C7(0F) A6 15(00 7F) 75(00 7F) 5C[256] D256";
        check_true(t.compare(0, head.size(), head) == 0, "init_sequence_head");
        check_true(t.size() > 20 && t.substr(t.size() - 7) == "AF d200",
                   "init_ends_with_display_on_and_wait");
        check_true(ramBytes(m) == 32768, "init_clears_32768_bytes");
        check_true(fb[0] == 0 && fb[32767] == 0, "init_clears_framebuffer");
        check_true(chip.width() == 128 && chip.height() == 128, "geometry");
    }
    {
        DisplayConnectionMock m;
        Mini chip(m, fb, sizeof(fb), 128, 96, 0x74);
        std::string t = trace(m);
        check_true(chip.valid() && t.find("CA(5F)") != std::string::npos && t.find("A0(74)") != std::string::npos,
                   "init_height_and_remap_options");
    }
    // ---- invalid configurations -------------------------------------------------------------------
    {
        DisplayConnectionMock m;
        Mini nobuf(m, nullptr, 0);
        check_true(!nobuf.valid(), "null_buffer_invalid");
        size_t before = m.events().size();
        nobuf.show();
        check_true(m.events().size() == before, "invalid_show_is_noop");
        DisplayConnectionMock m2;
        Mini small(m2, fb, 1000);
        check_true(!small.valid() && m2.events().empty(), "undersized_buffer_invalid");
        DisplayConnectionMock m3;
        Mini narrow(m3, fb, sizeof(fb), 0, 128);
        Mini wide(m3, fb, sizeof(fb), 129, 128);
        Mini shortp(m3, fb, sizeof(fb), 128, 15);
        Mini tall(m3, fb, sizeof(fb), 128, 129);
        check_true(!narrow.valid() && !wide.valid() && !shortp.valid() && !tall.valid() && m3.events().empty(),
                   "invalid_sizes_rejected");
    }
    // ---- framebuffer ------------------------------------------------------------------------------
    {
        DisplayConnectionMock m;
        Full chip(m, fb, sizeof(fb));
        chip.set_pixel(0, 0, Full::RED);
        check_true(fb[0] == 0xF8 && fb[1] == 0x00, "pixel_rgb565_high_byte_first");
        chip.set_pixel(127, 127, Full::BLUE);
        check_true(fb[32766] == 0x00 && fb[32767] == 0x1F, "pixel_last_position");
        chip.set_pixel(1, 2, 0x1234);
        check_true(fb[(2 * 128 + 1) * 2] == 0x12 && chip.get_pixel(1, 2) == 0x1234, "pixel_index_and_readback");
        uint8_t b0 = fb[0];
        chip.set_pixel(-1, 0); chip.set_pixel(0, -1); chip.set_pixel(128, 0); chip.set_pixel(0, 128);
        check_true(fb[0] == b0 && chip.get_pixel(200, 200) == 0, "out_of_range_ignored");
        chip.clear(Full::GREEN);
        check_true(chip.get_pixel(0, 0) == Full::GREEN && chip.get_pixel(127, 127) == Full::GREEN, "clear_fills");
        chip.fill(Full::WHITE);
        check_true(chip.get_pixel(50, 30) == Full::WHITE, "fill");
        check_true(Full::rgb(255, 0, 0) == 0xF800 && Full::rgb(0, 255, 0) == 0x07E0
                   && Full::rgb(0, 0, 255) == 0x001F && Full::rgb(255, 255, 255) == 0xFFFF, "rgb_packing");
        chip.clear();
        chip.draw_line(0, 0, 4, 4, Full::WHITE);
        check_true(chip.get_pixel(0, 0) == Full::WHITE && chip.get_pixel(2, 2) == Full::WHITE
                   && chip.get_pixel(4, 4) == Full::WHITE && chip.get_pixel(4, 0) == 0, "line_diagonal");
        chip.clear();
        chip.draw_rect(2, 2, 4, 3, Full::WHITE);
        check_true(chip.get_pixel(2, 2) == Full::WHITE && chip.get_pixel(5, 4) == Full::WHITE
                   && chip.get_pixel(3, 3) == 0 && chip.get_pixel(6, 2) == 0, "rect_outline");
        chip.draw_rect(10, 10, 3, 3, Full::RED, true);
        check_true(chip.get_pixel(11, 11) == Full::RED && chip.get_pixel(13, 13) == 0, "rect_filled");
        const uint8_t bmp[8] = {0, 1, 0, 2, 0, 3, 0, 4};
        chip.blit(20, 20, bmp, 2, 2);
        check_true(chip.get_pixel(20, 20) == 1 && chip.get_pixel(21, 20) == 2
                   && chip.get_pixel(20, 21) == 3 && chip.get_pixel(21, 21) == 4, "blit");
    }
    // ---- show / show_region -----------------------------------------------------------------------
    {
        DisplayConnectionMock m;
        Full chip(m, fb, sizeof(fb));
        chip.clear(Full::RED);
        size_t from = m.events().size();
        chip.show();
        check_true(trace(m, from) == "15(00 7F) 75(00 7F) 5C[32768]", "show_window_then_one_write_ram");
        check_true(m.events()[from + 2].bytes[0] == 0xF8, "show_first_data_byte");
        chip.set_pixel(10, 20, 0x1234);
        chip.set_pixel(13, 21, 0x5678);
        from = m.events().size();
        chip.show_region(10, 20, 4, 2);
        check_true(trace(m, from) == "15(0A 0D) 75(14 15) 5C[8] D8" && ramBytes(m, from) == 16, "show_region_window_and_rows");
        check_true(m.events()[from + 2].bytes[0] == 0x12 && m.events()[from + 2].bytes[1] == 0x34, "show_region_first_pixel");
        from = m.events().size();
        chip.show_region(120, 120, 20, 20);
        check_true(trace(m, from).compare(0, 21, "15(78 7F) 75(78 7F) 5") == 0 && ramBytes(m, from) == 128, "show_region_clipped");
        from = m.events().size();
        chip.show_region(200, 0, 5, 5);
        check_true(m.events().size() == from, "show_region_off_panel_noop");
    }
    {
        DisplayConnectionMock m;
        Full chip(m, fb, sizeof(fb), 128, 96);
        size_t from = m.events().size();
        chip.show();
        check_true(trace(m, from) == "15(00 7F) 75(00 5F) 5C[24576]", "show_128x96");
    }
    // ---- settings ---------------------------------------------------------------------------------
    {
        DisplayConnectionMock m;
        Full chip(m, fb, sizeof(fb));
        size_t f;
#define RUN(label, expr, expect) f = m.events().size(); expr; check_true(trace(m, f) == expect, label)
        RUN("contrast", chip.set_contrast(1, 2, 3), "C1(01 02 03)");
        RUN("master_contrast_16", chip.set_master_contrast(16), "C7(0F)");
        RUN("master_contrast_clamped_low", chip.set_master_contrast(0), "C7(00)");
        RUN("mode_off", chip.set_display_mode(Full::MODE_OFF), "A4");
        RUN("mode_on", chip.set_display_mode(Full::MODE_ON), "A5");
        RUN("mode_normal", chip.set_display_mode(Full::MODE_NORMAL), "A6");
        RUN("mode_inverse", chip.set_display_mode(Full::MODE_INVERSE), "A7");
        RUN("remap_raw", chip.set_remap(0x74), "A0(74)");
        RUN("flip_none_keeps_other_bits", chip.set_flip(false, false), "A0(64)");
        RUN("flip_both", chip.set_flip(true, true), "A0(76)");
        RUN("color_order_false", chip.set_color_order(false), "A0(72)");
        RUN("color_order_true", chip.set_color_order(true), "A0(76)");
        RUN("start_line_masked", chip.set_start_line(0xFF), "A1(7F)");
        RUN("display_offset", chip.set_display_offset(32), "A2(20)");
        RUN("multiplex", chip.set_multiplex(96), "CA(5F)");
        RUN("multiplex_clamped", chip.set_multiplex(4), "CA(0F)");
        RUN("clock", chip.set_clock(1, 13), "B3(D1)");
        RUN("phase_length", chip.set_phase_length(2, 8), "B1(82)");
        RUN("second_precharge", chip.set_second_precharge(8), "B6(08)");
        RUN("precharge_voltage_masked", chip.set_precharge_voltage(0xFF), "BB(1F)");
        RUN("vcomh", chip.set_vcomh(5), "BE(05)");
        RUN("gray_linear", chip.set_gray_linear(), "B9");
        uint8_t table[63];
        for (int i = 0; i < 63; i++) table[i] = static_cast<uint8_t>(2 * i);
        f = m.events().size();
        bool ok = chip.set_gray_table(table);
        check_true(ok && trace(m, f).compare(0, 7, "B8(00 0") == 0 && m.events().back().bytes.size() == 63, "gray_table_63_values");
        uint8_t bad[63];
        for (int i = 0; i < 63; i++) bad[i] = table[i];
        bad[5] = bad[4] + 1;
        f = m.events().size();
        check_true(!chip.set_gray_table(bad) && m.events().size() == f, "gray_table_non_increasing_rejected");
        bad[5] = table[5];
        bad[62] = 200;
        check_true(!chip.set_gray_table(bad) && m.events().size() == f, "gray_table_too_large_rejected");
        RUN("vsl_internal", chip.set_vsl(true), "B4(A2 B5 55)");
        RUN("vsl_external", chip.set_vsl(false), "B4(A0 B5 55)");
        RUN("vdd_regulator_external", chip.set_vdd_regulator(false), "AB(00)");
        RUN("gpio", chip.set_gpio(2, 3), "B5(0E)");
        RUN("command_lock", chip.set_command_lock(true), "FD(16)");
        RUN("command_unlock", chip.set_command_lock(false), "FD(12)");
        RUN("scroll_right", chip.scroll_horizontal(true, 1, 0, 128, 1), "96(01 00 80 00 01)");
        RUN("scroll_left", chip.scroll_horizontal(false, 2, 8, 16, 3), "96(82 08 10 00 03)");
        RUN("scroll_start", chip.scroll_start(), "9F");
        f = m.events().size();
        chip.scroll_stop();
        check_true(trace(m, f) == "9E 15(00 7F) 75(00 7F) 5C[32768]", "scroll_stop_rewrites_ram");
        RUN("display_off_on", (chip.display_off(), chip.display_on()), "AE AF");
        RUN("sleep_shallow", chip.sleep(), "AE");
        RUN("wake_shallow", chip.wake(), "AF d200");
        RUN("sleep_deep", chip.sleep(true), "AE AB(00)");
        RUN("wake_deep", chip.wake(), "AB(01) d1 AF d200");
        const uint8_t p[2] = {0x12, 0x34};
        RUN("raw_command_params", chip.send_command(0xAA, p, 2), "AA(12 34)");
#undef RUN
    }

    printf("%d passed, %d failed\n", passed, failed);
    return failed ? 1 : 0;
}
