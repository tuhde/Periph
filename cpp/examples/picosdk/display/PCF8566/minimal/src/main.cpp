#include <stdio.h>
#include <math.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "PCF8566.h"

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, 0x3E);
    PCF8566Minimal lcd(connection);                           // Create PCF8566 driver, (connection) 1:4 mux, 1/3 bias, display on, RAM cleared

    // Four-digit counter, once per second.
    for (int n = 0; n < 20; n++) {
        int v = n;
        for (int pos = 3; pos >= 0; pos--) {
            lcd.set_digit_7seg(pos, PCF8566Minimal::SEVEN_SEG[v % 10]);  // Write one digit, (position 0–11, segments) → bool
            v /= 10;
        }
        sleep_ms(1000);
    }

    printf("===DONE: 0 passed, 0 failed===\n");
    while (true) sleep_ms(1000);
}
