#include <stdio.h>
#include <math.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "Veml6070.h"

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, 0x38);
    I2CConnectionPicoSDK connectionMsb(i2c0, 0x39);
    VEML6070Minimal sensor(connection, connectionMsb);              // Create VEML6070 driver, (connection, connectionMsb) → void
    sensor.init();                                                  // Start at 1T, ACK off, () → bool
    while (true) {
        sleep_ms(200);                                              // at least one refresh time (125 ms at RSET 300 kΩ)
        uint16_t steps = 0;
        bool ok = sensor.readUva(steps);                            // Read UVA, (steps&) → bool
        printf("UVA %u steps (ok=%d)\n", (unsigned)steps, (int)ok);
    }
    while (true) { sleep_ms(1000); }
    return 0;
}
