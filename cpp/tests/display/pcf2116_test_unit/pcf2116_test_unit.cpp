#include <stdio.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "PCF2116.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

typedef std::vector<uint8_t> Bytes;

static Bytes b(std::initializer_list<uint8_t> v) { return Bytes(v); }

int main() {
    // Minimal init: function set 2 x 24, display on, clear, entry mode increment.
    I2CConnectionMock c;
    PCF2116Minimal lcd(c);
    const auto& w = c.writes();
    check_true(w.size() == 4 && w[0] == b({0x00, 0x28}) && w[1] == b({0x00, 0x0C}) &&
               w[2] == b({0x00, 0x01}) && w[3] == b({0x00, 0x06}), "init_sequence");
    check_true(PCF2116Minimal::COLUMNS == 24 && PCF2116Minimal::ROWS == 2, "constants");

    lcd.clear();
    check_true(w.back() == b({0x00, 0x01}), "clear");
    lcd.home();
    check_true(w.back() == b({0x00, 0x02}), "home");

    lcd.set_cursor(5, 0);
    check_true(w.back() == b({0x00, 0x85}), "set_cursor_row0");
    lcd.set_cursor(5, 1);
    check_true(w.back() == b({0x00, 0xC5}), "set_cursor_row1");
    size_t n = w.size();
    lcd.set_cursor(24, 0);
    lcd.set_cursor(0, 2);
    lcd.set_cursor(-1, 0);
    check_true(w.size() == n, "set_cursor_out_of_range");

    lcd.write("Hi");
    check_true(w.back() == b({0x40, 0x48, 0x69}), "write");
    lcd.write("a\xC3\xA9~\x7F");
    check_true(w.back() == b({0x40, 0x61, 0x3F, 0x3F, 0x7E, 0x3F}), "write_replaces_non_ascii");
    n = w.size();
    lcd.write("");
    check_true(w.size() == n, "write_empty");
    lcd.write_char(0xFF);
    check_true(w.back() == b({0x40, 0xFF}), "write_char");
    lcd.print_at(2, 1, "X");
    check_true(w[w.size() - 2] == b({0x00, 0xC2}) && w.back() == b({0x40, 0x58}), "print_at");

    // Full: init and layouts.
    I2CConnectionMock cf;
    PCF2116Full full(cf);
    const auto& f = cf.writes();
    check_true(f[0] == b({0x00, 0x28}) && full.lines() == 2 && full.columns() == 24, "full_default_init");
    const uint8_t layouts[4] = {PCF2116Full::LAYOUT_1X24, PCF2116Full::LAYOUT_2X12,
                                PCF2116Full::LAYOUT_2X24, PCF2116Full::LAYOUT_4X12};
    const uint8_t funcs[4] = {0x20, 0x20, 0x28, 0x2C};
    const uint8_t lines[4] = {1, 2, 2, 4};
    const uint8_t cols[4] = {24, 12, 24, 12};
    for (int i = 0; i < 4; i++) {
        bool ok = full.configure(layouts[i]) && f.back() == b({0x00, funcs[i]}) &&
                  full.lines() == lines[i] && full.columns() == cols[i];
        check_true(ok, "configure");
    }
    full.configure(PCF2116Full::LAYOUT_2X24, true);
    check_true(f.back() == b({0x00, 0x2A}), "configure_generator");
    n = f.size();
    check_true(!full.configure(7) && f.size() == n, "configure_invalid");
    I2CConnectionMock c4;
    PCF2116Full f4(c4, PCF2116Full::LAYOUT_4X12, true);
    check_true(c4.writes()[0] == b({0x00, 0x2E}), "init_with_layout");

    full.configure(PCF2116Full::LAYOUT_4X12);
    const uint8_t bases[4] = {0x00, 0x20, 0x40, 0x60};
    for (int row = 0; row < 4; row++) {
        full.set_cursor(3, row);
        check_true(f.back() == b({0x00, (uint8_t)(0x80 | (bases[row] + 3))}), "four_line_row");
    }
    n = f.size();
    full.set_cursor(12, 0);
    full.set_cursor(0, 4);
    check_true(f.size() == n, "four_line_out_of_range");
    full.configure(PCF2116Full::LAYOUT_1X24);
    full.set_cursor(23, 0);
    check_true(f.back() == b({0x00, 0x80 | 23}), "one_line_cursor");
    full.configure(PCF2116Full::LAYOUT_2X24);

    // Display control keeps state across calls.
    full.display(false);
    check_true(f.back() == b({0x00, 0x08}), "display_off");
    full.display(true);
    check_true(f.back() == b({0x00, 0x0C}), "display_on");
    full.cursor(true, true);
    check_true(f.back() == b({0x00, 0x0F}), "cursor_blink");
    full.cursor(true, false);
    check_true(f.back() == b({0x00, 0x0E}), "cursor_only");
    full.display(false);
    check_true(f.back() == b({0x00, 0x0A}), "display_off_keeps_cursor");
    full.cursor(false);
    full.display(true);
    check_true(f.back() == b({0x00, 0x0C}), "cursor_off");

    full.set_entry_mode(true, false);
    check_true(f.back() == b({0x00, 0x06}), "entry_inc");
    full.set_entry_mode(false, true);
    check_true(f.back() == b({0x00, 0x05}), "entry_dec_shift");
    full.shift_display(true);
    check_true(f.back() == b({0x00, 0x1C}), "shift_display_right");
    full.shift_display(false);
    check_true(f.back() == b({0x00, 0x18}), "shift_display_left");
    full.shift_cursor(true);
    check_true(f.back() == b({0x00, 0x14}), "shift_cursor_right");
    full.shift_cursor(false);
    check_true(f.back() == b({0x00, 0x10}), "shift_cursor_left");

    // create_char
    const uint8_t heart[8] = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
    check_true(full.create_char(2, heart), "create_char_ok");
    Bytes data = b({0x40, 0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00});
    check_true(f[f.size() - 3] == b({0x00, 0x40 | 16}), "create_char_set_address");
    check_true(f[f.size() - 2] == data, "create_char_data");
    check_true(f.back() == b({0x00, 0x80}), "create_char_restore_ddram");
    const uint8_t solid[8] = {0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF};
    full.create_char(9, solid);
    check_true(f[f.size() - 3] == b({0x00, 0x40}), "create_char_high_from_zero");
    const Bytes& d = f[f.size() - 2];
    bool ok = d.size() == 1 + 80 && d[0] == 0x40;
    for (int i = 0; ok && i < 8; i++) ok = d[1 + 16 + i] == heart[i] && d[d.size() - 8 + i] == 0x1F;
    check_true(ok, "create_char_high_data");
    n = f.size();
    check_true(!full.create_char(16, heart) && f.size() == n, "create_char_bad_index");

    const uint8_t raw[3] = {1, 2, 3};
    full.write_chars(raw, 3);
    check_true(f.back() == b({0x40, 1, 2, 3}), "write_chars");

    // reset_by_instruction
    I2CConnectionMock c5;
    PCF2116Full f5(c5);
    c5.clearWrites();
    f5.reset_by_instruction();
    const auto& r = c5.writes();
    check_true(r.size() == 7 && r[0] == b({0x00, 0x30}) && r[1] == b({0x00, 0x30}) &&
               r[2] == b({0x00, 0x30}) && r[3] == b({0x00, 0x28}) && r[4] == b({0x00, 0x0C}) &&
               r[5] == b({0x00, 0x01}) && r[6] == b({0x00, 0x06}), "reset_by_instruction");

    // read_busy
    cf.queueRead({0x85});
    bool busy = false;
    uint8_t addr = 0;
    check_true(full.read_busy(busy, addr) && busy && addr == 5 && f.back() == b({0x20}), "read_busy");
    cf.queueRead({0x13});
    check_true(full.read_busy(busy, addr) && !busy && addr == 0x13, "read_idle");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
