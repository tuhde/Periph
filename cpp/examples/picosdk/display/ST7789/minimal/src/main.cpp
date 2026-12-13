// ST7789 minimal example: 240 x 320 IPS TFT module, Raspberry Pi Pico SDK (Pico / Pico W)
// Wiring: SDA=GP19 (SPI0 TX), SCL=GP18, CS=GP17, DC=GP20, RES=GP21, BL=GP22.
// Minimal use: fill, rectangle, pixel and a changing colour block.
#include <stdio.h>
#include <hardware/spi.h>
#include <hardware/gpio.h>
#include <pico/stdlib.h>
#include "DisplayConnectionPicoSDK.h"
#include "OutputPinPicoSDK.h"
#include "InputPinPicoSDK.h"
#include "ST7789.h"

#define DELAY_MS(ms) sleep_ms(ms)
#define PRINT printf
#define NOW_MS() to_ms_since_boot(get_absolute_time())

static void run(ST7789Minimal<DisplayConnectionPicoSDK>& tft) {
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

int main(void) {
    stdio_init_all();
    sleep_ms(2000);

    spi_init(spi0, 32 * 1000 * 1000);
    gpio_set_function(18, GPIO_FUNC_SPI);   // SCK
    gpio_set_function(19, GPIO_FUNC_SPI);   // MOSI

    OutputPinPicoSDK cs(17);                  // Create CS# pin, (gpio)
    OutputPinPicoSDK dc(20);                  // Create D/C# pin, (gpio)
    OutputPinPicoSDK res(21);                 // Create RES# pin, (gpio)
    OutputPinPicoSDK bl(22);                  // Create backlight pin, (gpio)

    DisplayConnectionPicoSDK connection(spi0, &cs, &dc, &res, nullptr);   // Create display connection, (spi, cs, dc, res, busy, wireMode=kSimplex)
    connection.setBacklightPin(&bl);          // Attach backlight, (bl)
    static ST7789Minimal<DisplayConnectionPicoSDK> tft(connection);  // Create ST7789 driver, (connection, width=240, height=320, x_offset=-1, y_offset=-1, rotation=0, invert=true, bgr=false)
    if (!tft.valid()) {
        PRINT("ST7789 init failed (check wiring)\n");
        return 1;
    }
    run(tft);
    return 0;
}
