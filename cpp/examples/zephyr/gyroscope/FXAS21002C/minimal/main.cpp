#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/drivers/i2c.h>
#include <I2CConnectionZephyr.h>
#include <FXAS21002C.h>
#include <stdio.h>

#ifndef FXAS21002C_I2C_NODE
#define FXAS21002C_I2C_NODE DT_NODELABEL(i2c0)
#endif
#ifndef FXAS21002C_ADDR
#define FXAS21002C_ADDR 0x20
#endif

int main(void) {
    const struct device* i2c_dev = DEVICE_DT_GET(FXAS21002C_I2C_NODE);
    if (!device_is_ready(i2c_dev)) {
        printf("I2C device not ready\n");
        return 0;
    }

    I2CConnectionZephyr conn(i2c_dev, FXAS21002C_ADDR);
    FXAS21002CMinimal gyro(conn);

    while (1) {
        float x, y, z;
        gyro.gyro(x, y, z);  // Read angular rate, () -> (float, float, float) rad/s
        printf("x=%.3f y=%.3f z=%.3f rad/s\n", x, y, z);
        k_sleep(K_MSEC(100));
    }
    return 0;
}