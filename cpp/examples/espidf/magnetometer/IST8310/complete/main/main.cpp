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
    // Address 0x0C + CAD pins: 0x0C (both VSS) … 0x0F (both VDD); floating CAD pins give 0x0E.
    sensor.init();                                           // Check WAI, set 16× averaging and normal pulse duration, () → bool

    uint8_t id = 0;
    sensor.who_am_i(id);                                     // Device ID, (id&) → bool (0x10)
    printf("WAI 0x%02x\n", id);

    float x, y, z;
    sensor.read_field(x, y, z);                              // Measure magnetic field, (x&, y&, z&) → bool µT
    // Single measurement (CNTL1 = 0x01), waits for DRDY (≤ 50 ms); false on a timeout.
    printf("%.1f %.1f %.1f uT\n", x, y, z);
    int16_t rx, ry, rz;
    sensor.read_raw(rx, ry, rz);                             // Raw counts, (x&, y&, z&) → bool
    // Signed 16-bit counts, 3.3 LSB/µT.
    printf("raw %d %d %d\n", rx, ry, rz);
    float heading = 0;
    sensor.heading(heading, 2.5f);                           // Compass heading, (heading&, declinationDeg = 0) → bool degrees 0–360
    // Sensor plane level: atan2(y, x) plus the declination.
    printf("heading %.1f\n", heading);
    bool ready = false, overrun = false;
    sensor.data_ready(ready);                                // DRDY flag, (ready&) → bool
    sensor.data_overrun(overrun);                            // Data-overrun flag, (overrun&) → bool
    printf("DRDY %d DOR %d\n", ready, overrun);
    sensor.set_averaging(4, 4);                              // Averaging, (xzSamples, ySamples: 1/2/4/8/16) → bool
    // More samples lower the noise at the cost of a longer measurement.
    sensor.set_offset(1.0f, -2.0f, 0.5f);                    // Hard-iron offset, (x, y, z µT) → void
    sensor.get_offset(x, y, z);                              // Hard-iron offset, (x&, y&, z&) → void
    sensor.set_offset(0.0f, 0.0f, 0.0f);
    sensor.calibrate(5.0f, x, y, z);                         // Min/max calibration, (seconds, x&, y&, z&) → bool
    // Rotate the board while it runs; the offset is stored and subtracted by read_field.
    printf("offset %.1f %.1f %.1f uT\n", x, y, z);
    sensor.soft_reset();                                     // Software reset, () → bool
    // CNTL2 SRST, waits 50 ms and re-applies the defaults (16× averaging).
    // sensor.reset_pin();                                   // Pulse RSTN, () → bool
    // Needs an OutputPin on RSTN passed as rstPin to the constructor.
}
