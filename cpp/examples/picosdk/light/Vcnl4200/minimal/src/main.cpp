#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "Vcnl4200.h"

static void show(const char* label, long value) {
    printf("%s %ld\n", label, value);
}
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
    I2CConnectionPicoSDK connection(i2c0, Vcnl4200Minimal::I2C_ADDRESS);
    Vcnl4200Minimal sensor(connection);                 // Create VCNL4200 driver, (connection)
    sensor.init();                                      // Check ID 0x1058, power on ALS 50 ms and PS 16 bit, () → bool
    for (int i = 0; i < 50; i++) {
        uint16_t proximity = sensor.readProximity();    // Read proximity, () → uint16_t counts
        float lx = sensor.readLux();                    // Read ambient light, () → float lux
        show("proximity", proximity);
        showf("lux", lx);
        waitMs(200);
    }
    return 0;
}
