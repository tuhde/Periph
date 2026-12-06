#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "47XXX.h"

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 400 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, 0x50, nullptr, nullptr, 2);   // Create SRAM connection, (i2c, addr, int=null, en=null, reg_bytes=2)
    EERAM47XXXMinimal ram(connection);                                    // Create 47XXX driver, (connection, size=512) → void

    stdio_init_all();
    sleep_ms(2000);  // let USB CDC enumerate
    uint8_t counter = 0;
    while (true) {
        ram.write_byte(0x0000, counter);                                        // Write a single byte, (address 0–size-1, value 0–255) → bool
        uint8_t value = ram.read_byte(0x0000);                                  // Read a single byte, (address 0–size-1) → uint8_t
        printf("Stored: %u\n", (unsigned)value);
        counter++;
        sleep_ms(1000);
    }
    return 0;
}
