// ST7565 demo example: 128 x 64 monochrome LCD module (EA DOGM128 or similar), Raspberry Pi (Linux GCC)
// Wiring: SI=GPIO10 (SPI0 MOSI), SCL=GPIO11, CS1B=GPIO8 (CE0), A0=GPIO25, RSTB=GPIO17.
// Demo: bouncing ball, contrast sweep, inversion, rotation, scroll and power save.
#include <cstdio>
#include <cstdlib>
#include "DisplayConnectionLinux.h"
#include "OutputPinLinux.h"
#include "InputPinLinux.h"
#include "ST7565.h"

#include <time.h>
#include <unistd.h>
#define PRINT std::printf
#define DELAY_MS(ms) usleep((ms) * 1000u)

static inline uint32_t NOW_MS() {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC, &t);
    return static_cast<uint32_t>(t.tv_sec * 1000u + t.tv_nsec / 1000000u);
}

static void run(ST7565Full<DisplayConnectionLinux>& lcd) {
    // --- Bounce a ball inside a border for 10 s at about 10 frames per second ---
    // LCDs respond slowly, so a higher frame rate would only smear the ball.
    lcd.clear();                                            // Clear framebuffer, () → void
    lcd.draw_rect(0, 0, 128, 64);                           // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
    int16_t bx = 20, by = 12, dx = 3, dy = 2;
    for (int frame = 0; frame < 100; frame++) {
        lcd.draw_rect(bx, by, 6, 6, false, true);           // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
        if (bx + dx < 1 || bx + dx > 121) dx = -dx;
        if (by + dy < 1 || by + dy > 57) dy = -dy;
        bx += dx;
        by += dy;
        lcd.draw_rect(bx, by, 6, 6, true, true);            // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
        lcd.show();                                         // Send framebuffer to the display, () → void
        DELAY_MS(100);
    }

    // --- Sweep the contrast 16 steps below and above the start value and back ---
    const int start = 22;
    for (int i = 0; i <= 64; i++) {
        const int offset = i <= 16 ? -i : i <= 48 ? i - 32 : 64 - i;
        int value = start + offset;
        if (value < 0) value = 0;
        if (value > 63) value = 63;
        lcd.set_contrast(static_cast<uint8_t>(value));      // Set electronic volume, (value 0..63) → bool
        DELAY_MS(80);
    }

    // --- Invert twice, rotate by 180° and back ---
    for (int i = 0; i < 2; i++) {
        lcd.set_invert(true);                               // Invert display, (on) → void
        DELAY_MS(400);
        lcd.set_invert(false);                              // Invert display, (on) → void
        DELAY_MS(400);
    }
    lcd.set_flip(true, true);                               // Mirror display, (horizontal, vertical) → void
    DELAY_MS(1500);
    lcd.set_flip(false, false);                             // Mirror display, (horizontal, vertical) → void
    DELAY_MS(1500);

    // --- Hardware scroll, then power save ---
    // The start line moves the picture inside the controller, no data is sent again.
    for (int step = 0; step < 128; step++) {
        lcd.set_start_line(static_cast<uint8_t>(step < 64 ? step : 127 - step));// Scroll, (line 0..63) → void
        DELAY_MS(30);
    }
    lcd.sleep();                                            // Enter power save, () → void
    PRINT("done\n");
}

int main() {
    const char* chip_path = getenv("GPIO_CHIP");
    if (!chip_path) chip_path = "/dev/gpiochip0";

    OutputPinLinux dc(chip_path, 25);                   // Create D/C# pin, (chip_path, offset=25)
    OutputPinLinux res(chip_path, 17, true);            // Create RES# pin, (chip_path, offset=17, initial_high=false)
    DisplayConnectionLinux connection(0, 0, &dc, &res, nullptr, DisplayWireMode::kSimplex, 4000000);  // Create display connection, (bus=0, device=0, dc, res, busy, wireMode=kSimplex, max_speed_hz=4000000)
    ST7565Full<DisplayConnectionLinux> lcd(connection);  // Create ST7565 driver, (connection, width=128, height=64, column_offset=4, bias=9, regulation_ratio=6.5, contrast=22, ...)
    if (!lcd.valid()) {
        PRINT("ST7565 init failed (check wiring)\n");
        return 1;
    }
    run(lcd);
    return 0;
}
