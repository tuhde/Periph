// SSD1351 complete example: Waveshare 1.5inch RGB OLED, ESP-IDF (ESP32-S3 / ESP32, SPI2)
// Wiring: DIN=GPIO23, CLK=GPIO18, CS=GPIO5, DC=GPIO17, RST=GPIO16 (no BUSY line).
// Complete: every Full method — software drawing, partial update, contrast and master contrast, display modes, flip and colour order, start line, timing and pre-charge settings, gray table, scrolling and sleep.
#include <stdio.h>
#include <driver/spi_master.h>
#include <driver/gpio.h>
#include <esp_timer.h>
#include "DisplayConnectionESPIDF.h"
#include "OutputPinESPIDF.h"
#include "InputPinESPIDF.h"
#include "SSD1351.h"

#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#define DELAY_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms))
#define PRINT printf
#define NOW_MS() ((uint32_t)(esp_timer_get_time() / 1000))

static uint8_t frameBuffer[128 * 128 * 2];

static void run(SSD1351Full<DisplayConnectionESPIDF>& oled) {
    typedef SSD1351Full<DisplayConnectionESPIDF> Chip;
    oled.clear(Chip::BLACK);                        // Fill framebuffer, (color=BLACK)
                                                    // sets every pixel; the display is unchanged until show()
    oled.fill(Chip::BLUE);                          // Fill framebuffer, (color)
    oled.draw_rect(0, 0, 128, 128, Chip::WHITE);    // Software rectangle, (x, y, w, h, color, fill=false)
                                                    // outline into the framebuffer
    oled.draw_rect(8, 8, 40, 30, Chip::RED, true);  // Software rectangle, (x, y, w, h, color, fill=false)
    oled.draw_line(0, 0, 127, 127, Chip::GREEN);    // Software line, (x0, y0, x1, y1, color)
                                                    // Bresenham diagonal; the chip has no drawing engine
    oled.draw_line(0, 127, 127, 0, Chip::CYAN);     // Software line, (x0, y0, x1, y1, color)
    uint8_t sprite[8 * 8 * 2];
    for (int i = 0; i < 64; i++) {
        uint16_t px = (((i / 8) + (i % 8)) & 1) ? Chip::YELLOW : Chip::MAGENTA;
        sprite[2 * i] = static_cast<uint8_t>(px >> 8);
        sprite[2 * i + 1] = static_cast<uint8_t>(px);
    }
    oled.blit(90, 10, sprite, 8, 8);                // Copy RGB565 bitmap, (x, y, data, w, h)
                                                    // two bytes per pixel, high byte first
    oled.set_pixel(64, 64, Chip::WHITE);            // Set pixel, (x, y, color=WHITE)
    uint16_t c = oled.get_pixel(64, 64);            // Read framebuffer pixel, (x, y) → int RGB565
    PRINT("pixel 0x%04X\n", c);
    oled.show();                                    // Send framebuffer, () → None
                                                    // windows 0..127 x 0..127 then one 0x5C write of 32768 bytes
    DELAY_MS(2000);

    oled.fill(Chip::BLACK);                         // Fill framebuffer, (color)
    oled.draw_rect(40, 40, 48, 48, Chip::WHITE, true);  // Software rectangle, (x, y, w, h, color, fill=false)
    oled.show_region(32, 32, 64, 64);               // Send region, (x, y, w, h)
                                                    // only the rows of the window are transferred
    DELAY_MS(2000);

    oled.set_display_mode(Chip::MODE_INVERSE);      // Display mode, (mode)
    DELAY_MS(1500);
    oled.set_display_mode(Chip::MODE_ON);           // Display mode, (mode)
    DELAY_MS(1000);
    oled.set_display_mode(Chip::MODE_OFF);          // Display mode, (mode)
    DELAY_MS(1000);
    oled.set_display_mode(Chip::MODE_NORMAL);       // Display mode, (mode)

    oled.set_contrast(0x30, 0x30, 0x30);            // Channel contrast, (a, b, c) 0..255
    DELAY_MS(1000);
    oled.set_contrast(0x8A, 0x51, 0x8A);            // Channel contrast, (a, b, c) 0..255
    oled.set_master_contrast(4);                    // Master contrast, (n 1..16) n/16
    DELAY_MS(1000);
    oled.set_master_contrast(16);                   // Master contrast, (n 1..16) n/16

    oled.set_flip(true, false);                     // Mirror, (horizontal, vertical)
    oled.show();                                    // Send framebuffer, () → None
    DELAY_MS(1500);
    oled.set_flip(false, false);                    // Mirror, (horizontal, vertical)
    oled.set_color_order(false);                    // Colour sequence, (bgr)
    oled.show();                                    // Send framebuffer, () → None
    DELAY_MS(1500);
    oled.set_color_order(true);                     // Colour sequence, (bgr)
    oled.set_start_line(32);                        // RAM row shown at COM0, (line 0..127)
    DELAY_MS(1000);
    oled.set_start_line(0);                         // RAM row shown at COM0, (line 0..127)
    oled.set_display_offset(0);                     // Vertical COM shift, (offset 0..127)
    oled.set_multiplex(128);                        // Multiplex ratio, (ratio 16..128)
    oled.set_clock(0, 15);                          // Clock, (divide_code 0..10, osc 0..15)
    oled.set_phase_length(2, 8);                    // Phase lengths, (phase1, phase2)
    oled.set_second_precharge(8);                   // Second pre-charge, (period 1..15)
    oled.set_precharge_voltage(0x17);               // Pre-charge voltage, (value 0..31)
    oled.set_vcomh(5);                              // VCOMH, (value 0..7)
    oled.set_gray_linear();                         // Linear gray table, ()
    oled.set_vsl(false);                            // VSL source, (internal)
    oled.set_vdd_regulator(true);                   // VDD regulator, (internal)
    oled.set_gpio(0, 0);                            // GPIO modes, (gpio0, gpio1)
    oled.set_command_lock(false);                   // Command lock, (lock)

    oled.scroll_horizontal(true, 1, 0, 128, 1);     // Scroll setup, (right, columns, start_row, rows, interval 1..3)
    oled.scroll_start();                            // Start scrolling, ()
    DELAY_MS(4000);
    oled.scroll_stop();                             // Stop scrolling and redraw RAM, ()

    oled.sleep();                                   // Sleep, (deep=false)
    DELAY_MS(1000);
    oled.wake();                                    // Wake, ()
    oled.send_command(0xA6);                        // Raw command, (command, params, count)
    oled.display_off();                             // Display off, ()
    PRINT("done\n");
}

