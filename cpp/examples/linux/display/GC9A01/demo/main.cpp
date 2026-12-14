// GC9A01 demo example: round 240 x 240 TFT module, Raspberry Pi (Linux GCC)
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
// Analogue gauge: three colour bands, ticks every 6 degrees, a needle sweeping 270 degrees and an
// L mark left of the top centre (on the right means a wrong mirror_x); all four rotations.
#include <cstdio>
#include <cstdlib>
#include "DisplayConnectionLinux.h"
#include "OutputPinLinux.h"
#include "InputPinLinux.h"
#include "GC9A01.h"

#include <time.h>
#include <unistd.h>
#define PRINT std::printf
#define DELAY_MS(ms) usleep((ms) * 1000u)

static inline uint32_t NOW_MS() {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return static_cast<uint32_t>(t.tv_sec * 1000u + t.tv_nsec / 1000000u);
}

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
static void disc(GC9A01Full<DisplayConnectionLinux>& tft, int16_t radius, uint16_t color) {
    int32_t x = radius;
    for (int16_t dy = 0; dy <= radius; dy++) {
        while (x * x + static_cast<int32_t>(dy) * dy > static_cast<int32_t>(radius) * radius) x--;
        tft.fill_rect(120 - x, 120 - dy, 2 * x + 1, 1, color);  // Fill rectangle, (x, y, w, h, color) → void
        tft.fill_rect(120 - x, 120 + dy, 2 * x + 1, 1, color);  // Fill rectangle, (x, y, w, h, color) → void
    }
}

// Colour bands, ticks and the L mark.
static void face(GC9A01Full<DisplayConnectionLinux>& tft) {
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

static void run(GC9A01Full<DisplayConnectionLinux>& tft) {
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

int main() {
    const char* chip_path = getenv("GPIO_CHIP");
    if (!chip_path) chip_path = "/dev/gpiochip0";

    OutputPinLinux dc(chip_path, 25);                   // Create D/C# pin, (chip_path, offset=25)
    OutputPinLinux res(chip_path, 17, true);            // Create RES# pin, (chip_path, offset=17, initial_high=false)
    OutputPinLinux bl(chip_path, 24);                   // Create backlight pin, (chip_path, offset=24)
    DisplayConnectionLinux connection(0, 0, &dc, &res, nullptr, DisplayWireMode::kSimplex, 10000000);  // Create display connection, (bus=0, device=0, dc, res, busy, wireMode=kSimplex, max_speed_hz=10000000)
    connection.setBacklightPin(&bl);                    // Attach backlight, (bl)
    GC9A01Full<DisplayConnectionLinux> tft(connection);  // Create GC9A01 driver, (connection, rotation=0, mirror_x=true, invert=true, bgr=true)
    if (!tft.valid()) {
        PRINT("GC9A01 init failed (check wiring)\n");
        return 1;
    }
    run(tft);
    return 0;
}
