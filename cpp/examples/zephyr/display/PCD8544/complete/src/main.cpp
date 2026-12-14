// PCD8544 complete example: 84 x 48 Nokia 5110 LCD module, Zephyr (rpi_pico2, SPI0 + display-dc/res aliases)
// Wiring: see cpp/boards/zephyr/rpi_pico2_rp2350a_m33.overlay.
// Complete: every Full method - drawing, contrast, modes, power-down.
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
    // Contrast troubleshooting: blank screen → VOP too low, solid black → too high; adjust
    // contrast first, then bias (many Nokia modules use bias 4).

    // Framebuffer drawing: everything is composed in RAM and sent with show().
    lcd.clear();                                            // Clear framebuffer, () → void
                                                            // the panel is unchanged until show()
    lcd.fill(true);                                         // Fill framebuffer, (on=true) → void
                                                            // sets (or clears) every pixel
    lcd.fill(false);                                        // Fill framebuffer, (on=true) → void
    lcd.draw_rect(0, 0, 84, 48);                            // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
    lcd.draw_line(0, 0, 83, 47);                            // Draw line, (x0, y0, x1, y1, on=true) → void
                                                            // Bresenham line into the framebuffer
    lcd.draw_rect(6, 6, 20, 14, true, true);                // Draw rectangle, (x, y, w, h, on=true, fill=false) → void
                                                            // filled rectangle
    lcd.set_pixel(42, 24, true);                            // Set pixel, (x, y, on=true) → void
    bool lit = lcd.get_pixel(42, 24);                       // Read framebuffer pixel, (x, y) → bool
                                                            // reads the framebuffer, not the panel
    static const uint8_t icon[8] = {0x3C, 0x42, 0x81, 0xA5, 0x81, 0xA5, 0x99, 0x42};
    lcd.blit(60, 16, icon, sizeof(icon));                   // Copy bitmap, (x, y multiple of 8, columns, len, height_pages=1) → bool
    lcd.show();                                             // Send framebuffer to the display, () → void
    DELAY_MS(2000);
    lcd.show_page(2);                                       // Send one framebuffer bank, (page 0..5) → void
                                                            // cheaper partial update of 8 rows

    // LCD drive: contrast (VOP) first, bias second.
    lcd.set_contrast(70);                                   // Set LCD voltage VOP, (value 0..90) → bool
                                                            // VLCD = 3.06 V + VOP * 0.06 V; 0 switches the generator off
    DELAY_MS(1000);
    lcd.set_contrast(60);                                   // Set LCD voltage VOP, (value 0..90) → bool
    lcd.set_bias(4);                                        // Set bias system, (bias 0..7) → bool
                                                            // 1/(11 - bias)
    DELAY_MS(1000);
    lcd.set_bias(3);                                        // Set bias system, (bias 0..7) → bool
    lcd.set_temp_coefficient(2);                            // Set VLCD temperature coefficient, (tc 0..3) → bool
                                                            // about 1, 9, 17, 24 mV/K
    lcd.set_temp_coefficient(0);                            // Set VLCD temperature coefficient, (tc 0..3) → bool

    // Display modes.
    lcd.set_invert(true);                                   // Invert display, (on) → void
                                                            // RAM is unchanged
    DELAY_MS(1000);
    lcd.set_invert(false);                                  // Invert display, (on) → void
    lcd.set_all_on(true);                                   // Force all segments on, (on) → void
                                                            // RAM is kept
    DELAY_MS(1000);
    lcd.set_all_on(false);                                  // Force all segments on, (on) → void
    lcd.set_display(false);                                 // Display on/off, (on) → void
                                                            // off blanks the panel; RAM and settings are kept
    DELAY_MS(1000);
    lcd.set_display(true);                                  // Display on/off, (on) → void

    // Power, maintenance and raw commands.
    lcd.sleep();                                            // Enter power-down, () → void
                                                            // blanks and zeroes the display RAM, keeps the framebuffer
    DELAY_MS(1000);
    lcd.wake();                                             // Leave power-down, () → void
                                                            // rewrites the RAM from the framebuffer
    lcd.refresh();                                          // Reset and restore the controller, () → void
                                                            // hardware reset, every cached setting, the picture
    const uint8_t nop = 0x00;
    lcd.send_command(&nop, 1);                              // Send raw command bytes, (bytes, len) → void
                                                            // leave the basic instruction set selected
    PRINT("pixel read back: %d\n", lit ? 1 : 0);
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
