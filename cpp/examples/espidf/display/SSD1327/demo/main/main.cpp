// SSD1327 demo example: SSD1327 128 x 128 16-gray OLED, ESP-IDF (ESP32-S3 / ESP32, I2C_NUM_0)
// Wiring: SDA=GPIO21, SCL=GPIO22; VDD = 3V3
// Module: 1.5" 128 x 128 16-gray OLED (SSD1327), I2C address 0x3C (SA0 = VSS) or 0x3D (SA0 = VCI); pull-ups 4.7 k to 3.3 V.
// Demo: 16 gray bars with a border and diagonal, a contrast fade, inverse flashes, a gamma gray table, hardware scroll and sleep.
#include <stdio.h>
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#include <driver/i2c_master.h>
#include "I2CConnectionESPIDF.h"
#include "SSD1327.h"

#define DELAY_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms))
#define PRINT printf

static void draw_ramp(SSD1327Full& lcd) {
    lcd.clear(0);                                   // Clear framebuffer, (gray=0)
    for (int g = 0; g < 16; g++)
        lcd.draw_rect(static_cast<int16_t>(g * 8), 0, 8, 128, static_cast<uint8_t>(g), true);  // Draw filled rectangle, (x, y, w, h, gray=15, fill=false)
    lcd.draw_rect(0, 0, 128, 128, 15);              // Draw rectangle outline, (x, y, w, h, gray=15, fill=false)
    lcd.draw_line(0, 0, 127, 127, 8);               // Draw line, (x0, y0, x1, y1, gray=15)
    lcd.show();                                     // Send framebuffer to the display, ()
}

static void run(SSD1327Full& lcd) {
    // --- 16 vertical gray bars ---
    // Bar g has gray level g, so the ramp shows the whole linear gray-scale table.
    draw_ramp(lcd);

    // --- Fade the contrast down and back up ---
    for (int v = 255; v >= 0; v -= 5) {
        lcd.set_contrast(static_cast<uint8_t>(v));  // Set contrast, (value 0..255)
        DELAY_MS(20);
    }
    for (int v = 0; v <= 255; v += 5) {
        lcd.set_contrast(static_cast<uint8_t>(v));
        DELAY_MS(20);
    }

    // --- Flash the inverse display twice ---
    for (int i = 0; i < 2; i++) {
        lcd.set_invert(true);                       // Invert display, (on)
        DELAY_MS(400);
        lcd.set_invert(false);
        DELAY_MS(400);
    }

    // --- Gamma-corrected gray table ---
    // Squared pulse widths make the dark bars darker; the framebuffer is redrawn unchanged.
    uint8_t gamma[15];
    for (int i = 0; i < 15; i++) gamma[i] = static_cast<uint8_t>(1 + (i + 1) * (i + 1) * 27 / 196 + (i + 1));
    lcd.set_gray_table(gamma);                      // Gray table, (15 strictly increasing widths 1..63, or nullptr)
    draw_ramp(lcd);
    DELAY_MS(2000);
    lcd.set_gray_table(nullptr);                    // Gray table, (nullptr = linear)
    draw_ramp(lcd);

    // --- Hardware horizontal scroll for five seconds ---
    lcd.set_scroll_horizontal(true, 0, 127, 0, 0, 63);  // Scroll setup, (right, start_row, end_row, interval 0..7, start_col=0, end_col=63)
    lcd.scroll_start();                             // Start scrolling, ()
    DELAY_MS(5000);
    lcd.scroll_stop();                              // Stop scrolling and rewrite the RAM, ()

    // --- Power down ---
    // Deep sleep switches the display and the internal VDD regulator off; the RAM is kept.
    lcd.sleep(true);                                // Enter sleep, (deep=true)
}

extern "C" void app_main(void) {
    i2c_master_bus_config_t bus_cfg = {};
    bus_cfg.i2c_port = I2C_NUM_0;
    bus_cfg.sda_io_num = static_cast<gpio_num_t>(21);
    bus_cfg.scl_io_num = static_cast<gpio_num_t>(22);
    bus_cfg.clk_source = I2C_CLK_SRC_DEFAULT;
    bus_cfg.glitch_ignore_cnt = 7;
    bus_cfg.flags.enable_internal_pullup = true;
    i2c_master_bus_handle_t bus;
    i2c_new_master_bus(&bus_cfg, &bus);

    // One device handle on the bus: address 0x3C (SA0 = VSS).
    i2c_device_config_t dev_cfg = {};
    dev_cfg.dev_addr_length = I2C_ADDR_BIT_LEN_7;
    dev_cfg.device_address = 0x3C;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF conn(dev);                  // Create I2C connection, (dev)
    static SSD1327Full lcd(conn);                    // Create SSD1327 driver, (connection, width=128, height=128, remap=0x00)
    if (!lcd.valid()) {
        PRINT("SSD1327 init failed\n");
        return;
    }
    run(lcd);
}
