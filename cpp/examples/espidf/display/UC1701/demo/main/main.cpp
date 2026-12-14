// UC1701 demo example: 102 x 64 monochrome LCD module (EA DOGS102), ESP-IDF (ESP32-S3 / ESP32, SPI2)
// Wiring: SDA=GPIO23, SCK=GPIO18, CS0=GPIO5, CD=GPIO17, RST=GPIO16.
// Demo: bouncing ball, contrast sweep, inversion, rotation, scroll and power save.
#include <stdio.h>
#include <driver/spi_master.h>
#include <driver/gpio.h>
#include <esp_timer.h>
#include "DisplayConnectionESPIDF.h"
#include "OutputPinESPIDF.h"
#include "InputPinESPIDF.h"
#include "UC1701.h"

#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#define DELAY_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms))
#define PRINT printf
#define NOW_MS() ((uint32_t)(esp_timer_get_time() / 1000))

static void run(UC1701Full<DisplayConnectionESPIDF>& lcd) {
    // --- Bounce a ball inside a border for 10 s at about 10 frames per second ---
    // LCDs respond slowly, so a higher frame rate would only smear the ball.
    lcd.clear();                                            // Clear framebuffer, () → void
    lcd.draw_rect(0, 0, 102, 64);                           // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
    int16_t bx = 20, by = 12, dx = 3, dy = 2;
    for (int frame = 0; frame < 100; frame++) {
        lcd.draw_rect(bx, by, 6, 6, false, true);           // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
        if (bx + dx < 1 || bx + dx > 95) dx = -dx;
        if (by + dy < 1 || by + dy > 57) dy = -dy;
        bx += dx;
        by += dy;
        lcd.draw_rect(bx, by, 6, 6, true, true);            // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
        lcd.show();                                         // Send framebuffer to the display, () → void
        DELAY_MS(100);
    }

    // --- Sweep the contrast 16 steps below and above the start value and back ---
    const int start = 16;
    for (int i = 0; i <= 64; i++) {
        const int offset = i <= 16 ? -i : i <= 48 ? i - 32 : 64 - i;
        int value = start + offset;
        if (value < 0) value = 0;
        if (value > 37) value = 37;  // VLCD limit at the default ratio 7
        lcd.set_contrast(static_cast<uint8_t>(value));      // Set electronic volume, (value 0..63) → bool
        DELAY_MS(80);
    }

    // --- Invert twice, rotate by 180° and back ---
    for (int i = 0; i < 2; i++) {
        lcd.set_invert(true);                               // Invert display, (on) → void
        DELAY_MS(400);
        lcd.set_invert(false);                              // Invert display, (on) → void
        DELAY_MS(400);
    }
    lcd.set_flip(true, true);                               // Mirror display, (horizontal, vertical) → void
    DELAY_MS(1500);
    lcd.set_flip(false, false);                             // Mirror display, (horizontal, vertical) → void
    DELAY_MS(1500);

    // --- Hardware scroll, then power save ---
    // The start line moves the picture inside the controller, no data is sent again.
    for (int step = 0; step < 128; step++) {
        lcd.set_start_line(static_cast<uint8_t>(step < 64 ? step : 127 - step));// Scroll, (line 0..63) → void
        DELAY_MS(30);
    }
    lcd.sleep();                                            // Enter power save, () → void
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
    static UC1701Full<DisplayConnectionESPIDF> lcd(connection);  // Create UC1701 driver, (connection, width=102, height=64, column_offset=30, bias=9, resistor_ratio=7, contrast=16, ...)
    if (!lcd.valid()) {
        PRINT("UC1701 init failed (check wiring)\n");
        return;
    }
    run(lcd);
}
