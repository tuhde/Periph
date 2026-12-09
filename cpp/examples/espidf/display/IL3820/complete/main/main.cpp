// IL3820 complete example: IL3820 e-paper panel (128 x 296, believed), ESP-IDF (ESP32 / ESP32-S3, SPI2).
// Wiring: DIN=GPIO23, CLK=GPIO18, CS=GPIO5, DC=GPIO17, RST=GPIO16, BUSY=GPIO4
// Each refresh blocks for several seconds.
#include <stdio.h>
#include <driver/spi_master.h>
#include <driver/gpio.h>
#include <esp_timer.h>
#include "DisplayConnectionESPIDF.h"
#include "OutputPinESPIDF.h"
#include "InputPinESPIDF.h"
#include "IL3820.h"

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
    typedef IL3820Full<DisplayConnectionESPIDF> Epd;
    Epd epd(connection, 128, 296);                                             // Create IL3820 driver, (connection, width=240, height=320, busy_timeout_ms=30000 ms)
    if (!epd.valid()) {
        printf("IL3820 init failed: BUSY never went low\n");
        return;
    }

    epd.clear(Epd::WHITE);                                                     // Fill framebuffer, (color=WHITE)
                                                                               // whole framebuffer white
    epd.set_pixel(5, 5, Epd::BLACK);                                           // Set pixel, (x, y, color=BLACK) → bool
                                                                               // clears the bit for that pixel
    epd.draw_rect(20, 20, 80, 60, Epd::BLACK, true);                           // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
                                                                               // filled black block
    epd.draw_line(0, 0, 127, 295, Epd::BLACK);                                 // Draw line, (x0, y0, x1, y1, color=BLACK)
                                                                               // Bresenham diagonal
    static const uint8_t box[4] = {0xFF, 0x81, 0x81, 0xFF};
    epd.blit(100, 20, box, 8, 4);                                              // Copy 1-bpp bitmap, (x, y, data, w, h, color=BLACK)
                                                                               // 8 x 4 box, MSB first
    uint8_t colour = epd.get_pixel(30, 30);                                    // Read framebuffer pixel, (x, y) → colour
                                                                               // BLACK here
    epd.set_flip(false, false);                                                // Mirror output, (horizontal, vertical)
                                                                               // data entry X+/Y+, the default orientation
    epd.set_temperature(25.0f);                                                // Set OTP waveform temperature, (celsius °C)
                                                                               // host value, written to the temperature register (0x1A) before each update
    epd.show();                                                                // Update display, () → bool
                                                                               // writes the RAM, updates, waits for BUSY, syncs the history buffer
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
    epd.set_gate_scan(false, false, false);                                    // Set gate scan order, (gd, sm, tb, start=0)
                                                                               // driver output control B[2:0] = 0
    epd.set_gate_voltage(22.0f, -20.0f);                                       // Set VGH and VGL, (vgh 15–22 V, vgl -15 – -20 V)
                                                                               // the power-on values, 0.5 V steps
    epd.set_source_voltage(15.0f);                                             // Set VSH = -VSL, (volts 10–17 V)
                                                                               // the power-on value
    epd.set_vcom(0x55);                                                        // Set VCOM, (code)
                                                                               // raw register value, the datasheet has no code table
    epd.set_border(0x33);                                                      // Set border waveform, (value)
                                                                               // border stays in the white state
    epd.set_soft_start(0xCF, 0xCE, 0x8D);                                      // Set booster soft start, (a, b, c)
                                                                               // the power-on value
    epd.use_external_sensor(false);                                            // Select temperature source, (enabled)
                                                                               // false: host temperature; true: I2C sensor on TSCL/TSDA (0x1D)
    epd.set_initial_display(true);                                             // Include the initial display stage, (enabled)
                                                                               // true: full-screen flash first (0xFF); false: differential update (0xF7)
    epd.set_initial_update(1, false, 0);                                       // Display update control 1, (option 0–3, bypass=false, bypass_value=0)
                                                                               // power-on value: GS0 -> GS1
    epd.set_frame_timing(2, 8);                                                // Set frame timing, (dummy_lines, gate_width)
                                                                               // power-on values
    epd.set_non_overlap(10);                                                   // Set gate/source non-overlap, (clocks 4–28)
                                                                               // power-on value
    epd.use_otp_waveform();                                                    // Use the OTP waveform, ()
                                                                               // back to the waveform selected by the temperature
    static const uint8_t lut[30] = {0};
    epd.write_lut(lut, sizeof(lut));                                           // Load a user waveform, (lut, len 30) → bool
                                                                               // placeholder: use the panel maker's table
    epd.send_command(0xFF);                                                    // Send raw command, (command, data=nullptr, len=0)
                                                                               // NOP
    epd.sleep();                                                               // Enter deep sleep, () → bool
                                                                               // RAM content is lost
    epd.wake();                                                                // Reset and re-initialise, () → bool
                                                                               // framebuffer kept, OTP waveform restored
    epd.sleep();                                                               // Enter deep sleep, () → bool
                                                                               // leave the controller powered down
    PRINT("colour %u, ready %d\n", colour, ready ? 1 : 0);
    PRINT("===DONE: 0 passed, 0 failed===\n");
}
