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
    // Address 0x0C + (CAD1 << 1 | CAD0); the CSB pin must be tied to VID for I²C.
    sensor.init();                                           // Check WIA, read the fuse-ROM sensitivity, () → bool
    // The chip stays in power-down; every read starts a single measurement.

    uint8_t id = 0, info = 0;
    sensor.who_am_i(id);                                     // Device ID, (id&) → bool
    sensor.info(info);                                       // AKM device information, (info&) → bool
    printf("WIA 0x%02x  INFO 0x%02x\n", id, info);
    uint8_t asax, asay, asaz;
    sensor.read_sensitivity(asax, asay, asaz);               // Fuse-ROM sensitivity values, (asax&, asay&, asaz&) → void
    printf("ASA %u %u %u\n", asax, asay, asaz);

    float x, y, z;
    sensor.read_field(x, y, z);                              // Measure magnetic field, (x&, y&, z&) → bool µT
    // Single measurement (CNTL = 0x01), waits for DRDY (≤ 9 ms); false on HOFL / DERR / timeout.
    printf("%.1f %.1f %.1f uT\n", x, y, z);
    int16_t rx, ry, rz;
    sensor.read_raw(rx, ry, rz);                             // Raw counts, (x&, y&, z&) → bool
    // Signed counts without the sensitivity adjustment.
    printf("raw %d %d %d\n", rx, ry, rz);
    bool drdy, hofl, derr;
    sensor.read_status(drdy, hofl, derr);                    // Status flags, (drdy&, hofl&, derr&) → bool
    // Reading ST2 clears DRDY.
    printf("DRDY %d HOFL %d DERR %d\n", drdy, hofl, derr);
    float heading = 0;
    sensor.heading(heading, 2.5f);                           // Compass heading, (heading&, declinationDeg = 0) → bool degrees 0–360
    // Board flat: atan2(y, x) plus the declination.
    printf("heading %.1f\n", heading);
    bool passed = false;
    sensor.self_test(passed, x, y, z);                       // Self-test, (passed&, x&, y&, z&) → bool
    // Internal magnetic source; passes for |X|, |Y| ≤ 100 and −1000 ≤ Z ≤ −300 counts.
    printf("self-test %s\n", passed ? "passed" : "failed");
    sensor.set_offset(1.0f, -2.0f, 0.5f);                    // Hard-iron offset, (x, y, z µT) → void
    sensor.get_offset(x, y, z);                              // Hard-iron offset, (x&, y&, z&) → void
    sensor.set_offset(0.0f, 0.0f, 0.0f);
    sensor.calibrate(5.0f, x, y, z);                         // Min/max calibration, (seconds, x&, y&, z&) → bool
    // Rotate the board while it runs; the offset is stored and subtracted by read_field.
    printf("offset %.1f %.1f %.1f uT\n", x, y, z);
    printf("DRDY %d\n", sensor.poll_interrupt());              // DRDY flag, () → bool
    sensor.on_interrupt(onField);                            // Subscribe to DRDY, (callback(x, y, z), intPin = nullptr) → void
    // Rising edge on the DRDY pin (connection.intPin()); without a pin use poll_interrupt().
    sleep_ms(1000);
    sensor.off_interrupt();                                  // Unsubscribe, () → void
    sensor.power_down();                                     // Power-down mode, () → bool
    // sensor.disable_i2c(true);                             // Disable I²C until power cycle, (confirm) → bool
    // Irreversible without a power cycle.
    return 0;
}
