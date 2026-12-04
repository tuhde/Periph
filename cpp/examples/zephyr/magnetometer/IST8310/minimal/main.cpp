#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "IST8310.h"

#define I2C_NODE DT_NODELABEL(i2c0)

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, IST8310Minimal::ADDRESS);

    IST8310Minimal sensor(connection);                       // Create IST8310 driver, (connection)
    sensor.init();                                           // Check WAI, set 16× averaging and normal pulse duration, () → bool

    for (int i = 0; i < 100; ++i) {
        float x, y, z;
        if (sensor.read_field(x, y, z)) {                   // Measure magnetic field, (x&, y&, z&) → bool µT
            printk("X=%.1f uT  Y=%.1f uT  Z=%.1f uT\n", x, y, z);
        } else {
            printk("read failed (error %d)\n", sensor.last_error());   // Reason of the last failure, () → int
        }
        k_sleep(K_MSEC(200));
    }
    return 0;
}
