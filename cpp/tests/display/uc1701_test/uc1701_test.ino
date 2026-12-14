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

// Same checks as cpp/tests/display/uc1701_smoke.h, inlined: the Arduino test runner copies
// each sketch on its own, so a relative include would not resolve.
/** @brief Run the UC1701 checks on a UC1701Full instance.
 *  @param chip   Driver instance, already constructed.
 *  @param report Callable (const char* label, bool ok).
 */
template <typename CHIP, typename REPORT>
void uc1701Checks(CHIP& chip, REPORT report) {
    report("init_valid", chip.valid());
    report("geometry_102x64", chip.width() == 102 && chip.height() == 64);
    chip.draw_rect(0, 0, 102, 64);
    report("framebuffer_readback", chip.get_pixel(0, 0) && !chip.get_pixel(5, 5));
    report("contrast_range_rejected", !chip.set_contrast(64));
    report("vlcd_limit_rejected", !chip.set_contrast(38));
    report("ratio_rejected", !chip.set_resistor_ratio(8));

    static const uint8_t icons[102] = {0};
    chip.show();
    chip.draw_line(0, 0, 101, 63);
    chip.show_page(0);
    report("write_icons", chip.write_icons(icons, sizeof(icons)));
    report("set_contrast", chip.set_contrast(30) && chip.set_contrast(16));
    report("set_resistor_ratio", chip.set_resistor_ratio(6) && chip.set_resistor_ratio(7));
    report("set_temp_compensation", chip.set_temp_compensation(-0.05f) && chip.set_temp_compensation(-0.11f));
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

    static UC1701Full<DisplayConnection> chip(connection);  // Create UC1701 driver, (connection)
    uc1701Checks(chip, report);

    Serial.print("===DONE: "); Serial.print(passed); Serial.print(" passed, ");
    Serial.print(failed); Serial.println(" failed===");
}

void loop() {}
