#include <stdio.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "PCF2119.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

typedef std::vector<uint8_t> Bytes;
typedef std::vector<Bytes> Log;

static Bytes b(std::initializer_list<uint8_t> v) { return Bytes(v); }

// Instruction transactions [0x00, x] for each x.
static Log ins(std::initializer_list<uint8_t> v) {
    Log l;
    for (uint8_t x : v) l.push_back(Bytes{0x00, x});
    return l;
}

static Log cat(Log a, const Log& c) {
    a.insert(a.end(), c.begin(), c.end());
    return a;
}

// H = 1, extended instruction(s), H = 0 for the default 2-line layout.
static Log ext(std::initializer_list<uint8_t> v) {
    Log l = ins({0x35});
    for (uint8_t x : v) l.push_back(Bytes{0x00, x});
    l.push_back(Bytes{0x00, 0x34});
    return l;
}

static Bytes data(uint8_t first, size_t zeros) {
    Bytes d(1 + zeros, 0);
    d[0] = first;
    return d;
}

int main() {
    // Minimal init: initialisation by instruction, CGRAM zeroing, clear, entry, display on.
    I2CConnectionMock c;
    PCF2119Minimal lcd(c);
    const auto& w = c.writes();
    Log expected = ins({0x30, 0x30, 0x30, 0x35, 0x02, 0x04, 0x08, 0x10, 0x42, 0x80, 0xC0, 0x34, 0x08, 0x80, 0x40});
    expected.push_back(data(0x40, 96));   // CGRAM zeroing: 128 bytes in chunks of 96
    expected.push_back(data(0x40, 32));
    expected = cat(expected, ins({0x01, 0x06, 0x0C}));
    check_true(w == expected, "init_sequence");
    check_true(PCF2119Minimal::ROWS == 2 && lcd.columns() == 16 && lcd.rows() == 2, "constants");

    // vlcd: 5.0 V -> code 40, 2.2 V -> 5, 6.5 V -> 58.
    { I2CConnectionMock c2; PCF2119Minimal l(c2, 2119, 'A', 5.0f);
      check_true(c2.writes()[9] == b({0x00, 0x80 | 40}), "init_vlcd"); }
    { I2CConnectionMock c2; PCF2119Minimal l(c2, 2119, 'A', 2.2f);
      check_true(c2.writes()[9] == b({0x00, 0x85}), "vlcd_min"); }
    { I2CConnectionMock c2; PCF2119Minimal l(c2, 2119, 'A', 6.5f);
      check_true(c2.writes()[9] == b({0x00, 0xBA}), "vlcd_max"); }
    { I2CConnectionMock c2; PCF2119Minimal l(c2, 2119, 'A', 9.0f);
      check_true(c2.writes()[9] == b({0x00, 0xBA}), "vlcd_clamped"); }

    lcd.clear();
    check_true(w.back() == b({0x00, 0x01}), "clear");
    lcd.home();
    check_true(w.back() == b({0x00, 0x02}), "home");

    lcd.set_cursor(5, 0);
    check_true(w.back() == b({0x00, 0x85}), "set_cursor_row0");
    lcd.set_cursor(5, 1);
    check_true(w.back() == b({0x00, 0xC5}), "set_cursor_row1");
    size_t n = w.size();
    lcd.set_cursor(16, 0);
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

    // PCF2113: 12 columns; set E offsets ASCII by 0x80.
    { I2CConnectionMock c3; PCF2119Minimal l(c3, 2113, 'E');
      check_true(l.columns() == 12, "pcf2113_columns");
      l.write("A~ ");
      check_true(c3.writes().back() == b({0x40, 0xC1, 0xFE, 0xA0}), "charset_e_offset"); }
    { I2CConnectionMock c3; PCF2119Minimal l(c3, 2113, 'R');   // R is not a PCF2113 set -> A
      l.write("A");
      check_true(c3.writes().back() == b({0x40, 0x41}), "bad_charset_falls_back"); }

    // Set R: init and clear use the blank 0xA0, never Clear display.
    { I2CConnectionMock c4; PCF2119Minimal l(c4, 2119, 'R');
      bool noclear = true, fill = false;
      Bytes blanks(81, 0xA0); blanks[0] = 0x40;
      for (const auto& x : c4.writes()) { if (x == b({0x00, 0x01})) noclear = false; if (x == blanks) fill = true; }
      check_true(noclear && fill, "charset_r_init");
      c4.clearWrites();
      l.clear();
      check_true(c4.writes() == cat(cat(ins({0x06, 0x80}), Log{blanks}), ins({0x02, 0x06})), "charset_r_clear"); }

    // Full: layouts.
    I2CConnectionMock cf;
    PCF2119Full full(cf);
    const auto& f = cf.writes();
    check_true(f[3] == b({0x00, 0x35}) && full.rows() == 2 && full.columns() == 16, "full_default_init");
    const uint8_t layouts[3] = {PCF2119Full::LAYOUT_1_LINE, PCF2119Full::LAYOUT_1_LINE_MUX9,
                                PCF2119Full::LAYOUT_2_LINES};
    const uint8_t funcs[3] = {0x30, 0x36, 0x34};
    const uint8_t rows[3] = {1, 1, 2};
    const uint8_t cols[3] = {32, 16, 16};
    for (int i = 0; i < 3; i++) {
        bool ok = full.configure(layouts[i]) && f.back() == b({0x00, funcs[i]}) &&
                  full.rows() == rows[i] && full.columns() == cols[i];
        check_true(ok, "configure");
    }
    n = f.size();
    check_true(!full.configure(7) && f.size() == n, "configure_invalid");
    full.configure(PCF2119Full::LAYOUT_1_LINE);
    full.set_cursor(31, 0);
    check_true(f.back() == b({0x00, 0x80 | 31}), "one_line_cursor");
    full.configure(PCF2119Full::LAYOUT_2_LINES);

    // Display control keeps state across calls.
    full.display(false);
    check_true(f.back() == b({0x00, 0x08}), "display_off");
    full.display(true);
    check_true(f.back() == b({0x00, 0x0C}), "display_on");
    full.cursor(true, true);
    check_true(f.back() == b({0x00, 0x0F}), "cursor_blink");
    full.cursor(false);
    full.display(true);
    check_true(f.back() == b({0x00, 0x0C}), "cursor_off");
    full.set_entry_mode(true, false);
    check_true(f.back() == b({0x00, 0x06}), "entry_inc");
    full.set_entry_mode(false, true);
    check_true(f.back() == b({0x00, 0x05}), "entry_dec_shift");
    full.set_entry_mode(true);
    full.shift_display(true);
    check_true(f.back() == b({0x00, 0x1C}), "shift_display_right");
    full.shift_display(false);
    check_true(f.back() == b({0x00, 0x18}), "shift_display_left");
    full.shift_cursor(true);
    check_true(f.back() == b({0x00, 0x14}), "shift_cursor_right");
    full.shift_cursor(false);
    check_true(f.back() == b({0x00, 0x10}), "shift_cursor_left");

    // Extended table operations: H = 1, instruction, H = 0.
    cf.clearWrites();
    check_true(full.set_vlcd(5.0f) && f == ext({0x80 | 40}), "set_vlcd");
    cf.clearWrites();
    full.set_vlcd(0);
    check_true(f == ext({0x80}), "set_vlcd_off");
    cf.clearWrites();
    full.set_icon_vlcd(4.0f);
    check_true(f == ext({0xC0 | 27}), "set_icon_vlcd");
    cf.clearWrites();
    check_true(!full.set_vlcd(7.0f) && f.empty(), "set_vlcd_range");
    full.set_voltage_multiplier(3);
    check_true(f == ext({0x41}), "set_voltage_multiplier");
    check_true(!full.set_voltage_multiplier(5), "set_voltage_multiplier_bad");
    const uint8_t tcs[4] = {0, 2, 1, 3};
    for (uint8_t level = 0; level < 4; level++) {
        cf.clearWrites();
        full.set_temperature_coefficient(level);
        check_true(f == ext({(uint8_t)(0x10 | tcs[level])}), "temperature");
    }
    check_true(!full.set_temperature_coefficient(4), "temperature_bad");
    cf.clearWrites();
    full.set_orientation(true, true);
    check_true(f == ext({0x07}), "set_orientation");
    full.set_orientation(false, false);
    cf.clearWrites();
    full.set_screen(true);
    check_true(f == ext({0x03}), "set_screen");
    full.set_screen(false);

    // create_char: CGRAM address through DDRAM bit 6 / CGRAM address, DDRAM address restored.
    const uint8_t heart[8] = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
    full.set_cursor(3, 1);
    cf.clearWrites();
    check_true(full.create_char(2, heart), "create_char_ok");
    check_true(f == cat(cat(ins({0x80, 0x40 | 16}), Log{Bytes{0x40, 0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00}}),
                        ins({0xC3})), "create_char");
    const uint8_t full8[8] = {0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF};
    cf.clearWrites();
    full.create_char(9, full8);
    check_true(f[0] == b({0x00, 0xC0}), "create_char_high");
    check_true(f[1] == b({0x00, 0x48}) && f[2] == b({0x40, 0x1F, 0x1F, 0x1F, 0x1F, 0x1F, 0x1F, 0x1F, 0x1F}) &&
               f[3] == b({0x00, 0xC3}), "create_char_high_data");
    check_true(!full.create_char(16, heart), "create_char_bad_index");
    full.set_entry_mode(false, false);
    cf.clearWrites();
    full.create_char(0, heart);
    check_true(f.front() == b({0x00, 0x06}) && f.back() == b({0x00, 0x04}), "create_char_forces_increment");
    full.set_entry_mode(true, false);

    // Icons: icon n is bit 4 - n % 5 of CGRAM address n // 5.
    full.set_cursor(0, 0);
    cf.clearWrites();
    full.set_icon(7, true);
    check_true(f == cat(cat(ins({0x80, 0x41}), Log{b({0x40, 0x04})}), ins({0x80})), "set_icon");
    cf.clearWrites();
    full.set_icon(9, true);
    check_true(f[2] == b({0x40, 0x05}), "set_icon_same_address");
    cf.clearWrites();
    full.set_icon(7, false);
    check_true(f[2] == b({0x40, 0x01}), "set_icon_off");
    check_true(!full.set_icon(160, true), "set_icon_range");
    cf.clearWrites();
    full.set_icon(0, true, true);
    check_true(f.size() == 4, "set_icon_blink_disabled_no_odd_write");

    // Blink on: icon control bits, then the odd-phase bytes from the icon state.
    cf.clearWrites();
    full.set_icon_mode(false, true, false);
    check_true(cat(Log(f.begin(), f.begin() + 3), Log{}) == ext({0x0A}) &&
               f[3] == b({0x00, 0x80}) && f[4] == b({0x00, 0x60}), "set_icon_mode_blink");
    check_true(f[5].size() == 33 && f[5][0] == 0x40 && f[5][1] == 0x00 && f[5][2] == 0x01, "odd_phase_bytes");
    cf.clearWrites();
    full.set_icon(1, true, true);
    check_true(f[2] == b({0x40, 0x18}) && f[6] == b({0x40, 0x00}), "set_icon_blink_enabled_writes_odd");
    cf.clearWrites();
    full.set_icon_mode(true, false, true);
    check_true(f == ext({0x0D}), "set_icon_mode_bits");
    full.set_icon_mode(false, false, false);
    cf.clearWrites();
    full.clear_icons();
    check_true(f == cat(cat(ins({0x80, 0x40}), Log{data(0x40, 32)}), ins({0x80})), "clear_icons");
    { I2CConnectionMock c5; PCF2119Full f5(c5, 2113);
      c5.clearWrites();
      f5.clear_icons();
      check_true(c5.writes()[2] == data(0x40, 24), "clear_icons_2113");
      check_true(!f5.set_icon(120, true), "set_icon_range_2113"); }

    const uint8_t codes[3] = {1, 2, 3};
    full.write_chars(codes, 3);
    check_true(f.back() == b({0x40, 1, 2, 3}), "write_chars");

    // reset_by_instruction repeats the initialisation with the current settings.
    { I2CConnectionMock c6; PCF2119Full f6(c6, 2119, 'A', 5.0f);
      f6.set_voltage_multiplier(3);
      f6.configure(PCF2119Full::LAYOUT_1_LINE);
      c6.clearWrites();
      f6.reset_by_instruction();
      Log head(c6.writes().begin(), c6.writes().begin() + 12);
      check_true(head == ins({0x30, 0x30, 0x30, 0x31, 0x02, 0x04, 0x08, 0x10, 0x41, 0x80 | 40, 0xC0, 0x30}),
                 "reset_by_instruction"); }

    // read_busy
    bool busy = false;
    uint8_t address = 0;
    cf.setRegister(0x00, {0x85});
    check_true(full.read_busy(busy, address) && busy && address == 5, "read_busy");
    cf.setRegister(0x00, {0x13});
    check_true(full.read_busy(busy, address) && !busy && address == 0x13, "read_idle");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
