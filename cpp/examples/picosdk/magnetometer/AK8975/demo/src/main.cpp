#include <math.h>
#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "AK8975.h"

static void onField(float x, float y, float z) {
    printf("DRDY  %.1f %.1f %.1f uT\n", x, y, z);
}

int main(void) {
    stdio_init_all();
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, AK8975Minimal::ADDRESS);

    AK8975Full sensor(connection);                           // Create AK8975 driver, (connection)
    sensor.init();                                           // Check WIA, read the fuse-ROM sensitivity, () → bool

    // --- Identity ---
    uint8_t id = 0, info = 0;
    sensor.who_am_i(id);                                     // Device ID, (id&) → bool
    sensor.info(info);                                       // AKM device information, (info&) → bool
    uint8_t asax, asay, asaz;
    sensor.read_sensitivity(asax, asay, asaz);               // Fuse-ROM sensitivity values, (asax&, asay&, asaz&) → void
    printf("WIA 0x%02x  INFO 0x%02x  ASA %u %u %u\n", id, info, asax, asay, asaz);

    // --- Self-test ---
    // The internal magnetic source must give |X|, |Y| <= 100 and -1000 <= Z <= -300 counts.
    bool passed = false;
    float x, y, z;
    sensor.self_test(passed, x, y, z);                       // Self-test, (passed&, x&, y&, z&) → bool
    printf("self-test %s (%.0f %.0f %.0f)\n", passed ? "PASSED" : "FAILED", x, y, z);

    // --- Hard-iron calibration ---
    // Rotate the board slowly in all directions for 10 s.
    printf("rotate the board for 10 s ...\n");
    sensor.calibrate(10.0f, x, y, z);                        // Min/max calibration, (seconds, x&, y&, z&) → bool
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

    // --- Status flags: DRDY clears when ST2 is read ---
    bool drdy, hofl, derr;
    sensor.read_field(x, y, z);
    sensor.read_status(drdy, hofl, derr);                    // Status flags, (drdy&, hofl&, derr&) → bool
    printf("flags: DRDY %d HOFL %d DERR %d\n", drdy, hofl, derr);
    sensor.read_status(drdy, hofl, derr);
    printf("after reading ST2: DRDY %d\n", drdy);

    // --- DRDY interrupt (needs a DRDY pin on the connection, else poll) ---
    printf("poll_interrupt %d\n", sensor.poll_interrupt());   // DRDY flag, () → bool
    sensor.on_interrupt(onField);                            // Subscribe to DRDY, (callback(x, y, z), intPin = nullptr) → void
    sleep_ms(1000);
    sensor.off_interrupt();                                  // Unsubscribe, () → void
    sensor.set_offset(0.0f, 0.0f, 0.0f);                     // Hard-iron offset, (x, y, z µT) → void
    sensor.get_offset(x, y, z);                              // Hard-iron offset, (x&, y&, z&) → void
    sensor.power_down();                                     // Power-down mode, () → bool
    return 0;
}
