// PCD8544 complete example: 84 x 48 Nokia 5110 LCD module, Arduino
// Wiring: DIN=MOSI, CLK=SCK, CE=10, DC=9, RST=8.
// Complete: every Full method - drawing, contrast, modes, power-down.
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

static void run(PCD8544Full<DisplayConnection>& lcd) {
    // Contrast troubleshooting: blank screen → VOP too low, solid black → too high; adjust
    // contrast first, then bias (many Nokia modules use bias 4).

    // Framebuffer drawing: everything is composed in RAM and sent with show().
    lcd.clear();                                            // Clear framebuffer, () → void
                                                            // the panel is unchanged until show()
    lcd.fill(true);                                         // Fill framebuffer, (on=true) → void
                                                            // sets (or clears) every pixel
    lcd.fill(false);                                        // Fill framebuffer, (on=true) → void
    lcd.draw_rect(0, 0, 84, 48);                            // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
    lcd.draw_line(0, 0, 83, 47);                            // Draw line, (x0, y0, x1, y1, on=true) → void
                                                            // Bresenham line into the framebuffer
    lcd.draw_rect(6, 6, 20, 14, true, true);                // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
                                                            // filled rectangle
    lcd.set_pixel(42, 24, true);                            // Set pixel, (x, y, on=true) → void
    bool lit = lcd.get_pixel(42, 24);                       // Read framebuffer pixel, (x, y) → bool
                                                            // reads the framebuffer, not the panel
    static const uint8_t icon[8] = {0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42};
    lcd.blit(60, 16, icon, sizeof(icon));                   // Copy bitmap, (x, y multiple of 8, columns, len, height_pages=1) → bool
    lcd.show();                                             // Send framebuffer to the display, () → void
    DELAY_MS(2000);
    lcd.show_page(2);                                       // Send one framebuffer bank, (page 0..5) → void
                                                            // cheaper partial update of 8 rows

    // LCD drive: contrast (VOP) first, bias second.
    lcd.set_contrast(70);                                   // Set LCD voltage VOP, (value 0..90) → bool
                                                            // VLCD = 3.06 V + VOP * 0.06 V; 0 switches the generator off
    DELAY_MS(1000);
    lcd.set_contrast(60);                                   // Set LCD voltage VOP, (value 0..90) → bool
    lcd.set_bias(4);                                        // Set bias system, (bias 0..7) → bool
                                                            // 1/(11 - bias)
    DELAY_MS(1000);
    lcd.set_bias(3);                                        // Set bias system, (bias 0..7) → bool
    lcd.set_temp_coefficient(2);                            // Set VLCD temperature coefficient, (tc 0..3) → bool
                                                            // about 1, 9, 17, 24 mV/K
    lcd.set_temp_coefficient(0);                            // Set VLCD temperature coefficient, (tc 0..3) → bool

    // Display modes.
    lcd.set_invert(true);                                   // Invert display, (on) → void
                                                            // RAM is unchanged
    DELAY_MS(1000);
    lcd.set_invert(false);                                  // Invert display, (on) → void
    lcd.set_all_on(true);                                   // Force all segments on, (on) → void
                                                            // RAM is kept
    DELAY_MS(1000);
    lcd.set_all_on(false);                                  // Force all segments on, (on) → void
    lcd.set_display(false);                                 // Display on/off, (on) → void
                                                            // off blanks the panel; RAM and settings are kept
    DELAY_MS(1000);
    lcd.set_display(true);                                  // Display on/off, (on) → void

    // Power, maintenance and raw commands.
    lcd.sleep();                                            // Enter power-down, () → void
                                                            // blanks and zeroes the display RAM, keeps the framebuffer
    DELAY_MS(1000);
    lcd.wake();                                             // Leave power-down, () → void
                                                            // rewrites the RAM from the framebuffer
    lcd.refresh();                                          // Reset and restore the controller, () → void
                                                            // hardware reset, every cached setting, the picture
    const uint8_t nop = 0x00;
    lcd.send_command(&nop, 1);                              // Send raw command bytes, (bytes, len) → void
                                                            // leave the basic instruction set selected
    PRINT("pixel read back: %d\n", lit ? 1 : 0);
}

void setup() {
    Serial.begin(115200);
    delay(2000);
    SPI.begin();
    static PCD8544Full<DisplayConnection> lcd(connection);  // Create PCD8544 driver, (connection, contrast=60 0..90, bias=3 0..7, temp_coefficient=0 0..3)
    if (!lcd.valid()) {
        PRINT("PCD8544 init failed (check wiring)\n");
        return;
    }
    run(lcd);
}

void loop() {}
