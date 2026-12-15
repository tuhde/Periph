#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "PCF2119.h"

#ifndef PCF2119_I2C_NODE
#define PCF2119_I2C_NODE DT_NODELABEL(i2c0)
#endif
#ifndef PCF2119_ADDR
#define PCF2119_ADDR 0x3A
#endif

int main(void) {
    const struct device *dev = DEVICE_DT_GET(PCF2119_I2C_NODE);
    I2CConnectionZephyr connection(dev, PCF2119_ADDR);
    // vlcd = 5.0 V switches the internal LCD voltage generator on; use 0 with an external VLCD supply
    // (a board without external supply shows nothing while vlcd is 0).
    PCF2119Minimal lcd(connection, 2119, 'A', 5.0f);           // Create PCF2119 driver, (connection, variant=2119, charset='A', vlcd=0 V) 2 x 16, display on, cursor off

    lcd.print_at(0, 0, "Hello, Periph!");                      // Write text, (col, row, text) → void
    lcd.print_at(0, 1, "PCF2119 2 x 16");                      // Write text, (col, row, text) → void

    printk("===DONE: 0 passed, 0 failed===\n");
    return 0;
}
