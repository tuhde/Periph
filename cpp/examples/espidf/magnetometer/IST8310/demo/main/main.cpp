#include <math.h>
#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "IST8310.h"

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
    dev_cfg.device_address = IST8310Minimal::ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);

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
        vTaskDelay(pdMS_TO_TICKS(200));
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
}
