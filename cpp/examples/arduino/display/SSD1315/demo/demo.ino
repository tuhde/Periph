// SSD1315 demo example: SSD1315 128 x 64 OLED, Arduino (3.3 V board)
// Wiring: SDA/SCL = the board's Wire pins (ESP32: TEST_SDA 8 / TEST_SCL 9); VDD = 3V3
// Module: 0.96" 128 x 64 OLED (SSD1315), I2C address 0x3C (SA0 = low) or 0x3D (SA0 = high); pull-ups 4.7 k to 3.3 V.
// Demo: a bouncing ball inside a border, a contrast fade, inverse flashes, hardware scroll and sleep.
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

static void run(SSD1315Full& lcd) {
    // --- Draw the border once ---
    // A one-pixel border around the 128 x 64 panel; the ball bounces inside it.
    lcd.clear();                                    // Clear framebuffer, ()
    lcd.draw_rect(0, 0, 128, 64);                   // Draw rectangle, (x, y, w, h, on=true, fill=false)
    lcd.show();                                     // Send framebuffer to the display, ()

    // --- Bounce a 6 x 6 ball at about 20 frames per second ---
    // The ball is erased and redrawn in the framebuffer, then the frame is sent with show().
    int16_t bx = 20, by = 12, dx = 3, dy = 2;
    for (int frame = 0; frame < 200; frame++) {
        lcd.draw_rect(bx, by, 6, 6, false, true);   // Draw rectangle, (x, y, w, h, on=true, fill=false)
        bx += dx;
        by += dy;
        if (bx < 2 || bx > 120) { dx = -dx; bx += 2 * dx; }
        if (by < 2 || by > 56) { dy = -dy; by += 2 * dy; }
        lcd.draw_rect(bx, by, 6, 6, true, true);    // Draw rectangle, (x, y, w, h, on=true, fill=false)
        lcd.show();                                 // Send framebuffer to the display, ()
        DELAY_MS(50);
    }

    // --- Fade the contrast down and back up ---
    // 255 -> 0 -> 255 in steps of 5 shows the full range of the segment drive current.
    for (int v = 255; v >= 0; v -= 5) {
        lcd.set_contrast(static_cast<uint8_t>(v));  // Set contrast, (value 0..255)
        DELAY_MS(20);
    }
    for (int v = 0; v <= 255; v += 5) {
        lcd.set_contrast(static_cast<uint8_t>(v));  // Set contrast, (value 0..255)
        DELAY_MS(20);
    }

    // --- Flash the inverse display twice ---
    for (int i = 0; i < 2; i++) {
        lcd.set_invert(true);                       // Invert display, (on)
        DELAY_MS(400);
        lcd.set_invert(false);                      // Invert display, (on)
        DELAY_MS(400);
    }

    // --- Hardware scroll ---
    // The scroll engine moves all eight pages right in the controller without re-sending any data;
    // RAM access is prohibited while it runs, so it is stopped before the next show().
    lcd.set_scroll_horizontal(true, 0, 7, 7);       // Set horizontal scroll, (right, start_page, end_page, interval 0..7)
    lcd.scroll_start();                             // Start scrolling, ()
    DELAY_MS(5000);
    lcd.scroll_stop();                              // Stop scrolling, ()

    // A diagonal scroll moves one row vertically per step in addition.
    lcd.set_scroll_vertical(true, 0, 7, 7, 1);      // Set diagonal scroll, (right, start_page, end_page, interval 0..7, rows 1..63)
    lcd.scroll_start();                             // Start scrolling, ()
    DELAY_MS(5000);
    lcd.scroll_stop();                              // Stop scrolling, ()

    // --- Fade and blink (SSD1315) ---
    // The fade engine dims the whole display without touching the RAM; "off" restores the RAM output.
    lcd.set_fade(SSD1315_FADE_BLINK, 4);            // Fade out / blink, (mode off|fade|blink, interval 0..15)
    DELAY_MS(5000);
    lcd.set_fade(SSD1315_FADE_OFF, 0);              // Fade out / blink, (mode off|fade|blink, interval 0..15)

    // --- Content-scroll marquee ---
    // scroll_content moves the RAM content of the window (pages 2..5, columns 8..120) one column per call;
    // the bars are drawn once, the chip does the marching. The incoming column would be written at the edge by the caller.
    lcd.clear();                                    // Clear framebuffer, ()
    lcd.draw_rect(0, 0, 128, 64);                   // Draw rectangle, (x, y, w, h, on=true, fill=false)
    lcd.draw_rect(24, 16, 12, 32, true, true);      // Draw rectangle, (x, y, w, h, on=true, fill=false)
    lcd.draw_rect(56, 16, 12, 32, true, true);      // Draw rectangle, (x, y, w, h, on=true, fill=false)
    lcd.draw_rect(88, 16, 12, 32, true, true);      // Draw rectangle, (x, y, w, h, on=true, fill=false)
    lcd.show();                                     // Update display, () → bool
    for (int i = 0; i < 40; i++) {
        lcd.scroll_content(false, 2, 5, 8, 120);    // Scroll RAM content one column, (right, start_page, end_page, start_col, end_col)
        DELAY_MS(50);
    }

    // --- Zoom ---
    // Zoom shows rows 0..31 on two display rows each and needs the alternative COM configuration.
    lcd.set_com_config(true);                       // Set COM pin configuration, (alternative, remap=false)
    lcd.set_zoom(true);                             // Zoom in, (on)
    DELAY_MS(2000);
    lcd.set_zoom(false);                            // Zoom in, (on)

    // --- Power down ---
    // Sleep turns the display off; RAM and registers are kept.
    lcd.sleep();                                    // Enter sleep, ()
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
    static I2CConnection conn(Wire, TEST_ADDR);                   // Create I2C connection, (wire, addr=0x3C)
    static SSD1315Full lcd(conn);  // Create SSD1315 driver, (connection, width=128, height=64, external_vcc=false, internal_iref=-1)
    if (!lcd.valid()) {
        PRINT("SSD1315 init failed\n");
        return;
    }
    run(lcd);
}

void loop() {}
