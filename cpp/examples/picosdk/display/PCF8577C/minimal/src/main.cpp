#include <stdio.h>
#include <math.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "PCF8577C.h"

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, 0x3A);
    PCF8577CMinimal lcd(connection);                        // Create PCF8577C driver, (connection)

    for (int s = 1; s <= 32; s++) {
        lcd.set_segment(s, true);           // Set segment, (segment 1–32, on=true) → bool
        sleep_ms(100);
        lcd.set_segment(s, false);          // Set segment, (segment 1–32, on=true) → bool
    }
    lcd.clear();                            // Clear display, () → void

    printf("===DONE: 0 passed, 0 failed===\n");
    while (true) sleep_ms(1000);
}
