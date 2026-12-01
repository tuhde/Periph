#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "Veml6075.h"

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
    I2CConnectionZephyr connection(i2c_dev, Veml6075Minimal::I2C_ADDRESS);
    Veml6075Minimal sensor(connection);                 // Create VEML6075 driver, (connection)
    sensor.init();                                      // Check ID 0x0026, 100 ms, continuous, power on, () → bool
    Veml6075Reading reading;
    for (int i = 0; i < 20; i++) {
        sensor.read(reading);                           // Read UV, (out) → bool {uva, uvb, uvIndex}
        show("uva", reading.uva);
        show("uvb", reading.uvb);
        showf("uv_index", reading.uvIndex);
        waitMs(1000);
    }
    return 0;
}
