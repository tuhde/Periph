// PCD8544 demo example: 84 x 48 Nokia 5110 LCD module, Raspberry Pi (Linux GCC)
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CE=GPIO8 (CE0), DC=GPIO25, RST=GPIO17.
// Demo: bouncing ball, contrast sweep, inversion and power-down.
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

static void run(PCD8544Full<DisplayConnectionLinux>& lcd) {
    // --- Bounce a ball inside a border for 10 s at about 5 frames per second ---
    // This LCD responds slowly, so a higher frame rate would only smear the ball.
    lcd.clear();                                            // Clear framebuffer, () → void
    lcd.draw_rect(0, 0, 84, 48);                            // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
    int16_t bx = 10, by = 8, dx = 3, dy = 2;
    for (int frame = 0; frame < 50; frame++) {
        lcd.draw_rect(bx, by, 4, 4, false, true);           // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
        if (bx + dx < 1 || bx + dx > 79) dx = -dx;
        if (by + dy < 1 || by + dy > 43) dy = -dy;
        bx += dx;
        by += dy;
        lcd.draw_rect(bx, by, 4, 4, true, true);            // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
        lcd.show();                                         // Send framebuffer to the display, () → void
        DELAY_MS(200);
    }

    // --- Sweep the contrast 10 steps below to 10 steps above the start value and back ---
    const int start = 60;
    for (int i = 0; i <= 40; i++) {
        const int offset = i <= 10 ? -i : i <= 30 ? i - 20 : 40 - i;
        int value = start + offset;
        if (value < 0) value = 0;
        if (value > 90) value = 90;
        lcd.set_contrast(static_cast<uint8_t>(value));      // Set LCD voltage VOP, (value 0..90) → bool
        DELAY_MS(150);
    }

    // --- Invert twice, then power down with a blank RAM ---
    for (int i = 0; i < 2; i++) {
        lcd.set_invert(true);                               // Invert display, (on) → void
        DELAY_MS(400);
        lcd.set_invert(false);                              // Invert display, (on) → void
        DELAY_MS(400);
    }
    lcd.sleep();                                            // Enter power-down, () → void
    PRINT("done\n");
}

int main() {
    const char* chip_path = getenv("GPIO_CHIP");
    if (!chip_path) chip_path = "/dev/gpiochip0";

    OutputPinLinux dc(chip_path, 25);                   // Create D/C# pin, (chip_path, offset=25)
    OutputPinLinux res(chip_path, 17, true);            // Create RES# pin, (chip_path, offset=17, initial_high=false)
    DisplayConnectionLinux connection(0, 0, &dc, &res, nullptr, DisplayWireMode::kSimplex, 4000000);  // Create display connection, (bus=0, device=0, dc, res, busy, wireMode=kSimplex, max_speed_hz=4000000)
    PCD8544Full<DisplayConnectionLinux> lcd(connection);  // Create PCD8544 driver, (connection, contrast=60 0..90, bias=3 0..7, temp_coefficient=0 0..3)
    if (!lcd.valid()) {
        PRINT("PCD8544 init failed (check wiring)\n");
        return 1;
    }
    run(lcd);
    return 0;
}
