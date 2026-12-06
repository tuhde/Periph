#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "ITG3200.h"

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
    I2CConnectionPicoSDK connection(i2c0, ITG3200Minimal::I2C_ADDRESS);

    ITG3200Minimal sensor(connection);                         // Create ITG3200 driver, (connection)
    sensor.init();                                           // Write the default configuration, () → void
    // ±2000 °/s, 256 Hz low-pass, 1 kHz output rate, PLL on the X gyro.

    char a[32], b[32], c[32];
    for (int i = 0; i < 100; ++i) {
        float x, y, z;
        sensor.readGyro(x, y, z);                            // Read angular rates, () → x, y, z in °/s
        P("x=%s y=%s z=%s deg/s\n", fmt3(a, sizeof(a), x), fmt3(b, sizeof(b), y), fmt3(c, sizeof(c), z));
        DELAY(100);
    }
    return 0;
}
