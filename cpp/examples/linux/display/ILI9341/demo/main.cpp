// ILI9341 demo example: 240 x 320 TFT module, Raspberry Pi (Linux GCC)
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
// Test card and motion on a 240 x 320 panel: colour bars, ramps, frame, diagonals and L mark,
// bouncing square, hardware scroll and all four rotations.
#include <cstdio>
#include <cstdlib>
#include "DisplayConnectionLinux.h"
#include "OutputPinLinux.h"
#include "InputPinLinux.h"
#include "ILI9341.h"

#include <time.h>
#include <unistd.h>
#define PRINT std::printf
#define DELAY_MS(ms) usleep((ms) * 1000u)

static inline uint32_t NOW_MS() {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return static_cast<uint32_t>(t.tv_sec * 1000u + t.tv_nsec / 1000000u);
}

static const uint16_t PANEL_WIDTH = 240;

// White one-pixel frame, both diagonals and an L mark that belongs in the top-left
// corner (elsewhere means a wrong mirror_x).
static void frame(ILI9341Full<DisplayConnectionLinux>& tft) {
    int16_t right = tft.width() - 1, bottom = tft.height() - 1;
    tft.draw_rect(0, 0, tft.width(), tft.height(), tft.WHITE);  // Rectangle outline, (x, y, w, h, color) → void
    tft.draw_line(0, 0, right, bottom, tft.WHITE);              // Line, (x0, y0, x1, y1, color) → void
    tft.draw_line(0, bottom, right, 0, tft.WHITE);              // Line, (x0, y0, x1, y1, color) → void
    tft.fill_rect(4, 4, 6, 30, tft.RED);                        // Fill rectangle, (x, y, w, h, color) → void
    tft.fill_rect(4, 28, 18, 6, tft.RED);                       // Fill rectangle, (x, y, w, h, color) → void
}

static void run(ILI9341Full<DisplayConnectionLinux>& tft) {
    static uint16_t row[PANEL_WIDTH];

    uint32_t start = NOW_MS();
    tft.fill(tft.BLACK);                                    // Fill screen, (color) → void
    PRINT("full-screen fill: %lu ms\n", static_cast<unsigned long>(NOW_MS() - start));

    // Eight vertical colour bars in the top half
    const uint16_t bars[8] = {tft.WHITE, tft.YELLOW, tft.CYAN, tft.GREEN, tft.MAGENTA, tft.RED, tft.BLUE, tft.BLACK};
    int16_t bar = tft.width() / 8;
    for (uint8_t i = 0; i < 8; i++) {
        tft.fill_rect(i * bar, 0, bar, tft.height() / 2, bars[i]);  // Fill rectangle, (x, y, w, h, color) → void
    }

    // Red, green, blue and gray ramps in the bottom half, streamed from a one-row buffer
    int16_t ramp_height = tft.height() / 8;
    static const uint8_t mask[4][3] = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}, {1, 1, 1}};
    for (uint8_t band = 0; band < 4; band++) {
        for (uint16_t x = 0; x < tft.width(); x++) {
            uint8_t level = static_cast<uint8_t>(static_cast<uint32_t>(x) * 255 / (tft.width() - 1));
            row[x] = tft.color565(level * mask[band][0], level * mask[band][1], level * mask[band][2]);
        }
        tft.begin_pixels(0, tft.height() / 2 + band * ramp_height, tft.width(), ramp_height);  // Open memory write, (x, y, w, h) → bool
        for (int16_t i = 0; i < ramp_height; i++) {
            tft.write_pixels(row, tft.width());             // Append pixels, (data, len) → void
        }
        tft.end_pixels();                                   // Close memory write, () → void
    }
    frame(tft);
    DELAY_MS(2000);

    // Bouncing 32 x 32 square: only its old position is erased
    const int16_t size = 32;
    int16_t x = 1, y = 1, dx = 3, dy = 2;
    for (uint16_t step = 0; step < 200; step++) {
        int16_t old_x = x, old_y = y;
        if (x + dx < 0 || x + dx > tft.width() - size) dx = -dx;
        if (y + dy < 0 || y + dy > tft.height() - size) dy = -dy;
        x += dx;
        y += dy;
        tft.fill_rect(old_x, old_y, size, size, tft.BLACK); // Fill rectangle, (x, y, w, h, color) → void
        tft.fill_rect(x, y, size, size, tft.YELLOW);        // Fill rectangle, (x, y, w, h, color) → void
        DELAY_MS(10);
    }

    // Scroll the whole picture once around in hardware
    tft.set_scroll_area(0, 0);                              // Scroll areas, (top=0, bottom=0) → void
    for (uint16_t offset = 0; offset <= tft.height(); offset++) {
        tft.scroll(offset);                                 // Scroll, (offset) → void
        DELAY_MS(8);
    }
    tft.scroll_off();                                       // Leave scroll mode, () → void

    // All four orientations, each with the frame and the corner mark at the logical origin
    for (uint8_t rotation = 0; rotation < 4; rotation++) {
        tft.set_rotation(rotation);                         // Orientation, (rotation 0..3) → void
        tft.fill(tft.BLACK);                                // Fill screen, (color) → void
        frame(tft);
        DELAY_MS(1500);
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
    ILI9341Full<DisplayConnectionLinux> tft(connection);  // Create ILI9341 driver, (connection, rotation=0, mirror_x=true, invert=false, bgr=true)
    if (!tft.valid()) {
        PRINT("ILI9341 init failed (check wiring)\n");
        return 1;
    }
    run(tft);
    return 0;
}
