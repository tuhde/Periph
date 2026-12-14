// PCD8544 demo example: 84 x 48 Nokia 5110 LCD module, Zephyr (rpi_pico2, SPI0 + display-dc/res aliases)
// Wiring: see cpp/boards/zephyr/rpi_pico2_rp2350a_m33.overlay.
// Demo: bouncing ball, contrast sweep, inversion and power-down.
#include <zephyr/kernel.h>
#include <zephyr/sys/printk.h>
#include <zephyr/drivers/spi.h>
#include "DisplayConnectionZephyr.h"
#include "OutputPinZephyr.h"
#include "InputPinZephyr.h"
#include "PCD8544.h"

#define DELAY_MS(ms) k_msleep(ms)
#define PRINT printk
#define NOW_MS() ((uint32_t)k_uptime_get())

static void run(PCD8544Full<DisplayConnectionZephyr>& lcd) {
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
    static PCD8544Full<DisplayConnectionZephyr> lcd(connection);  // Create PCD8544 driver, (connection, contrast=60 0..90, bias=3 0..7, temp_coefficient=0 0..3)
    if (!lcd.valid()) {
        PRINT("PCD8544 init failed (check wiring)\n");
        return 1;
    }
    run(lcd);
    return 0;
}
