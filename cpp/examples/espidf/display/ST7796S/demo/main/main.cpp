// ST7796S demo example: 320 x 480 TFT module, ESP-IDF (ESP32-S3 / ESP32, SPI2)
// Wiring: SDA=GPIO23, SCL=GPIO18, CS=GPIO5, DC=GPIO17, RES=GPIO16, BL=GPIO4.
// Test card and motion on a 320 x 480 panel: colour bars, ramps, frame, diagonals and L mark,
// bouncing square, hardware scroll and all four rotations.
#include <stdio.h>
#include <driver/spi_master.h>
#include <driver/gpio.h>
#include <esp_timer.h>
#include "DisplayConnectionESPIDF.h"
#include "OutputPinESPIDF.h"
#include "InputPinESPIDF.h"
#include "ST7796S.h"

#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#define DELAY_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms))
#define PRINT printf
#define NOW_MS() ((uint32_t)(esp_timer_get_time() / 1000))

static const uint16_t PANEL_WIDTH = 320;

// White one-pixel frame, both diagonals and an L mark that belongs in the top-left
// corner (elsewhere means a wrong mirror_x).
static void frame(ST7796SFull<DisplayConnectionESPIDF>& tft) {
    int16_t right = tft.width() - 1, bottom = tft.height() - 1;
    tft.draw_rect(0, 0, tft.width(), tft.height(), tft.WHITE);  // Rectangle outline, (x, y, w, h, color) → void
    tft.draw_line(0, 0, right, bottom, tft.WHITE);              // Line, (x0, y0, x1, y1, color) → void
    tft.draw_line(0, bottom, right, 0, tft.WHITE);              // Line, (x0, y0, x1, y1, color) → void
    tft.fill_rect(4, 4, 6, 30, tft.RED);                        // Fill rectangle, (x, y, w, h, color) → void
    tft.fill_rect(4, 28, 18, 6, tft.RED);                       // Fill rectangle, (x, y, w, h, color) → void
}

static void run(ST7796SFull<DisplayConnectionESPIDF>& tft) {
    static uint16_t row[PANEL_WIDTH];

    uint32_t start = NOW_MS();
    tft.fill(tft.BLACK);                                    // Fill screen, (color) → void
    PRINT("full-screen fill: %lu ms\n", static_cast<unsigned long>(NOW_MS() - start));

    // Eight vertical colour bars in the top half
    const uint16_t bars[8] = {tft.WHITE, tft.YELLOW, tft.CYAN, tft.GREEN, tft.MAGENTA, tft.RED, tft.BLUE, tft.BLACK};
    int16_t bar = tft.width() / 8;
    for (uint8_t i = 0; i < 8; i++) {
        tft.fill_rect(i * bar, 0, bar, tft.height() / 2, bars[i]);  // Fill rectangle, (x, y, w, h, color) → void
    }

    // Red, green, blue and gray ramps in the bottom half, streamed from a one-row buffer
    int16_t ramp_height = tft.height() / 8;
    static const uint8_t mask[4][3] = {{1, 0, 0}, {0, 1, 0}, {0, 0, 1}, {1, 1, 1}};
    for (uint8_t band = 0; band < 4; band++) {
        for (uint16_t x = 0; x < tft.width(); x++) {
            uint8_t level = static_cast<uint8_t>(static_cast<uint32_t>(x) * 255 / (tft.width() - 1));
            row[x] = tft.color565(level * mask[band][0], level * mask[band][1], level * mask[band][2]);
        }
        tft.begin_pixels(0, tft.height() / 2 + band * ramp_height, tft.width(), ramp_height);  // Open memory write, (x, y, w, h) → bool
        for (int16_t i = 0; i < ramp_height; i++) {
            tft.write_pixels(row, tft.width());             // Append pixels, (data, len) → void
        }
        tft.end_pixels();                                   // Close memory write, () → void
    }
    frame(tft);
    DELAY_MS(2000);

    // Bouncing 32 x 32 square: only its old position is erased
    const int16_t size = 32;
    int16_t x = 1, y = 1, dx = 3, dy = 2;
    for (uint16_t step = 0; step < 200; step++) {
        int16_t old_x = x, old_y = y;
        if (x + dx < 0 || x + dx > tft.width() - size) dx = -dx;
        if (y + dy < 0 || y + dy > tft.height() - size) dy = -dy;
        x += dx;
        y += dy;
        tft.fill_rect(old_x, old_y, size, size, tft.BLACK); // Fill rectangle, (x, y, w, h, color) → void
        tft.fill_rect(x, y, size, size, tft.YELLOW);        // Fill rectangle, (x, y, w, h, color) → void
        DELAY_MS(10);
    }

    // Scroll the whole picture once around in hardware
    tft.set_scroll_area(0, 0);                              // Scroll areas, (top=0, bottom=0) → void
    for (uint16_t offset = 0; offset <= tft.height(); offset++) {
        tft.scroll(offset);                                 // Scroll, (offset) → void
        DELAY_MS(8);
    }
    tft.scroll_off();                                       // Leave scroll mode, () → void

    // All four orientations, each with the frame and the corner mark at the logical origin
    for (uint8_t rotation = 0; rotation < 4; rotation++) {
        tft.set_rotation(rotation);                         // Orientation, (rotation 0..3) → void
        tft.fill(tft.BLACK);                                // Fill screen, (color) → void
        frame(tft);
        DELAY_MS(1500);
    }

    tft.sleep();                                            // Sleep, () → void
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
    dev_cfg.clock_speed_hz = 15000000;
    dev_cfg.mode = 0;
    dev_cfg.spics_io_num = static_cast<gpio_num_t>(5);
    dev_cfg.queue_size = 1;
    spi_device_handle_t dev;
    spi_bus_add_device(SPI2_HOST, &dev_cfg, &dev);

    OutputPinESPIDF dc(static_cast<gpio_num_t>(17));    // Create D/C# pin, (gpio)
    OutputPinESPIDF res(static_cast<gpio_num_t>(16));   // Create RES# pin, (gpio)
    OutputPinESPIDF bl(static_cast<gpio_num_t>(4));     // Create backlight pin, (gpio)

    DisplayConnectionESPIDF connection(dev, nullptr, &dc, &res, nullptr);   // Create display connection, (dev, cs=nullptr, dc, res, busy, wireMode=kSimplex)
    connection.setBacklightPin(&bl);                    // Attach backlight, (bl)
    static ST7796SFull<DisplayConnectionESPIDF> tft(connection);  // Create ST7796S driver, (connection, rotation=0, mirror_x=true, invert=false, bgr=true)
    if (!tft.valid()) {
        PRINT("ST7796S init failed (check wiring)\n");
        return;
    }
    run(tft);
}
