#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "MAG3110.h"

#define I2C_NODE DT_NODELABEL(i2c0)

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, MAG3110Minimal::ADDRESS);

    MAG3110Minimal sensor(connection);                       // Create MAG3110 driver, (connection)
    sensor.init();                                           // Check WHO_AM_I, start 80 Hz / OSR 16 with automatic sensor resets, () → bool

    for (int i = 0; i < 100; ++i) {
        float x, y, z;
        if (sensor.read_field(x, y, z)) {                   // Read magnetic field, (x&, y&, z&) → bool µT
            printk("X=%.1f uT  Y=%.1f uT  Z=%.1f uT\n", x, y, z);
        } else {
            printk("read failed (error %d)\n", sensor.last_error());   // Reason of the last failure, () → int
        }
        k_sleep(K_MSEC(200));
    }
    return 0;
}
