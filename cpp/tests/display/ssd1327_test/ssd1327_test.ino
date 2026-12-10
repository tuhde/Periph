#ifndef TEST_SDA
#define TEST_SDA 8
#endif
#ifndef TEST_SCL
#define TEST_SCL 9
#endif
#ifndef TEST_ADDR
#define TEST_ADDR 0x3C
#endif

#include <Arduino.h>
#include <Wire.h>
#include <Periph.h>

int passed = 0;
int failed = 0;

void report(const char* label, bool ok) {
    if (ok) { Serial.print("PASS "); Serial.println(label); passed++; }
    else    { Serial.print("FAIL "); Serial.println(label); failed++; }
}

// Same checks as cpp/tests/display/ssd1327_smoke.h, inlined: the Arduino test runner copies
// each sketch on its own, so a relative include would not resolve.
/** @brief Run the SSD1327 checks on an SSD1327Full instance.
 *  @param chip   Driver instance, already constructed.
 *  @param report Callable (const char* label, bool ok).
 */
template <typename CHIP, typename REPORT>
void ssd1327Checks(CHIP& chip, REPORT report) {
    report("init_valid", chip.valid());
    report("geometry_128x128", chip.width() == 128 && chip.height() == 128);

    chip.clear(0);
    for (int g = 0; g < 16; g++) chip.draw_rect((int16_t)(g * 8), 0, 8, 128, (uint8_t)g, true);
    chip.draw_rect(0, 0, 128, 128, 15);
    chip.draw_line(0, 0, 127, 127, 8);
    chip.show();
    report("framebuffer_pixels", chip.get_pixel(8, 5) == 1 && chip.get_pixel(127, 5) == 15);
    chip.draw_rect(100, 100, 20, 20, 15, true);
    chip.show_region(100, 100, 20, 20);

    bool ok = true;
    chip.set_contrast(0x40);
    chip.set_contrast(0x7F);
    chip.set_invert(true);
    chip.set_invert(false);
    ok = ok && chip.set_all_on(1) && chip.set_all_on(2) && chip.set_all_on(0);
    chip.set_flip(true, true);
    chip.set_flip(false, false);
    chip.set_start_line(16);
    chip.set_start_line(0);
    chip.set_display_offset(0);
    ok = ok && chip.set_multiplex(128) && chip.set_clock(1, 0) && chip.set_phase_length(4, 7);
    ok = ok && chip.set_second_precharge(false, 4) && chip.set_precharge_voltage(5) && chip.set_vcomh(5);
    static const uint8_t gamma[15] = {1, 2, 3, 4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 28};
    ok = ok && chip.set_gray_table(gamma) && chip.set_gray_table(nullptr);
    chip.set_command_lock(false);
    ok = ok && chip.set_scroll_horizontal(true, 0, 127, 0, 0, 63);
    chip.scroll_start();
    chip.scroll_stop();
    chip.sleep(true);
    chip.wake();
    chip.show();
    report("commands_accepted", ok && chip.valid());
}

void setup() {
    Serial.begin(115200);
    delay(2000);
#if defined(ARDUINO_ARCH_ESP32)
    Wire.begin(TEST_SDA, TEST_SCL, 400000);
#else
    Wire.begin();
    Wire.setClock(400000);
#endif
    static I2CConnection conn(Wire, TEST_ADDR);
    static SSD1327Full chip(conn);
    ssd1327Checks(chip, report);

    Serial.print("===DONE: "); Serial.print(passed); Serial.print(" passed, ");
    Serial.print(failed); Serial.println(" failed===");
}

void loop() {}
