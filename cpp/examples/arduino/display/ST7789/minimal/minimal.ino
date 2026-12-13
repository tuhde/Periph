// ST7789 minimal example: 240 x 320 IPS TFT module, Arduino (no framebuffer: also runs on AVR)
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
DisplayConnection connection(SPI, &cs, &dc, &res, nullptr, SPISettings(32000000, MSBFIRST, SPI_MODE0));  // Create display connection, (spi, cs, dc, res, busy, settings, wireMode=kSimplex)

static void run(ST7789Minimal<DisplayConnection>& tft) {
    tft.fill(tft.BLUE);                                     // Fill screen, (color) → void
    tft.fill_rect(20, 20, 100, 60, tft.RED);                // Fill rectangle, (x, y, w, h, color) → void
    tft.draw_pixel(120, 160, tft.WHITE);                    // Set one pixel, (x, y, color) → void

    for (uint16_t n = 0; n < 256; n += 8) {
        uint16_t color = tft.color565(n, 255 - n, 128);     // Pack RGB888, (r, g, b) → uint16_t RGB565
        tft.fill_rect(20, 100, 200, 40, color);             // Fill rectangle, (x, y, w, h, color) → void
        DELAY_MS(50);
    }
    PRINT("done\n");
}

void setup() {
    Serial.begin(115200);
    delay(2000);
    SPI.begin();
    connection.setBacklightPin(&bl);                // Attach backlight, (bl)
    static ST7789Minimal<DisplayConnection> tft(connection);  // Create ST7789 driver, (connection, width=240, height=320, x_offset=-1, y_offset=-1, rotation=0, invert=true, bgr=false)
    if (!tft.valid()) {
        PRINT("ST7789 init failed (check wiring)\n");
        return;
    }
    run(tft);
}

void loop() {}
