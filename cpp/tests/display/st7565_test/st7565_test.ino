#ifndef TEST_CS
#define TEST_CS 10
#endif
#ifndef TEST_DC
#define TEST_DC 9
#endif
#ifndef TEST_RES
#define TEST_RES 8
#endif

#include <SPI.h>
#include <Periph.h>

OutputPinArduino cs(TEST_CS);                       // CS# pin, (pin)
OutputPinArduino dc(TEST_DC);                       // D/C# pin, (pin)
OutputPinArduino res(TEST_RES);                     // RES# pin, (pin)
DisplayConnection connection(SPI, &cs, &dc, &res, nullptr);  // Create display connection, (spi, cs, dc, res, busy)

int passed = 0;
int failed = 0;

void report(const char* label, bool ok) {
    if (ok) { Serial.print("PASS "); Serial.println(label); passed++; }
    else    { Serial.print("FAIL "); Serial.println(label); failed++; }
}

// Same checks as cpp/tests/display/st7565_smoke.h, inlined: the Arduino test runner copies
// each sketch on its own, so a relative include would not resolve.
/** @brief Run the ST7565 checks on an ST7565Full instance.
 *  @param chip   Driver instance, already constructed.
 *  @param report Callable (const char* label, bool ok).
 */
template <typename CHIP, typename REPORT>
void st7565Checks(CHIP& chip, REPORT report) {
    report("init_valid", chip.valid());
    report("geometry_128x64", chip.width() == 128 && chip.height() == 64);
    chip.draw_rect(0, 0, 128, 64);
    report("framebuffer_readback", chip.get_pixel(0, 0) && !chip.get_pixel(5, 5));
    report("contrast_range_rejected", !chip.set_contrast(64));
    report("booster_rejected", !chip.set_booster(7));

    static const uint8_t icons[128] = {0};
    chip.show();
    chip.draw_line(0, 0, 127, 63);
    chip.show_page(0);
    report("write_icons", chip.write_icons(icons, sizeof(icons)));
    report("set_contrast", chip.set_contrast(30) && chip.set_contrast(22));
    report("set_regulation_ratio", chip.set_regulation_ratio(6.0f) && chip.set_regulation_ratio(6.5f));
    report("set_bias", chip.set_bias(7) && chip.set_bias(9));
    chip.set_invert(true);
    chip.set_invert(false);
    chip.set_all_on(true);
    chip.set_all_on(false);
    chip.set_flip(true, true);
    chip.set_flip(false, false);
    chip.set_start_line(16);
    chip.set_start_line(0);
    chip.set_display(false);
    chip.set_display(true);
    chip.sleep();
    chip.wake();
    chip.refresh();
    report("valid_after_commands", chip.valid());
}

void setup() {
    Serial.begin(115200);
    delay(2000);
    SPI.begin();

    static ST7565Full<DisplayConnection> chip(connection);  // Create ST7565 driver, (connection)
    st7565Checks(chip, report);

    Serial.print("===DONE: "); Serial.print(passed); Serial.print(" passed, ");
    Serial.print(failed); Serial.println(" failed===");
}

void loop() {}
