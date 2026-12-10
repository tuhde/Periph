#if defined(__AVR__)
// The 8192-byte framebuffer does not fit an AVR board (the Mega has 8 KB of RAM in total).
void setup() {}
void loop() {}
#else
// SSD1327 complete example: SSD1327 128 x 128 16-gray OLED, Arduino (3.3 V board)
// Wiring: SDA/SCL = the board's Wire pins (ESP32: TEST_SDA 8 / TEST_SCL 9); VDD = 3V3
// Module: 1.5" 128 x 128 16-gray OLED (SSD1327), I2C address 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI); pull-ups 4.7 k to 3.3 V.
// Complete: every Full method - drawing, bitmaps, contrast, modes, flip, drive tuning, gray table, scroll, sleep.
#include <stdarg.h>
#include <stdio.h>
#include <Wire.h>
#include <Periph.h>

#ifndef TEST_SDA
#define TEST_SDA 8
#endif
#ifndef TEST_SCL
#define TEST_SCL 9
#endif
#ifndef TEST_ADDR
#define TEST_ADDR 0x3C
#endif

static void PRINT(const char* fmt, ...) {
    char buf[96];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(buf, sizeof(buf), fmt, ap);
    va_end(ap);
    Serial.print(buf);
}
#define DELAY_MS(ms) delay(ms)

static void run(SSD1327Full& lcd) {
    static const uint8_t ring[8] = {0x3C, 0x42, 0x81, 0x81, 0x81, 0x81, 0x42, 0x3C};
    static const uint8_t grays[4] = {0x10, 0x32, 0x54, 0x76};
    static const uint8_t gamma[15] = {1, 2, 3, 4, 6, 8, 10, 12, 14, 16, 18, 20, 22, 24, 28};

    lcd.clear(0);                                   // Clear framebuffer, (gray=0)
    lcd.fill(3);                                    // Fill framebuffer, (gray=15)
    lcd.set_pixel(64, 64, 15);                      // Set pixel, (x, y, gray=15)
    PRINT("pixel(64,64) = %u\n", lcd.get_pixel(64, 64));  // Read framebuffer pixel, (x, y) -> gray 0..15
    lcd.draw_line(0, 0, 127, 127, 15);              // Draw line, (x0, y0, x1, y1, gray=15)
    lcd.draw_rect(10, 10, 50, 30, 12, false);       // Draw rectangle, (x, y, w, h, gray=15, fill=false)
    lcd.draw_rect(70, 10, 50, 30, 8, true);         // Draw filled rectangle, (x, y, w, h, gray=15, fill=false)
    lcd.blit(10, 60, ring, sizeof(ring), 8, 8, 15); // Copy 1-bpp bitmap, (x, y, data, len, w, h, gray=15)
    lcd.blit_gray(30, 60, grays, sizeof(grays), 8, 1);  // Copy 4-bpp bitmap, (x, y, data, len, w, h)
    lcd.show();                                     // Send framebuffer to the display, ()
    lcd.draw_rect(100, 100, 20, 20, 15, true);
    lcd.show_region(100, 100, 20, 20);              // Send a window only, (x, y, w, h)

    lcd.set_contrast(0x40);                         // Set contrast, (value 0..255)
    lcd.set_invert(true);                           // Invert display, (on)
    DELAY_MS(500);
    lcd.set_invert(false);
    lcd.set_all_on(1);                              // Test modes, (mode 0 normal, 1 all GS15, 2 all GS0)
    DELAY_MS(500);
    lcd.set_all_on(0);
    lcd.set_flip(true, false);                      // Mirror the picture, (horizontal, vertical)
    DELAY_MS(500);
    lcd.set_flip(false, false);
    lcd.set_remap(0x00);                            // Raw re-map byte, (value)
    lcd.set_start_line(0);                          // Display start line, (line 0..127)
    lcd.set_display_offset(0);                      // Display offset, (offset 0..127)
    lcd.set_multiplex(128);                         // Multiplex ratio, (ratio 16..128)
    lcd.set_clock(1, 0);                            // Clock, (divide 1..16, osc 0..15)
    lcd.set_phase_length(4, 7);                     // Phase lengths, (phase1 1..15, phase2 1..15)
    lcd.set_second_precharge(false, 4);             // Second pre-charge, (enable, period 1..15)
    lcd.set_precharge_voltage(5);                   // Pre-charge voltage, (value 0..8)
    lcd.set_vcomh(5);                               // VCOMH level, (value 0..7)
    lcd.set_gray_table(gamma);                      // Gray table, (15 strictly increasing widths 1..63, or nullptr)
    lcd.set_gray_table(nullptr);                    // Linear gray table
    lcd.set_vdd_regulator(true);                    // VDD regulator, (internal)
    lcd.set_external_vsl(false);                    // External VSL, (external)
    lcd.set_gpio(2);                                // GPIO pins, (mode 0..3)
    lcd.set_command_lock(false);                    // Command lock, (lock)
    static const uint8_t nop[1] = {0x84};
    lcd.send_command(nop, sizeof(nop));             // Raw command bytes, (bytes, len)
    lcd.set_display(true);                          // Display on/off, (on)

    lcd.set_scroll_horizontal(true, 0, 127, 0, 0, 63);  // Scroll setup, (right, start_row, end_row, interval 0..7, start_col=0, end_col=63)
    lcd.scroll_start();                             // Start scrolling, ()
    DELAY_MS(3000);
    lcd.scroll_stop();                              // Stop scrolling and rewrite the RAM, ()
    lcd.sleep(true);                                // Enter sleep, (deep=true)
    DELAY_MS(1000);
    lcd.wake();                                     // Leave sleep, ()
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
    static I2CConnection conn(Wire, TEST_ADDR);     // Create I2C connection, (wire, addr=0x3C)
    static SSD1327Full lcd(conn);                    // Create SSD1327 driver, (connection, width=128, height=128, remap=0x00)
    if (!lcd.valid()) {
        PRINT("SSD1327 init failed\n");
        return;
    }
    run(lcd);
}

void loop() {}
#endif
