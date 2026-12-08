// SSD1680 complete example: Waveshare 2.7inch e-Paper (B) V2 (176 x 264), ESP-IDF (ESP32 / ESP32-S3, SPI2).
// Wiring: DIN=GPIO23, CLK=GPIO18, CS=GPIO5, DC=GPIO17, RST=GPIO16, BUSY=GPIO4
// Each refresh blocks for several seconds (about 15 s on three-colour panels).
#include <stdio.h>
#include <driver/spi_master.h>
#include <driver/gpio.h>
#include <esp_timer.h>
#include "DisplayConnectionESPIDF.h"
#include "OutputPinESPIDF.h"
#include "InputPinESPIDF.h"
#include "SSD1680.h"

#define PRINT printf
#define NOW_MS() ((uint32_t)(esp_timer_get_time() / 1000))

extern "C" void app_main(void) {
    spi_bus_config_t bus_cfg = {};
    bus_cfg.mosi_io_num = static_cast<gpio_num_t>(23);
    bus_cfg.miso_io_num = static_cast<gpio_num_t>(-1);
    bus_cfg.sclk_io_num = static_cast<gpio_num_t>(18);
    bus_cfg.quadwp_io_num = static_cast<gpio_num_t>(-1);
    bus_cfg.quadhd_io_num = static_cast<gpio_num_t>(-1);
    bus_cfg.max_transfer_sz = 4092;
    spi_bus_initialize(SPI2_HOST, &bus_cfg, SPI_DMA_CH_AUTO);

    // CS# is driven by the connection (spics_io_num = -1) so it can stay low across a
    // command and its data.
    spi_device_interface_config_t dev_cfg = {};
    dev_cfg.clock_speed_hz = 4000000;
    dev_cfg.mode = 0;
    dev_cfg.spics_io_num = -1;
    dev_cfg.queue_size = 1;
    spi_device_handle_t dev;
    spi_bus_add_device(SPI2_HOST, &dev_cfg, &dev);

    OutputPinESPIDF cs(static_cast<gpio_num_t>(5));     // Create CS# pin, (gpio)
    OutputPinESPIDF dc(static_cast<gpio_num_t>(17));    // Create D/C# pin, (gpio)
    OutputPinESPIDF res(static_cast<gpio_num_t>(16));   // Create RES# pin, (gpio)
    InputPinESPIDF  busy(static_cast<gpio_num_t>(4));   // Create BUSY pin, (gpio)
    DisplayConnectionESPIDF connection(dev, &cs, &dc, &res, &busy,
                                       DisplayWireMode::kSimplex, 4092, 10000);  // Create display connection, (dev, cs, dc, res, busy, wireMode, maxTransferBytes, resetPulseUs=200 µs)
    typedef SSD1680Full<DisplayConnectionESPIDF> Epd;
    Epd epd(connection, 176, 264);                                             // Create SSD1680 driver, (connection, width=176, height=296, busy_timeout_ms=30000 ms)
    if (!epd.valid()) {
        printf("SSD1680 init failed: BUSY never went low\n");
        return;
    }

    epd.clear(Epd::WHITE);                                                     // Fill framebuffer, (color=WHITE)
                                                                               // B/W plane white, red plane empty
    epd.set_pixel(5, 5, Epd::BLACK);                                           // Set pixel, (x, y, color=BLACK) → bool
                                                                               // clears the B/W bit for that pixel
    epd.draw_rect(20, 20, 100, 60, Epd::RED, true);                            // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
                                                                               // filled red block, allocates the red plane
    epd.draw_line(0, 0, 175, 263, Epd::BLACK);                                 // Draw line, (x0, y0, x1, y1, color=BLACK)
                                                                               // Bresenham diagonal
    static const uint8_t box[4] = {0xFF, 0x81, 0x81, 0xFF};
    epd.blit(130, 20, box, 8, 4);                                              // Copy 1-bpp bitmap, (x, y, data, w, h, color=BLACK)
                                                                               // 8 x 4 box, MSB first
    uint8_t colour = epd.get_pixel(30, 30);                                    // Read framebuffer pixel, (x, y) → colour
                                                                               // RED here
    epd.set_flip(false, false);                                                // Mirror output, (horizontal, vertical)
                                                                               // data entry X+/Y+, the default orientation
    epd.set_update_mode(Epd::MODE_COLOR);                                      // Select update mode, (mode)
                                                                               // three-colour waveform, sequence 0xF7
    epd.show();                                                                // Update display, () → bool
                                                                               // writes both planes, updates, waits for BUSY
    epd.draw_rect(40, 40, 80, 40, Epd::BLACK, true);                           // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
                                                                               // changes the framebuffer only
    epd.show_region(40, 40, 80, 40);                                           // Write a RAM window and update, (x, y, w, h) → bool
                                                                               // less SPI traffic, same refresh time
    epd.refresh();                                                             // Update from RAM, () → bool
                                                                               // re-runs the update without writing RAM
    bool ready = epd.wait_busy(1000);                                          // Wait for BUSY low, (timeout_ms) → bool
                                                                               // false when BUSY stays high

    // The settings below are not followed by a refresh: voltages and waveforms are
    // panel specific, and wake() restores the initialisation values.
    epd.set_gate_scan(false, false, false);                                    // Set gate scan order, (gd, sm, tb)
                                                                               // driver output control B[2:0] = 0
    epd.set_gate_voltage(20.0f);                                               // Set VGH, (volts 10–20 V)
                                                                               // 0.5 V steps
    epd.set_source_voltage(15.0f, 5.0f, -15.0f);                               // Set source voltages, (vsh1 V, vsh2 V, vsl V) → bool
                                                                               // the power-on values
    epd.set_vcom(-2.0f);                                                       // Set VCOM, (volts -0.2 – -3.0 V)
                                                                               // 0.1 V steps
    epd.set_border(0x05);                                                      // Set border waveform, (value)
                                                                               // border follows the white LUT
    epd.set_soft_start(0x8B, 0x9C, 0x96, 0x0F);                                // Set booster soft start, (a, b, c, d)
                                                                               // the power-on values
    epd.set_temperature_sensor(true);                                          // Select temperature sensor, (internal)
                                                                               // on-chip sensor
    epd.write_temperature(25.0f);                                              // Write temperature register, (celsius °C)
                                                                               // 12-bit value, 1/16 °C per LSB
    epd.set_source_output_mode(false);                                         // Select source range, (narrow)
                                                                               // S0 to S175
    static const uint8_t lut[153] = {0};
    epd.write_lut(lut, sizeof(lut));                                           // Load a user waveform, (lut, len 153 or 159) → bool
                                                                               // placeholder: use the panel maker's table
    epd.send_command(0x7F);                                                    // Send raw command, (command, data=nullptr, len=0)
                                                                               // NOP
    epd.sleep(false);                                                          // Enter deep sleep, (retain_ram=true) → bool
                                                                               // mode 2: RAM content is lost
    epd.wake();                                                                // Reset and re-initialise, () → bool
                                                                               // framebuffer kept, OTP waveform restored
    epd.sleep();                                                               // Enter deep sleep, (retain_ram=true) → bool
                                                                               // leave the controller powered down
    PRINT("colour %u, ready %d\n", colour, ready ? 1 : 0);
    PRINT("===DONE: 0 passed, 0 failed===\n");
}
