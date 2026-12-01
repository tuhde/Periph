#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "BU9796.h"

int main(void) {
    stdio_init_all();
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, BU9796Minimal::I2C_ADDRESS);

    BU9796Minimal lcd(connection);                           // Create BU9796 driver, (connection)
    lcd.init();                                              // Run start sequence, () → bool

    for (uint8_t seg = 0; seg < BU9796Minimal::SEGMENTS; seg++) {
        lcd.setSegment(seg, 0, true);                        // Set one segment, (seg 0–14, com 0–7, on) → bool
        printf("segment %u on\n", seg);
        sleep_ms(200);
    }
    lcd.clear();                                             // Clear all segments, () → bool
    return 0;
}
