// GC9A01 demo example: round 240 x 240 TFT module, ESP-IDF (ESP32-S3 / ESP32, SPI2)
// Wiring: SDA=GPIO23, SCL=GPIO18, CS=GPIO5, DC=GPIO17, RES=GPIO16, BL=GPIO4.
// Analogue gauge: three colour bands, ticks every 6 degrees, a needle sweeping 270 degrees and an
// L mark left of the top centre (on the right means a wrong mirror_x); all four rotations.
#include <stdio.h>
#include <driver/spi_master.h>
#include <driver/gpio.h>
#include <esp_timer.h>
#include "DisplayConnectionESPIDF.h"
#include "OutputPinESPIDF.h"
#include "InputPinESPIDF.h"
#include "GC9A01.h"

#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#define DELAY_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms))
#define PRINT printf
#define NOW_MS() ((uint32_t)(esp_timer_get_time() / 1000))

// sin(0), sin(3), ... sin(90 degrees), scaled by 1000
static const int16_t SIN_TABLE[31] = {0, 52, 105, 156, 208, 259, 309, 358, 407, 454, 500, 545, 588, 629, 669, 707,
                                      743, 777, 809, 839, 866, 891, 914, 934, 951, 966, 978, 988, 995, 999, 1000};

// 1000 * sin(deg) for multiples of 3 degrees.
static int32_t sin1000(int16_t deg) {
    deg %= 360;
    int32_t sign = 1;
    if (deg >= 180) {
        deg -= 180;
        sign = -1;
    }
    if (deg > 90) deg = 180 - deg;
    return sign * SIN_TABLE[deg / 3];
}

// Screen position `radius` pixels from the centre, clockwise from 12 o'clock.
static void point(int16_t deg, int16_t radius, int16_t& x, int16_t& y) {
    x = static_cast<int16_t>(120 + radius * sin1000(deg) / 1000);
    y = static_cast<int16_t>(120 - radius * sin1000(deg + 90) / 1000);
}

// Filled circle around the centre, one rectangle per row.
static void disc(GC9A01Full<DisplayConnectionESPIDF>& tft, int16_t radius, uint16_t color) {
    int32_t x = radius;
    for (int16_t dy = 0; dy <= radius; dy++) {
        while (x * x + static_cast<int32_t>(dy) * dy > static_cast<int32_t>(radius) * radius) x--;
        tft.fill_rect(120 - x, 120 - dy, 2 * x + 1, 1, color);  // Fill rectangle, (x, y, w, h, color) → void
        tft.fill_rect(120 - x, 120 + dy, 2 * x + 1, 1, color);  // Fill rectangle, (x, y, w, h, color) → void
    }
}

// Colour bands, ticks and the L mark.
static void face(GC9A01Full<DisplayConnectionESPIDF>& tft) {
    disc(tft, 119, tft.RED);
    disc(tft, 112, tft.YELLOW);
    disc(tft, 105, tft.GREEN);
    disc(tft, 98, tft.BLACK);
    for (int16_t deg = 0; deg < 360; deg += 6) {
        int16_t x0, y0, x1, y1;
        point(deg, deg % 30 == 0 ? 82 : 90, x0, y0);
        point(deg, 96, x1, y1);
        tft.draw_line(x0, y0, x1, y1, tft.WHITE);           // Line, (x0, y0, x1, y1, color) → void
    }
    tft.fill_rect(92, 44, 4, 20, tft.CYAN);                 // Fill rectangle, (x, y, w, h, color) → void
    tft.fill_rect(92, 60, 12, 4, tft.CYAN);                 // Fill rectangle, (x, y, w, h, color) → void
}

static void run(GC9A01Full<DisplayConnectionESPIDF>& tft) {
    uint32_t start = NOW_MS();
    tft.fill(tft.BLACK);                                    // Fill screen, (color) → void
    PRINT("full-screen fill: %lu ms\n", static_cast<unsigned long>(NOW_MS() - start));

    for (uint8_t rotation = 0; rotation < 4; rotation++) {
        tft.set_rotation(rotation);                         // Orientation, (rotation 0..3) → void
        face(tft);
        int16_t old_x = 120, old_y = 120;
        // 0 % is at -135 degrees from 12 o'clock, 100 % at +135 degrees
        for (int16_t i = 0; i <= 180; i++) {
            int16_t step = i <= 90 ? i : 180 - i;
            int16_t x, y;
            point(225 + 3 * step, 54, x, y);
            tft.draw_line(120, 120, old_x, old_y, tft.BLACK);  // Line, (x0, y0, x1, y1, color) → void
            tft.draw_line(120, 120, x, y, tft.WHITE);       // Line, (x0, y0, x1, y1, color) → void
            old_x = x;
            old_y = y;
            disc(tft, 6, tft.RED);
            DELAY_MS(10);
        }
        DELAY_MS(1000);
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
    dev_cfg.clock_speed_hz = 10000000;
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
    static GC9A01Full<DisplayConnectionESPIDF> tft(connection);  // Create GC9A01 driver, (connection, rotation=0, mirror_x=true, invert=true, bgr=true)
    if (!tft.valid()) {
        PRINT("GC9A01 init failed (check wiring)\n");
        return;
    }
    run(tft);
}
