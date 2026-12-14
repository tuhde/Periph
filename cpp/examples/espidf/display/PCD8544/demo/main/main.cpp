// PCD8544 demo example: 84 x 48 Nokia 5110 LCD module, ESP-IDF (ESP32-S3 / ESP32, SPI2)
// Wiring: DIN=GPIO23, CLK=GPIO18, CE=GPIO5, DC=GPIO17, RST=GPIO16.
// Demo: bouncing ball, contrast sweep, inversion and power-down.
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

static void run(PCD8544Full<DisplayConnectionESPIDF>& lcd) {
    // --- Bounce a ball inside a border for 10 s at about 5 frames per second ---
    // This LCD responds slowly, so a higher frame rate would only smear the ball.
    lcd.clear();                                            // Clear framebuffer, () → void
    lcd.draw_rect(0, 0, 84, 48);                            // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
    int16_t bx = 10, by = 8, dx = 3, dy = 2;
    for (int frame = 0; frame < 50; frame++) {
        lcd.draw_rect(bx, by, 4, 4, false, true);           // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
        if (bx + dx < 1 || bx + dx > 79) dx = -dx;
        if (by + dy < 1 || by + dy > 43) dy = -dy;
        bx += dx;
        by += dy;
        lcd.draw_rect(bx, by, 4, 4, true, true);            // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
        lcd.show();                                         // Send framebuffer to the display, () → void
        DELAY_MS(200);
    }

    // --- Sweep the contrast 10 steps below to 10 steps above the start value and back ---
    const int start = 60;
    for (int i = 0; i <= 40; i++) {
        const int offset = i <= 10 ? -i : i <= 30 ? i - 20 : 40 - i;
        int value = start + offset;
        if (value < 0) value = 0;
        if (value > 90) value = 90;
        lcd.set_contrast(static_cast<uint8_t>(value));      // Set LCD voltage VOP, (value 0..90) → bool
        DELAY_MS(150);
    }

    // --- Invert twice, then power down with a blank RAM ---
    for (int i = 0; i < 2; i++) {
        lcd.set_invert(true);                               // Invert display, (on) → void
        DELAY_MS(400);
        lcd.set_invert(false);                              // Invert display, (on) → void
        DELAY_MS(400);
    }
    lcd.sleep();                                            // Enter power-down, () → void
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
    static PCD8544Full<DisplayConnectionESPIDF> lcd(connection);  // Create PCD8544 driver, (connection, contrast=60 0..90, bias=3 0..7, temp_coefficient=0 0..3)
    if (!lcd.valid()) {
        PRINT("PCD8544 init failed (check wiring)\n");
        return;
    }
    run(lcd);
}
