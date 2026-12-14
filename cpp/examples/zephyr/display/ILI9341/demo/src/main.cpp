// ILI9341 demo example: 240 x 320 TFT module, Zephyr (rpi_pico2, SPI0 + display-dc/res aliases)
// Wiring: see cpp/boards/zephyr/rpi_pico2_rp2350a_m33.overlay; BL wired to 3V3.
// Test card and motion on a 240 x 320 panel: colour bars, ramps, frame, diagonals and L mark,
// bouncing square, hardware scroll and all four rotations.
#include <zephyr/kernel.h>
#include <zephyr/sys/printk.h>
#include <zephyr/drivers/spi.h>
#include "DisplayConnectionZephyr.h"
#include "OutputPinZephyr.h"
#include "InputPinZephyr.h"
#include "ILI9341.h"

#define DELAY_MS(ms) k_msleep(ms)
#define PRINT printk
#define NOW_MS() ((uint32_t)k_uptime_get())

static const uint16_t PANEL_WIDTH = 240;

// White one-pixel frame, both diagonals and an L mark that belongs in the top-left
// corner (elsewhere means a wrong mirror_x).
static void frame(ILI9341Full<DisplayConnectionZephyr>& tft) {
    int16_t right = tft.width() - 1, bottom = tft.height() - 1;
    tft.draw_rect(0, 0, tft.width(), tft.height(), tft.WHITE);  // Rectangle outline, (x, y, w, h, color) → void
    tft.draw_line(0, 0, right, bottom, tft.WHITE);              // Line, (x0, y0, x1, y1, color) → void
    tft.draw_line(0, bottom, right, 0, tft.WHITE);              // Line, (x0, y0, x1, y1, color) → void
    tft.fill_rect(4, 4, 6, 30, tft.RED);                        // Fill rectangle, (x, y, w, h, color) → void
    tft.fill_rect(4, 28, 18, 6, tft.RED);                       // Fill rectangle, (x, y, w, h, color) → void
}

static void run(ILI9341Full<DisplayConnectionZephyr>& tft) {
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

int main(void) {
    const struct device* spi_dev = DEVICE_DT_GET(DT_NODELABEL(spi0));

    // CS# is driven by the SPI driver from the spi0 node's cs-gpios.
    struct spi_config spi_cfg = {};
    spi_cfg.frequency = 10000000;
    spi_cfg.operation = SPI_WORD_SET(8) | SPI_TRANSFER_MSB | SPI_OP_MODE_MASTER;
    spi_cfg.cs.gpio   = GPIO_DT_SPEC_GET(DT_NODELABEL(spi0), cs_gpios);
    spi_cfg.cs.delay  = 0;

    const struct gpio_dt_spec dcSpec   = GPIO_DT_SPEC_GET(DT_ALIAS(display_dc), gpios);
    const struct gpio_dt_spec resSpec  = GPIO_DT_SPEC_GET(DT_ALIAS(display_res), gpios);

    OutputPinZephyr dc(dcSpec);                       // Create D/C# pin, (gpio_dt_spec)
    OutputPinZephyr res(resSpec);                     // Create RES# pin, (gpio_dt_spec)

    DisplayConnectionZephyr connection(spi_dev, spi_cfg, nullptr, &dc, &res, nullptr);   // Create display connection, (spi_dev, spi_cfg, cs=nullptr, dc, res, busy, wireMode=kSimplex)
    static ILI9341Full<DisplayConnectionZephyr> tft(connection);  // Create ILI9341 driver, (connection, rotation=0, mirror_x=true, invert=false, bgr=true)
    if (!tft.valid()) {
        PRINT("ILI9341 init failed (check wiring)\n");
        return 1;
    }
    run(tft);
    return 0;
}
