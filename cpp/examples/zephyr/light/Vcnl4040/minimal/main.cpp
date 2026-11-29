#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "Vcnl4040.h"

#define I2C_NODE DT_NODELABEL(i2c0)

static void show(const char* label, long value) {
    printk("%s %ld\n", label, value);
}
static void showf(const char* label, float value) {
    printk("%s %.4f\n", label, (double)value);
}
static void waitMs(unsigned ms) {
    k_sleep(K_MSEC(ms));
}

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, Vcnl4040Minimal::I2C_ADDRESS);
    Vcnl4040Minimal sensor(connection);                 // Create VCNL4040 driver, (connection)
    sensor.init();                                      // Check ID 0x0186, power on ALS 80 ms and PS 16 bit, () → bool
    for (int i = 0; i < 50; i++) {
        uint16_t proximity = sensor.readProximity();    // Read proximity, () → uint16_t counts
        float lx = sensor.readLux();                    // Read ambient light, () → float lux
        show("proximity", proximity);
        showf("lux", lx);
        waitMs(200);
    }
    return 0;
}
