#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "Sgp40.h"

#define I2C_NODE DT_NODELABEL(i2c0)

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, SGP40Minimal::ADDRESS);

    SGP40Minimal sensor(connection);                         // Create SGP40 driver, (connection)
    sensor.init();                                           // Read serial number, () → bool

    for (int i = 0; i < 60; ++i) {
        SGP40Measurement m;
        if (sensor.read(m)) {                                // Measure VOC signal, (measurement&) → bool {voc_raw ticks, voc_index}
            printk("raw %u  VOC index %ld\n", (unsigned)m.voc_raw, (long)m.voc_index);
        } else {
            printk("read failed (error %d)\n", sensor.last_error());   // Reason of the last failure, () → int
        }
        k_sleep(K_MSEC(1000));
    }
    return 0;
}
