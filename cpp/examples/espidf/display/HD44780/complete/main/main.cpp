// Blank display or solid blocks only? Turn the module's contrast trimmer (V0) first.
#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "PCF8574CharLcdConnection.h"
#include "HD44780.h"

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
    dev_cfg.device_address = 0x27;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    // Other links:
    //   I2CCharLcdConnection link(connection);               AiP31068 0x3E / RW1063 0x3C..0x3F
    //   ParallelCharLcdConnection link(rs, e, d4, d5, d6, d7);  4-bit GPIO, R/W tied to GND
    PCF8574CharLcdConnection link(connection);               // Create backpack link, (connection, pins={rs 0, rw 1, e 2, backlight 3, d4..d7 4..7})
    HD44780Full lcd(link);                                    // Create HD44780 driver, (connection, columns=16, rows=2, rom=ROM_A00, tallFont=false)

    lcd.clear();                                              // Clear display, () → void
                                                              // spaces to all DDRAM, cursor to (0, 0) (5 ms)
    lcd.print_at(0, 0, "Complete example");                   // Write text, (col, row, text) → void
                                                              // UTF-8, mapped to the ROM variant, one cell per code point
    lcd.set_cursor(0, 1);                                     // Move cursor, (col, row) → void
                                                              // out-of-range positions are ignored
    lcd.write("21\xC2\xB0""C 4.7\xC2\xB5""F");                  // Write text at the cursor, (text) → void
                                                              // degree and micro signs exist in the A00 ROM
    lcd.write_char(0xF4);                                     // Write raw character code, (code) → void
                                                              // 0xF4 is the ohm sign in A00
    link.delay_ms(2000);                                      // Wait, (ms) → void

    lcd.cursor(true, true);                                   // Cursor, (on, blink=false) → void
                                                              // underline cursor plus blinking block
    link.delay_ms(2000);                                      // Wait, (ms) → void
    lcd.cursor(false);                                        // Cursor, (on, blink=false) → void

    const uint8_t heart[8] = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
    lcd.create_char(0, heart);                                // Define user character, (index 0..7, rows[8]) → bool
                                                              // 8 rows of 5 bits into CGRAM, DDRAM address restored
    lcd.clear();                                              // Clear display, () → void
    lcd.write("I ");                                          // Write text at the cursor, (text) → void
    lcd.write_char(0);                                        // Write raw character code, (code) → void
                                                              // codes 0..7 show the CGRAM characters
    link.delay_ms(2000);                                      // Wait, (ms) → void

    lcd.home();                                               // Return home, () → void
                                                              // address 0 and display shift undone, DDRAM kept
    lcd.shift_cursor(true);                                   // Move cursor, (right) → void
                                                              // one cell without writing
    lcd.set_ddram_address(16);                                // Raw DDRAM address, (address 0x00..0x7F) → void
                                                              // first cell right of the visible window
    lcd.write("hidden text");                                 // Write text at the cursor, (text) → void
    for (int i = 0; i < 16; i++) {
        lcd.shift_display(false);                             // Shift display, (right) → void
                                                              // scrolls every row, DDRAM unchanged
        link.delay_ms(200);                                   // Wait, (ms) → void
    }
    lcd.home();                                               // Return home, () → void

    lcd.set_entry_mode(false, false);                         // Entry mode, (increment, shift) → void
                                                              // the cursor now moves left after each character
    lcd.print_at(15, 1, "desrever");                          // Write text, (col, row, text) → void
    lcd.set_entry_mode(true, false);                          // Entry mode, (increment, shift) → void
    link.delay_ms(2000);                                      // Wait, (ms) → void

    lcd.send_command(0x0C);                                   // Raw instruction, (value) → void
                                                              // display on, cursor off; bypasses address tracking
    lcd.set_cursor(0, 0);                                     // Move cursor, (col, row) → void
    lcd.send_data(0x2A);                                      // Raw data byte, (value) → void
                                                              // writes '*' at the cursor
    link.delay_ms(1000);                                      // Wait, (ms) → void

    lcd.display(false);                                       // Display on/off, (on) → void
                                                              // DDRAM content is kept
    link.delay_ms(800);                                       // Wait, (ms) → void
    lcd.display(true);                                        // Display on/off, (on) → void
    lcd.backlight(false);                                     // Backlight, (on) → void
    link.delay_ms(800);                                       // Wait, (ms) → void
    lcd.backlight(true);                                      // Backlight, (on) → void

    printf("===DONE: 0 passed, 0 failed===\n");
    while (1) vTaskDelay(pdMS_TO_TICKS(1000));
}
