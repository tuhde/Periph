#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "Veml6070.h"

#define I2C_NODE DT_NODELABEL(i2c0)

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, 0x38);
    I2CConnectionZephyr connectionMsb(i2c_dev, 0x39);
    VEML6070Minimal sensor(connection, connectionMsb);              // Create VEML6070 driver, (connection, connectionMsb) → void
    sensor.init();                                                  // Start at 1T, ACK off, () → bool
    while (true) {
        k_sleep(K_MSEC(200));                                       // at least one refresh time (125 ms at RSET 300 kΩ)
        uint16_t steps = 0;
        bool ok = sensor.readUva(steps);                            // Read UVA, (steps&) → bool
        printk("UVA %u steps (ok=%d)\n", (unsigned)steps, (int)ok);
    }
    return 0;
}
