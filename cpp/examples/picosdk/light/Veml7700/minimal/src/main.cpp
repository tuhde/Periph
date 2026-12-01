#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "Veml7700.h"

static void showf(const char* label, float value) {
    printf("%s %.4f\n", label, (double)value);
}
static void waitMs(unsigned ms) {
    sleep_ms(ms);
}

int main(void) {
    stdio_init_all();
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, Veml7700Minimal::I2C_ADDRESS);
    Veml7700Minimal sensor(connection);                 // Create VEML7700 driver, (connection)
    sensor.init();                                      // Check ID, gain ×1, 100 ms, power on, () → bool
    for (int i = 0; i < 20; i++) {
        showf("lux", sensor.readLux());                 // Read illuminance, () → float lx
        waitMs(1000);
    }
    return 0;
}
