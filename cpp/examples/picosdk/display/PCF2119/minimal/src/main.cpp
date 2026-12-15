#include <stdio.h>
#include <math.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "PCF2119.h"

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, 0x3A);
    // vlcd = 5.0 V switches the internal LCD voltage generator on; use 0 with an external VLCD supply
    // (a board without external supply shows nothing while vlcd is 0).
    PCF2119Minimal lcd(connection, 2119, 'A', 5.0f);           // Create PCF2119 driver, (connection, variant=2119, charset='A', vlcd=0 V) 2 x 16, display on, cursor off

    lcd.print_at(0, 0, "Hello, Periph!");                      // Write text, (col, row, text) → void
    lcd.print_at(0, 1, "PCF2119 2 x 16");                      // Write text, (col, row, text) → void

    printf("===DONE: 0 passed, 0 failed===\n");
    while (true) sleep_ms(1000);
}
