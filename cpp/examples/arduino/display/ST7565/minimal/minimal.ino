// ST7565 minimal example: 128 x 64 monochrome LCD module (EA DOGM128 or similar), Arduino
// Wiring: SI=MOSI, SCL=SCK, CS1B=10, A0=9, RSTB=8.
// Minimal use: a border and a diagonal on the 128 x 64 panel.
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

static void run(ST7565Minimal<DisplayConnection>& lcd) {
    lcd.clear();                                            // Clear framebuffer, () → void
    for (int16_t x = 0; x < 128; x++) {
        lcd.set_pixel(x, 0);                                // Set pixel, (x 0..127, y 0..63, on=true) → void
        lcd.set_pixel(x, 63);                               // Set pixel, (x 0..127, y 0..63, on=true) → void
        lcd.set_pixel(x, x / 2);                            // Set pixel, (x 0..127, y 0..63, on=true) → void
    }
    for (int16_t y = 0; y < 64; y++) {
        lcd.set_pixel(0, y);                                // Set pixel, (x 0..127, y 0..63, on=true) → void
        lcd.set_pixel(127, y);                              // Set pixel, (x 0..127, y 0..63, on=true) → void
    }
    lcd.show();                                             // Send framebuffer to the display, () → void
    PRINT("done\n");
}

void setup() {
    Serial.begin(115200);
    delay(2000);
    SPI.begin();
    static ST7565Minimal<DisplayConnection> lcd(connection);  // Create ST7565 driver, (connection, width=128, height=64, column_offset=4, bias=9, regulation_ratio=6.5, contrast=22, ...)
    if (!lcd.valid()) {
        PRINT("ST7565 init failed (check wiring)\n");
        return;
    }
    run(lcd);
}

void loop() {}
