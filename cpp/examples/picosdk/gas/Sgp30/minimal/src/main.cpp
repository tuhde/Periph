#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "Sgp30.h"

int main(void) {
    stdio_init_all();
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, SGP30Minimal::ADDRESS);

    SGP30Minimal sensor(connection);                         // Create SGP30 driver, (connection)
    sensor.init();                                           // Read serial ID, Init_air_quality, () → bool

    for (int i = 0; i < 60; ++i) {
        SGP30Measurement m;
        if (sensor.read(m)) {                                // Measure air quality, (measurement&) → bool {co2eq_ppm ppm, tvoc_ppb ppb}
            printf("CO2eq %u ppm  TVOC %u ppb\n", (unsigned)m.co2eq_ppm, (unsigned)m.tvoc_ppb);
        } else {
            printf("read failed (error %d)\n", sensor.last_error());   // Reason of the last failure, () → int
        }
        sleep_ms(1000);
    }
    return 0;
}
