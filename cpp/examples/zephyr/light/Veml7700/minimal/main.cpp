#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "Veml7700.h"

#define I2C_NODE DT_NODELABEL(i2c0)

static void showf(const char* label, float value) {
    printk("%s %.4f\n", label, (double)value);
}
static void waitMs(unsigned ms) {
    k_sleep(K_MSEC(ms));
}

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, Veml7700Minimal::I2C_ADDRESS);
    Veml7700Minimal sensor(connection);                 // Create VEML7700 driver, (connection)
    sensor.init();                                      // Check ID, gain ×1, 100 ms, power on, () → bool
    for (int i = 0; i < 20; i++) {
        showf("lux", sensor.readLux());                 // Read illuminance, () → float lx
        waitMs(1000);
    }
    return 0;
}
