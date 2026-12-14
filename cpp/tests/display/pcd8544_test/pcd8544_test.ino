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

// Same checks as cpp/tests/display/pcd8544_smoke.h, inlined: the Arduino test runner copies
// each sketch on its own, so a relative include would not resolve.
/** @brief Run the PCD8544 checks on a PCD8544Full instance.
 *  @param chip   Driver instance, already constructed.
 *  @param report Callable (const char* label, bool ok).
 */
template <typename CHIP, typename REPORT>
void pcd8544Checks(CHIP& chip, REPORT report) {
    report("init_valid", chip.valid());
    chip.draw_rect(0, 0, 84, 48);
    report("framebuffer_readback", chip.get_pixel(0, 0) && !chip.get_pixel(5, 5));
    report("contrast_range_rejected", !chip.set_contrast(91));
    report("bias_range_rejected", !chip.set_bias(8));

    chip.show();
    chip.draw_line(0, 0, 83, 47);
    chip.show_page(0);
    report("set_contrast", chip.set_contrast(70) && chip.set_contrast(60));
    report("set_bias", chip.set_bias(4) && chip.set_bias(3));
    report("set_temp_coefficient", chip.set_temp_coefficient(2) && chip.set_temp_coefficient(0));
    chip.set_invert(true);
    chip.set_invert(false);
    chip.set_all_on(true);
    chip.set_all_on(false);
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

    static PCD8544Full<DisplayConnection> chip(connection);  // Create PCD8544 driver, (connection)
    pcd8544Checks(chip, report);

    Serial.print("===DONE: "); Serial.print(passed); Serial.print(" passed, ");
    Serial.print(failed); Serial.println(" failed===");
}

void loop() {}
