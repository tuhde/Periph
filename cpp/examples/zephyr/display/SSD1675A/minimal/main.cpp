// SSD1675A minimal example: SSD1675A / IL3897 e-paper panel (160 x 296), Zephyr (rpi_pico2, SPI0 + display-dc/res/busy aliases from the board overlay).
// Wiring: see cpp/boards/zephyr/rpi_pico2_rp2350a_m33.overlay
// Each refresh blocks for several seconds (about 15 s on three-colour panels).
#include <zephyr/kernel.h>
#include <zephyr/sys/printk.h>
#include <zephyr/drivers/spi.h>
#include "DisplayConnectionZephyr.h"
#include "OutputPinZephyr.h"
#include "InputPinZephyr.h"
#include "SSD1675A.h"

int main(void) {
    const struct device* spi_dev = DEVICE_DT_GET(DT_NODELABEL(spi0));

    struct spi_config spi_cfg = {};
    spi_cfg.frequency = 4000000;
    spi_cfg.operation = SPI_WORD_SET(8) | SPI_TRANSFER_MSB | SPI_OP_MODE_MASTER;

    // CS# is driven by the connection (not by the SPI driver) so it can stay low across
    // a command and its data; drop the active-low flag because it sets the pin level.
    struct gpio_dt_spec csSpec = GPIO_DT_SPEC_GET(DT_NODELABEL(spi0), cs_gpios);
    csSpec.dt_flags &= ~GPIO_ACTIVE_LOW;
    const struct gpio_dt_spec dcSpec   = GPIO_DT_SPEC_GET(DT_ALIAS(display_dc), gpios);
    const struct gpio_dt_spec resSpec  = GPIO_DT_SPEC_GET(DT_ALIAS(display_res), gpios);
    const struct gpio_dt_spec busySpec = GPIO_DT_SPEC_GET(DT_ALIAS(display_busy), gpios);

    OutputPinZephyr cs(csSpec);                       // Create CS# pin, (gpio_dt_spec)
    OutputPinZephyr dc(dcSpec);                       // Create D/C# pin, (gpio_dt_spec)
    OutputPinZephyr res(resSpec);                     // Create RES# pin, (gpio_dt_spec)
    InputPinZephyr  busy(busySpec);                   // Create BUSY pin, (gpio_dt_spec)
    DisplayConnectionZephyr connection(spi_dev, spi_cfg, &cs, &dc, &res, &busy,
                                       DisplayWireMode::kSimplex, 10000);  // Create display connection, (spi_dev, spi_cfg, cs, dc, res, busy, wireMode, resetPulseUs=200 µs)
    typedef SSD1675AMinimal<DisplayConnectionZephyr> Epd;
    Epd epd(connection, 160, 296);                                             // Create SSD1675A driver, (connection, width=160, height=296, busy_timeout_ms=30000 ms)
    if (!epd.valid()) {
        printk("SSD1675A init failed: BUSY never went low\n");
        return 1;
    }

    epd.clear(Epd::WHITE);                                                     // Fill framebuffer, (color=WHITE)
    epd.set_pixel(10, 10, Epd::BLACK);                                         // Set pixel, (x, y, color=BLACK) → bool
    for (int16_t x = 20; x < 120; x++) {
        epd.set_pixel(x, 40, Epd::RED);                                        // Set pixel, (x, y, color=BLACK) → bool
    }
    epd.show();                                                                // Update display (blocks for several seconds), () → bool
    epd.sleep();                                                               // Enter deep sleep, () → bool
    return 0;
}
