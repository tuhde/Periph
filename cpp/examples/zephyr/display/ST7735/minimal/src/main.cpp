// ST7735 minimal example: 1.8" 128 x 160 TFT module, Zephyr (rpi_pico2, SPI0 + display-dc/res aliases)
// Wiring: see cpp/boards/zephyr/rpi_pico2_rp2350a_m33.overlay; BL wired to 3V3.
// Minimal use: fill, rectangle, pixel and a changing colour block.
#include <zephyr/kernel.h>
#include <zephyr/sys/printk.h>
#include <zephyr/drivers/spi.h>
#include "DisplayConnectionZephyr.h"
#include "OutputPinZephyr.h"
#include "InputPinZephyr.h"
#include "ST7735.h"

#define DELAY_MS(ms) k_msleep(ms)
#define PRINT printk
#define NOW_MS() ((uint32_t)k_uptime_get())

static void run(ST7735Minimal<DisplayConnectionZephyr>& tft) {
    tft.fill(tft.BLUE);                                     // Fill screen, (color) → void
    tft.fill_rect(20, 20, 60, 40, tft.RED);                 // Fill rectangle, (x, y, w, h, color) → void
    tft.draw_pixel(64, 80, tft.WHITE);                      // Set one pixel, (x, y, color) → void

    for (uint16_t n = 0; n < 256; n += 8) {
        uint16_t color = tft.color565(n, 255 - n, 128);     // Pack RGB888, (r, g, b) → uint16_t RGB565
        tft.fill_rect(14, 90, 100, 40, color);              // Fill rectangle, (x, y, w, h, color) → void
        DELAY_MS(50);
    }
    PRINT("done\n");
}

int main(void) {
    const struct device* spi_dev = DEVICE_DT_GET(DT_NODELABEL(spi0));

    // CS# is driven by the SPI driver from the spi0 node's cs-gpios.
    struct spi_config spi_cfg = {};
    spi_cfg.frequency = 15000000;
    spi_cfg.operation = SPI_WORD_SET(8) | SPI_TRANSFER_MSB | SPI_OP_MODE_MASTER;
    spi_cfg.cs.gpio   = GPIO_DT_SPEC_GET(DT_NODELABEL(spi0), cs_gpios);
    spi_cfg.cs.delay  = 0;

    const struct gpio_dt_spec dcSpec   = GPIO_DT_SPEC_GET(DT_ALIAS(display_dc), gpios);
    const struct gpio_dt_spec resSpec  = GPIO_DT_SPEC_GET(DT_ALIAS(display_res), gpios);

    OutputPinZephyr dc(dcSpec);                       // Create D/C# pin, (gpio_dt_spec)
    OutputPinZephyr res(resSpec);                     // Create RES# pin, (gpio_dt_spec)

    DisplayConnectionZephyr connection(spi_dev, spi_cfg, nullptr, &dc, &res, nullptr);   // Create display connection, (spi_dev, spi_cfg, cs=nullptr, dc, res, busy, wireMode=kSimplex)
    static ST7735Minimal<DisplayConnectionZephyr> tft(connection);  // Create ST7735 driver, (connection, panel=kGreen128x160, rotation=0, width=0, height=0, x_offset=-1, y_offset=-1, invert=-1, bgr=-1)
    if (!tft.valid()) {
        PRINT("ST7735 init failed (check wiring)\n");
        return 1;
    }
    run(tft);
    return 0;
}
