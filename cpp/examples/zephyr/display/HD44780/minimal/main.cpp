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
    PCF8574CharLcdConnection link(connection);               // Create backpack link, (connection, pins={rs 0, rw 1, e 2, backlight 3, d4..d7 4..7})
    HD44780Minimal lcd(link);                                 // Create HD44780 driver, (connection, columns=16, rows=2, rom=ROM_A00)

    lcd.print_at(0, 0, "Hello, world!");                      // Write text, (col, row, text) → void
    for (int seconds = 0; seconds < 10; seconds++) {
        char line[24];
        snprintf(line, sizeof(line), "Uptime %d s", seconds);
        lcd.print_at(0, 1, line);                             // Write text, (col, row, text) → void
        link.delay_ms(1000);                                  // Wait, (ms) → void
    }

    printk("===DONE: 0 passed, 0 failed===\n");
    return 0;
}
