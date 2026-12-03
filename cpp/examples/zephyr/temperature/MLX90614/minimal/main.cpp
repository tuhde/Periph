#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "MLX90614.h"

#define I2C_NODE DT_NODELABEL(i2c0)

#define P(...) printk(__VA_ARGS__)
#define DELAY(ms) k_sleep(K_MSEC(ms))

// Formats v with three decimals using integers only (no %f on AVR / printk).
static const char* fmt3(char* buf, size_t n, float v) {
    long x = (long)(v * 1000 + (v < 0 ? -0.5f : 0.5f));
    const char* sign = x < 0 ? "-" : "";
    if (x < 0) x = -x;
    snprintf(buf, n, "%s%ld.%03ld", sign, x / 1000, x % 1000);
    return buf;
}

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, MLX90614Minimal::I2C_ADDRESS);

    MLX90614Minimal sensor(connection);                      // Create MLX90614 driver, (connection, address=0x5A)
    sensor.init();                                           // No bus access, () → void

    char a[32];
    for (int i = 0; i < 60; ++i) {
        float t = sensor.readObjectTemperature();            // Read object temperature, () → °C
        P("%s C\n", fmt3(a, sizeof(a), t));
        DELAY(1000);
    }
    return 0;
}
