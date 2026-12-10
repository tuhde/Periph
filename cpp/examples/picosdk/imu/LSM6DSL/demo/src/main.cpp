#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "hardware/i2c.h"
#include "I2CConnectionPicoSDK.h"
#include <math.h>
#include "LSM6DSL.h"

int main(void) {
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);

    I2CConnectionPicoSDK connection(i2c0, 0x6A);
    LSM6DSLFull imu(connection);     // Create LSM6DSL driver, (connection) → void

    stdio_init_all();
    sleep_ms(2000);

    // --- Built-in self-tests ---
    // The self-tests need the board lying still; the sensors return to their
    // previous configuration afterwards.
    float st[3];
    bool accel_ok = imu.self_test_accel(st);       // Run accel self-test, (float[3]) → bool m/s²
    printf("accel self-test: %s\n", accel_ok ? "PASS" : "FAIL");
    bool gyro_ok = imu.self_test_gyro(st);         // Run gyro self-test, (float[3]) → bool rad/s
    printf("gyro self-test: %s\n", gyro_ok ? "PASS" : "FAIL");

    // --- Configure ±4 g / ±500 dps at 416 Hz ---
    // 416 Hz suits tap detection; the gyroscope LPF1 keeps the noise
    // bandwidth down and the timestamp counts in 6.4 ms steps.
    imu.configure_accel(1, 6);                     // Configure accelerometer, (full_scale=0, odr=4, low_power=false) → void
    imu.configure_gyro(2, 6);                      // Configure gyroscope, (full_scale=1, odr=4, low_power=false) → void
    imu.configure_gyro_filters(true, 1);           // Configure gyro filters, (lpf1=false, bandwidth=0, high_pass=false, hp_cutoff=0) → void
    imu.enable_timestamp(true);                    // Enable timestamp, (enabled=true, high_resolution=false) → void

    // --- Motion events ---
    // Steps, single/double taps, free fall and orientation changes are all
    // read back through poll_interrupt(); the latched flags clear on read.
    imu.configure_pedometer();                     // Configure pedometer, (threshold=16, …) → void
    imu.enable_pedometer(true);                    // Enable pedometer, (enabled=true) → void
    imu.configure_tap(1.0f);                       // Configure tap, (threshold_g=1.0, axes=0x07, …) → void
    imu.configure_free_fall();                     // Configure free fall, (threshold_mg=312, duration=3) → void
    imu.configure_orientation();                   // Configure orientation, (threshold_deg=80, four_d=false) → void
    imu.configure_interrupt_pins(false, false, true); // Configure interrupt pads, (active_low=false, open_drain=false, latched=true, …) → void

    // --- Stream into the FIFO ---
    // Continuous mode with a watermark of 60 words is drained once per second;
    // with both sensors undecimated every sample is a 6-word set (gyro XYZ, accel XYZ).
    imu.configure_fifo(6, 4, 1, 1, 60);            // Configure FIFO, (mode=6, odr=4, …) → void
    sleep_ms(200);

    for (int iteration = 0; iteration < 600; iteration++) {   // 600 x 100 ms = 60 s
        // --- Sample, tilt and step count ---
        // read_all() returns one coherent sample; roll and pitch come from the
        // acceleration vector, the gyro magnitude shows rotation.
        bool dx, dg, dt;
        imu.data_ready(dx, dg, dt);                        // Check for new data, (bool&, bool&, bool&) → void
        if (dx && dg) {
            float a[3], g[3], t;
            imu.read_all(a, g, t);                         // Read one coherent sample, (float[3], float[3], float&) → void m/s², rad/s, °C
            float roll = atan2f(a[1], a[2]) * 57.2957795f;
            float pitch = atan2f(-a[0], sqrtf(a[1] * a[1] + a[2] * a[2])) * 57.2957795f;
            float gmag = sqrtf(g[0] * g[0] + g[1] * g[1] + g[2] * g[2]);
            uint16_t steps = imu.step_count();             // Read step count, () → uint16_t
            printf("roll %.1f pitch %.1f |gyro| %.3f rad/s %.1f C steps %d\n", roll, pitch, gmag, t, (int)(steps));
        }

        // --- Report taps, free fall and orientation ---
        uint16_t status = imu.poll_interrupt();            // Poll interrupt status, () → uint16_t
        if (status & (LSM6DSLFull::SOURCE_SINGLE_TAP | LSM6DSLFull::SOURCE_DOUBLE_TAP)) {
            uint8_t taps, axes; bool negative;
            imu.tap_status(taps, axes, negative);          // Read tap event, (uint8_t&, uint8_t&, bool&) → void
            printf("TAP %s on axis mask %d\n", (status & LSM6DSLFull::SOURCE_DOUBLE_TAP) ? "double" : "single", (int)(axes));
        }
        if (status & LSM6DSLFull::SOURCE_FREE_FALL) {
            printf("FREE FALL\n");
        }
        if (status & LSM6DSLFull::SOURCE_ORIENTATION) {
            uint8_t orient = imu.orientation();            // Read orientation, () → uint8_t
            printf("orientation 0x%02X\n", (int)(orient));
        }

        // --- Drain the FIFO once per second ---
        if (iteration % 10 == 9) {
            uint8_t fifo[240];
            uint16_t pattern = imu.fifo_pattern();         // Read FIFO pattern, () → uint16_t
            uint16_t n = imu.fifo_count();                 // Read FIFO fill, () → uint16_t words
            uint16_t got = imu.read_fifo(fifo, sizeof(fifo) / 2); // Drain the FIFO, (uint8_t*, uint16_t words) → uint16_t words
            uint32_t ts = imu.timestamp();                 // Read timestamp, () → uint32_t
            printf("FIFO: %d words, pattern %d, %d sets, t=%d\n", (int)(n), (int)(pattern), (int)(got / 6), (int)(ts));
        }
        sleep_ms(100);
    }
    return 0;
}
