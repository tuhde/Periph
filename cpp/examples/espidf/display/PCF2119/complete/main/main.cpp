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

    lcd.configure(PCF2119Full::LAYOUT_2_LINES);                // Function set, (layout) → bool
                                                               // layouts: LAYOUT_2_LINES, LAYOUT_1_LINE, LAYOUT_1_LINE_MUX9
    int rows = lcd.rows(), columns = lcd.columns();            // Current layout, () → uint8_t
    (void)rows; (void)columns;
    lcd.set_vlcd(5.0f);                                        // Character-mode LCD voltage, (volts) → bool — 0 = generator off, 2.2 .. 6.5 V
    lcd.set_icon_vlcd(5.0f);                                   // Icon-mode LCD voltage, (volts) → bool
    lcd.set_voltage_multiplier(4);                             // HV generator stages, (stages 2..4) → bool
    lcd.set_temperature_coefficient(0);                        // Temperature coefficient, (level 0..3) → bool
    lcd.clear();                                               // Clear display, () → void
                                                               // fills DDRAM with spaces, cursor to home (2 ms)
    lcd.print_at(0, 0, "Complete example");                    // Write text, (col, row, text) → void
    lcd.set_cursor(0, 1);                                      // Move cursor, (col, row) → void
    lcd.write("Cursor + blink");                               // Write text at the cursor, (text) → void
    lcd.cursor(true, true);                                    // Cursor, (on, blink=false) → void
    vTaskDelay(pdMS_TO_TICKS(2000));
    lcd.cursor(false, false);                                  // Cursor, (on, blink=false) → void

    static const uint8_t heart[8] = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
    static const uint8_t arrow[8] = {0x04, 0x02, 0x1F, 0x02, 0x04, 0x00, 0x00, 0x00};
    lcd.create_char(8, heart);                                 // Define user character, (index 0..15, rows[8]) → bool
                                                               // 8 rows of 5 bits into CGRAM, address counter back where it was
    lcd.create_char(9, arrow);                                 // Define user character, (index 0..15, rows[8]) → bool
    lcd.clear();                                               // Clear display, () → void
    lcd.set_cursor(0, 0);                                      // Move cursor, (col, row) → void
    lcd.write("I ");                                           // Write text at the cursor, (text) → void
    lcd.write_char(8);                                         // Write raw character code, (code) → void
    static const uint8_t codes[] = {0x20, 0x41, 0x42, 0x43, 0x20, 9};
    lcd.write_chars(codes, sizeof(codes));                     // Write raw character codes, (codes, len) → void
    vTaskDelay(pdMS_TO_TICKS(2000));

    lcd.clear();                                               // Clear display, () → void
    lcd.set_entry_mode(true, false);                           // Entry mode, (increment, shift=false) → void
    lcd.print_at(0, 0, "Shift display ->");                    // Write text, (col, row, text) → void
    lcd.print_at(0, 1, "0123456789ABCDEF");                    // Write text, (col, row, text) → void
    vTaskDelay(pdMS_TO_TICKS(1000));
    for (int i = 0; i < 6; i++) {
        lcd.shift_display(true);                               // Shift display, (right) → void
        vTaskDelay(pdMS_TO_TICKS(300));
    }
    lcd.home();                                                // Return home, () → void — undoes the display shift
    lcd.shift_cursor(true);                                    // Shift cursor, (right) → void
    vTaskDelay(pdMS_TO_TICKS(1000));

    lcd.set_icon(0, true);                                     // Icon on/off, (index 0..159, on, blink=false) → bool
    lcd.set_icon(1, true, true);                               // Icon on/off, (index 0..159, on, blink=false) → bool
    lcd.set_icon_mode(false, true, false);                     // Icon control, (icons_only, blink=false, direct=false) → void
                                                               // direct = true must NOT be used with an external VLCD supply
    vTaskDelay(pdMS_TO_TICKS(1500));
    lcd.clear_icons();                                         // All icons off, () → void
    lcd.set_orientation(true, true);                           // Mirror columns / rows, (mirror_columns, mirror_rows) → void
    vTaskDelay(pdMS_TO_TICKS(1000));
    lcd.set_orientation(false, false);                         // Mirror columns / rows, (mirror_columns, mirror_rows) → void
    lcd.set_screen(false);                                     // Split-screen column connection, (mirrored) → void

    lcd.display(false);                                        // Display on/off, (on) → void
    vTaskDelay(pdMS_TO_TICKS(800));
    lcd.display(true);                                         // Display on/off, (on) → void
    lcd.reset_by_instruction();                                // Re-run the initialisation sequence, () → void
    bool busy = false; uint8_t address = 0;
    lcd.read_busy(busy, address);                              // Busy flag and address counter, (busy&, address&) → bool — needs a connection that can read

    printf("===DONE: 0 passed, 0 failed===\n");
    while (1) vTaskDelay(pdMS_TO_TICKS(1000));
}
