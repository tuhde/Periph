#include <stdio.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "PCF8577C.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

typedef std::vector<uint8_t> Bytes;

static Bytes b(std::initializer_list<uint8_t> v) { return Bytes(v); }

int main() {
    check_true(PCF8577CMinimal::I2C_ADDRESS == 0x3A, "i2c_address");

    // --- Minimal ---
    I2CConnectionMock c;
    PCF8577CMinimal lcd(c);
    const auto& w = c.writes();
    check_true(w.size() == 1 && w[0] == b({0x00, 0, 0, 0, 0}), "init_sequence");

    lcd.write_segments(0x80000001u);
    check_true(w.back() == b({0x00, 0x01, 0x00, 0x00, 0x80}), "write_segments");
    lcd.write_segments(0x04030201u);
    check_true(w.back() == b({0x00, 0x01, 0x02, 0x03, 0x04}), "write_segments_byte_order");
    lcd.clear();
    check_true(w.back() == b({0x00, 0, 0, 0, 0}), "clear");
    check_true(lcd.set_segment(1) && w.back() == b({0x00, 0x01, 0, 0, 0}), "set_segment_1");
    check_true(lcd.set_segment(32) && w.back() == b({0x00, 0x01, 0, 0, 0x80}), "set_segment_keeps_others");
    check_true(lcd.set_segment(9) && w.back() == b({0x00, 0x01, 0x01, 0, 0x80}), "set_segment_9");
    check_true(lcd.set_segment(1, false) && w.back() == b({0x00, 0x00, 0x01, 0, 0x80}), "set_segment_off");
    size_t n = w.size();
    check_true(!lcd.set_segment(0) && !lcd.set_segment(33) && w.size() == n, "set_segment_out_of_range_rejected");

    const uint8_t aa = 0xAA;
    check_true(lcd.write_raw(&aa, 1) && w.back() == b({0x00, 0xAA}), "write_raw_one_byte");
    check_true(lcd.set_segment(2) && w.back() == b({0x00, 0xAA, 0x01, 0, 0x80}), "write_raw_updates_shadow");
    const uint8_t four[4] = {1, 2, 3, 4};
    check_true(lcd.write_raw(four, 4) && w.back() == b({0x00, 1, 2, 3, 4}), "write_raw_four_bytes");
    n = w.size();
    uint8_t five[5] = {0};
    check_true(!lcd.write_raw(four, 0) && !lcd.write_raw(five, 5) && w.size() == n, "write_raw_bad_length_rejected");

    // --- Full: direct drive ---
    I2CConnectionMock fc;
    PCF8577CFull full(fc);
    const auto& fw = fc.writes();
    check_true(fw.size() == 1 && fw[0] == b({0x00, 0, 0, 0, 0}), "full_init_sequence");
    full.write_segments(3);
    check_true(fw.back() == b({0x00, 0x03, 0, 0, 0}), "full_write_segments");

    check_true(full.write_bank(1, 0x0000FF00u) && fw.back() == b({0x01, 0x00, 0xFF, 0x00, 0x00}), "write_bank_b");
    check_true(full.write_bank(0, 0x01020304u) && fw.back() == b({0x00, 0x04, 0x03, 0x02, 0x01}), "write_bank_a");
    n = fw.size();
    check_true(!full.write_bank(2, 0) && fw.size() == n, "write_bank_2_rejected");

    check_true(full.show_bank(1) && fw.back() == b({0x40}) && fw.size() == n + 1, "show_bank_b_control_only");
    check_true(full.write_bank(0, 0x11) && fw.back() == b({0x40, 0x11, 0, 0, 0}), "write_bank_keeps_displayed_bank");
    check_true(full.write_bank(1, 0x22) && fw.back() == b({0x41, 0x22, 0, 0, 0}), "write_bank_b_while_b_shown");
    check_true(full.set_segment(1) && fw.back() == b({0x41, 0x23, 0, 0, 0}), "set_segment_targets_displayed_bank");
    check_true(full.show_bank(0) && fw.back() == b({0x00}), "show_bank_a_control_only");
    n = fw.size();
    check_true(!full.show_bank(2) && fw.size() == n, "show_bank_2_rejected");
    const uint8_t five5a = 0x5A;
    check_true(full.write_raw(&five5a, 1) && fw.back() == b({0x00, 0x5A}), "full_write_raw_bank_a");

    // --- Full: duplex ---
    I2CConnectionMock dc;
    PCF8577CFull dup(dc);
    const auto& dw = dc.writes();
    dup.set_mode(true);
    check_true(dw.back() == b({0x80}) && dw.size() == 2, "set_mode_duplex");
    dup.write_duplex(0x04030201u, 0x08070605u);
    check_true(dw.back() == b({0x80, 0x01, 0x05, 0x02, 0x06, 0x03, 0x07, 0x04, 0x08}), "write_duplex");
    check_true(dup.set_segment_duplex(1, 2) && dw.back() == b({0x80, 0x01, 0x05, 0x02, 0x06, 0x03, 0x07, 0x04, 0x08}), "set_segment_duplex_bp2");
    check_true(dup.set_segment_duplex(1, 2, false) && dw.back() == b({0x80, 0x01, 0x04, 0x02, 0x06, 0x03, 0x07, 0x04, 0x08}), "set_segment_duplex_off");
    check_true(dup.set_segment_duplex(32, 1) && dw.back() == b({0x80, 0x01, 0x04, 0x02, 0x06, 0x03, 0x07, 0x84, 0x08}), "set_segment_duplex_32");
    n = dw.size();
    check_true(!dup.set_segment_duplex(1, 3) && !dup.set_segment_duplex(0, 1) && dw.size() == n, "set_segment_duplex_rejected");
    dup.write_segments(0x0F);
    check_true(dw.back() == b({0x80, 0x0F, 0x04, 0x00, 0x06, 0x00, 0x07, 0x00, 0x08}), "duplex_write_segments_is_bp1");
    check_true(dup.write_bank(1, 0) && dw.back() == b({0x80, 0x0F, 0, 0, 0, 0, 0, 0, 0}), "duplex_write_bank_is_bp2");
    dup.set_mode(false);
    check_true(dw.back() == b({0x00}), "set_mode_direct");

    I2CConnectionMock xc;
    PCF8577CFull x(xc);
    const auto& xw = xc.writes();
    x.write_duplex(1, 2);
    check_true(xw.size() == 3 && xw[1] == b({0x00, 0x01, 0, 0, 0}) && xw[2] == b({0x01, 0x02, 0, 0, 0}), "write_duplex_direct_two_transfers");

    // --- Full: cascade, raw, expander ---
    I2CConnectionMock sc;
    PCF8577CFull sub(sc);
    const auto& sw = sc.writes();
    n = sw.size();
    check_true(sub.set_subaddress(5) && sw.size() == n, "set_subaddress_no_bus_access");
    sub.write_segments(1);
    check_true(sw.back() == b({0x28, 0x01, 0, 0, 0}), "subaddress_in_control_byte");
    sub.show_bank(1);
    check_true(sw.back() == b({0x68}), "subaddress_with_bank");
    check_true(!sub.set_subaddress(8), "subaddress_8_rejected");

    I2CConnectionMock rc;
    PCF8577CFull raw(rc);
    const auto& rw = rc.writes();
    const uint8_t r3[3] = {1, 2, 3};
    check_true(raw.write_raw_at(0x13, r3, 3) && rw.back() == b({0x13, 1, 2, 3}), "write_raw_at");
    raw.show_bank(1);
    const uint8_t ff = 0xFF;
    check_true(raw.write_raw_at(0x3F, &ff, 1) && rw.back() == b({0x7F, 0xFF}), "write_raw_at_keeps_bank");
    check_true(raw.write_raw_at(0x08, nullptr, 0) && rw.back() == b({0x48}), "write_raw_at_control_only");
    n = rw.size();
    check_true(!raw.write_raw_at(64, &ff, 1) && rw.size() == n, "write_raw_at_64_rejected");
    raw.show_bank(0);
    raw.output_expander(0xA5A5A5A5u);
    check_true(rw.back() == b({0x00, 0xA5, 0xA5, 0xA5, 0xA5}), "output_expander");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
