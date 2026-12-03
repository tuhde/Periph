#include <stdio.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "PCF8566.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

typedef std::vector<uint8_t> Bytes;

static Bytes zeros(std::initializer_list<uint8_t> head, size_t n) {
    Bytes v(head);
    v.insert(v.end(), n, 0);
    return v;
}

static Bytes b(std::initializer_list<uint8_t> v) { return Bytes(v); }

int main() {
    // --- Minimal ---
    I2CConnectionMock c;
    PCF8566Minimal lcd(c);
    const auto& w = c.writes();
    check_true(w.size() == 1 && w[0] == zeros({0xC8, 0x00}, 12), "init_sequence");

    lcd.clear();
    check_true(w.back() == zeros({0x00}, 12), "clear_1_4");
    const uint8_t d[] = {0xAB, 0xCD};
    check_true(lcd.write_raw(5, d, 2) && w.back() == b({0x05, 0xAB, 0xCD}), "write_raw");
    const uint8_t one = 0x01;
    check_true(lcd.write_raw(23, &one, 1) && w.back() == b({0x17, 0x01}), "write_raw_last_column");
    size_t n = w.size();
    check_true(lcd.write_raw(3, d, 0) && w.size() == n, "write_raw_empty_is_noop");
    check_true(!lcd.write_raw(24, &one, 1) && w.size() == n, "write_raw_24_rejected");
    uint8_t big[25] = {0};
    check_true(!lcd.write_raw(0, big, 25) && w.size() == n, "write_raw_too_long_rejected");
    check_true(lcd.set_digit_7seg(3, PCF8566Minimal::SEVEN_SEG[7]) && w.back() == b({0x06, 0xE0}), "set_digit_7seg");
    check_true(lcd.set_digit_7seg(11, PCF8566Minimal::SEVEN_SEG[8] | PCF8566Minimal::SEG_DP) &&
               w.back() == b({0x16, 0xFF}), "set_digit_7seg_dp_last");
    n = w.size();
    check_true(!lcd.set_digit_7seg(12, 0) && w.size() == n, "set_digit_7seg_12_rejected");

    // --- Full ---
    I2CConnectionMock fc;
    PCF8566Full full(fc);
    const auto& fw = fc.writes();
    check_true(fw.size() == 1 && fw[0] == zeros({0xC8, 0x00}, 12), "full_init_sequence");
    check_true(full.columns_per_byte() == 2, "columns_per_byte_default");
    full.disable();
    check_true(fw.back() == b({0x40}), "disable");
    full.enable();
    check_true(fw.back() == b({0x48}), "enable");

    check_true(full.set_mode(1, PCF8566Full::BIAS_1_2) && fw.back() == b({0x4D}), "set_mode_static_half_bias");
    check_true(full.columns_per_byte() == 8, "columns_per_byte_static");
    full.clear();
    check_true(fw.back() == zeros({0x00}, 3), "clear_static");
    check_true(full.set_mode(2) && fw.back() == b({0x4A}), "set_mode_1_2");
    check_true(full.columns_per_byte() == 4, "columns_per_byte_1_2");
    full.clear();
    check_true(fw.back() == zeros({0x00}, 6), "clear_1_2");
    check_true(full.set_mode(3) && fw.back() == b({0x4B}), "set_mode_1_3");
    check_true(full.columns_per_byte() == 3, "columns_per_byte_1_3");
    full.clear();
    check_true(fw.back() == zeros({0x00}, 8), "clear_1_3");
    check_true(full.set_mode(4, PCF8566Full::BIAS_1_3) && fw.back() == b({0x48}), "set_mode_1_4");
    n = fw.size();
    check_true(!full.set_mode(5) && !full.set_mode(4, 2) && fw.size() == n, "set_mode_rejected");

    full.set_power_saving(true);
    check_true(fw.back() == b({0x58}), "power_saving_on");
    full.set_mode(2, PCF8566Full::BIAS_1_2);
    check_true(fw.back() == b({0x5E}), "set_mode_keeps_lp");
    full.disable();
    check_true(fw.back() == b({0x56}), "disable_keeps_lp_mode");
    full.enable();
    full.set_power_saving(false);
    check_true(fw.back() == b({0x4E}), "power_saving_off");

    check_true(full.set_blink(PCF8566Full::BLINK_1_HZ) && fw.back() == b({0x72}), "set_blink");
    check_true(full.set_blink(PCF8566Full::BLINK_0_5_HZ, true) && fw.back() == b({0x77}), "set_blink_alternate");
    check_true(full.set_blink(PCF8566Full::BLINK_OFF) && fw.back() == b({0x70}), "set_blink_off");
    check_true(!full.set_blink(4), "set_blink_rejected");
    check_true(full.set_bank(1, 0) && fw.back() == b({0x7A}), "set_bank_1_0");
    check_true(full.set_bank(0, 1) && fw.back() == b({0x79}), "set_bank_0_1");
    check_true(!full.set_bank(2, 0), "set_bank_rejected");
    check_true(full.device_select(5) && fw.back() == b({0x65}), "device_select");
    check_true(!full.device_select(8), "device_select_rejected");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
