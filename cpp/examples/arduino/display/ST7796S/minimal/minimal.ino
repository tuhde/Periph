// ST7796S minimal example: 320 x 480 TFT module, Arduino (no framebuffer: also runs on AVR)
// Wiring: SDA=MOSI, SCL=SCK, CS=10, DC=9, RES=8, BL=7 (no BUSY line).
// Minimal use: fill, rectangle, pixel and a changing colour block.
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
OutputPinArduino bl(7);                             // Create backlight pin, (pin)
DisplayConnection connection(SPI, &cs, &dc, &res, nullptr, SPISettings(15000000, MSBFIRST, SPI_MODE0));  // Create display connection, (spi, cs, dc, res, busy, settings, wireMode=kSimplex)

static void run(ST7796SMinimal<DisplayConnection>& tft) {
    tft.fill(tft.BLUE);                                     // Fill screen, (color) → void
    tft.fill_rect(40, 40, 160, 100, tft.RED);                // Fill rectangle, (x, y, w, h, color) → void
    tft.draw_pixel(160, 240, tft.WHITE);                    // Set one pixel, (x, y, color) → void

    for (uint16_t n = 0; n < 256; n += 8) {
        uint16_t color = tft.color565(n, 255 - n, 128);     // Pack RGB888, (r, g, b) → uint16_t RGB565
        tft.fill_rect(40, 180, 240, 60, color);             // Fill rectangle, (x, y, w, h, color) → void
        DELAY_MS(50);
    }
    PRINT("done\n");
}

void setup() {
    Serial.begin(115200);
    delay(2000);
    SPI.begin();
    connection.setBacklightPin(&bl);                // Attach backlight, (bl)
    static ST7796SMinimal<DisplayConnection> tft(connection);  // Create ST7796S driver, (connection, rotation=0, mirror_x=true, invert=false, bgr=true)
    if (!tft.valid()) {
        PRINT("ST7796S init failed (check wiring)\n");
        return;
    }
    run(tft);
}

void loop() {}
