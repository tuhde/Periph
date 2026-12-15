// Blank or solid display? Check contrast (set_contrast) and the booster capacitors first; the ST7032 has no V0 trimmer.
#include <stdio.h>
#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "I2CCharLcdConnection.h"
#include "ST7032.h"

#ifndef ST7032_I2C_NODE
#define ST7032_I2C_NODE DT_NODELABEL(i2c0)
#endif
#ifndef ST7032_ADDR
#define ST7032_ADDR 0x3E
#endif

int main(void) {
    const struct device *dev = DEVICE_DT_GET(ST7032_I2C_NODE);
    I2CConnectionZephyr connection(dev, ST7032_ADDR);
    I2CCharLcdConnection link(connection);               // Create I2C character LCD link, (connection)
    ST7032Minimal lcd(link);                                 // Create ST7032 driver, (connection)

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
