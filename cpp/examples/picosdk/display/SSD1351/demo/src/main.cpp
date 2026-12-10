// SSD1351 demo example: Waveshare 1.5inch RGB OLED, Raspberry Pi Pico SDK (Pico / Pico W)
// Wiring: DIN=GP19 (SPI0 TX), CLK=GP18, CS=GP17, DC=GP20, RST=GP21 (no BUSY line).
// Demo: a colour test card — colour bars, gray and RGB ramps, a master contrast fade, two inverse flashes and a scroll.
#include <stdio.h>
#include <hardware/spi.h>
#include <hardware/gpio.h>
#include <pico/stdlib.h>
#include "DisplayConnectionPicoSDK.h"
#include "OutputPinPicoSDK.h"
#include "InputPinPicoSDK.h"
#include "SSD1351.h"

#define DELAY_MS(ms) sleep_ms(ms)
#define PRINT printf
#define NOW_MS() to_ms_since_boot(get_absolute_time())

static uint8_t frameBuffer[128 * 128 * 2];

static void run(SSD1351Full<DisplayConnectionPicoSDK>& oled) {
    typedef SSD1351Full<DisplayConnectionPicoSDK> Chip;
    // --- Draw the test card into the framebuffer ---
    // Eight 16-pixel colour bars in the top half, a 128-step gray ramp and a 64-step red/green/blue
    // ramp in the bottom half show that all channels and the 5-6-5 depth work; the one-pixel frame
    // shows that the whole 128 x 128 area is addressed.
    static const uint16_t bars[8] = {
        Chip::WHITE, Chip::YELLOW, Chip::CYAN, Chip::GREEN, Chip::MAGENTA, Chip::RED, Chip::BLUE, Chip::BLACK
    };
    oled.clear(Chip::BLACK);                        // Fill framebuffer, (color=BLACK)
    for (int16_t x = 0; x < 128; x++) {
        oled.draw_rect(x, 1, 1, 62, bars[x / 16], true);  // Software rectangle, (x, y, w, h, color, fill=false)
        uint8_t g = static_cast<uint8_t>(x * 255 / 127);
        oled.draw_rect(x, 66, 1, 20, Chip::rgb(g, g, g), true);  // Software rectangle, (x, y, w, h, color, fill=false)
    }
    for (int16_t x = 0; x < 64; x++) {
        uint8_t v = static_cast<uint8_t>(x * 255 / 63);
        oled.draw_rect(2 * x, 88, 2, 12, Chip::rgb(v, 0, 0), true);   // Software rectangle, (x, y, w, h, color, fill=false)
        oled.draw_rect(2 * x, 100, 2, 12, Chip::rgb(0, v, 0), true);  // Software rectangle, (x, y, w, h, color, fill=false)
        oled.draw_rect(2 * x, 112, 2, 14, Chip::rgb(0, 0, v), true);  // Software rectangle, (x, y, w, h, color, fill=false)
    }
    oled.draw_rect(0, 0, 128, 128, Chip::WHITE);    // Software rectangle, (x, y, w, h, color, fill=false)
    oled.draw_line(0, 0, 127, 127, Chip::WHITE);    // Software line, (x0, y0, x1, y1, color)

    // --- Send it once and time the transfer ---
    uint32_t t0 = NOW_MS();
    oled.show();                                    // Send framebuffer, () → None
    PRINT("show() took %lu ms\n", static_cast<unsigned long>(NOW_MS() - t0));
    DELAY_MS(2000);

    // --- Fade the master contrast down and back up ---
    for (int i = 0; i < 32; i++) {
        oled.set_master_contrast(static_cast<uint8_t>(i < 16 ? 16 - i : i - 15));  // Master contrast, (n 1..16) n/16
        DELAY_MS(80);
    }

    // --- Flash the inverse mode twice ---
    for (int i = 0; i < 2; i++) {
        oled.set_display_mode(Chip::MODE_INVERSE);  // Display mode, (mode)
        DELAY_MS(400);
        oled.set_display_mode(Chip::MODE_NORMAL);   // Display mode, (mode)
        DELAY_MS(400);
    }

    // --- Scroll the test card ---
    // The chip scrolls its own RAM; stopping it rewrites the RAM from the framebuffer.
    oled.scroll_horizontal(true, 1, 0, 128, 1);     // Scroll setup, (right, columns, start_row, rows, interval 1..3)
    oled.scroll_start();                            // Start scrolling, ()
    DELAY_MS(5000);
    oled.scroll_stop();                             // Stop scrolling and redraw RAM, ()
    DELAY_MS(1000);

    // --- Power down ---
    oled.sleep();                                   // Sleep, (deep=false)
    PRINT("done\n");
}

int main(void) {
    stdio_init_all();
    sleep_ms(2000);

    spi_init(spi0, 4000 * 1000);
    gpio_set_function(18, GPIO_FUNC_SPI);   // SCK
    gpio_set_function(19, GPIO_FUNC_SPI);   // MOSI

    OutputPinPicoSDK cs(17);                  // Create CS# pin, (gpio)
    OutputPinPicoSDK dc(20);                  // Create D/C# pin, (gpio)
    OutputPinPicoSDK res(21);                 // Create RES# pin, (gpio)

    DisplayConnectionPicoSDK connection(spi0, &cs, &dc, &res, nullptr);   // Create display connection, (spi, cs, dc, res, busy, wireMode=kSimplex)
    SSD1351Full<DisplayConnectionPicoSDK> oled(connection, frameBuffer, sizeof(frameBuffer));  // Create SSD1351 driver, (connection, buffer, buffer_size, width=128, height=128, remap=0x44)
    if (!oled.valid()) {
        PRINT("SSD1351 init failed (check wiring)\n");
        return 1;
    }
    run(oled);
    return 0;
}
