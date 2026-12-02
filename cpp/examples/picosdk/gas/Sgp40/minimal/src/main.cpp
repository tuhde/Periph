#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "Sgp40.h"

int main(void) {
    stdio_init_all();
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, SGP40Minimal::ADDRESS);

    SGP40Minimal sensor(connection);                         // Create SGP40 driver, (connection)
    sensor.init();                                           // Read serial number, () → bool

    for (int i = 0; i < 60; ++i) {
        SGP40Measurement m;
        if (sensor.read(m)) {                                // Measure VOC signal, (measurement&) → bool {voc_raw ticks, voc_index}
            printf("raw %u  VOC index %ld\n", (unsigned)m.voc_raw, (long)m.voc_index);
        } else {
            printf("read failed (error %d)\n", sensor.last_error());   // Reason of the last failure, () → int
        }
        sleep_ms(1000);
    }
    return 0;
}
