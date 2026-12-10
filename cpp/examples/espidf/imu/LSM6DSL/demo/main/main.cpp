#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include <math.h>
#include "LSM6DSL.h"

extern "C" void app_main(void) {
    i2c_master_bus_config_t bus_cfg = {};
    bus_cfg.i2c_port = I2C_NUM_0;
    bus_cfg.sda_io_num = static_cast<gpio_num_t>(21);
    bus_cfg.scl_io_num = static_cast<gpio_num_t>(22);
    bus_cfg.clk_source = I2C_CLK_SRC_DEFAULT;
    bus_cfg.glitch_ignore_cnt = 7;
    bus_cfg.flags.enable_internal_pullup = true;
    i2c_master_bus_handle_t bus;
    i2c_new_master_bus(&bus_cfg, &bus);

    i2c_device_config_t dev_cfg = {};
    dev_cfg.dev_addr_length = I2C_ADDR_BIT_LEN_7;
    dev_cfg.device_address = 0x6A;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    LSM6DSLFull imu(connection);     // Create LSM6DSL driver, (connection) → void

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
    vTaskDelay(pdMS_TO_TICKS(200));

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
        vTaskDelay(pdMS_TO_TICKS(100));
    }
    while (true) {
        vTaskDelay(pdMS_TO_TICKS(1000));
    }
}
