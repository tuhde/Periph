// UC1701 minimal example: 102 x 64 monochrome LCD module (EA DOGS102), Raspberry Pi Pico SDK (Pico / Pico W)
// Wiring: SDA=GP19 (SPI0 TX), SCK=GP18, CS0=GP17, CD=GP20, RST=GP21.
// Minimal use: a border and a diagonal on the 102 x 64 panel.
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

static void run(UC1701Minimal<DisplayConnectionPicoSDK>& lcd) {
    lcd.clear();                                            // Clear framebuffer, () → void
    for (int16_t x = 0; x < 102; x++) {
        lcd.set_pixel(x, 0);                                // Set pixel, (x 0..101, y 0..63, on=true) → void
        lcd.set_pixel(x, 63);                               // Set pixel, (x 0..101, y 0..63, on=true) → void
        lcd.set_pixel(x, x / 2);                            // Set pixel, (x 0..101, y 0..63, on=true) → void
    }
    for (int16_t y = 0; y < 64; y++) {
        lcd.set_pixel(0, y);                                // Set pixel, (x 0..101, y 0..63, on=true) → void
        lcd.set_pixel(101, y);                              // Set pixel, (x 0..101, y 0..63, on=true) → void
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
    static UC1701Minimal<DisplayConnectionPicoSDK> lcd(connection);  // Create UC1701 driver, (connection, width=102, height=64, column_offset=30, bias=9, resistor_ratio=7, contrast=16, ...)
    if (!lcd.valid()) {
        PRINT("UC1701 init failed (check wiring)\n");
        return 1;
    }
    run(lcd);
    return 0;
}
