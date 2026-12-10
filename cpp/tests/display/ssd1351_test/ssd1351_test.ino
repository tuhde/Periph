#if defined(__AVR__)
// The 32 768-byte framebuffer does not fit an AVR board.
void setup() {}
void loop() {}
#else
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

static uint8_t frameBuffer[128 * 128 * 2];

SSD1351Full<DisplayConnection> chip(connection, frameBuffer, sizeof(frameBuffer));  // Create SSD1351 driver, (connection, buffer, buffer_size, width=128, height=128, remap=0x44)

int passed = 0;
int failed = 0;

void report(const char* label, bool ok) {
    if (ok) { Serial.print("PASS "); Serial.println(label); passed++; }
    else    { Serial.print("FAIL "); Serial.println(label); failed++; }
}

// Same checks as cpp/tests/display/ssd1351_smoke.h, inlined: the Arduino test runner copies
// each sketch on its own, so a relative include would not resolve.
/** @brief Run the SSD1351 checks on an SSD1351Full instance.
 *  @param chip   Driver instance, already constructed.
 *  @param report Callable (const char* label, bool ok).
 */
template <typename CHIP, typename REPORT>
void ssd1351Checks(CHIP& chip, REPORT report) {
    report("init_valid", chip.valid());
    report("geometry_128x128", chip.width() == 128 && chip.height() == 128);

    chip.clear(CHIP::BLUE);
    report("clear_readback", chip.get_pixel(0, 0) == CHIP::BLUE && chip.get_pixel(127, 127) == CHIP::BLUE);
    chip.set_pixel(5, 6, CHIP::RED);
    report("pixel_readback", chip.get_pixel(5, 6) == CHIP::RED);
    chip.set_pixel(200, 6, CHIP::WHITE);
    report("pixel_out_of_range_ignored", chip.get_pixel(200, 6) == 0);
    chip.draw_rect(10, 10, 20, 10, CHIP::GREEN, true);
    report("draw_rect_fill", chip.get_pixel(15, 15) == CHIP::GREEN);
    chip.draw_line(0, 0, 127, 127, CHIP::WHITE);
    report("draw_line_endpoints", chip.get_pixel(0, 0) == CHIP::WHITE && chip.get_pixel(127, 127) == CHIP::WHITE);

    chip.show();
    chip.show_region(8, 8, 32, 16);
    chip.set_contrast(0x80, 0x80, 0x80);
    chip.set_master_contrast(8);
    chip.set_display_mode(CHIP::MODE_INVERSE);
    chip.set_display_mode(CHIP::MODE_NORMAL);
    chip.set_flip(false, false);
    chip.set_color_order(true);
    chip.set_start_line(0);
    chip.scroll_horizontal(true, 1, 0, 128, 1);
    chip.scroll_start();
    chip.scroll_stop();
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

    ssd1351Checks(chip, report);

    Serial.print("===DONE: "); Serial.print(passed); Serial.print(" passed, ");
    Serial.print(failed); Serial.println(" failed===");
}

void loop() {}
#endif
