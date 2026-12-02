// Auto-generated ESP-IDF example for PCF2116 (Minimal).
// Mirrors the Arduino PCF2116_Minimal example using the
// I2CConnectionESPIDF connection.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "PCF2116.h"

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

    i2c_device_config_t dev_cfg = {};
    dev_cfg.dev_addr_length = I2C_ADDR_BIT_LEN_7;
    dev_cfg.device_address = 0x3A;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    PCF2116Full lcd(connection);                              // Create PCF2116 driver, (connection, layout=LAYOUT_2X24, generator=false)
    lcd.configure(PCF2116Full::LAYOUT_2X24);                  // Function set, (layout, generator=false) → bool

    // --- Define the degree sign and a heart ---
    // Two user characters in CGRAM; they are written to the display as codes 0 and 1.
    static const uint8_t degree[8] = {0x06, 0x09, 0x09, 0x06, 0x00, 0x00, 0x00, 0x00};
    static const uint8_t heart[8]  = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
    lcd.create_char(0, degree);                               // Define user character, (index 0..15, rows[8]) → bool
    lcd.create_char(1, heart);                                // Define user character, (index 0..15, rows[8]) → bool

    // --- Static title line ---
    lcd.clear();                                              // Clear display, () → void
    lcd.print_at(0, 0, "Periph PCF2116 status");              // Write text, (col, row, text) → void

    // --- Uptime counter once per second ---
    // Row 1 shows the counter, a temperature with the degree sign and a heart.
    for (int seconds = 0; seconds < 10; seconds++) {
        char line[16];
        snprintf(line, sizeof(line), "Up %3d s  21.5", seconds);
        lcd.set_cursor(0, 1);                                 // Move cursor, (col, row) → void
        lcd.write(line);                                      // Write text at the cursor, (text) → void
        lcd.write_char(0);                                    // Write raw character code, (code) → void
        lcd.write("C ");                                      // Write text at the cursor, (text) → void
        lcd.write_char(1);                                    // Write raw character code, (code) → void
        vTaskDelay(pdMS_TO_TICKS(1000));
    }

    // --- Scroll the display ---
    // The whole display shifts; DDRAM lines are not consecutive so each line wraps on its own.
    for (int i = 0; i < 8; i++) {
        lcd.shift_display(false);                             // Shift display, (right) → void
        vTaskDelay(pdMS_TO_TICKS(200));
    }
    for (int i = 0; i < 8; i++) {
        lcd.shift_display(true);                              // Shift display, (right) → void
        vTaskDelay(pdMS_TO_TICKS(200));
    }
    lcd.home();                                               // Return home, () → void

    // --- Cursor and blink ---
    lcd.set_cursor(21, 0);                                    // Move cursor, (col, row) → void
    lcd.cursor(true, false);                                  // Cursor, (on, blink=false) → void
    vTaskDelay(pdMS_TO_TICKS(1500));
    lcd.cursor(true, true);                                   // Cursor, (on, blink=false) → void
    vTaskDelay(pdMS_TO_TICKS(1500));
    lcd.cursor(false, false);                                 // Cursor, (on, blink=false) → void

    lcd.clear();                                              // Clear display, () → void
    lcd.display(false);                                       // Display on/off, (on) → void

    printf("===DONE: 0 passed, 0 failed===\n");
    while (1) vTaskDelay(pdMS_TO_TICKS(1000));
}
