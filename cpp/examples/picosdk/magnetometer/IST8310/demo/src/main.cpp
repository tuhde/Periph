#include <math.h>
#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "IST8310.h"

int main(void) {
    stdio_init_all();
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, IST8310Minimal::ADDRESS);

    IST8310Full sensor(connection);                          // Create IST8310 driver, (connection, rstPin = nullptr)
    sensor.init();                                           // Check WAI, set 16× averaging and normal pulse duration, () → bool

    // --- Identity ---
    uint8_t id = 0;
    sensor.who_am_i(id);                                     // Device ID, (id&) → bool (0x10)
    printf("WAI 0x%02x\n", id);

    // --- Hard-iron calibration ---
    // Rotate the board slowly through all orientations for 10 s.
    printf("rotate the board for 10 s ...\n");
    float x, y, z;
    sensor.calibrate(10.0f, x, y, z);                        // Min/max calibration, (seconds, x&, y&, z&) → bool
    sensor.get_offset(x, y, z);                              // Hard-iron offset, (x&, y&, z&) → void
    printf("offset %.1f %.1f %.1f uT\n", x, y, z);

    // --- Digital compass: 5 Hz for 20 s ---
    for (int i = 0; i < 100; ++i) {
        float heading = 0;
        if (sensor.read_field(x, y, z) &&                    // Measure magnetic field, (x&, y&, z&) → bool µT
            sensor.heading(heading, 0.0f) && i % 5 == 0) {   // Compass heading, (heading&, declinationDeg = 0) → bool
            printf("%6.1f uT  heading %5.1f deg\n", sqrtf(x * x + y * y + z * z), heading);
        }
        sleep_ms(200);
    }

    // --- Averaging and noise at rest ---
    // Keep the board still: the spread of 20 raw X readings shrinks with more averaging.
    const uint8_t counts[3] = {1, 4, 16};
    for (int n = 0; n < 3; ++n) {
        sensor.set_averaging(counts[n], counts[n]);          // Averaging, (xzSamples, ySamples: 1/2/4/8/16) → bool
        int16_t lo = 32767, hi = -32768;
        for (int i = 0; i < 20; ++i) {
            int16_t rx, ry, rz;
            if (sensor.read_raw(rx, ry, rz)) {               // Raw counts, (x&, y&, z&) → bool
                if (rx < lo) lo = rx;
                if (rx > hi) hi = rx;
            }
        }
        printf("%2dx averaging: X spread %d counts\n", counts[n], hi - lo);
    }

    // --- Status flags ---
    bool ready = false, overrun = false;
    sensor.data_ready(ready);                                // DRDY flag, (ready&) → bool
    sensor.data_overrun(overrun);                            // Data-overrun flag, (overrun&) → bool
    printf("data ready %d overrun %d\n", ready, overrun);

    // --- Soft reset restores the defaults (16x averaging) ---
    sensor.soft_reset();                                     // Software reset, () → bool
    sensor.set_offset(0.0f, 0.0f, 0.0f);                     // Hard-iron offset, (x, y, z µT) → void
    if (sensor.read_field(x, y, z)) printf("after reset %.1f %.1f %.1f uT\n", x, y, z);
    // reset_pin() pulses RSTN instead; it needs an OutputPin passed as rstPin.
    return 0;
}
