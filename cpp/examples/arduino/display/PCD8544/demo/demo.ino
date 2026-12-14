// PCD8544 demo example: 84 x 48 Nokia 5110 LCD module, Arduino
// Wiring: DIN=MOSI, CLK=SCK, CE=10, DC=9, RST=8.
// Demo: bouncing ball, contrast sweep, inversion and power-down.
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
    // --- Bounce a ball inside a border for 10 s at about 5 frames per second ---
    // This LCD responds slowly, so a higher frame rate would only smear the ball.
    lcd.clear();                                            // Clear framebuffer, () → void
    lcd.draw_rect(0, 0, 84, 48);                            // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
    int16_t bx = 10, by = 8, dx = 3, dy = 2;
    for (int frame = 0; frame < 50; frame++) {
        lcd.draw_rect(bx, by, 4, 4, false, true);           // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
        if (bx + dx < 1 || bx + dx > 79) dx = -dx;
        if (by + dy < 1 || by + dy > 43) dy = -dy;
        bx += dx;
        by += dy;
        lcd.draw_rect(bx, by, 4, 4, true, true);            // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
        lcd.show();                                         // Send framebuffer to the display, () → void
        DELAY_MS(200);
    }

    // --- Sweep the contrast 10 steps below to 10 steps above the start value and back ---
    const int start = 60;
    for (int i = 0; i <= 40; i++) {
        const int offset = i <= 10 ? -i : i <= 30 ? i - 20 : 40 - i;
        int value = start + offset;
        if (value < 0) value = 0;
        if (value > 90) value = 90;
        lcd.set_contrast(static_cast<uint8_t>(value));      // Set LCD voltage VOP, (value 0..90) → bool
        DELAY_MS(150);
    }

    // --- Invert twice, then power down with a blank RAM ---
    for (int i = 0; i < 2; i++) {
        lcd.set_invert(true);                               // Invert display, (on) → void
        DELAY_MS(400);
        lcd.set_invert(false);                              // Invert display, (on) → void
        DELAY_MS(400);
    }
    lcd.sleep();                                            // Enter power-down, () → void
    PRINT("done\n");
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
