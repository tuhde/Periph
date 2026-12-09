// IL0376F complete example: 200 x 300 B/W e-paper panel, ESP-IDF (ESP32-S3 / ESP32, SPI2).
// Wiring: DIN=GPIO23, CLK=GPIO18, CS=GPIO5, DC=GPIO17, RST=GPIO16, BUSY=GPIO4, DOUT=GPIO19 (MISO)
// Each refresh blocks for tens of seconds. The read_* calls need DOUT: join DIN and DOUT through a ~1 kOhm resistor to MISO.
#include <stdio.h>
#include <driver/spi_master.h>
#include <driver/gpio.h>
#include <esp_timer.h>
#include "DisplayConnectionESPIDF.h"
#include "OutputPinESPIDF.h"
#include "InputPinESPIDF.h"
#include "IL0376F.h"

#define PRINT printf
#define NOW_MS() ((uint32_t)(esp_timer_get_time() / 1000))

// The chip has no OTP waveform: kWaveform must be the module vendor's eight 15-byte LUTs (0x20..0x27).
// This all-zero placeholder drives nothing; replace it before expecting a picture.
static const uint8_t kWaveform[120] = {0};
static uint8_t bwBuffer[15000];
static uint8_t redBuffer[7500];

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
    IL0376FFull<DisplayConnectionESPIDF> epd(connection, kWaveform, bwBuffer, redBuffer);   // Create IL0376F driver, (connection, waveform, bw, red=nullptr, width=200, height=300, busy_timeout_ms=30000)
    if (!epd.valid()) {
        PRINT("IL0376F init failed: BUSY_N never went high\n");
        return;
    }
    typedef IL0376FFull<DisplayConnectionESPIDF> Epd;
    epd.clear(Epd::WHITE);                                                             // Fill framebuffer, (color=WHITE)
                                                                                          // framebuffer set to white
    epd.set_pixel(5, 5, Epd::BLACK);                                                   // Set pixel, (x, y, color=BLACK)
                                                                                          // clears the framebuffer bit for that pixel
    epd.draw_rect(20, 20, 100, 60, Epd::BLACK, true);                                    // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
                                                                                          // filled black block
    epd.draw_line(0, 0, 199, 299, Epd::BLACK);                                         // Draw line, (x0, y0, x1, y1, color=BLACK)
                                                                                          // Bresenham diagonal
    static const uint8_t box[4] = {0xFF, 0x81, 0x81, 0xFF};
    epd.blit(150, 20, box, 8, 4);                                                      // Copy 1-bpp bitmap, (x, y, data, w, h, color=BLACK)
                                                                                          // 8 x 4 box, MSB first
    uint8_t colour = epd.get_pixel(30, 30);                                            // Read framebuffer pixel, (x, y) → color
                                                                                          // BLACK here
    epd.set_mode(Epd::MODE_KWR);                                                      // Select pixel mode, (mode) → bool
                                                                                          // PSR.KWR cleared: LUT1 + LUT2, RED becomes available (needs the red buffer)
    epd.draw_rect(20, 100, 60, 20, Epd::RED, true);                                   // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
                                                                                          // red plane bits set, white under the red pixels
    epd.set_flip(false, false);                                                        // Mirror output, (horizontal, vertical)
                                                                                          // PSR.SHL / UD at power-on values
    epd.set_power(3, 20.0f, 4.0f, -4.0f);                                             // Set power, (rvshls 0–3, vgh=20 V, vdps=4.0 V, vdns=-4.0 V)
                                                                                          // PWR: ±15 V sources, 20 V gate, red levels ±4 V
    epd.set_frame_rate(50);                                                           // Set frame rate, (hz) → nearest PLL M/N value
                                                                                          // M5/N2, the power-on 50 Hz
    epd.set_soft_start(0x0F, 0x0E, 0x0D);                                             // Set booster soft start, (a, b, c)
                                                                                          // power-on BTST phases
    epd.set_waveform(kWaveform);                                                      // Replace the eight LUTs, (waveform*) → bool
                                                                                          // writes 0x20..0x27 again
    epd.set_interval(7);                                                              // Set VCOM/data interval, (cdi 0–15, border_floating=false, ddx=1)
                                                                                          // keeps DDX = 1 so the framebuffer mapping holds
    epd.set_temperature_sensor(true);                                                 // Select temperature sensor, (external)
                                                                                          // TSE 0x80: external LM75 (the initialisation default)
    uint8_t status = 0;
    int8_t temperature = 0;
    uint8_t revision = 0;
    bool lowPower = false;
    float vcom = 0;
    bool haveStatus = epd.read_status(&status);                                        // Read FLG, (status*) → bool
                                                                                          // needs DOUT wired (half-duplex)
    bool haveTemp = epd.read_temperature(&temperature);                                // Read sensor, (degC*) → bool
                                                                                          // external LM75 value, D[10:0] / 8
    bool haveRev = epd.read_revision(&revision);                                     // Read REV, (revision*) → bool
                                                                                          // one revision byte
    bool haveLow = epd.read_low_power(&lowPower);                                     // Read LPD, (low*) → bool
                                                                                          // true when VDD < 2.5 V
    bool haveVcom = epd.read_vcom(&vcom);                                             // Read measured VCOM, (volts*) → bool
                                                                                          // -0.1 V x VV[5:0]
    epd.show();                                                                        // Update display, () → bool
                                                                                          // DTM1, DTM2, PON, DRF, POF; takes tens of seconds
    epd.draw_rect(40, 100, 80, 40, Epd::GRAY1, true);                                  // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
    bool ready = epd.wait_busy(1000);                                                  // Wait for BUSY_N high, (timeout_ms) → bool
                                                                                          // true when the controller is idle
    const uint8_t cdi[1] = {0x17};
    epd.send_command(0x50, cdi, 1);                                                   // Send raw command, (command, data*, len)
                                                                                          // rewrites CDI with its power-on value 0x17
    epd.sleep();                                                                       // Power off, () → bool
    epd.wake();                                                                        // Reset and re-initialise, () → bool
                                                                                          // framebuffer is kept
    PRINT("colour=%u status=%s%02X temperature=%s%d revision=%02X low_power=%d vcom=%.1f ready=%d\n", (unsigned)colour,
                haveStatus ? "0x" : "n/a ", status, haveTemp ? "" : "n/a ", temperature, revision, (int)lowPower, (double)vcom, ready);
    (void)haveRev; (void)haveLow; (void)haveVcom;
    PRINT("===DONE: 0 passed, 0 failed===\n");
}
