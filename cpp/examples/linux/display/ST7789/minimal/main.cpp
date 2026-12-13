// ST7789 minimal example: 240 x 320 IPS TFT module, Raspberry Pi (Linux GCC)
// Wiring: SDA=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RES=GPIO17, BL=GPIO24.
// Minimal use: fill, rectangle, pixel and a changing colour block.
#include <cstdio>
#include <cstdlib>
#include "DisplayConnectionLinux.h"
#include "OutputPinLinux.h"
#include "InputPinLinux.h"
#include "ST7789.h"

#include <time.h>
#include <unistd.h>
#define PRINT std::printf
#define DELAY_MS(ms) usleep((ms) * 1000u)

static inline uint32_t NOW_MS() {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return static_cast<uint32_t>(t.tv_sec * 1000u + t.tv_nsec / 1000000u);
}

static void run(ST7789Minimal<DisplayConnectionLinux>& tft) {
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

int main() {
    const char* chip_path = getenv("GPIO_CHIP");
    if (!chip_path) chip_path = "/dev/gpiochip0";

    OutputPinLinux dc(chip_path, 25);                   // Create D/C# pin, (chip_path, offset=25)
    OutputPinLinux res(chip_path, 17, true);            // Create RES# pin, (chip_path, offset=17, initial_high=false)
    OutputPinLinux bl(chip_path, 24);                   // Create backlight pin, (chip_path, offset=24)
    DisplayConnectionLinux connection(0, 0, &dc, &res, nullptr, DisplayWireMode::kSimplex, 32000000);  // Create display connection, (bus=0, device=0, dc, res, busy, wireMode=kSimplex, max_speed_hz=32000000)
    connection.setBacklightPin(&bl);                    // Attach backlight, (bl)
    ST7789Minimal<DisplayConnectionLinux> tft(connection);  // Create ST7789 driver, (connection, width=240, height=320, x_offset=-1, y_offset=-1, rotation=0, invert=true, bgr=false)
    if (!tft.valid()) {
        PRINT("ST7789 init failed (check wiring)\n");
        return 1;
    }
    run(tft);
    return 0;
}