extern "C" void app_main(void) {
    spi_bus_config_t bus_cfg = {};
    bus_cfg.mosi_io_num = static_cast<gpio_num_t>(23);
    bus_cfg.miso_io_num = static_cast<gpio_num_t>(-1);
    bus_cfg.sclk_io_num = static_cast<gpio_num_t>(18);
    bus_cfg.quadwp_io_num = static_cast<gpio_num_t>(-1);
    bus_cfg.quadhd_io_num = static_cast<gpio_num_t>(-1);
    bus_cfg.max_transfer_sz = 4092;
    spi_bus_initialize(SPI2_HOST, &bus_cfg, SPI_DMA_CH_AUTO);

    // CS# is driven by the SPI driver (spics_io_num), so the connection gets cs = nullptr.
    spi_device_interface_config_t dev_cfg = {};
    dev_cfg.clock_speed_hz = 8000000;
    dev_cfg.mode = 0;
    dev_cfg.spics_io_num = static_cast<gpio_num_t>(5);
    dev_cfg.queue_size = 1;
    spi_device_handle_t dev;
    spi_bus_add_device(SPI2_HOST, &dev_cfg, &dev);

    OutputPinESPIDF dc(static_cast<gpio_num_t>(17));    // Create D/C# pin, (gpio)
    OutputPinESPIDF res(static_cast<gpio_num_t>(16));   // Create RES# pin, (gpio)

    DisplayConnectionESPIDF connection(dev, nullptr, &dc, &res, nullptr);   // Create display connection, (dev, cs=nullptr, dc, res, busy, wireMode=kSimplex)
    SSD1351Full<DisplayConnectionESPIDF> oled(connection, frameBuffer, sizeof(frameBuffer));  // Create SSD1351 driver, (connection, buffer, buffer_size, width=128, height=128, remap=0x44)
    if (!oled.valid()) {
        PRINT("SSD1351 init failed (check wiring)\n");
        return;
    }
    run(oled);
}
