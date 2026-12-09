// IL91874 complete example: 320 x 300 B/W e-paper panel on a Raspberry Pi (Linux GCC).
// Wiring: DIN=GPIO10 (SPI0 MOSI), CLK=GPIO11, CS=GPIO8 (CE0), DC=GPIO25, RST=GPIO17, BUSY=GPIO24.
// Each refresh blocks for tens of seconds.
// The read_* calls need DOUT: join DIN and DOUT through a ~1 kOhm resistor to MISO (GPIO9).
#include <cstdio>
#include <cstdlib>
#include "DisplayConnectionLinux.h"
#include "OutputPinLinux.h"
#include "InputPinLinux.h"
#include "IL91874.h"

static uint8_t bwBuffer[12000];

int main() {
    const char* chip_path = getenv("GPIO_CHIP");
    if (!chip_path) chip_path = "/dev/gpiochip0";


    OutputPinLinux dc(chip_path, 25);                                                  // Create D/C# pin, (chip_path, offset=25)
    OutputPinLinux res(chip_path, 17, true);                                           // Create RES# pin, (chip_path, offset=17, initial_high=false)
    InputPinLinux  busy(chip_path, 24);                                                // Create BUSY_N pin, (chip_path, offset=24)
    DisplayConnectionLinux connection(0, 0, &dc, &res, &busy, DisplayWireMode::kHalfDuplexPin, 1000000); // Create display connection, (bus=0, device=0, dc, res, busy, wireMode=kSimplex, max_speed_hz=4000000)
    IL91874Full<DisplayConnectionLinux> epd(connection, bwBuffer);          // Create IL91874 driver, (connection, bw, red=nullptr, width=320, height=300, busy_timeout_ms=30000)
    if (!epd.valid()) {
        std::printf("IL91874 init failed: BUSY_N never went high\n");
        return 1;
    }
    typedef IL91874Full<DisplayConnectionLinux> Epd;
    epd.clear(Epd::WHITE);                                                             // Fill framebuffer, (color=WHITE)
                                                                                          // framebuffer set to white
    epd.set_pixel(5, 5, Epd::BLACK);                                                   // Set pixel, (x, y, color=BLACK)
                                                                                          // clears the framebuffer bit for that pixel
    epd.draw_rect(20, 20, 100, 60, Epd::BLACK, true);                                    // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
                                                                                          // filled black block
    epd.draw_line(0, 0, 319, 299, Epd::BLACK);                                         // Draw line, (x0, y0, x1, y1, color=BLACK)
                                                                                          // Bresenham diagonal
    static const uint8_t box[4] = {0xFF, 0x81, 0x81, 0xFF};
    epd.blit(150, 20, box, 8, 4);                                                      // Copy 1-bpp bitmap, (x, y, data, w, h, color=BLACK)
                                                                                          // 8 x 4 box, MSB first
    uint8_t colour = epd.get_pixel(30, 30);                                            // Read framebuffer pixel, (x, y) → color
                                                                                          // BLACK here
    epd.set_mode(Epd::MODE_KW);                                                       // Select pixel mode, (mode) → bool
                                                                                          // PSR.BWR set: black/white (MODE_KWR needs a red buffer)
    epd.set_flip(false, false);                                                        // Mirror output, (horizontal, vertical)
                                                                                          // PSR.SHL / UD at power-on values
    epd.set_power(10.0f, 10.0f, 3.0f, 16.0f);                                         // Set source/gate power, (vsh V, vsl V, vshr V, vgh=16 V)
                                                                                          // PWR: +-10 V sources, +-16 V gates
    epd.set_osc(0, 60);                                                            // Set oscillator, (sel_div 0–3, sel_f 0–63)
                                                                                          // power-on value 0x3C = 76.29 Hz
    epd.set_soft_start(0x17, 0x17, 0x17);                                             // Set booster soft start, (a, b, c)
                                                                                          // vendor BTST phases
    epd.set_power_off_delays(5, 10, 40);                                             // Set power-off delays, (vsh_ms, vsl_ms, vshr_ms: 5/10/20/40)
                                                                                          // PFS: VSH 5 ms, VSL 10 ms, VSHR 40 ms
    epd.set_interval(7);                                                               // Set VCOM/data interval, (cdi 0–15, border=2, polarity=1)
                                                                                          // keeps DDX = 01 so the framebuffer mapping holds
    epd.set_temperature_sensor(false, 0);                                              // Select temperature sensor, (external, offset -7..7 °C)
                                                                                          // internal sensor, no offset
    uint8_t status = 0;
    int8_t temperature = 0;
    uint8_t lutRev = 0;
    bool haveStatus = epd.read_status(&status);                                        // Read FLG, (status*) → bool
                                                                                          // needs DOUT wired (half-duplex)
    bool haveTemp = epd.read_temperature(&temperature);                                // Read sensor, (celsius*) → bool
                                                                                          // signed internal temperature
    bool haveRev = epd.read_revision(&lutRev);                                     // Read REV, (lut_rev*) → bool
                                                                                          // LUT_REV
    epd.show();                                                                        // Update display, () → bool
                                                                                          // DTM1, DTM2, PON, DRF, POF; takes tens of seconds
    epd.draw_rect(40, 100, 80, 40, Epd::BLACK, true);                                  // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
    epd.show_region(40, 100, 80, 40);                                                  // Refresh a window, (x, y, w, h, data_follow_vcom=false) → bool
                                                                                          // PDTM1/PDTM2 + PDRF: only the window is written and refreshed
    bool ready = epd.wait_busy(1000);                                                  // Wait for BUSY_N high, (timeout_ms) → bool
                                                                                          // true when the controller is idle
    const uint8_t cdi[1] = {0x97};
    epd.send_command(0x50, cdi, 1);                                                   // Send raw command, (command, data*, len)
                                                                                          // rewrites CDI with its B/W value 0x97
    epd.sleep();                                                                       // Enter deep sleep, () → bool
    epd.wake();                                                                        // Reset and re-initialise, () → bool
                                                                                          // framebuffer is kept
    std::printf("colour=%u status=%s%02X temperature=%s%d lut_rev=%02X ready=%d\n", (unsigned)colour,
                haveStatus ? "0x" : "n/a ", status, haveTemp ? "" : "n/a ", temperature, lutRev, ready);
    (void)haveRev;
    std::printf("===DONE: 0 passed, 0 failed===\n");
    return 0;
}
