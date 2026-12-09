// IL0376F minimal example: 200 x 300 B/W e-paper panel, Raspberry Pi Pico SDK (Pico / Pico W).
// Wiring: DIN=GP19 (SPI0 TX), CLK=GP18, CS=GP17, DC=GP20, RST=GP21, BUSY=GP22
// Each refresh blocks for tens of seconds.
#include <stdio.h>
#include <hardware/spi.h>
#include <hardware/gpio.h>
#include <pico/stdlib.h>
#include "DisplayConnectionPicoSDK.h"
#include "OutputPinPicoSDK.h"
#include "InputPinPicoSDK.h"
#include "IL0376F.h"

#define PRINT printf
#define NOW_MS() to_ms_since_boot(get_absolute_time())

// The chip has no OTP waveform: kWaveform must be the module vendor's eight 15-byte LUTs (0x20..0x27).
// This all-zero placeholder drives nothing; replace it before expecting a picture.
static const uint8_t kWaveform[120] = {0};
static uint8_t bwBuffer[15000];

int main(void) {
    stdio_init_all();
    sleep_ms(2000);

    spi_init(spi0, 4000 * 1000);
    gpio_set_function(18, GPIO_FUNC_SPI);   // SCK
    gpio_set_function(19, GPIO_FUNC_SPI);   // MOSI

    OutputPinPicoSDK cs(17);                  // Create CS# pin, (gpio)
    OutputPinPicoSDK dc(20);                  // Create D/C# pin, (gpio)
    OutputPinPicoSDK res(21);                 // Create RES# pin, (gpio)
    InputPinPicoSDK  busy(22);                // Create BUSY_N pin, (gpio)

    DisplayConnectionPicoSDK connection(spi0, &cs, &dc, &res, &busy);   // Create display connection, (spi, cs, dc, res, busy, wireMode=kSimplex)
    IL0376FMinimal<DisplayConnectionPicoSDK> epd(connection, kWaveform, bwBuffer);   // Create IL0376F driver, (connection, waveform, bw, red=nullptr, width=200, height=300, busy_timeout_ms=30000)
    if (!epd.valid()) {
        PRINT("IL0376F init failed: BUSY_N never went high\n");
        return 1;
    }
    typedef IL0376FMinimal<DisplayConnectionPicoSDK> Epd;
    epd.clear(Epd::WHITE);                                                             // Fill framebuffer, (color=WHITE)
    epd.set_pixel(10, 10, Epd::BLACK);                                                 // Set pixel, (x, y, color=BLACK)
    for (int16_t x = 20; x < 120; x++) {
        epd.set_pixel(x, 40, Epd::BLACK);                                                // Set pixel, (x, y, color=BLACK)
    }
    epd.show();                                                                        // Update display (tens of seconds), () → bool
    epd.sleep();                                                                       // Power off, () → bool
    return 0;
}
