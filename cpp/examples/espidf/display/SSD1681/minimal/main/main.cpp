// SSD1681 minimal example: Waveshare 1.54inch e-Paper (B/C) V2 (200 x 200), ESP-IDF (ESP32 / ESP32-S3, SPI2).
// Wiring: DIN=GPIO23, CLK=GPIO18, CS=GPIO5, DC=GPIO17, RST=GPIO16, BUSY=GPIO4
// Each refresh blocks for several seconds (about 15 s on three-colour panels).
#include <stdio.h>
#include <driver/spi_master.h>
#include <driver/gpio.h>
#include <esp_timer.h>
#include "DisplayConnectionESPIDF.h"
#include "OutputPinESPIDF.h"
#include "InputPinESPIDF.h"
#include "SSD1681.h"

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
    typedef SSD1681Minimal<DisplayConnectionESPIDF> Epd;
    Epd epd(connection, 200, 200);                                             // Create SSD1681 driver, (connection, width=200, height=200, busy_timeout_ms=30000 ms)
    if (!epd.valid()) {
        printf("SSD1681 init failed: BUSY never went low\n");
        return;
    }

    epd.clear(Epd::WHITE);                                                     // Fill framebuffer, (color=WHITE)
    epd.set_pixel(10, 10, Epd::BLACK);                                         // Set pixel, (x, y, color=BLACK) → bool
    for (int16_t x = 20; x < 120; x++) {
        epd.set_pixel(x, 40, Epd::RED);                                        // Set pixel, (x, y, color=BLACK) → bool
    }
    epd.show();                                                                // Update display (blocks for several seconds), () → bool
    epd.sleep();                                                               // Enter deep sleep, () → bool
}
