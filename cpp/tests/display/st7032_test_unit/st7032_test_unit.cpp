// Unit test for the ST7032 driver against CharLcdConnectionMock — no hardware.
#include <stdio.h>
#include <stdint.h>
#include <string>
#include <vector>
#include "CharLcdConnectionMock.h"
#include "ST7032.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char* label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else      { printf("FAIL %s\n", label); failed++; }
}

typedef CharLcdConnectionMock Mock;

// Trace: R reset, I<hh> instruction, D<hh> data byte, d<ms> millisecond delay, u<us> microsecond delay.
static std::string trace(const Mock& m, size_t from = 0) {
    static const char* hex = "0123456789ABCDEF";
    std::string s;
    for (size_t i = from; i < m.events.size(); i++) {
        if (!s.empty()) s += ' ';
        const Mock::Event& e = m.events[i];
        switch (e.kind) {
            case Mock::RESET_IF:    s += "R"; break;
            case Mock::INSTRUCTION: s += "I"; s += hex[(e.value >> 4) & 15]; s += hex[e.value & 15]; break;
            case Mock::DATA:        s += "D"; s += hex[(e.value >> 4) & 15]; s += hex[e.value & 15]; break;
            case Mock::DELAY_MS:    s += "d" + std::to_string(e.value); break;
            case Mock::DELAY_US:    s += "u" + std::to_string(e.value); break;
            default:                s += "?"; break;
        }
    }
    return s;
}

#define TAIL " d200 I38 u30 I0C u30 I01 d2 I06 u30"

