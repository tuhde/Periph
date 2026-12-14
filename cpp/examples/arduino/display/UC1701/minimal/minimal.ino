// UC1701 minimal example: 102 x 64 monochrome LCD module (EA DOGS102), Arduino
// Wiring: SDA=MOSI, SCK=SCK, CS0=10, CD=9, RST=8.
// Minimal use: a border and a diagonal on the 102 x 64 panel.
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

static void run(UC1701Minimal<DisplayConnection>& lcd) {
    lcd.clear();                                            // Clear framebuffer, () → void
    for (int16_t x = 0; x < 102; x++) {
        lcd.set_pixel(x, 0);                                // Set pixel, (x 0..101, y 0..63, on=true) → void
        lcd.set_pixel(x, 63);                               // Set pixel, (x 0..101, y 0..63, on=true) → void
        lcd.set_pixel(x, x / 2);                            // Set pixel, (x 0..101, y 0..63, on=true) → void
    }
    for (int16_t y = 0; y < 64; y++) {
        lcd.set_pixel(0, y);                                // Set pixel, (x 0..101, y 0..63, on=true) → void
        lcd.set_pixel(101, y);                              // Set pixel, (x 0..101, y 0..63, on=true) → void
    }
    lcd.show();                                             // Send framebuffer to the display, () → void
    PRINT("done\n");
}

void setup() {
    Serial.begin(115200);
    delay(2000);
    SPI.begin();
    static UC1701Minimal<DisplayConnection> lcd(connection);  // Create UC1701 driver, (connection, width=102, height=64, column_offset=30, bias=9, resistor_ratio=7, contrast=16, ...)
    if (!lcd.valid()) {
        PRINT("UC1701 init failed (check wiring)\n");
        return;
    }
    run(lcd);
}

void loop() {}
