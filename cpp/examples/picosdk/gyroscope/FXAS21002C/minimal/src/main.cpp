#include <I2CConnectionPicoSDK.h>
#include <FXAS21002C.h>
#include <stdio.h>
#include <pico/stdlib.h>

int main() {
    stdio_init_all();
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);

    I2CConnectionPicoSDK conn(i2c0, 0x20);
    FXAS21002CMinimal gyro(conn);

    while (true) {
        float x, y, z;
        gyro.gyro(x, y, z);  // Read angular rate, () -> (float, float, float) rad/s
        printf("x=%.3f y=%.3f z=%.3f rad/s\n", x, y, z);
        sleep_ms(100);
    }
    return 0;
}