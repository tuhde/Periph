// SSD1675A demo example: SSD1675A / IL3897 e-paper panel (160 x 296), ESP-IDF (ESP32 / ESP32-S3, SPI2).
// Wiring: DIN=GPIO23, CLK=GPIO18, CS=GPIO5, DC=GPIO17, RST=GPIO16, BUSY=GPIO4
// Each refresh blocks for several seconds (about 15 s on three-colour panels).
#include <stdio.h>
#include <driver/spi_master.h>
#include <driver/gpio.h>
#include <esp_timer.h>
#include "DisplayConnectionESPIDF.h"
#include "OutputPinESPIDF.h"
#include "InputPinESPIDF.h"
#include "SSD1675A.h"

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
    typedef SSD1675AFull<DisplayConnectionESPIDF> Epd;
    Epd epd(connection, 160, 296);                                             // Create SSD1675A driver, (connection, width=160, height=296, busy_timeout_ms=30000 ms)
    if (!epd.valid()) {
        printf("SSD1675A init failed: BUSY never went low\n");
        return;
    }

    // --- Compose the status card in the framebuffer ---
    // White page with a one-pixel black border and a red header bar across the top 30 rows.
    epd.clear(Epd::WHITE);                                                     // Fill framebuffer, (color=WHITE)
    epd.draw_rect(0, 0, epd.width(), epd.height(), Epd::BLACK);                // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
    epd.draw_rect(0, 0, epd.width(), 30, Epd::RED, true);                      // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)

    // --- Bar chart of six values ---
    // Axes first, then one filled bar per value, scaled to the panel height.
    static const int16_t values[6] = {60, 110, 80, 170, 140, 95};
    const int16_t base = static_cast<int16_t>(epd.height() - 24);
    const int16_t span = static_cast<int16_t>(base - 50);
    epd.draw_line(12, base, 156, base, Epd::BLACK);                            // Draw line, (x0, y0, x1, y1, color=BLACK)
    epd.draw_line(12, 50, 12, base, Epd::BLACK);                               // Draw line, (x0, y0, x1, y1, color=BLACK)
    for (int i = 0; i < 6; i++) {
        int16_t v = static_cast<int16_t>(static_cast<int32_t>(values[i]) * span / 190);
        epd.draw_rect(20 + i * 24, base - v, 16, v, Epd::BLACK, true);         // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
    }

    // --- First full update ---
    // show() writes both RAM planes and blocks until BUSY goes low again.
    uint32_t t0 = NOW_MS();
    bool ok = epd.show();                                                      // Update display, () → bool
    PRINT("show %s after %lu ms\n", ok ? "done" : "timed out", (unsigned long)(NOW_MS() - t0));

    // --- Change one bar and rewrite only its columns ---
    // show_region() sends only that window to RAM; the waveform is still a full one,
    // so the whole panel flashes.
    epd.draw_rect(68, 50, 16, span, Epd::WHITE, true);                         // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
    epd.draw_rect(68, base - span / 5, 16, span / 5, Epd::BLACK, true);        // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
    t0 = NOW_MS();
    ok = epd.show_region(68, 50, 16, span);                                    // Write a RAM window and update, (x, y, w, h) → bool
    PRINT("show_region %s after %lu ms\n", ok ? "done" : "timed out", (unsigned long)(NOW_MS() - t0));
    t0 = NOW_MS();
    epd.wait_busy();                                                           // Wait for BUSY low, () → bool
    PRINT("BUSY wait took %lu ms\n", (unsigned long)(NOW_MS() - t0));

    // --- Keep the image, power down ---
    // The picture stays without power; deep sleep stops the controller drawing current.
    epd.sleep();                                                               // Enter deep sleep, (retain_ram=true) → bool
}
