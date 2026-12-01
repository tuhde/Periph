#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "Sgp30.h"

#define I2C_NODE DT_NODELABEL(i2c0)

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, SGP30Minimal::ADDRESS);

    SGP30Minimal sensor(connection);                         // Create SGP30 driver, (connection)
    sensor.init();                                           // Read serial ID, Init_air_quality, () → bool

    for (int i = 0; i < 60; ++i) {
        SGP30Measurement m;
        if (sensor.read(m)) {                                // Measure air quality, (measurement&) → bool {co2eq_ppm ppm, tvoc_ppb ppb}
            printk("CO2eq %u ppm  TVOC %u ppb\n", (unsigned)m.co2eq_ppm, (unsigned)m.tvoc_ppb);
        } else {
            printk("read failed (error %d)\n", sensor.last_error());   // Reason of the last failure, () → int
        }
        k_sleep(K_MSEC(1000));
    }
    return 0;
}
