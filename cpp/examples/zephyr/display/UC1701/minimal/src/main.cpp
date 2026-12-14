// UC1701 minimal example: 102 x 64 monochrome LCD module (EA DOGS102), Zephyr (rpi_pico2, SPI0 + display-dc/res aliases)
// Wiring: see cpp/boards/zephyr/rpi_pico2_rp2350a_m33.overlay.
// Minimal use: a border and a diagonal on the 102 x 64 panel.
#include <zephyr/kernel.h>
#include <zephyr/sys/printk.h>
#include <zephyr/drivers/spi.h>
#include "DisplayConnectionZephyr.h"
#include "OutputPinZephyr.h"
#include "InputPinZephyr.h"
#include "UC1701.h"

#define DELAY_MS(ms) k_msleep(ms)
#define PRINT printk
#define NOW_MS() ((uint32_t)k_uptime_get())

static void run(UC1701Minimal<DisplayConnectionZephyr>& lcd) {
    lcd.clear();                                            // Clear framebuffer, () → void
    for (int16_t x = 0; x < 102; x++) {
        lcd.set_pixel(x, 0);                                // Set pixel, (x 0..101, y 0..63, on=true) → void
        lcd.set_pixel(x, 63);                               // Set pixel, (x 0..101, y 0..63, on=true) → void
        lcd.set_pixel(x, x / 2);                            // Set pixel, (x 0..101, y 0..63, on=true) → void
    }
    for (int16_t y = 0; y < 64; y++) {
        lcd.set_pixel(0, y);                                // Set pixel, (x 0..101, y 0..63, on=true) → void
        lcd.set_pixel(101, y);                              // Set pixel, (x 0..101, y 0..63, on=true) → void
    }
    lcd.show();                                             // Send framebuffer to the display, () → void
    PRINT("done\n");
}

int main(void) {
    const struct device* spi_dev = DEVICE_DT_GET(DT_NODELABEL(spi0));

    // CS# is driven by the SPI driver from the spi0 node's cs-gpios.
    struct spi_config spi_cfg = {};
    spi_cfg.frequency = 4000000;
    spi_cfg.operation = SPI_WORD_SET(8) | SPI_TRANSFER_MSB | SPI_OP_MODE_MASTER;
    spi_cfg.cs.gpio   = GPIO_DT_SPEC_GET(DT_NODELABEL(spi0), cs_gpios);
    spi_cfg.cs.delay  = 0;

    const struct gpio_dt_spec dcSpec   = GPIO_DT_SPEC_GET(DT_ALIAS(display_dc), gpios);
    const struct gpio_dt_spec resSpec  = GPIO_DT_SPEC_GET(DT_ALIAS(display_res), gpios);

    OutputPinZephyr dc(dcSpec);                       // Create D/C# pin, (gpio_dt_spec)
    OutputPinZephyr res(resSpec);                     // Create RES# pin, (gpio_dt_spec)

    DisplayConnectionZephyr connection(spi_dev, spi_cfg, nullptr, &dc, &res, nullptr);   // Create display connection, (spi_dev, spi_cfg, cs=nullptr, dc, res, busy, wireMode=kSimplex)
    static UC1701Minimal<DisplayConnectionZephyr> lcd(connection);  // Create UC1701 driver, (connection, width=102, height=64, column_offset=30, bias=9, resistor_ratio=7, contrast=16, ...)
    if (!lcd.valid()) {
        PRINT("UC1701 init failed (check wiring)\n");
        return 1;
    }
    run(lcd);
    return 0;
}
