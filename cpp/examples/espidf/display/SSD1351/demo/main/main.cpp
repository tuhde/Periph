// SSD1351 demo example: Waveshare 1.5inch RGB OLED, ESP-IDF (ESP32-S3 / ESP32, SPI2)
// Wiring: DIN=GPIO23, CLK=GPIO18, CS=GPIO5, DC=GPIO17, RST=GPIO16 (no BUSY line).
// Demo: a colour test card — colour bars, gray and RGB ramps, a master contrast fade, two inverse flashes and a scroll.
#include <stdio.h>
#include <driver/spi_master.h>
#include <driver/gpio.h>
#include <esp_timer.h>
#include "DisplayConnectionESPIDF.h"
#include "OutputPinESPIDF.h"
#include "InputPinESPIDF.h"
#include "SSD1351.h"

#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#define DELAY_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms))
#define PRINT printf
#define NOW_MS() ((uint32_t)(esp_timer_get_time() / 1000))

static uint8_t frameBuffer[128 * 128 * 2];

static void run(SSD1351Full<DisplayConnectionESPIDF>& oled) {
    typedef SSD1351Full<DisplayConnectionESPIDF> Chip;
    // --- Draw the test card into the framebuffer ---
    // Eight 16-pixel colour bars in the top half, a 128-step gray ramp and a 64-step red/green/blue
    // ramp in the bottom half show that all channels and the 5-6-5 depth work; the one-pixel frame
    // shows that the whole 128 x 128 area is addressed.
    static const uint16_t bars[8] = {
        Chip::WHITE, Chip::YELLOW, Chip::CYAN, Chip::GREEN, Chip::MAGENTA, Chip::RED, Chip::BLUE, Chip::BLACK
    };
    oled.clear(Chip::BLACK);                        // Fill framebuffer, (color=BLACK)
    for (int16_t x = 0; x < 128; x++) {
        oled.draw_rect(x, 1, 1, 62, bars[x / 16], true);  // Software rectangle, (x, y, w, h, color, fill=false)
        uint8_t g = static_cast<uint8_t>(x * 255 / 127);
        oled.draw_rect(x, 66, 1, 20, Chip::rgb(g, g, g), true);  // Software rectangle, (x, y, w, h, color, fill=false)
    }
    for (int16_t x = 0; x < 64; x++) {
        uint8_t v = static_cast<uint8_t>(x * 255 / 63);
        oled.draw_rect(2 * x, 88, 2, 12, Chip::rgb(v, 0, 0), true);   // Software rectangle, (x, y, w, h, color, fill=false)
        oled.draw_rect(2 * x, 100, 2, 12, Chip::rgb(0, v, 0), true);  // Software rectangle, (x, y, w, h, color, fill=false)
        oled.draw_rect(2 * x, 112, 2, 14, Chip::rgb(0, 0, v), true);  // Software rectangle, (x, y, w, h, color, fill=false)
    }
    oled.draw_rect(0, 0, 128, 128, Chip::WHITE);    // Software rectangle, (x, y, w, h, color, fill=false)
    oled.draw_line(0, 0, 127, 127, Chip::WHITE);    // Software line, (x0, y0, x1, y1, color)

    // --- Send it once and time the transfer ---
    uint32_t t0 = NOW_MS();
    oled.show();                                    // Send framebuffer, () → None
    PRINT("show() took %lu ms\n", static_cast<unsigned long>(NOW_MS() - t0));
    DELAY_MS(2000);

    // --- Fade the master contrast down and back up ---
    for (int i = 0; i < 32; i++) {
        oled.set_master_contrast(static_cast<uint8_t>(i < 16 ? 16 - i : i - 15));  // Master contrast, (n 1..16) n/16
        DELAY_MS(80);
    }

    // --- Flash the inverse mode twice ---
    for (int i = 0; i < 2; i++) {
        oled.set_display_mode(Chip::MODE_INVERSE);  // Display mode, (mode)
        DELAY_MS(400);
        oled.set_display_mode(Chip::MODE_NORMAL);   // Display mode, (mode)
        DELAY_MS(400);
    }

    // --- Scroll the test card ---
    // The chip scrolls its own RAM; stopping it rewrites the RAM from the framebuffer.
    oled.scroll_horizontal(true, 1, 0, 128, 1);     // Scroll setup, (right, columns, start_row, rows, interval 1..3)
    oled.scroll_start();                            // Start scrolling, ()
    DELAY_MS(5000);
    oled.scroll_stop();                             // Stop scrolling and redraw RAM, ()
    DELAY_MS(1000);

    // --- Power down ---
    oled.sleep();                                   // Sleep, (deep=false)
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
    dev_cfg.clock_speed_hz = 8000000;
    dev_cfg.mode = 0;
    dev_cfg.spics_io_num = static_cast<gpio_num_t>(5);
    dev_cfg.queue_size = 1;
    spi_device_handle_t dev;
    spi_bus_add_device(SPI2_HOST, &dev_cfg, &dev);

    OutputPinESPIDF dc(static_cast<gpio_num_t>(17));    // Create D/C# pin, (gpio)
    OutputPinESPIDF res(static_cast<gpio_num_t>(16));   // Create RES# pin, (gpio)

    DisplayConnectionESPIDF connection(dev, nullptr, &dc, &res, nullptr);   // Create display connection, (dev, cs=nullptr, dc, res, busy, wireMode=kSimplex)
    SSD1351Full<DisplayConnectionESPIDF> oled(connection, frameBuffer, sizeof(frameBuffer));  // Create SSD1351 driver, (connection, buffer, buffer_size, width=128, height=128, remap=0x44)
    if (!oled.valid()) {
        PRINT("SSD1351 init failed (check wiring)\n");
        return;
    }
    run(oled);
}
