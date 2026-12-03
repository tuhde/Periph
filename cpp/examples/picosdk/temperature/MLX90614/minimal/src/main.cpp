#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "MLX90614.h"

#define P(...) printf(__VA_ARGS__)
#define DELAY(ms) sleep_ms(ms)

// Formats v with three decimals using integers only (no %f on AVR / printk).
static const char* fmt3(char* buf, size_t n, float v) {
    long x = (long)(v * 1000 + (v < 0 ? -0.5f : 0.5f));
    const char* sign = x < 0 ? "-" : "";
    if (x < 0) x = -x;
    snprintf(buf, n, "%s%ld.%03ld", sign, x / 1000, x % 1000);
    return buf;
}

int main(void) {
    stdio_init_all();
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, MLX90614Minimal::I2C_ADDRESS);

    MLX90614Minimal sensor(connection);                      // Create MLX90614 driver, (connection, address=0x5A)
    sensor.init();                                           // No bus access, () → void

    char a[32];
    for (int i = 0; i < 60; ++i) {
        float t = sensor.readObjectTemperature();            // Read object temperature, () → °C
        P("%s C\n", fmt3(a, sizeof(a), t));
        DELAY(1000);
    }
    return 0;
}
