// SSD1675A minimal example: SSD1675A / IL3897 e-paper panel (160 x 296), Raspberry Pi Pico SDK (Pico / Pico W).
// Wiring: DIN=GP19 (SPI0 TX), CLK=GP18, CS=GP17, DC=GP20, RST=GP21, BUSY=GP22
// Each refresh blocks for several seconds (about 15 s on three-colour panels).
#include <stdio.h>
#include <hardware/spi.h>
#include <hardware/gpio.h>
#include <pico/stdlib.h>
#include "DisplayConnectionPicoSDK.h"
#include "OutputPinPicoSDK.h"
#include "InputPinPicoSDK.h"
#include "SSD1675A.h"

int main(void) {
    stdio_init_all();
    sleep_ms(2000);

    spi_init(spi0, 4000 * 1000);
    gpio_set_function(18, GPIO_FUNC_SPI);   // SCK
    gpio_set_function(19, GPIO_FUNC_SPI);   // MOSI

    OutputPinPicoSDK cs(17);                  // Create CS# pin, (gpio)
    OutputPinPicoSDK dc(20);                  // Create D/C# pin, (gpio)
    OutputPinPicoSDK res(21);                 // Create RES# pin, (gpio)
    InputPinPicoSDK  busy(22);                // Create BUSY pin, (gpio)
    DisplayConnectionPicoSDK connection(spi0, &cs, &dc, &res, &busy,
                                        DisplayWireMode::kSimplex, 10000);  // Create display connection, (spi, cs, dc, res, busy, wireMode, resetPulseUs=200 µs)
    typedef SSD1675AMinimal<DisplayConnectionPicoSDK> Epd;
    Epd epd(connection, 160, 296);                                             // Create SSD1675A driver, (connection, width=160, height=296, busy_timeout_ms=30000 ms)
    if (!epd.valid()) {
        printf("SSD1675A init failed: BUSY never went low\n");
        return 1;
    }

    epd.clear(Epd::WHITE);                                                     // Fill framebuffer, (color=WHITE)
    epd.set_pixel(10, 10, Epd::BLACK);                                         // Set pixel, (x, y, color=BLACK) → bool
    for (int16_t x = 20; x < 120; x++) {
        epd.set_pixel(x, 40, Epd::RED);                                        // Set pixel, (x, y, color=BLACK) → bool
    }
    epd.show();                                                                // Update display (blocks for several seconds), () → bool
    epd.sleep();                                                               // Enter deep sleep, () → bool
    return 0;
}
