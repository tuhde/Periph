// ST7565 complete example: 128 x 64 monochrome LCD module (EA DOGM128 or similar), Arduino
// Wiring: SI=MOSI, SCL=SCK, CS1B=10, A0=9, RSTB=8.
// Complete: every Full method - drawing, icons, contrast, modes, flip, scroll, power.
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

OutputPinArduino cs(10);                            // Create CS# pin, (pin)
OutputPinArduino dc(9);                             // Create D/C# pin, (pin)
OutputPinArduino res(8);                            // Create RES# pin, (pin)
DisplayConnection connection(SPI, &cs, &dc, &res, nullptr, SPISettings(4000000, MSBFIRST, SPI_MODE0));  // Create display connection, (spi, cs, dc, res, busy, settings, wireMode=kSimplex)

static void run(ST7565Full<DisplayConnection>& lcd) {
    // Framebuffer drawing: everything is composed in RAM and sent with show().
    lcd.clear();                                            // Clear framebuffer, () → void
                                                            // the panel is unchanged until show()
    lcd.fill(true);                                         // Fill framebuffer, (on=true) → void
                                                            // sets (or clears) every pixel
    lcd.fill(false);                                        // Fill framebuffer, (on=true) → void
    lcd.draw_rect(0, 0, 128, 64);                           // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
    lcd.draw_line(0, 0, 127, 63);                           // Draw line, (x0, y0, x1, y1, on=true) → void
                                                            // Bresenham line into the framebuffer
    lcd.draw_rect(10, 10, 30, 20, true, true);              // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
                                                            // filled rectangle
    lcd.set_pixel(64, 32, true);                            // Set pixel, (x, y, on=true) → void
    bool lit = lcd.get_pixel(64, 32);                       // Read framebuffer pixel, (x, y) → bool
                                                            // reads the framebuffer, not the panel
    static const uint8_t icon[8] = {0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42};
    lcd.blit(100, 16, icon, sizeof(icon));                  // Copy bitmap, (x, y multiple of 8, columns, len, height_pages=1) → bool
    lcd.show();                                             // Send framebuffer to the display, () → void
    DELAY_MS(2000);
    lcd.show_page(2);                                       // Send one framebuffer page, (page 0..7) → void
                                                            // cheaper partial update of 8 rows
    static const uint8_t icons[128] = {0};
    lcd.write_icons(icons, sizeof(icons));                  // Write the icon line, (columns, len=width) → bool
                                                            // RAM page 8; modules without an icon line show nothing

    // Contrast: the ratio is the coarse control, the electronic volume the fine one.
    lcd.set_contrast(30);                                   // Set electronic volume, (value 0..63) → bool
    lcd.set_regulation_ratio(6.0f);                         // Set regulator resistor ratio, (ratio 3.0..6.5 step 0.5) → bool
    lcd.set_bias(7);                                        // Set LCD bias, (7 or 9) → bool
                                                            // 1/7 bias, used by some modules
    DELAY_MS(1000);
    lcd.set_bias(9);                                        // Set LCD bias, (7 or 9) → bool
    lcd.set_regulation_ratio(6.5f);                         // Set regulator resistor ratio, (ratio 3.0..6.5 step 0.5) → bool
    lcd.set_contrast(22);                                   // Set electronic volume, (value 0..63) → bool
    lcd.set_booster(4);                                     // Set booster level, (4, 5 or 6) → bool
                                                            // on the ST7565R it must match the capacitor wiring
    lcd.set_power(true, true, true);                        // Power control, (booster, regulator, follower) → void

    // Display modes and orientation.
    lcd.set_invert(true);                                   // Invert display, (on) → void
                                                            // RAM is unchanged
    DELAY_MS(1000);
    lcd.set_invert(false);                                  // Invert display, (on) → void
    lcd.set_all_on(true);                                   // Force all pixels on, (on) → void
                                                            // RAM is kept
    DELAY_MS(1000);
    lcd.set_all_on(false);                                  // Force all pixels on, (on) → void
    lcd.set_flip(true, true);                               // Mirror display, (horizontal, vertical) → void
                                                            // relative to the constructor orientation; rewrites the picture
    DELAY_MS(1500);
    lcd.set_flip(false, false);                             // Mirror display, (horizontal, vertical) → void
    for (uint8_t line = 0; line < 64; line += 2) {
        lcd.set_start_line(line);                           // Scroll the image up, (line 0..63) → void
        DELAY_MS(50);
    }
    lcd.set_start_line(0);                                  // Scroll the image up, (line 0..63) → void

    // Power, maintenance and raw commands.
    lcd.set_display(false);                                 // Display on/off, (on) → void
                                                            // RAM and settings are kept
    DELAY_MS(1000);
    lcd.set_display(true);                                  // Display on/off, (on) → void
    lcd.sleep();                                            // Enter power save, () → void
                                                            // allow 250 ms before removing power
    DELAY_MS(1000);
    lcd.wake();                                             // Leave power save, () → void
    lcd.refresh();                                          // Refresh the controller, () → void
                                                            // software reset, every cached setting again, then the picture
    const uint8_t nop = 0xE3;
    lcd.send_command(&nop, 1);                              // Send raw command stream, (bytes, len) → void
    // lcd.set_n_line(13);       // N-line inversion, (lines 0..32) → bool — ST7567A classes only
    // lcd.set_high_power(true); // High-power mode, (on) → void — ST7567A classes only
    PRINT("pixel read back: %d\n", lit ? 1 : 0);
}

void setup() {
    Serial.begin(115200);
    delay(2000);
    SPI.begin();
    static ST7565Full<DisplayConnection> lcd(connection);  // Create ST7565 driver, (connection, width=128, height=64, column_offset=4, bias=9, regulation_ratio=6.5, contrast=22, ...)
    if (!lcd.valid()) {
        PRINT("ST7565 init failed (check wiring)\n");
        return;
    }
    run(lcd);
}

void loop() {}
