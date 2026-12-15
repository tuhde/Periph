#include <stdio.h>
#include <string.h>
#include <math.h>
#include <math.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "Si4703.h"

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, 0x10);
    Si4703Minimal fm(connection, 100.0f, 8);                             // Create Si4703 driver, (connection, frequency_mhz=100.0, volume=8, crystal_oscillator=false) → Si4703Minimal
                                                                         // runs the initialization sequence (about 0.3 s) and tunes; check fm.found()

    while (true) {
        float freq;
        if (fm.seek(true, freq)) {                                       // Seek to next station, (up=true, frequency_mhz) → bool
                                                                         // false at the band limit (SF/BL); the chip stops there (SKMODE=1)
            printf("station %d kHz\n", (int)lroundf((freq) * 1000.0f));
        }
        sleep_ms(3000);
    }
    return 0;
}
