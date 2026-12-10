// SSD1315 demo example: SSD1315 128 x 64 OLED, ESP-IDF (ESP32-S3 / ESP32, I2C_NUM_0)
// Wiring: SDA=GPIO21, SCL=GPIO22; VDD = 3V3
// Module: 0.96" 128 x 64 OLED (SSD1315), I2C address 0x3C (SA0 = low) or 0x3D (SA0 = high); pull-ups 4.7 k to 3.3 V.
// Demo: a bouncing ball inside a border, a contrast fade, inverse flashes, hardware scroll and sleep.
#include <stdio.h>
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#include <driver/i2c_master.h>
#include "I2CConnectionESPIDF.h"
#include "SSD1315.h"

#define DELAY_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms))
#define PRINT printf

static void run(SSD1315Full& lcd) {
    // --- Draw the border once ---
    // A one-pixel border around the 128 x 64 panel; the ball bounces inside it.
    lcd.clear();                                    // Clear framebuffer, ()
    lcd.draw_rect(0, 0, 128, 64);                   // Draw rectangle, (x, y, w, h, on=true, fill=false)
    lcd.show();                                     // Send framebuffer to the display, ()

    // --- Bounce a 6 x 6 ball at about 20 frames per second ---
    // The ball is erased and redrawn in the framebuffer, then the frame is sent with show().
    int16_t bx = 20, by = 12, dx = 3, dy = 2;
    for (int frame = 0; frame < 200; frame++) {
        lcd.draw_rect(bx, by, 6, 6, false, true);   // Draw rectangle, (x, y, w, h, on=true, fill=false)
        bx += dx;
        by += dy;
        if (bx < 2 || bx > 120) { dx = -dx; bx += 2 * dx; }
        if (by < 2 || by > 56) { dy = -dy; by += 2 * dy; }
        lcd.draw_rect(bx, by, 6, 6, true, true);    // Draw rectangle, (x, y, w, h, on=true, fill=false)
        lcd.show();                                 // Send framebuffer to the display, ()
        DELAY_MS(50);
    }

    // --- Fade the contrast down and back up ---
    // 255 -> 0 -> 255 in steps of 5 shows the full range of the segment drive current.
    for (int v = 255; v >= 0; v -= 5) {
        lcd.set_contrast(static_cast<uint8_t>(v));  // Set contrast, (value 0..255)
        DELAY_MS(20);
    }
    for (int v = 0; v <= 255; v += 5) {
        lcd.set_contrast(static_cast<uint8_t>(v));  // Set contrast, (value 0..255)
        DELAY_MS(20);
    }

    // --- Flash the inverse display twice ---
    for (int i = 0; i < 2; i++) {
        lcd.set_invert(true);                       // Invert display, (on)
        DELAY_MS(400);
        lcd.set_invert(false);                      // Invert display, (on)
        DELAY_MS(400);
    }

    // --- Hardware scroll ---
    // The scroll engine moves all eight pages right in the controller without re-sending any data;
    // RAM access is prohibited while it runs, so it is stopped before the next show().
    lcd.set_scroll_horizontal(true, 0, 7, 7);       // Set horizontal scroll, (right, start_page, end_page, interval 0..7)
    lcd.scroll_start();                             // Start scrolling, ()
    DELAY_MS(5000);
    lcd.scroll_stop();                              // Stop scrolling, ()

    // A diagonal scroll moves one row vertically per step in addition.
    lcd.set_scroll_vertical(true, 0, 7, 7, 1);      // Set diagonal scroll, (right, start_page, end_page, interval 0..7, rows 1..63)
    lcd.scroll_start();                             // Start scrolling, ()
    DELAY_MS(5000);
    lcd.scroll_stop();                              // Stop scrolling, ()

    // --- Fade and blink (SSD1315) ---
    // The fade engine dims the whole display without touching the RAM; "off" restores the RAM output.
    lcd.set_fade(SSD1315_FADE_BLINK, 4);            // Fade out / blink, (mode off|fade|blink, interval 0..15)
    DELAY_MS(5000);
    lcd.set_fade(SSD1315_FADE_OFF, 0);              // Fade out / blink, (mode off|fade|blink, interval 0..15)

    // --- Content-scroll marquee ---
    // scroll_content moves the RAM content of the window (pages 2..5, columns 8..120) one column per call;
    // the bars are drawn once, the chip does the marching. The incoming column would be written at the edge by the caller.
    lcd.clear();                                    // Clear framebuffer, ()
    lcd.draw_rect(0, 0, 128, 64);                   // Draw rectangle, (x, y, w, h, on=true, fill=false)
    lcd.draw_rect(24, 16, 12, 32, true, true);      // Draw rectangle, (x, y, w, h, on=true, fill=false)
    lcd.draw_rect(56, 16, 12, 32, true, true);      // Draw rectangle, (x, y, w, h, on=true, fill=false)
    lcd.draw_rect(88, 16, 12, 32, true, true);      // Draw rectangle, (x, y, w, h, on=true, fill=false)
    lcd.show();                                     // Update display, () → bool
    for (int i = 0; i < 40; i++) {
        lcd.scroll_content(false, 2, 5, 8, 120);    // Scroll RAM content one column, (right, start_page, end_page, start_col, end_col)
        DELAY_MS(50);
    }

    // --- Zoom ---
    // Zoom shows rows 0..31 on two display rows each and needs the alternative COM configuration.
    lcd.set_com_config(true);                       // Set COM pin configuration, (alternative, remap=false)
    lcd.set_zoom(true);                             // Zoom in, (on)
    DELAY_MS(2000);
    lcd.set_zoom(false);                            // Zoom in, (on)

    // --- Power down ---
    // Sleep turns the display off; RAM and registers are kept.
    lcd.sleep();                                    // Enter sleep, ()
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

    // One device handle on the bus: address 0x3C (SA0 = low).
    i2c_device_config_t dev_cfg = {};
    dev_cfg.dev_addr_length = I2C_ADDR_BIT_LEN_7;
    dev_cfg.device_address = 0x3C;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF conn(dev);                       // Create I2C connection, (dev)
    static SSD1315Full lcd(conn);  // Create SSD1315 driver, (connection, width=128, height=64, external_vcc=false, internal_iref=-1)
    if (!lcd.valid()) {
        PRINT("SSD1315 init failed\n");
        return;
    }
    run(lcd);
}
