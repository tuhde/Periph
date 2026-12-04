#include <math.h>
#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "MAG3110.h"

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
    dev_cfg.device_address = MAG3110Minimal::ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);

    MAG3110Full sensor(connection);                          // Create MAG3110 driver, (connection)
    sensor.init();                                           // Check WHO_AM_I, start 80 Hz / OSR 16 with automatic sensor resets, () → bool

    // --- Identity and die temperature ---
    uint8_t id = 0;
    float temp = 0;
    sensor.who_am_i(id);                                     // Device ID, (id&) → bool (0xC4)
    sensor.read_temperature(temp);                           // Die temperature, (celsius&) → bool
    printf("WHO_AM_I 0x%02x  die temperature %.0f C\n", id, temp);

    // --- Hard-iron calibration ---
    // Rotate the board slowly through all orientations: 800 samples at 80 Hz take 10 s.
    printf("rotate the board for 10 s ...\n");
    int16_t ox = 0, oy = 0, oz = 0;
    sensor.calibrate_offsets(800, ox, oy, oz);               // Hard-iron calibration, (samples, x&, y&, z&) → bool counts
    printf("stored offsets %d %d %d counts\n", ox, oy, oz);

    // --- Compass: every 200 ms for 20 s ---
    // The Earth's field is 25–65 µT depending on the location.
    for (int i = 0; i < 100; ++i) {
        float x, y, z, heading = 0;
        if (!sensor.read_field(x, y, z)) continue;           // Read magnetic field, (x&, y&, z&) → bool µT
        sensor.heading(heading);                             // Compass heading, (heading&) → bool degrees 0–360
        printf("%6.1f uT  heading %5.1f deg\n", sqrtf(x * x + y * y + z * z), heading);
        vTaskDelay(pdMS_TO_TICKS(200));
    }

    // --- Triggered measurement from STANDBY ---
    // The chip measures once and drops back to STANDBY (only the digital blocks stay powered).
    float tx = 0, ty = 0, tz = 0;
    sensor.standby();                                        // STANDBY, () → bool
    sensor.trigger(tx, ty, tz);                              // Triggered measurement, (x&, y&, z&) → bool µT
    printf("triggered %.1f %.1f %.1f uT\n", tx, ty, tz);
    sensor.active();                                         // ACTIVE, () → bool

    // --- Magnetic sensor reset ---
    // Restores operation after a field above ±1000 µT (e.g. a magnet held close).
    sensor.sensor_reset();                                   // Magnetic sensor reset, () → bool
    sensor.read_field(tx, ty, tz);
    printf("after reset %.1f %.1f %.1f uT\n", tx, ty, tz);
}