int main() {
    // ---- Minimal: 2 x 16, 3.3 V -------------------------------------------------------------
    {
        Mock m(8, false);
        ST7032Minimal lcd(m);
        check_true(lcd.valid(), "init_valid");
        check_true(trace(m) == "R I39 u30 I14 u30 I78 u30 I56 u30 I6C u30" TAIL, "init_sequence_3v3");
        check_true(lcd.columns() == 16 && lcd.rows() == 2 &&
                   ST7032Minimal::COLUMNS == 16 && ST7032Minimal::ROWS == 2, "geometry_16x2");
        size_t n = m.events.size(); lcd.clear();
        check_true(trace(m, n) == "I01 d2", "clear_waits_2ms");
        n = m.events.size(); lcd.home();
        check_true(trace(m, n) == "I02 d2", "home_waits_2ms");
        n = m.events.size(); lcd.set_cursor(3, 1);
        check_true(trace(m, n) == "IC3 u30", "set_cursor_row1_col3");
        n = m.events.size(); lcd.set_cursor(0, 0);
        check_true(trace(m, n) == "I80 u30", "set_cursor_origin");
        n = m.events.size(); lcd.set_cursor(16, 0); lcd.set_cursor(0, 2); lcd.set_cursor(-1, 0);
        check_true(m.events.size() == n, "set_cursor_out_of_range_ignored");
        n = m.events.size(); lcd.write("Hi");
        check_true(trace(m, n) == "D48 u30 D69 u30", "write_one_byte_per_character");
        n = m.events.size(); lcd.write("a\xC3\xA4z~");
        check_true(trace(m, n) == "D61 u30 D3F u30 D3F u30 D7A u30 D3F u30", "write_non_ascii_becomes_question_mark");
        n = m.events.size(); lcd.write_char(0x05);
        check_true(trace(m, n) == "D05 u30", "write_char_raw");
        n = m.events.size(); lcd.print_at(2, 1, "x");
        check_true(trace(m, n) == "IC2 u30 D78 u30", "print_at");
    }

    // ---- Full: presets -----------------------------------------------------------------------
    {
        Mock a(8, false);
        ST7032Full f(a, 2, 16, ST7032Full::SUPPLY_5V);
        check_true(trace(a) == "R I39 u30 I14 u30 I79 u30 I50 u30 I6C u30" TAIL, "preset_2_lines_5v");
        Mock b(8, false);
        ST7032Full g(b, 1, 8);
        check_true(trace(b) == "R I31 u30 I14 u30 I78 u30 I56 u30 I6C u30 d200 I30 u30 I0C u30 I01 d2 I06 u30" &&
                   g.columns() == 8 && g.rows() == 1, "preset_1_line_3v3");
        Mock c(8, false);
        ST7032Full h(c, 1, 16, ST7032Full::SUPPLY_5V);
        check_true(trace(c) == "R I31 u30 I14 u30 I79 u30 I50 u30 I6C u30 d200 I30 u30 I0C u30 I01 d2 I06 u30",
                   "preset_1_line_5v");
        Mock d(8, false);
        ST7032Full i(d, 2, 16, ST7032Full::SUPPLY_3V3, 0x2A);
        check_true(trace(d) == "R I39 u30 I14 u30 I7A u30 I56 u30 I6C u30" TAIL, "contrast_override_0x2a");
        Mock e1(8, false), e2(8, false), e3(8, false);
        ST7032Full bad1(e1, 3), bad2(e2, 2, 20), bad3(e3, 2, 16, static_cast<ST7032Full::Supply>(7));
        bad1.write("x"); bad1.clear();
        check_true(!bad1.valid() && !bad2.valid() && !bad3.valid() && e1.events.empty() && e2.events.empty(),
                   "invalid_arguments_are_noop");
    }

    // ---- Full: control instructions ----------------------------------------------------------
    {
        Mock m(8, false);
        ST7032Full lcd(m);
        size_t n = m.events.size(); lcd.display(false);
        check_true(trace(m, n) == "I08 u30", "display_off");
        n = m.events.size(); lcd.display(true);
        check_true(trace(m, n) == "I0C u30", "display_on");
        n = m.events.size(); lcd.cursor(true, true);
        check_true(trace(m, n) == "I0E u30 I0F u30", "cursor_and_blink");
        n = m.events.size(); lcd.cursor(false, false);
        check_true(trace(m, n) == "I0D u30 I0C u30", "cursor_off");
        n = m.events.size(); lcd.set_entry_mode(false, true);
        check_true(trace(m, n) == "I05 u30", "entry_mode_decrement_shift");
        n = m.events.size(); lcd.set_entry_mode(true, false);
        check_true(trace(m, n) == "I06 u30", "entry_mode_increment");
        n = m.events.size(); lcd.shift_cursor(true); lcd.shift_cursor(false);
        check_true(trace(m, n) == "I14 u30 I10 u30", "shift_cursor");
        n = m.events.size(); lcd.shift_display(true); lcd.shift_display(false);
        check_true(trace(m, n) == "I1C u30 I18 u30", "shift_display");
        n = m.events.size(); lcd.return_home();
        check_true(trace(m, n) == "I02 d2", "return_home");
        n = m.events.size(); lcd.set_ddram_address(0x45);
        check_true(trace(m, n) == "IC5 u30", "set_ddram_address");
        n = m.events.size(); lcd.send_command(0x1F); lcd.send_command(0x02); lcd.send_data(0x41);
        check_true(trace(m, n) == "I1F u30 I02 d2 D41 u30", "raw_command_and_data");
    }

    // ---- Full: extension table ---------------------------------------------------------------
    {
        Mock m(8, false);
        ST7032Full lcd(m);
        size_t n = m.events.size(); lcd.set_contrast(0x2D);
        check_true(trace(m, n) == "I39 u30 I56 u30 I7D u30 I38 u30", "set_contrast_0x2d");
        n = m.events.size(); lcd.set_booster(false);
        check_true(trace(m, n) == "I39 u30 I52 u30 I38 u30", "booster_off_keeps_contrast_high_bits");
        n = m.events.size(); lcd.set_booster(true);
        check_true(trace(m, n) == "I39 u30 I56 u30 I38 u30", "booster_on");
        n = m.events.size(); lcd.set_follower(true, 3);
        check_true(trace(m, n) == "I39 u30 I6B u30 I38 u30", "follower_on_ratio_3");
        n = m.events.size(); lcd.set_follower(false, 7);
        check_true(trace(m, n) == "I39 u30 I67 u30 I38 u30", "follower_off_ratio_7");
        n = m.events.size(); lcd.set_bias(true);
        check_true(trace(m, n) == "I39 u30 I1C u30 I38 u30", "bias_quarter_keeps_f");
        n = m.events.size(); lcd.set_osc_frequency(7);
        check_true(trace(m, n) == "I39 u30 I1F u30 I38 u30", "osc_frequency_keeps_bs");
        n = m.events.size(); lcd.set_bias(false);
        check_true(trace(m, n) == "I39 u30 I17 u30 I38 u30", "bias_fifth_keeps_f");
        n = m.events.size(); lcd.icon(true);
        check_true(trace(m, n) == "I39 u30 I5E u30 I38 u30", "icon_on");
        n = m.events.size(); lcd.write_icon(3, 0x15);
        check_true(trace(m, n) == "I39 u30 I43 u30 D15 u30 I38 u30 I80 u30", "write_icon_restores_ddram");
    }

    // ---- Full: custom characters and double height -------------------------------------------
    {
        Mock m(8, false);
        ST7032Full lcd(m);
        lcd.set_cursor(5, 1);
        size_t n = m.events.size();
        const uint8_t glyph[8] = {0x1F, 0x00, 0xFF, 0x01, 0x02, 0x04, 0x08, 0x10};
        lcd.create_char(2, glyph);
        check_true(trace(m, n) == "I50 u30 D1F u30 D00 u30 D1F u30 D01 u30 D02 u30 D04 u30 D08 u30 D10 u30 IC5 u30",
                   "create_char_masks_rows_and_restores_address");
        n = m.events.size(); lcd.create_char(9, glyph);
        check_true(trace(m, n).rfind("I48 u30", 0) == 0, "create_char_index_masked_to_0_7");
        n = m.events.size(); lcd.set_double_height(true);
        check_true(trace(m, n) == "I34 u30 I80 u30", "double_height_on_uses_one_line_mode");
        n = m.events.size(); lcd.set_cursor(0, 1);
        check_true(m.events.size() == n, "double_height_row1_not_addressable");
        n = m.events.size(); lcd.set_contrast(0x28);
        check_true(trace(m, n).rfind("I35 u30", 0) == 0, "double_height_kept_in_table_switch");
        n = m.events.size(); lcd.set_double_height(false);
        check_true(trace(m, n) == "I38 u30 I80 u30", "double_height_off_restores_two_lines");
        Mock m1(8, false);
        ST7032Full one(m1, 1);
        n = m1.events.size(); one.set_double_height(true);
        check_true(trace(m1, n) == "I34 u30 I80 u30", "double_height_1_line");
        n = m1.events.size(); one.set_double_height(false);
        check_true(trace(m1, n) == "I30 u30 I80 u30", "double_height_off_1_line");
    }

    printf("%d passed, %d failed\n", passed, failed);
    return failed ? 1 : 0;
}
