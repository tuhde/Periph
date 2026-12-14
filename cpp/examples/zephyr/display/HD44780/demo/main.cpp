// Blank display or solid blocks only? Turn the module's contrast trimmer (V0) first.
#include <stdio.h>
#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "PCF8574CharLcdConnection.h"
#include "HD44780.h"

#ifndef HD44780_I2C_NODE
#define HD44780_I2C_NODE DT_NODELABEL(i2c0)
#endif
#ifndef HD44780_ADDR
#define HD44780_ADDR 0x27
#endif

int main(void) {
    const struct device *dev = DEVICE_DT_GET(HD44780_I2C_NODE);
    I2CConnectionZephyr connection(dev, HD44780_ADDR);
    // Two-row status display on a 16 x 2 module behind a PCF8574 backpack. Instead of the
    // backpack link:
    //   I2CCharLcdConnection link(connection);               AiP31068 0x3E / RW1063 0x3C..0x3F
    //   ParallelCharLcdConnection link(rs, e, d4, d5, d6, d7);  4-bit GPIO, R/W tied to GND
    PCF8574CharLcdConnection link(connection);               // Create backpack link, (connection, pins={rs 0, rw 1, e 2, backlight 3, d4..d7 4..7})
    HD44780Full lcd(link);                                    // Create HD44780 driver, (connection, columns=16, rows=2, rom=ROM_A00, tallFont=false)

    // --- Load the bar-graph characters ---
    // CGRAM characters 0..4 have 1..5 pixel columns filled from the left, so a progress
    // bar can grow one pixel column at a time.
    for (uint8_t index = 0; index < 5; index++) {
        uint8_t rows[8];
        for (uint8_t i = 0; i < 8; i++) rows[i] = (0x1F << (4 - index)) & 0x1F;
        lcd.create_char(index, rows);                         // Define user character, (index 0..7, rows[8]) → bool
    }

    // --- Title ---
    // The degree, ohm and micro signs prove that the ROM variant matches the module.
    lcd.print_at(0, 0, "Status 25\xC2\xB0""C \xCE\xA9 \xC2\xB5");  // Write text, (col, row, text) → void

    // --- Progress bar, ten updates per second ---
    // 16 cells of 5 columns give 80 steps.
    for (int step = 0; step <= 80; step++) {
        lcd.set_cursor(0, 1);                                 // Move cursor, (col, row) → void
        for (int i = 0; i < step / 5; i++) lcd.write_char(4); // Write raw character code, (code) → void
        if (step % 5) lcd.write_char(step % 5 - 1);           // Write raw character code, (code) → void
        link.delay_ms(100);                                   // Wait, (ms) → void
    }

    // --- Scroll the title away and switch the backlight off ---
    for (int i = 0; i < 16; i++) {
        lcd.shift_display(false);                             // Shift display, (right) → void
        link.delay_ms(200);                                   // Wait, (ms) → void
    }
    lcd.clear();                                              // Clear display, () → void
    lcd.backlight(false);                                     // Backlight, (on) → void

    printk("===DONE: 0 passed, 0 failed===\n");
    return 0;
}
