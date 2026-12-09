// SSD1675A demo example: SSD1675A / IL3897 e-paper panel (160 x 296), Zephyr (rpi_pico2, SPI0 + display-dc/res/busy aliases from the board overlay).
// Wiring: see cpp/boards/zephyr/rpi_pico2_rp2350a_m33.overlay
// Each refresh blocks for several seconds (about 15 s on three-colour panels).
#include <zephyr/kernel.h>
#include <zephyr/sys/printk.h>
#include <zephyr/drivers/spi.h>
#include "DisplayConnectionZephyr.h"
#include "OutputPinZephyr.h"
#include "InputPinZephyr.h"
#include "SSD1675A.h"

#define PRINT printk
#define NOW_MS() ((uint32_t)k_uptime_get())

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
    typedef SSD1675AFull<DisplayConnectionZephyr> Epd;
    Epd epd(connection, 160, 296);                                             // Create SSD1675A driver, (connection, width=160, height=296, busy_timeout_ms=30000 ms)
    if (!epd.valid()) {
        printk("SSD1675A init failed: BUSY never went low\n");
        return 1;
    }

    // --- Compose the status card in the framebuffer ---
    // White page with a one-pixel black border and a red header bar across the top 30 rows.
    epd.clear(Epd::WHITE);                                                     // Fill framebuffer, (color=WHITE)
    epd.draw_rect(0, 0, epd.width(), epd.height(), Epd::BLACK);                // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
    epd.draw_rect(0, 0, epd.width(), 30, Epd::RED, true);                      // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)

    // --- Bar chart of six values ---
    // Axes first, then one filled bar per value, scaled to the panel height.
    static const int16_t values[6] = {60, 110, 80, 170, 140, 95};
    const int16_t base = static_cast<int16_t>(epd.height() - 24);
    const int16_t span = static_cast<int16_t>(base - 50);
    epd.draw_line(12, base, 156, base, Epd::BLACK);                            // Draw line, (x0, y0, x1, y1, color=BLACK)
    epd.draw_line(12, 50, 12, base, Epd::BLACK);                               // Draw line, (x0, y0, x1, y1, color=BLACK)
    for (int i = 0; i < 6; i++) {
        int16_t v = static_cast<int16_t>(static_cast<int32_t>(values[i]) * span / 190);
        epd.draw_rect(20 + i * 24, base - v, 16, v, Epd::BLACK, true);         // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
    }

    // --- First full update ---
    // show() writes both RAM planes and blocks until BUSY goes low again.
    uint32_t t0 = NOW_MS();
    bool ok = epd.show();                                                      // Update display, () → bool
    PRINT("show %s after %lu ms\n", ok ? "done" : "timed out", (unsigned long)(NOW_MS() - t0));

    // --- Change one bar and rewrite only its columns ---
    // show_region() sends only that window to RAM; the waveform is still a full one,
    // so the whole panel flashes.
    epd.draw_rect(68, 50, 16, span, Epd::WHITE, true);                         // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
    epd.draw_rect(68, base - span / 5, 16, span / 5, Epd::BLACK, true);        // Draw rectangle, (x, y, w, h, color=BLACK, fill=false)
    t0 = NOW_MS();
    ok = epd.show_region(68, 50, 16, span);                                    // Write a RAM window and update, (x, y, w, h) → bool
    PRINT("show_region %s after %lu ms\n", ok ? "done" : "timed out", (unsigned long)(NOW_MS() - t0));
    t0 = NOW_MS();
    epd.wait_busy();                                                           // Wait for BUSY low, () → bool
    PRINT("BUSY wait took %lu ms\n", (unsigned long)(NOW_MS() - t0));

    // --- Keep the image, power down ---
    // The picture stays without power; deep sleep stops the controller drawing current.
    epd.sleep();                                                               // Enter deep sleep, (retain_ram=true) → bool
    return 0;
}
