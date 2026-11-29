#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "Tsl2591.h"

#define I2C_NODE DT_NODELABEL(i2c0)

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, Tsl2591Minimal::I2C_ADDRESS);
    Tsl2591Minimal sensor(connection);                  // Create TSL2591 driver, (connection)
    sensor.init();                                      // Check ID, medium gain, 100 ms, wait for AVALID, () → bool
    for (int i = 0; i < 10; i++) {
        float lx = sensor.read();                       // Read illuminance, () → float lux
        printk("lux %.2f lx\n", (double)lx);
        k_sleep(K_MSEC(1000));
    }
    return 0;
}
