// ST7565 minimal example: 128 x 64 monochrome LCD module (EA DOGM128 or similar), ESP-IDF (ESP32-S3 / ESP32, SPI2)
// Wiring: SI=GPIO23, SCL=GPIO18, CS1B=GPIO5, A0=GPIO17, RSTB=GPIO16.
// Minimal use: a border and a diagonal on the 128 x 64 panel.
#include <stdio.h>
#include <driver/spi_master.h>
#include <driver/gpio.h>
#include <esp_timer.h>
#include "DisplayConnectionESPIDF.h"
#include "OutputPinESPIDF.h"
#include "InputPinESPIDF.h"
#include "ST7565.h"

#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#define DELAY_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms))
#define PRINT printf
#define NOW_MS() ((uint32_t)(esp_timer_get_time() / 1000))

static void run(ST7565Minimal<DisplayConnectionESPIDF>& lcd) {
    lcd.clear();                                            // Clear framebuffer, () → void
    for (int16_t x = 0; x < 128; x++) {
        lcd.set_pixel(x, 0);                                // Set pixel, (x 0..127, y 0..63, on=true) → void
        lcd.set_pixel(x, 63);                               // Set pixel, (x 0..127, y 0..63, on=true) → void
        lcd.set_pixel(x, x / 2);                            // Set pixel, (x 0..127, y 0..63, on=true) → void
    }
    for (int16_t y = 0; y < 64; y++) {
        lcd.set_pixel(0, y);                                // Set pixel, (x 0..127, y 0..63, on=true) → void
        lcd.set_pixel(127, y);                              // Set pixel, (x 0..127, y 0..63, on=true) → void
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
    static ST7565Minimal<DisplayConnectionESPIDF> lcd(connection);  // Create ST7565 driver, (connection, width=128, height=64, column_offset=4, bias=9, regulation_ratio=6.5, contrast=22, ...)
    if (!lcd.valid()) {
        PRINT("ST7565 init failed (check wiring)\n");
        return;
    }
    run(lcd);
}
