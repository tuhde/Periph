// IL91874 complete example: 320 x 300 B/W e-paper panel, ESP-IDF (ESP32-S3 / ESP32, SPI2).
// Wiring: DIN=GPIO23, CLK=GPIO18, CS=GPIO5, DC=GPIO17, RST=GPIO16, BUSY=GPIO4, DOUT=GPIO19 (MISO)
// Each refresh blocks for tens of seconds. The read_* calls need DOUT: join DIN and DOUT through a ~1 kOhm resistor to MISO.
#include <stdio.h>
#include <driver/spi_master.h>
#include <driver/gpio.h>
#include <esp_timer.h>
#include "DisplayConnectionESPIDF.h"
#include "OutputPinESPIDF.h"
#include "InputPinESPIDF.h"
#include "IL91874.h"

#define PRINT printf
#define NOW_MS() ((uint32_t)(esp_timer_get_time() / 1000))

static uint8_t bwBuffer[12000];

extern "C" void app_main(void) {
    spi_bus_config_t bus_cfg = {};
    bus_cfg.mosi_io_num = static_cast<gpio_num_t>(23);
    bus_cfg.miso_io_num = static_cast<gpio_num_t>(19);
    bus_cfg.sclk_io_num = static_cast<gpio_num_t>(18);
    bus_cfg.quadwp_io_num = static_cast<gpio_num_t>(-1);
    bus_cfg.quadhd_io_num = static_cast<gpio_num_t>(-1);
    bus_cfg.max_transfer_sz = 4092;
    spi_bus_initialize(SPI2_HOST, &bus_cfg, SPI_DMA_CH_AUTO);

    // CS# is driven by the SPI driver (spics_io_num), so the connection gets cs = nullptr.
    spi_device_interface_config_t dev_cfg = {};
    dev_cfg.clock_speed_hz = 1000000;
    dev_cfg.mode = 0;
    dev_cfg.spics_io_num = static_cast<gpio_num_t>(5);
    dev_cfg.queue_size = 1;
    spi_device_handle_t dev;
    spi_bus_add_device(SPI2_HOST, &dev_cfg, &dev);

    OutputPinESPIDF dc(static_cast<gpio_num_t>(17));    // Create D/C# pin, (gpio)
    OutputPinESPIDF res(static_cast<gpio_num_t>(16));   // Create RES# pin, (gpio)
    InputPinESPIDF  busy(static_cast<gpio_num_t>(4));   // Create BUSY_N pin, (gpio)

    DisplayConnectionESPIDF connection(dev, nullptr, &dc, &res, &busy, DisplayWireMode::kHalfDuplexPin);   // Create display connection, (dev, cs=nullptr, dc, res, busy, wireMode=kSimplex)
    IL91874Full<DisplayConnectionESPIDF> epd(connection, bwBuffer);   // Create IL91874 driver, (connection, bw, red=nullptr, width=320, height=300, busy_timeout_ms=30000)
    if (!epd.valid()) {
        PRINT("IL91874 init failed: BUSY_N never went high\n");
        return;
    }
    typedef IL91874Full<DisplayConnectionESPIDF> Epd;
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
    PRINT("colour=%u status=%s%02X temperature=%s%d lut_rev=%02X ready=%d\n", (unsigned)colour,
                haveStatus ? "0x" : "n/a ", status, haveTemp ? "" : "n/a ", temperature, lutRev, ready);
    (void)haveRev;
    PRINT("===DONE: 0 passed, 0 failed===\n");
}
