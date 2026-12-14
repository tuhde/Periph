// PCD8544 minimal example: 84 x 48 Nokia 5110 LCD module, Raspberry Pi (Linux GCC)
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CE=GPIO8 (CE0), DC=GPIO25, RST=GPIO17.
// Minimal use: a border and a diagonal on the 84 x 48 panel.
#include <cstdio>
#include <cstdlib>
#include "DisplayConnectionLinux.h"
#include "OutputPinLinux.h"
#include "InputPinLinux.h"
#include "PCD8544.h"

#include <time.h>
#include <unistd.h>
#define PRINT std::printf
#define DELAY_MS(ms) usleep((ms) * 1000u)

static inline uint32_t NOW_MS() {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return static_cast<uint32_t>(t.tv_sec * 1000u + t.tv_nsec / 1000000u);
}

static void run(PCD8544Minimal<DisplayConnectionLinux>& lcd) {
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

int main() {
    const char* chip_path = getenv("GPIO_CHIP");
    if (!chip_path) chip_path = "/dev/gpiochip0";

    OutputPinLinux dc(chip_path, 25);                   // Create D/C# pin, (chip_path, offset=25)
    OutputPinLinux res(chip_path, 17, true);            // Create RES# pin, (chip_path, offset=17, initial_high=false)
    DisplayConnectionLinux connection(0, 0, &dc, &res, nullptr, DisplayWireMode::kSimplex, 4000000);  // Create display connection, (bus=0, device=0, dc, res, busy, wireMode=kSimplex, max_speed_hz=4000000)
    PCD8544Minimal<DisplayConnectionLinux> lcd(connection);  // Create PCD8544 driver, (connection, contrast=60 0..90, bias=3 0..7, temp_coefficient=0 0..3)
    if (!lcd.valid()) {
        PRINT("PCD8544 init failed (check wiring)\n");
        return 1;
    }
    run(lcd);
    return 0;
}
