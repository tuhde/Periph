// Auto-generated ESP-IDF example for PCF2119 (Minimal).
// Mirrors the Arduino PCF2119_Minimal example using the
// I2CConnectionESPIDF connection.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "PCF2119.h"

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
    // vlcd = 5.0 V switches the internal LCD voltage generator on; use 0 with an external VLCD supply
    // (a board without external supply shows nothing while vlcd is 0).
    PCF2119Full lcd(connection, 2119, 'A', 5.0f);              // Create PCF2119 driver, (connection, variant=2119, charset='A', vlcd=0 V)

    // --- Define the degree sign and a heart ---
    // Two user characters in CGRAM (codes 8 and 9; codes 0..7 share the icon patterns).
    static const uint8_t degree[8] = {0x06, 0x09, 0x09, 0x06, 0x00, 0x00, 0x00, 0x00};
    static const uint8_t heart[8]  = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
    lcd.create_char(8, degree);                                // Define user character, (index 0..15, rows[8]) → bool
    lcd.create_char(9, heart);                                 // Define user character, (index 0..15, rows[8]) → bool

    // --- Static title line ---
    lcd.clear();                                               // Clear display, () → void
    lcd.print_at(0, 0, "Periph PCF2119");                      // Write text, (col, row, text) → void

    // --- Uptime counter once per second ---
    // Row 1 shows the counter, a temperature with the degree sign and a heart.
    for (int seconds = 0; seconds < 10; seconds++) {
        char line[16];
        snprintf(line, sizeof(line), "Up %3d s 21.5", seconds);
        lcd.set_cursor(0, 1);                                  // Move cursor, (col, row) → void
        lcd.write(line);                                       // Write text at the cursor, (text) → void
        lcd.write_char(8);                                     // Write raw character code, (code) → void
        lcd.write("C");                                        // Write text at the cursor, (text) → void
        lcd.write_char(9);                                     // Write raw character code, (code) → void
        vTaskDelay(pdMS_TO_TICKS(1000));
    }

    // --- Light the first 10 icons one by one ---
    // A module without icon segments shows nothing for the icon steps.
    for (int i = 0; i < 10; i++) {
        lcd.set_icon(i, true);                                 // Icon on/off, (index 0..159, on, blink=false) → bool
        vTaskDelay(pdMS_TO_TICKS(200));
    }

    // --- Let one icon blink ---
    lcd.set_icon(3, true, true);                               // Icon on/off, (index 0..159, on, blink=false) → bool
    lcd.set_icon_mode(false, true, false);                     // Icon control, (icons_only, blink=false, direct=false) → void
    vTaskDelay(pdMS_TO_TICKS(3000));
    lcd.set_icon_mode(false, false, false);                    // Icon control, (icons_only, blink=false, direct=false) → void

    // --- Scroll the display ---
    // The whole display shifts; DDRAM lines are not consecutive so each line wraps on its own.
    for (int i = 0; i < 8; i++) {
        lcd.shift_display(false);                              // Shift display, (right) → void
        vTaskDelay(pdMS_TO_TICKS(200));
    }
    for (int i = 0; i < 8; i++) {
        lcd.shift_display(true);                               // Shift display, (right) → void
        vTaskDelay(pdMS_TO_TICKS(200));
    }
    lcd.home();                                                // Return home, () → void

    // --- Rotate by 180 degrees and back ---
    lcd.set_orientation(true, true);                           // Mirror columns / rows, (mirror_columns, mirror_rows) → void
    vTaskDelay(pdMS_TO_TICKS(2000));
    lcd.set_orientation(false, false);                         // Mirror columns / rows, (mirror_columns, mirror_rows) → void

    lcd.clear_icons();                                         // All icons off, () → void
    lcd.clear();                                               // Clear display, () → void
    lcd.display(false);                                        // Display on/off, (on) → void

    printf("===DONE: 0 passed, 0 failed===\n");
    while (1) vTaskDelay(pdMS_TO_TICKS(1000));
}
