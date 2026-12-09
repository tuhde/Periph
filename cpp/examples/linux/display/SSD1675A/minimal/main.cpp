// SSD1675A minimal example: SSD1675A / IL3897 e-paper panel (160 x 296), Raspberry Pi (Linux GCC).
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
// CS# is framed by the kernel spidev driver, so it is released between a command and its data.
// Each refresh blocks for several seconds (about 15 s on three-colour panels).
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include "DisplayConnectionLinux.h"
#include "OutputPinLinux.h"
#include "InputPinLinux.h"
#include "SSD1675A.h"

int main() {
    const char* chip_path = getenv("GPIO_CHIP");
    if (!chip_path) chip_path = "/dev/gpiochip0";

    OutputPinLinux dc(chip_path, 25);                                          // Create D/C# pin, (chip_path, offset=25)
    OutputPinLinux res(chip_path, 17, true);                                   // Create RES# pin, (chip_path, offset=17, initial_high=false)
    InputPinLinux  busy(chip_path, 24);                                        // Create BUSY pin, (chip_path, offset=24)
    DisplayConnectionLinux connection(0, 0, &dc, &res, &busy,
                                      DisplayWireMode::kSimplex, 4000000, 10000);  // Create display connection, (bus, device, dc, res, busy, wireMode, max_speed_hz, resetPulseUs=200 µs)
    typedef SSD1675AMinimal<DisplayConnectionLinux> Epd;
    Epd epd(connection, 160, 296);                                             // Create SSD1675A driver, (connection, width=160, height=296, busy_timeout_ms=30000 ms)
    if (!epd.valid()) {
        std::printf("SSD1675A init failed: BUSY never went low\n");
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
