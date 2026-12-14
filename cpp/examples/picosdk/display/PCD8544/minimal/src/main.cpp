// PCD8544 minimal example: 84 x 48 Nokia 5110 LCD module, Raspberry Pi Pico SDK (Pico / Pico W)
// Wiring: DIN=GP19 (SPI0 TX), CLK=GP18, CE=GP17, DC=GP20, RST=GP21.
// Minimal use: a border and a diagonal on the 84 x 48 panel.
#include <stdio.h>
#include <hardware/spi.h>
#include <hardware/gpio.h>
#include <pico/stdlib.h>
#include "DisplayConnectionPicoSDK.h"
#include "OutputPinPicoSDK.h"
#include "InputPinPicoSDK.h"
#include "PCD8544.h"

#define DELAY_MS(ms) sleep_ms(ms)
#define PRINT printf
#define NOW_MS() to_ms_since_boot(get_absolute_time())

static void run(PCD8544Minimal<DisplayConnectionPicoSDK>& lcd) {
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
    static PCD8544Minimal<DisplayConnectionPicoSDK> lcd(connection);  // Create PCD8544 driver, (connection, contrast=60 0..90, bias=3 0..7, temp_coefficient=0 0..3)
    if (!lcd.valid()) {
        PRINT("PCD8544 init failed (check wiring)\n");
        return 1;
    }
    run(lcd);
    return 0;
}
