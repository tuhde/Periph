// ST7565 demo example: 128 x 64 monochrome LCD module (EA DOGM128 or similar), Arduino
// Wiring: SI=MOSI, SCL=SCK, CS1B=10, A0=9, RSTB=8.
// Demo: bouncing ball, contrast sweep, inversion, rotation, scroll and power save.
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
    // --- Bounce a ball inside a border for 10 s at about 10 frames per second ---
    // LCDs respond slowly, so a higher frame rate would only smear the ball.
    lcd.clear();                                            // Clear framebuffer, () → void
    lcd.draw_rect(0, 0, 128, 64);                           // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
    int16_t bx = 20, by = 12, dx = 3, dy = 2;
    for (int frame = 0; frame < 100; frame++) {
        lcd.draw_rect(bx, by, 6, 6, false, true);           // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
        if (bx + dx < 1 || bx + dx > 121) dx = -dx;
        if (by + dy < 1 || by + dy > 57) dy = -dy;
        bx += dx;
        by += dy;
        lcd.draw_rect(bx, by, 6, 6, true, true);            // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
        lcd.show();                                         // Send framebuffer to the display, () → void
        DELAY_MS(100);
    }

    // --- Sweep the contrast 16 steps below and above the start value and back ---
    const int start = 22;
    for (int i = 0; i <= 64; i++) {
        const int offset = i <= 16 ? -i : i <= 48 ? i - 32 : 64 - i;
        int value = start + offset;
        if (value < 0) value = 0;
        if (value > 63) value = 63;
        lcd.set_contrast(static_cast<uint8_t>(value));      // Set electronic volume, (value 0..63) → bool
        DELAY_MS(80);
    }

    // --- Invert twice, rotate by 180° and back ---
    for (int i = 0; i < 2; i++) {
        lcd.set_invert(true);                               // Invert display, (on) → void
        DELAY_MS(400);
        lcd.set_invert(false);                              // Invert display, (on) → void
        DELAY_MS(400);
    }
    lcd.set_flip(true, true);                               // Mirror display, (horizontal, vertical) → void
    DELAY_MS(1500);
    lcd.set_flip(false, false);                             // Mirror display, (horizontal, vertical) → void
    DELAY_MS(1500);

    // --- Hardware scroll, then power save ---
    // The start line moves the picture inside the controller, no data is sent again.
    for (int step = 0; step < 128; step++) {
        lcd.set_start_line(static_cast<uint8_t>(step < 64 ? step : 127 - step));// Scroll, (line 0..63) → void
        DELAY_MS(30);
    }
    lcd.sleep();                                            // Enter power save, () → void
    PRINT("done\n");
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
