// IL0376F demo example: 200 x 300 B/W e-paper panel on a Raspberry Pi (Linux GCC).
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
// Each refresh blocks for tens of seconds.
#include <cstdio>
#include <cstdlib>
#include <ctime>
#include "DisplayConnectionLinux.h"
#include "OutputPinLinux.h"
#include "InputPinLinux.h"
#include "IL0376F.h"

// The chip has no OTP waveform: kWaveform must be the module vendor's eight 15-byte LUTs (0x20..0x27).
// This all-zero placeholder drives nothing; replace it before expecting a picture.
static const uint8_t kWaveform[120] = {0};
static uint8_t bwBuffer[15000];

int main() {
    const char* chip_path = getenv("GPIO_CHIP");
    if (!chip_path) chip_path = "/dev/gpiochip0";


    OutputPinLinux dc(chip_path, 25);                                                  // Create D/C# pin, (chip_path, offset=25)
    OutputPinLinux res(chip_path, 17, true);                                           // Create RES# pin, (chip_path, offset=17, initial_high=false)
    InputPinLinux  busy(chip_path, 24);                                                // Create BUSY_N pin, (chip_path, offset=24)
    DisplayConnectionLinux connection(0, 0, &dc, &res, &busy);                         // Create display connection, (bus=0, device=0, dc, res, busy, wireMode=kSimplex, max_speed_hz=4000000)
    IL0376FFull<DisplayConnectionLinux> epd(connection, kWaveform, bwBuffer);          // Create IL0376F driver, (connection, waveform, bw, red=nullptr, width=200, height=300, busy_timeout_ms=30000)
    if (!epd.valid()) {
        std::printf("IL0376F init failed: BUSY_N never went high\n");
        return 1;
    }
    typedef IL0376FFull<DisplayConnectionLinux> Epd;

    // --- Compose the status card in the framebuffer ---
    // White page, a one-pixel black border inset by 4 px (a frame on the very edge is
    // hidden by the panel bezel) and a filled black header bar across the top 30 rows.
    epd.clear(Epd::WHITE);                                                             // Fill framebuffer, (color=WHITE)
    epd.draw_rect(4, 4, 192, 292, Epd::BLACK);                                         // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
    epd.draw_rect(5, 5, 190, 30, Epd::BLACK, true);                                      // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)

    // --- Bar chart of eight readings ---
    // Axes first, then one filled bar per value in black, Gray1 or Gray2; the tallest bar is an outline to flag the peak.
    static const int16_t values[8] = {30, 55, 80, 45, 120, 90, 60, 100};
    static const uint8_t fills[3] = {Epd::BLACK, Epd::GRAY1, Epd::GRAY2};
    int16_t peak = 0;
    for (int i = 0; i < 8; i++) {
        if (values[i] > peak) peak = values[i];
    }
    epd.draw_line(20, 270, 190, 270, Epd::BLACK);                                      // Draw line, (x0, y0, x1, y1, color=BLACK)
    epd.draw_line(20, 70, 20, 270, Epd::BLACK);                                        // Draw line, (x0, y0, x1, y1, color=BLACK)
    for (int i = 0; i < 8; i++) {
        epd.draw_rect(28 + i * 20, 270 - values[i], 14, values[i], fills[i % 3], values[i] != peak); // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
    }

    // --- Refresh and time it ---
    // show() blocks for the whole DTM1/DTM2/PON/DRF/POF sequence.
    struct timespec t0, t1;
    clock_gettime(CLOCK_MONOTONIC, &t0);
    bool ok = epd.show();                                                              // Update display, () → bool
    clock_gettime(CLOCK_MONOTONIC, &t1);
    std::printf("%s after %.1f s\n", ok ? "refresh took" : "BUSY_N timeout", (t1.tv_sec - t0.tv_sec) + (t1.tv_nsec - t0.tv_nsec) / 1e9);

    // --- Save the image and power down ---
    // The panel keeps the picture without power; power-off stops the controller drawing current.
    epd.sleep();                                                                       // Power off, () → bool
    return 0;
}
