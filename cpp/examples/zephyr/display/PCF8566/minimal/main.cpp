#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "PCF8566.h"

#ifndef PCF8566_I2C_NODE
#define PCF8566_I2C_NODE DT_NODELABEL(i2c0)
#endif
#ifndef PCF8566_ADDR
#define PCF8566_ADDR 0x3E
#endif

int main(void) {
    const struct device *dev = DEVICE_DT_GET(PCF8566_I2C_NODE);
    I2CConnectionZephyr connection(dev, PCF8566_ADDR);
    PCF8566Minimal lcd(connection);                           // Create PCF8566 driver, (connection) 1:4 mux, 1/3 bias, display on, RAM cleared

    // Four-digit counter, once per second.
    for (int n = 0; n < 20; n++) {
        int v = n;
        for (int pos = 3; pos >= 0; pos--) {
            lcd.set_digit_7seg(pos, PCF8566Minimal::SEVEN_SEG[v % 10]);  // Write one digit, (position 0–11, segments) → bool
            v /= 10;
        }
        k_msleep(1000);
    }

    printk("===DONE: 0 passed, 0 failed===\n");
    return 0;
}
