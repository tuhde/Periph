#include <stdio.h>
#include <stdint.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "BU9796.h"

// Unit test for the BU9796 — verifies the start sequence, the C bit on command
// and data transfers, the shadow RAM, the command encodings, the register read
// selection and the argument checks against the I2C mock.

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

typedef std::vector<uint8_t> Bytes;

static const Bytes& last(const I2CConnectionMock& c) { return c.writes().back(); }

static Bytes withZeros(Bytes head, size_t n) { head.insert(head.end(), n, 0); return head; }

int main() {
    BU9796Minimal::waitPercent = 0;

    check_true(BU9796Minimal::I2C_ADDRESS == 0x3E && BU9796Minimal::SEGMENTS == 15 && BU9796Minimal::COMMONS == 8, "constants");

    I2CConnectionMock conn(BU9796Minimal::I2C_ADDRESS);
    BU9796Minimal lcd(conn);
    check_true(conn.writes().empty(), "constructor_no_bus");
    check_true(lcd.init(), "init");
    check_true(conn.writes()[0] == withZeros({0xF2, 0xE2, 0xC0, 0xFC, 0x00}, 15), "init_sequence");
    check_true(conn.writes()[1] == Bytes({0xF5}), "init_display_on");
    check_true(conn.writes().size() == 2, "init_two_writes");

    lcd.setSegment(3, 5);
    check_true(last(conn) == Bytes({0x03, 0x20}), "set_segment_on");
    lcd.setSegment(3, 0);
    check_true(last(conn) == Bytes({0x03, 0x21}), "set_segment_accumulates");
    lcd.setSegment(3, 5, false);
    check_true(last(conn) == Bytes({0x03, 0x01}), "set_segment_off");
    lcd.setSegment(14, 7);
    check_true(last(conn) == Bytes({0x0E, 0x80}), "set_segment_last");
    size_t n = conn.writes().size();
    check_true(!lcd.setSegment(15, 0) && !lcd.setSegment(0, 8) && conn.writes().size() == n, "set_segment_range");

    lcd.update();
    Bytes expect = withZeros({0x00}, 15);
    expect[4] = 0x01;
    expect[15] = 0x80;
    check_true(last(conn) == expect, "update");

    const uint8_t raw[2] = {0xAA, 0x55};
    lcd.writeRaw(13, raw, 2);
    check_true(last(conn) == Bytes({0x0D, 0xAA, 0x55}), "write_raw");
    lcd.update();
    check_true(last(conn)[14] == 0xAA && last(conn)[15] == 0x55, "write_raw_updates_shadow");
    n = conn.writes().size();
    check_true(!lcd.writeRaw(14, raw, 2) && !lcd.writeRaw(15, raw, 0) && conn.writes().size() == n, "write_raw_range");

    lcd.clear();
    check_true(last(conn) == withZeros({0x00}, 15), "clear");
    lcd.update();
    check_true(last(conn) == withZeros({0x00}, 15), "clear_resets_shadow");

    conn.failNextWrites(1);
    check_true(!lcd.update(), "bus_error_reported");

    I2CConnectionMock c2(BU9796Minimal::I2C_ADDRESS);
    BU9796Full full(c2);
    full.init();
    check_true(c2.writes()[0] == withZeros({0xF2, 0xE2, 0xC0, 0xFC, 0x00}, 15), "full_init_sequence");

    full.displayOff();
    check_true(last(c2) == Bytes({0xF4}), "display_off");
    full.displayOn();
    check_true(last(c2) == Bytes({0xF5}), "display_on");
    full.setInversion(true);
    check_true(last(c2) == Bytes({0xF1}), "line_inversion_keeps_display");
    full.displayOff();
    check_true(last(c2) == Bytes({0xF0}), "display_off_keeps_line_inversion");
    full.setInversion(false);
    check_true(last(c2) == Bytes({0xF4}), "frame_inversion");
    full.displayOn();

    full.setContrast(0);
    check_true(last(c2) == Bytes({0xC0}), "contrast_0");
    full.setContrast(31);
    check_true(last(c2) == Bytes({0xDF}), "contrast_31");
    check_true(!full.setContrast(32), "contrast_range");

    full.setDuty(false);
    check_true(last(c2) == Bytes({0xFD}), "duty_quarter");
    full.setDuty(true);
    check_true(last(c2) == Bytes({0xFC}), "duty_eighth");

    const uint16_t hz[8] = {80, 71, 64, 50, 233, 197, 160, 122};
    const uint8_t disctl[8] = {0xE2, 0xE6, 0xEA, 0xEE, 0xE2, 0xE6, 0xEA, 0xEE};
    bool ok = true;
    for (int i = 0; i < 8; i++) {
        full.setFrameRate(hz[i]);
        ok = ok && last(c2) == Bytes({disctl[i], (uint8_t)(i < 4 ? 0xFC : 0xFE)});
    }
    check_true(ok, "frame_rates");
    full.setDuty(false);
    check_true(last(c2) == Bytes({0xFF}), "duty_keeps_frsel");
    full.setDuty(true);
    check_true(!full.setFrameRate(100), "frame_rate_invalid");

    full.allPixels(BU9796Full::PIXELS_ON);
    check_true(last(c2) == Bytes({0xFA}), "all_pixels_on");
    full.allPixels(BU9796Full::PIXELS_OFF);
    check_true(last(c2) == Bytes({0xF9}), "all_pixels_off");
    full.allPixels(BU9796Full::PIXELS_NORMAL);
    check_true(last(c2) == Bytes({0xF8}), "all_pixels_normal");
    check_true(!full.allPixels((BU9796Full::AllPixels)3), "all_pixels_invalid");

    c2.queueRead({0x4A});
    check_true(full.readRegister(1) == 0x4A, "read_register_1_value");
    check_true(last(c2) == Bytes({0x8F}), "read_register_1_select");
    c2.queueRead({0x24});
    check_true(full.readRegister(2) == 0x24, "read_register_2_value");
    check_true(last(c2) == Bytes({0x90}), "read_register_2_select");
    check_true(full.readRegister(3) == -1, "read_register_invalid");
    c2.failNextReads(1);
    check_true(full.readRegister(1) == -1, "read_register_bus_error");

    full.setSegment(7, 2);
    check_true(full.getPixel(7, 2), "get_pixel_set");
    check_true(!full.getPixel(7, 3), "get_pixel_clear");
    n = c2.writes().size();
    full.getPixel(0, 0);
    check_true(c2.writes().size() == n, "get_pixel_no_bus");
    check_true(!full.getPixel(15, 0), "get_pixel_range");

    full.setInversion(true);
    full.setFrameRate(122);
    full.setDuty(false);
    full.softwareReset();
    check_true(last(c2) == Bytes({0xF2}), "software_reset");
    full.displayOn();
    check_true(last(c2) == Bytes({0xF5}), "reset_restores_frame_inversion");
    full.setDuty(false);
    check_true(last(c2) == Bytes({0xFD}), "reset_restores_frsel");
    check_true(full.getPixel(7, 2), "reset_keeps_shadow");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
