#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "PCF8573.h"

#define I2C_NODE DT_NODELABEL(i2c0)

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, PCF8573Minimal::I2C_ADDRESS);

    PCF8573Minimal rtc(connection);                          // Create PCF8573 driver, (connection)

    for (int i = 0; i < 10; ++i) {
        PCF8573Minimal::Time t;
        rtc.getTime(t);                                      // Read clock, () → Time {month, day, hour, minute}
        printk("%02u-%02u %02u:%02u\n", t.month, t.day, t.hour, t.minute);
        k_sleep(K_MSEC(1000));
    }
    return 0;
}
