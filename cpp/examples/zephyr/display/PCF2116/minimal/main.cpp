#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "PCF2116.h"

#ifndef PCF2116_I2C_NODE
#define PCF2116_I2C_NODE DT_NODELABEL(i2c0)
#endif
#ifndef PCF2116_ADDR
#define PCF2116_ADDR 0x3A
#endif

int main(void) {
    const struct device *dev = DEVICE_DT_GET(PCF2116_I2C_NODE);
    I2CConnectionZephyr connection(dev, PCF2116_ADDR);
    PCF2116Minimal lcd(connection);                           // Create PCF2116 driver, (connection) 2 x 24, display on, cursor off

    lcd.print_at(0, 0, "Hello, Periph!");                     // Write text, (col, row, text) → void
    lcd.print_at(0, 1, "PCF2116 2 x 24");                     // Write text, (col, row, text) → void

    printk("===DONE: 0 passed, 0 failed===\n");
    return 0;
}
