// GC9A01 demo example: round 240 x 240 TFT module, Arduino (no framebuffer: also runs on AVR)
// Wiring: SDA=MOSI, SCL=SCK, CS=10, DC=9, RES=8, BL=7 (no BUSY line).
// Analogue gauge: three colour bands, ticks every 6 degrees, a needle sweeping 270 degrees and an
// L mark left of the top centre (on the right means a wrong mirror_x); all four rotations.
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
DisplayConnection connection(SPI, &cs, &dc, &res, nullptr, SPISettings(10000000, MSBFIRST, SPI_MODE0));  // Create display connection, (spi, cs, dc, res, busy, settings, wireMode=kSimplex)

// sin(0), sin(3), ... sin(90 degrees), scaled by 1000
static const int16_t SIN_TABLE[31] = {0, 52, 105, 156, 208, 259, 309, 358, 407, 454, 500, 545, 588, 629, 669, 707,
                                      743, 777, 809, 839, 866, 891, 914, 934, 951, 966, 978, 988, 995, 999, 1000};

// 1000 * sin(deg) for multiples of 3 degrees.
static int32_t sin1000(int16_t deg) {
    deg %= 360;
    int32_t sign = 1;
    if (deg >= 180) {
        deg -= 180;
        sign = -1;
    }
    if (deg > 90) deg = 180 - deg;
    return sign * SIN_TABLE[deg / 3];
}

// Screen position `radius` pixels from the centre, clockwise from 12 o'clock.
static void point(int16_t deg, int16_t radius, int16_t& x, int16_t& y) {
    x = static_cast<int16_t>(120 + radius * sin1000(deg) / 1000);
    y = static_cast<int16_t>(120 - radius * sin1000(deg + 90) / 1000);
}

// Filled circle around the centre, one rectangle per row.
static void disc(GC9A01Full<DisplayConnection>& tft, int16_t radius, uint16_t color) {
    int32_t x = radius;
    for (int16_t dy = 0; dy <= radius; dy++) {
        while (x * x + static_cast<int32_t>(dy) * dy > static_cast<int32_t>(radius) * radius) x--;
        tft.fill_rect(120 - x, 120 - dy, 2 * x + 1, 1, color);  // Fill rectangle, (x, y, w, h, color) → void
        tft.fill_rect(120 - x, 120 + dy, 2 * x + 1, 1, color);  // Fill rectangle, (x, y, w, h, color) → void
    }
}

// Colour bands, ticks and the L mark.
static void face(GC9A01Full<DisplayConnection>& tft) {
    disc(tft, 119, tft.RED);
    disc(tft, 112, tft.YELLOW);
    disc(tft, 105, tft.GREEN);
    disc(tft, 98, tft.BLACK);
    for (int16_t deg = 0; deg < 360; deg += 6) {
        int16_t x0, y0, x1, y1;
        point(deg, deg % 30 == 0 ? 82 : 90, x0, y0);
        point(deg, 96, x1, y1);
        tft.draw_line(x0, y0, x1, y1, tft.WHITE);           // Line, (x0, y0, x1, y1, color) → void
    }
    tft.fill_rect(92, 44, 4, 20, tft.CYAN);                 // Fill rectangle, (x, y, w, h, color) → void
    tft.fill_rect(92, 60, 12, 4, tft.CYAN);                 // Fill rectangle, (x, y, w, h, color) → void
}

static void run(GC9A01Full<DisplayConnection>& tft) {
    uint32_t start = NOW_MS();
    tft.fill(tft.BLACK);                                    // Fill screen, (color) → void
    PRINT("full-screen fill: %lu ms\n", static_cast<unsigned long>(NOW_MS() - start));

    for (uint8_t rotation = 0; rotation < 4; rotation++) {
        tft.set_rotation(rotation);                         // Orientation, (rotation 0..3) → void
        face(tft);
        int16_t old_x = 120, old_y = 120;
        // 0 % is at -135 degrees from 12 o'clock, 100 % at +135 degrees
        for (int16_t i = 0; i <= 180; i++) {
            int16_t step = i <= 90 ? i : 180 - i;
            int16_t x, y;
            point(225 + 3 * step, 54, x, y);
            tft.draw_line(120, 120, old_x, old_y, tft.BLACK);  // Line, (x0, y0, x1, y1, color) → void
            tft.draw_line(120, 120, x, y, tft.WHITE);       // Line, (x0, y0, x1, y1, color) → void
            old_x = x;
            old_y = y;
            disc(tft, 6, tft.RED);
            DELAY_MS(10);
        }
        DELAY_MS(1000);
    }

    tft.sleep();                                            // Sleep, () → void
    PRINT("done\n");
}

void setup() {
    Serial.begin(115200);
    delay(2000);
    SPI.begin();
    connection.setBacklightPin(&bl);                // Attach backlight, (bl)
    static GC9A01Full<DisplayConnection> tft(connection);  // Create GC9A01 driver, (connection, rotation=0, mirror_x=true, invert=true, bgr=true)
    if (!tft.valid()) {
        PRINT("GC9A01 init failed (check wiring)\n");
        return;
    }
    run(tft);
}

void loop() {}
