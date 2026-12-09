// SSD1675A complete example: SSD1675A / IL3897 e-paper panel (160 x 296), Zephyr (rpi_pico2, SPI0 + display-dc/res/busy aliases from the board overlay).
// Wiring: see cpp/boards/zephyr/rpi_pico2_rp2350a_m33.overlay
// Each refresh blocks for several seconds (about 15 s on three-colour panels).
#include <zephyr/kernel.h>
#include <zephyr/sys/printk.h>
#include <zephyr/drivers/spi.h>
#include "DisplayConnectionZephyr.h"
#include "OutputPinZephyr.h"
#include "InputPinZephyr.h"
#include "SSD1675A.h"

#define PRINT printk
#define NOW_MS() ((uint32_t)k_uptime_get())

int main(void) {
    const struct device* spi_dev = DEVICE_DT_GET(DT_NODELABEL(spi0));

    struct spi_config spi_cfg = {};
    spi_cfg.frequency = 4000000;
    spi_cfg.operation = SPI_WORD_SET(8) | SPI_TRANSFER_MSB | SPI_OP_MODE_MASTER;

    // CS# is driven by the connection (not by the SPI driver) so it can stay low across
    // a command and its data; drop the active-low flag because it sets the pin level.
    struct gpio_dt_spec csSpec = GPIO_DT_SPEC_GET(DT_NODELABEL(spi0), cs_gpios);
    csSpec.dt_flags &= ~GPIO_ACTIVE_LOW;
    const struct gpio_dt_spec dcSpec   = GPIO_DT_SPEC_GET(DT_ALIAS(display_dc), gpios);
    const struct gpio_dt_spec resSpec  = GPIO_DT_SPEC_GET(DT_ALIAS(display_res), gpios);
    const struct gpio_dt_spec busySpec = GPIO_DT_SPEC_GET(DT_ALIAS(display_busy), gpios);

    OutputPinZephyr cs(csSpec);                       // Create CS# pin, (gpio_dt_spec)
    OutputPinZephyr dc(dcSpec);                       // Create D/C# pin, (gpio_dt_spec)
    OutputPinZephyr res(resSpec);                     // Create RES# pin, (gpio_dt_spec)
    InputPinZephyr  busy(busySpec);                   // Create BUSY pin, (gpio_dt_spec)
    DisplayConnectionZephyr connection(spi_dev, spi_cfg, &cs, &dc, &res, &busy,
                                       DisplayWireMode::kSimplex, 10000);  // Create display connection, (spi_dev, spi_cfg, cs, dc, res, busy, wireMode, resetPulseUs=200 µs)
    typedef SSD1675AFull<DisplayConnectionZephyr> Epd;
    Epd epd(connection, 160, 296);                                             // Create SSD1675A driver, (connection, width=160, height=296, busy_timeout_ms=30000 ms)
    if (!epd.valid()) {
        printk("SSD1675A init failed: BUSY never went low\n");
        return 1;
    }

    epd.clear(Epd::WHITE);                                                     // Fill framebuffer, (color=WHITE)
                                                                               // B/W plane white, red plane empty
    epd.set_pixel(5, 5, Epd::BLACK);                                           // Set pixel, (x, y, color=BLACK) → bool
                                                                               // clears the B/W bit for that pixel
    epd.draw_rect(20, 20, 100, 60, Epd::RED, true);                            // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
                                                                               // filled red block, allocates the red plane
    epd.draw_line(0, 0, 159, 295, Epd::BLACK);                                 // Draw line, (x0, y0, x1, y1, color=BLACK)
                                                                               // Bresenham diagonal
    static const uint8_t box[4] = {0xFF, 0x81, 0x81, 0xFF};
    epd.blit(130, 20, box, 8, 4);                                              // Copy 1-bpp bitmap, (x, y, data, w, h, color=BLACK)
                                                                               // 8 x 4 box, MSB first
    uint8_t colour = epd.get_pixel(30, 30);                                    // Read framebuffer pixel, (x, y) → colour
                                                                               // RED here
    epd.set_flip(false, false);                                                // Mirror output, (horizontal, vertical)
                                                                               // data entry X+/Y+, the default orientation
    epd.set_temperature(25.0f);                                                // Set OTP waveform temperature, (celsius °C)
                                                                               // host value, written to the temperature register (0x1A) before each update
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
    epd.set_gate_scan(false, false, false);                                    // Set gate scan order, (gd, sm, tb, start=0)
                                                                               // driver output control B[2:0] = 0
    epd.set_gate_voltage(21.0f);                                               // Set VGH, (volts 10–21 V)
                                                                               // 0.5 V steps
    epd.set_source_voltage(15.0f, 5.0f, -15.0f);                               // Set source voltages, (vsh1 V, vsh2 V, vsl V) → bool
                                                                               // the power-on values
    epd.set_vcom(-2.0f);                                                       // Set VCOM, (volts -0.2 – -3.0 V)
                                                                               // 0.1 V steps
    epd.set_border(0x05);                                                      // Set border waveform, (value)
                                                                               // border follows the white LUT
    epd.set_soft_start(0x8B, 0x9C, 0x96, 0x0F);                                // Set booster soft start, (a, b, c, d)
                                                                               // the power-on values
    epd.use_external_sensor(false);                                            // Select temperature source, (enabled)
                                                                               // false: host temperature; true: I2C sensor on TSCL/TSDA
    epd.set_frame_timing(48, 10);                                              // Set frame timing, (dummy_lines, gate_width)
                                                                               // power-on values: 50 Hz at 296 lines
    epd.use_otp_waveform();                                                    // Use the OTP waveform, ()
                                                                               // back to the waveform selected by the temperature
    static const uint8_t lut[70] = {0};
    epd.write_lut(lut, sizeof(lut));                                           // Load a user waveform, (lut, len 70 or 76) → bool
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
    return 0;
}
