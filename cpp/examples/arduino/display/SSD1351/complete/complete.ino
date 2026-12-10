#if defined(__AVR__)
// The 32 768-byte framebuffer does not fit an AVR board.
void setup() {}
void loop() {}
#else
// SSD1351 complete example: Waveshare 1.5inch RGB OLED, Arduino (128 x 128 RGB565, 32 768 bytes: needs a board with more than 32 KB RAM)
// Wiring: DIN=MOSI, CLK=SCK, CS=10, DC=9, RST=8 (no BUSY line).
// Complete: every Full method — software drawing, partial update, contrast and master contrast, display modes, flip and colour order, start line, timing and pre-charge settings, gray table, scrolling and sleep.
#include <stdarg.h>
#include <stdio.h>
#include <SPI.h>
#include <Periph.h>


static void PRINT(const char* fmt, ...) {
    char buf[96];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(buf, sizeof(buf), fmt, ap);
    va_end(ap);
    Serial.print(buf);
}
#define DELAY_MS(ms) delay(ms)
#define NOW_MS() ((uint32_t)millis())

static uint8_t frameBuffer[128 * 128 * 2];

OutputPinArduino cs(10);                            // Create CS# pin, (pin)
OutputPinArduino dc(9);                             // Create D/C# pin, (pin)
OutputPinArduino res(8);                            // Create RES# pin, (pin)
DisplayConnection connection(SPI, &cs, &dc, &res, nullptr);  // Create display connection, (spi, cs, dc, res, busy, settings, wireMode=kSimplex)
SSD1351Full<DisplayConnection> oled(connection, frameBuffer, sizeof(frameBuffer));  // Create SSD1351 driver, (connection, buffer, buffer_size, width=128, height=128, remap=0x44)

static void run(SSD1351Full<DisplayConnection>& oled) {
    typedef SSD1351Full<DisplayConnection> Chip;
    oled.clear(Chip::BLACK);                        // Fill framebuffer, (color=BLACK)
                                                    // sets every pixel; the display is unchanged until show()
    oled.fill(Chip::BLUE);                          // Fill framebuffer, (color)
    oled.draw_rect(0, 0, 128, 128, Chip::WHITE);    // Software rectangle, (x, y, w, h, color, fill=false)
                                                    // outline into the framebuffer
    oled.draw_rect(8, 8, 40, 30, Chip::RED, true);  // Software rectangle, (x, y, w, h, color, fill=false)
    oled.draw_line(0, 0, 127, 127, Chip::GREEN);    // Software line, (x0, y0, x1, y1, color)
                                                    // Bresenham diagonal; the chip has no drawing engine
    oled.draw_line(0, 127, 127, 0, Chip::CYAN);     // Software line, (x0, y0, x1, y1, color)
    uint8_t sprite[8 * 8 * 2];
    for (int i = 0; i < 64; i++) {
        uint16_t px = (((i / 8) + (i % 8)) & 1) ? Chip::YELLOW : Chip::MAGENTA;
        sprite[2 * i] = static_cast<uint8_t>(px >> 8);
        sprite[2 * i + 1] = static_cast<uint8_t>(px);
    }
    oled.blit(90, 10, sprite, 8, 8);                // Copy RGB565 bitmap, (x, y, data, w, h)
                                                    // two bytes per pixel, high byte first
    oled.set_pixel(64, 64, Chip::WHITE);            // Set pixel, (x, y, color=WHITE)
    uint16_t c = oled.get_pixel(64, 64);            // Read framebuffer pixel, (x, y) → int RGB565
    PRINT("pixel 0x%04X\n", c);
    oled.show();                                    // Send framebuffer, () → None
                                                    // windows 0..127 x 0..127 then one 0x5C write of 32768 bytes
    DELAY_MS(2000);

    oled.fill(Chip::BLACK);                         // Fill framebuffer, (color)
    oled.draw_rect(40, 40, 48, 48, Chip::WHITE, true);  // Software rectangle, (x, y, w, h, color, fill=false)
    oled.show_region(32, 32, 64, 64);               // Send region, (x, y, w, h)
                                                    // only the rows of the window are transferred
    DELAY_MS(2000);

    oled.set_display_mode(Chip::MODE_INVERSE);      // Display mode, (mode)
    DELAY_MS(1500);
    oled.set_display_mode(Chip::MODE_ON);           // Display mode, (mode)
    DELAY_MS(1000);
    oled.set_display_mode(Chip::MODE_OFF);          // Display mode, (mode)
    DELAY_MS(1000);
    oled.set_display_mode(Chip::MODE_NORMAL);       // Display mode, (mode)

    oled.set_contrast(0x30, 0x30, 0x30);            // Channel contrast, (a, b, c) 0..255
    DELAY_MS(1000);
    oled.set_contrast(0x8A, 0x51, 0x8A);            // Channel contrast, (a, b, c) 0..255
    oled.set_master_contrast(4);                    // Master contrast, (n 1..16) n/16
    DELAY_MS(1000);
    oled.set_master_contrast(16);                   // Master contrast, (n 1..16) n/16

    oled.set_flip(true, false);                     // Mirror, (horizontal, vertical)
    oled.show();                                    // Send framebuffer, () → None
    DELAY_MS(1500);
    oled.set_flip(false, false);                    // Mirror, (horizontal, vertical)
    oled.set_color_order(false);                    // Colour sequence, (bgr)
    oled.show();                                    // Send framebuffer, () → None
    DELAY_MS(1500);
    oled.set_color_order(true);                     // Colour sequence, (bgr)
    oled.set_start_line(32);                        // RAM row shown at COM0, (line 0..127)
    DELAY_MS(1000);
    oled.set_start_line(0);                         // RAM row shown at COM0, (line 0..127)
    oled.set_display_offset(0);                     // Vertical COM shift, (offset 0..127)
    oled.set_multiplex(128);                        // Multiplex ratio, (ratio 16..128)
    oled.set_clock(0, 15);                          // Clock, (divide_code 0..10, osc 0..15)
    oled.set_phase_length(2, 8);                    // Phase lengths, (phase1, phase2)
    oled.set_second_precharge(8);                   // Second pre-charge, (period 1..15)
    oled.set_precharge_voltage(0x17);               // Pre-charge voltage, (value 0..31)
    oled.set_vcomh(5);                              // VCOMH, (value 0..7)
    oled.set_gray_linear();                         // Linear gray table, ()
    oled.set_vsl(false);                            // VSL source, (internal)
    oled.set_vdd_regulator(true);                   // VDD regulator, (internal)
    oled.set_gpio(0, 0);                            // GPIO modes, (gpio0, gpio1)
    oled.set_command_lock(false);                   // Command lock, (lock)

    oled.scroll_horizontal(true, 1, 0, 128, 1);     // Scroll setup, (right, columns, start_row, rows, interval 1..3)
    oled.scroll_start();                            // Start scrolling, ()
    DELAY_MS(4000);
    oled.scroll_stop();                             // Stop scrolling and redraw RAM, ()

    oled.sleep();                                   // Sleep, (deep=false)
    DELAY_MS(1000);
    oled.wake();                                    // Wake, ()
    oled.send_command(0xA6);                        // Raw command, (command, params, count)
    oled.display_off();                             // Display off, ()
    PRINT("done\n");
}

void setup() {
    Serial.begin(115200);
    delay(2000);
    SPI.begin();
    if (!oled.valid()) {
        PRINT("SSD1351 init failed (check wiring)\n");
        return;
    }
    run(oled);
}

void loop() {}
#endif
