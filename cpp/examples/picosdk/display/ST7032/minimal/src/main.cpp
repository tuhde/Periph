// Blank or solid display? Check contrast (set_contrast) and the booster capacitors first; the ST7032 has no V0 trimmer.
#include <stdio.h>
#include <math.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "I2CCharLcdConnection.h"
#include "ST7032.h"

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, 0x3E);
    I2CCharLcdConnection link(connection);               // Create I2C character LCD link, (connection)
    ST7032Minimal lcd(link);                                 // Create ST7032 driver, (connection)

    lcd.print_at(0, 0, "Hello, world!");                      // Write text, (col, row, text) → void
    for (int seconds = 0; seconds < 10; seconds++) {
        char line[24];
        snprintf(line, sizeof(line), "Uptime %d s", seconds);
        lcd.print_at(0, 1, line);                             // Write text, (col, row, text) → void
        link.delay_ms(1000);                                  // Wait, (ms) → void
    }

    printf("===DONE: 0 passed, 0 failed===\n");
    while (true) sleep_ms(1000);
}
