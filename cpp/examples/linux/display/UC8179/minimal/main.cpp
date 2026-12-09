// UC8179 minimal example: 800 x 600 B/W/R e-paper panel on a Raspberry Pi (Linux GCC).
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
// Each refresh blocks for tens of seconds.
#include <cstdio>
#include <cstdlib>
#include "DisplayConnectionLinux.h"
#include "OutputPinLinux.h"
#include "InputPinLinux.h"
#include "UC8179.h"

static uint8_t bwBuffer[60000];
static uint8_t redBuffer[60000];

int main() {
    const char* chip_path = getenv("GPIO_CHIP");
    if (!chip_path) chip_path = "/dev/gpiochip0";


    OutputPinLinux dc(chip_path, 25);                                                  // Create D/C# pin, (chip_path, offset=25)
    OutputPinLinux res(chip_path, 17, true);                                           // Create RES# pin, (chip_path, offset=17, initial_high=false)
    InputPinLinux  busy(chip_path, 24);                                                // Create BUSY_N pin, (chip_path, offset=24)
    DisplayConnectionLinux connection(0, 0, &dc, &res, &busy);                         // Create display connection, (bus=0, device=0, dc, res, busy, wireMode=kSimplex, max_speed_hz=4000000)
    UC8179Minimal<DisplayConnectionLinux> epd(connection, bwBuffer, redBuffer);       // Create UC8179 driver, (connection, bw, red, width=800, height=600, busy_timeout_ms=60000)
    if (!epd.valid()) {
        std::printf("UC8179 init failed: BUSY_N never went high\n");
        return 1;
    }
    typedef UC8179Minimal<DisplayConnectionLinux> Epd;
    epd.clear(Epd::WHITE);                                                             // Fill framebuffer, (color=WHITE)
    epd.set_pixel(10, 10, Epd::BLACK);                                                 // Set pixel, (x, y, color=BLACK)
    for (int16_t x = 20; x < 120; x++) {
        epd.set_pixel(x, 40, Epd::RED);                                                // Set pixel, (x, y, color=BLACK)
    }
    epd.show();                                                                        // Update display (tens of seconds), () → bool
    epd.sleep();                                                                       // Enter deep sleep, () → bool
    return 0;
}
