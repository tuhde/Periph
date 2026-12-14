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

// Same checks as cpp/tests/display/gc9a01_smoke.h, inlined: the Arduino test runner copies
// each sketch on its own, so a relative include would not resolve.
/** @brief Run the GC9A01 checks on a GC9A01Full instance.
 *  @param chip   Driver instance, already constructed.
 *  @param report Callable (const char* label, bool ok).
 */
template <typename CHIP, typename REPORT>
void gc9a01Checks(CHIP& chip, REPORT report) {
    report("init_valid", chip.valid());
    report("geometry_240x240", chip.width() == 240 && chip.height() == 240);
    chip.set_rotation(1);
    report("rotation_keeps_size", chip.width() == 240 && chip.height() == 240);
    chip.set_rotation(0);
    report("color565", CHIP::color565(255, 0, 0) == CHIP::RED);
    report("window_outside_rejected", !chip.begin_pixels(0, 0, 241, 1));

    static const uint8_t pixels[32] = {0};
    chip.fill(CHIP::BLUE);
    chip.fill_rect(10, 10, 40, 30, CHIP::RED);
    chip.draw_line(0, 0, 239, 239, CHIP::WHITE);
    chip.draw_rect(20, 60, 50, 40, CHIP::GREEN);
    report("blit_accepted", chip.blit(5, 5, 4, 4, pixels, sizeof(pixels)));
    report("blit_short_rejected", !chip.blit(5, 5, 4, 4, pixels, 30));
    report("begin_pixels", chip.begin_pixels(100, 100, 4, 4));
    chip.write_pixels(pixels, sizeof(pixels));
    chip.end_pixels();
    chip.set_scroll_area(0, 0);
    chip.scroll(10);
    chip.scroll_off();
    chip.set_partial_area(0, 99);
    chip.partial_off();
    chip.set_idle(true);
    chip.set_idle(false);
    chip.set_dot_inversion(4);
    chip.set_brightness(255);
    chip.set_power_control(19, 19, 34);
    chip.sleep();
    chip.wake();
    chip.display_off();
    chip.display_on();
    report("valid_after_commands", chip.valid());
}

void setup() {
    Serial.begin(115200);
    delay(2000);
    SPI.begin();

    static GC9A01Full<DisplayConnection> chip(connection);  // Create GC9A01 driver, (connection)
    gc9a01Checks(chip, report);

    Serial.print("===DONE: "); Serial.print(passed); Serial.print(" passed, ");
    Serial.print(failed); Serial.println(" failed===");
}

void loop() {}
