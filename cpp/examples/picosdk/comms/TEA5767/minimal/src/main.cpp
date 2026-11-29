#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "TEA5767.h"

#define OUT printf
#define DELAY_MS(ms) sleep_ms(ms)

// Prints a frequency in MHz as "ddd.dd" with integer formatting only
// (printk and some embedded printf builds have no float support).
static void print_mhz(const char* label, float mhz) {
    int centi = (int)(mhz * 100.0f + 0.5f);
    OUT("%s%d.%02d MHz\n", label, centi / 100, centi % 100);
}

int main(void) {
    stdio_init_all();
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, 0x60);
    TEA5767Minimal fm(connection, 100.0f);                     // Create TEA5767 driver, (connection, frequency_mhz=100.0 MHz)

    while (true) {
        float freq;
        if (fm.seek(true, freq)) {                             // Seek next station, (up=true, &frequency_mhz) → bool
            print_mhz("Station: ", freq);
        } else {
            fm.set_frequency(87.5f);                           // Tune to frequency, (frequency_mhz MHz) → bool
        }
        DELAY_MS(3000);
    }
    return 0;
}
