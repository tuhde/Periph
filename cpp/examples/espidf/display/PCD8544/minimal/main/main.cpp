// PCD8544 minimal example: 84 x 48 Nokia 5110 LCD module, ESP-IDF (ESP32-S3 / ESP32, SPI2)
// Wiring: DIN=GPIO23, CLK=GPIO18, CE=GPIO5, DC=GPIO17, RST=GPIO16.
// Minimal use: a border and a diagonal on the 84 x 48 panel.
#include <stdio.h>
#include <driver/spi_master.h>
#include <driver/gpio.h>
#include <esp_timer.h>
#include "DisplayConnectionESPIDF.h"
#include "OutputPinESPIDF.h"
#include "InputPinESPIDF.h"
#include "PCD8544.h"

#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#define DELAY_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms))
#define PRINT printf
#define NOW_MS() ((uint32_t)(esp_timer_get_time() / 1000))

static void run(PCD8544Minimal<DisplayConnectionESPIDF>& lcd) {
    lcd.clear();                                            // Clear framebuffer, () → void
    for (int16_t x = 0; x < 84; x++) {
        lcd.set_pixel(x, 0);                                // Set pixel, (x 0..83, y 0..47, on=true) → void
        lcd.set_pixel(x, 47);                               // Set pixel, (x 0..83, y 0..47, on=true) → void
        lcd.set_pixel(x, x / 2);                            // Set pixel, (x 0..83, y 0..47, on=true) → void
    }
    for (int16_t y = 0; y < 48; y++) {
        lcd.set_pixel(0, y);                                // Set pixel, (x 0..83, y 0..47, on=true) → void
        lcd.set_pixel(83, y);                               // Set pixel, (x 0..83, y 0..47, on=true) → void
    }
    lcd.show();                                             // Send framebuffer to the display, () → void
    PRINT("done\n");
}

extern "C" void app_main(void) {
    spi_bus_config_t bus_cfg = {};
    bus_cfg.mosi_io_num = static_cast<gpio_num_t>(23);
    bus_cfg.miso_io_num = static_cast<gpio_num_t>(-1);
    bus_cfg.sclk_io_num = static_cast<gpio_num_t>(18);
    bus_cfg.quadwp_io_num = static_cast<gpio_num_t>(-1);
    bus_cfg.quadhd_io_num = static_cast<gpio_num_t>(-1);
    bus_cfg.max_transfer_sz = 4092;
    spi_bus_initialize(SPI2_HOST, &bus_cfg, SPI_DMA_CH_AUTO);

    // CS# is driven by the SPI driver (spics_io_num), so the connection gets cs = nullptr.
    spi_device_interface_config_t dev_cfg = {};
    dev_cfg.clock_speed_hz = 4000000;
    dev_cfg.mode = 0;
    dev_cfg.spics_io_num = static_cast<gpio_num_t>(5);
    dev_cfg.queue_size = 1;
    spi_device_handle_t dev;
    spi_bus_add_device(SPI2_HOST, &dev_cfg, &dev);

    OutputPinESPIDF dc(static_cast<gpio_num_t>(17));    // Create D/C# pin, (gpio)
    OutputPinESPIDF res(static_cast<gpio_num_t>(16));   // Create RES# pin, (gpio)

    DisplayConnectionESPIDF connection(dev, nullptr, &dc, &res, nullptr);   // Create display connection, (dev, cs=nullptr, dc, res, busy, wireMode=kSimplex)
    static PCD8544Minimal<DisplayConnectionESPIDF> lcd(connection);  // Create PCD8544 driver, (connection, contrast=60 0..90, bias=3 0..7, temp_coefficient=0 0..3)
    if (!lcd.valid()) {
        PRINT("PCD8544 init failed (check wiring)\n");
        return;
    }
    run(lcd);
}
