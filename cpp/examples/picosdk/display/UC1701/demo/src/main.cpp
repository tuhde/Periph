// UC1701 demo example: 102 x 64 monochrome LCD module (EA DOGS102), Raspberry Pi Pico SDK (Pico / Pico W)
// Wiring: SDA=GP19 (SPI0 TX), SCK=GP18, CS0=GP17, CD=GP20, RST=GP21.
// Demo: bouncing ball, contrast sweep, inversion, rotation, scroll and power save.
#include <stdio.h>
#include <hardware/spi.h>
#include <hardware/gpio.h>
#include <pico/stdlib.h>
#include "DisplayConnectionPicoSDK.h"
#include "OutputPinPicoSDK.h"
#include "InputPinPicoSDK.h"
#include "UC1701.h"

#define DELAY_MS(ms) sleep_ms(ms)
#define PRINT printf
#define NOW_MS() to_ms_since_boot(get_absolute_time())

static void run(UC1701Full<DisplayConnectionPicoSDK>& lcd) {
    // --- Bounce a ball inside a border for 10 s at about 10 frames per second ---
    // LCDs respond slowly, so a higher frame rate would only smear the ball.
    lcd.clear();                                            // Clear framebuffer, () → void
    lcd.draw_rect(0, 0, 102, 64);                           // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
    int16_t bx = 20, by = 12, dx = 3, dy = 2;
    for (int frame = 0; frame < 100; frame++) {
        lcd.draw_rect(bx, by, 6, 6, false, true);           // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
        if (bx + dx < 1 || bx + dx > 95) dx = -dx;
        if (by + dy < 1 || by + dy > 57) dy = -dy;
        bx += dx;
        by += dy;
        lcd.draw_rect(bx, by, 6, 6, true, true);            // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
        lcd.show();                                         // Send framebuffer to the display, () → void
        DELAY_MS(100);
    }

    // --- Sweep the contrast 16 steps below and above the start value and back ---
    const int start = 16;
    for (int i = 0; i <= 64; i++) {
        const int offset = i <= 16 ? -i : i <= 48 ? i - 32 : 64 - i;
        int value = start + offset;
        if (value < 0) value = 0;
        if (value > 37) value = 37;  // VLCD limit at the default ratio 7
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

int main(void) {
    stdio_init_all();
    sleep_ms(2000);

    spi_init(spi0, 4 * 1000 * 1000);
    gpio_set_function(18, GPIO_FUNC_SPI);   // SCK
    gpio_set_function(19, GPIO_FUNC_SPI);   // MOSI

    OutputPinPicoSDK cs(17);                  // Create CS# pin, (gpio)
    OutputPinPicoSDK dc(20);                  // Create D/C# pin, (gpio)
    OutputPinPicoSDK res(21);                 // Create RES# pin, (gpio)

    DisplayConnectionPicoSDK connection(spi0, &cs, &dc, &res, nullptr);   // Create display connection, (spi, cs, dc, res, busy, wireMode=kSimplex)
    static UC1701Full<DisplayConnectionPicoSDK> lcd(connection);  // Create UC1701 driver, (connection, width=102, height=64, column_offset=30, bias=9, resistor_ratio=7, contrast=16, ...)
    if (!lcd.valid()) {
        PRINT("UC1701 init failed (check wiring)\n");
        return 1;
    }
    run(lcd);
    return 0;
}
