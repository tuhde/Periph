// ST7735 complete example: 1.8" 128 x 160 TFT module, Zephyr (rpi_pico2, SPI0 + display-dc/res aliases)
// Wiring: see cpp/boards/zephyr/rpi_pico2_rp2350a_m33.overlay; BL wired to 3V3.
// Every Full method of the driver.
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

static void run(ST7735Full<DisplayConnectionZephyr>& tft) {
    static uint16_t sprite[256];
    static uint16_t row[100];
    static const uint8_t positive[16] = {0x02, 0x1C, 0x07, 0x12, 0x37, 0x32, 0x29, 0x2D, 0x29, 0x25, 0x2B, 0x39, 0x00, 0x01, 0x03, 0x10};
    static const uint8_t negative[16] = {0x03, 0x1D, 0x07, 0x06, 0x2E, 0x2C, 0x29, 0x2D, 0x2E, 0x2E, 0x37, 0x3F, 0x00, 0x00, 0x02, 0x10};

    PRINT("%u x %u\n", tft.width(), tft.height());          // Logical size, () → uint16_t
    tft.fill(tft.BLACK);                                    // Fill screen, (color) → void
    tft.fill_rect(10, 10, 50, 30, tft.RED);                 // Fill rectangle, (x, y, w, h, color) → void
                                                            // clipped to the screen; fully off screen sends nothing
    tft.draw_pixel(5, 5, tft.WHITE);                        // Set one pixel, (x, y, color) → void
    tft.draw_hline(0, 45, 128, tft.YELLOW);                 // Horizontal line, (x, y, length, color) → void
    tft.draw_vline(64, 0, 160, tft.CYAN);                   // Vertical line, (x, y, length, color) → void
    tft.draw_line(0, 0, 127, 159, tft.GREEN);               // Line, (x0, y0, x1, y1, color) → void
                                                            // Bresenham, straight runs are sent as one window
    tft.draw_rect(40, 55, 48, 36, tft.MAGENTA);             // Rectangle, (x, y, w, h, color, fill=false) → void
    tft.draw_rect(48, 62, 32, 22, tft.color565(255, 128, 0), true);  // Filled rectangle, (x, y, w, h, color, fill=false) → void
                                                            // color565 packs (r, g, b) → uint16_t RGB565
    for (uint16_t i = 0; i < 256; i++) sprite[i] = ((i / 16 + i % 16) & 1) ? tft.WHITE : tft.BLUE;
    tft.blit(10, 100, 16, 16, sprite, 256);                 // Copy bitmap, (x, y, w, h, data, len) → bool
                                                            // big-endian bytes or 16-bit values

    for (uint16_t x = 0; x < 100; x++) row[x] = tft.color565(x * 2, x * 2, x * 2);
    tft.begin_pixels(14, 130, 100, 16);                     // Open memory write, (x, y, w, h) → bool
                                                            // window must lie inside the screen
    for (uint8_t i = 0; i < 16; i++) tft.write_pixels(row, 100);  // Append pixels, (data, len) → void
    tft.end_pixels();                                       // Close memory write, () → void
    DELAY_MS(2000);

    tft.set_rotation(1);                                    // Orientation, (rotation 0..3) → void
                                                            // MADCTL; the screen is not redrawn
    tft.fill_rect(0, 0, 40, 20, tft.RED);                   // Fill rectangle, (x, y, w, h, color) → void
    tft.set_rotation(0);                                    // Orientation, (rotation 0..3) → void
    tft.set_color_order(false);                             // Colour order, (bgr) → void
    DELAY_MS(1000);
    tft.set_color_order(true);                              // Colour order, (bgr) → void
    tft.set_inversion(true);                                // Inversion, (on) → void
    DELAY_MS(1000);
    tft.set_inversion(false);                               // Inversion, (on) → void

    tft.set_scroll_area(20, 20);                            // Scroll areas, (top=0, bottom=0) → void
                                                            // fixed rows at top and bottom; rotation 0 only
    for (int offset = 0; offset <= 120; offset += 2) {
        tft.scroll(offset);                                 // Scroll, (offset) → void
        DELAY_MS(10);
    }
    tft.scroll_off();                                       // Leave scroll mode, () → void

    tft.set_partial_area(40, 119);                          // Partial area, (first_row, last_row) → void
    DELAY_MS(1000);
    tft.partial_off();                                      // Normal mode, () → void
    tft.set_idle(true);                                     // Idle mode (8 colours), (on) → void
    DELAY_MS(1000);
    tft.set_idle(false);                                    // Idle mode (8 colours), (on) → void
    tft.set_tearing(true, false);                           // TE output, (on, hblank=false) → void
    tft.set_tearing(false);                                 // TE output, (on, hblank=false) → void
    tft.set_gamma_curve(2);                                 // Gamma curve, (curve 1..4) → void
    tft.set_gamma_curve(1);                                 // Gamma curve, (curve 1..4) → void

    tft.set_frame_rate(1, 44, 45);                          // Frame rate, (rtna 0..15, front=44, back=45) → void
                                                            // 1 = about 80 Hz at 160 lines
    tft.set_inversion_control(true, true, true);            // Inversion type, (normal, idle, partial) → void
                                                            // true = column inversion, false = dot inversion
    tft.set_power_control(5, 2, 2);                         // Analog supply, (avdd 0..7, vrhp 0..31, vrhn 0..31) → void
    tft.set_gate_voltage(3, 1, 1);                          // Gate voltages, (vgh25 0..3, vgl 0..3, vgh 0..2) → void
    tft.set_vcom(14);                                       // VCOM, (code 0..63) → void
    tft.set_gamma_table(positive, negative);                // Gamma tables, (positive 16 B, negative 16 B) → void

    uint8_t id[3];
    if (tft.read_id(id)) {                                  // Read ID bytes, (id[3]) → bool
        PRINT("ID %02X %02X %02X\n", id[0], id[1], id[2]);  // needs a half-duplex wire mode
    } else {
        PRINT("read_id needs a half-duplex wire mode\n");
    }

    tft.display_off();                                      // Blank display, () → void
    tft.display_on();                                       // Show display, () → void
    tft.set_backlight(false);                               // Backlight, (on) → void
    tft.set_backlight(true);                                // Backlight, (on) → void
    tft.send_command(0x13);                                 // Raw command, (cmd, params=nullptr, len=0) → void
    tft.sleep();                                            // Sleep, () → void
    DELAY_MS(1000);
    tft.wake();                                             // Wake, () → void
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
    static ST7735Full<DisplayConnectionZephyr> tft(connection);  // Create ST7735 driver, (connection, panel=kGreen128x160, rotation=0, width=0, height=0, x_offset=-1, y_offset=-1, invert=-1, bgr=-1)
    if (!tft.valid()) {
        PRINT("ST7735 init failed (check wiring)\n");
        return 1;
    }
    run(tft);
    return 0;
}
