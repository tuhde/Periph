// PCD8544 minimal example: 84 x 48 Nokia 5110 LCD module, Arduino
// Wiring: DIN=MOSI, CLK=SCK, CE=10, DC=9, RST=8.
// Minimal use: a border and a diagonal on the 84 x 48 panel.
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

static void run(PCD8544Minimal<DisplayConnection>& lcd) {
    lcd.clear();                                            // Clear framebuffer, () → void
    for (int16_t x = 0; x < 84; x++) {
        lcd.set_pixel(x, 0);                                // Set pixel, (x 0..83, y 0..47, on=true) → void
        lcd.set_pixel(x, 47);                               // Set pixel, (x 0..83, y 0..47, on=true) → void
        lcd.set_pixel(x, x / 2);                            // Set pixel, (x 0..83, y 0..47, on=true) → void
    }
    for (int16_t y = 0; y < 48; y++) {
        lcd.set_pixel(0, y);                                // Set pixel, (x 0..83, y 0..47, on=true) → void
        lcd.set_pixel(83, y);                               // Set pixel, (x 0..83, y 0..47, on=true) → void
    }
    lcd.show();                                             // Send framebuffer to the display, () → void
    PRINT("done\n");
}

void setup() {
    Serial.begin(115200);
    delay(2000);
    SPI.begin();
    static PCD8544Minimal<DisplayConnection> lcd(connection);  // Create PCD8544 driver, (connection, contrast=60 0..90, bias=3 0..7, temp_coefficient=0 0..3)
    if (!lcd.valid()) {
        PRINT("PCD8544 init failed (check wiring)\n");
        return;
    }
    run(lcd);
}

void loop() {}
