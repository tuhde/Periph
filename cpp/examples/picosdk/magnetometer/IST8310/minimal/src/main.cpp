#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "IST8310.h"

int main(void) {
    stdio_init_all();
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, IST8310Minimal::ADDRESS);

    IST8310Minimal sensor(connection);                       // Create IST8310 driver, (connection)
    sensor.init();                                           // Check WAI, set 16× averaging and normal pulse duration, () → bool

    for (int i = 0; i < 100; ++i) {
        float x, y, z;
        if (sensor.read_field(x, y, z)) {                   // Measure magnetic field, (x&, y&, z&) → bool µT
            printf("X=%.1f uT  Y=%.1f uT  Z=%.1f uT\n", x, y, z);
        } else {
            printf("read failed (error %d)\n", sensor.last_error());   // Reason of the last failure, () → int
        }
        sleep_ms(200);
    }
    return 0;
}
