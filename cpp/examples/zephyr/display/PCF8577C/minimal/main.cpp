#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "PCF8577C.h"

#ifndef PCF8577C_I2C_NODE
#define PCF8577C_I2C_NODE DT_NODELABEL(i2c0)
#endif
#ifndef PCF8577C_ADDR
#define PCF8577C_ADDR 0x3A
#endif

int main(void) {
    const struct device *dev = DEVICE_DT_GET(PCF8577C_I2C_NODE);
    I2CConnectionZephyr connection(dev, PCF8577C_ADDR);
    PCF8577CMinimal lcd(connection);                        // Create PCF8577C driver, (connection)

    for (int s = 1; s <= 32; s++) {
        lcd.set_segment(s, true);           // Set segment, (segment 1–32, on=true) → bool
        k_msleep(100);
        lcd.set_segment(s, false);          // Set segment, (segment 1–32, on=true) → bool
    }
    lcd.clear();                            // Clear display, () → void

    printk("===DONE: 0 passed, 0 failed===\n");
    return 0;
}
