// Auto-generated ESP-IDF test for IST8310.
// Mirrors the Zephyr test for IST8310; prints PASS/FAIL and exits.

#include <stdio.h>
#include <math.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "IST8310.h"

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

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
    check_true(sensor.init(), "init");                       // Check WAI, set 16× averaging and normal pulse duration, () → bool

    uint8_t id = 0;
    check_true(sensor.who_am_i(id) && id == 0x10, "who_am_i");
    float x = 0, y = 0, z = 0;
    check_true(sensor.read_field(x, y, z) && fabsf(x) < 1600 && fabsf(y) < 1600 && fabsf(z) < 2500, "read_field");
    float mag = sqrtf(x * x + y * y + z * z);
    check_true(mag > 5.0f && mag < 200.0f, "field_magnitude");
    int16_t rx, ry, rz;
    check_true(sensor.read_raw(rx, ry, rz), "read_raw");
    float heading = -1;
    check_true(sensor.heading(heading) && heading >= 0.0f && heading < 360.0f, "heading");
    bool flag = true;
    check_true(sensor.data_ready(flag) && !flag, "data_ready_cleared");
    check_true(sensor.data_overrun(flag) && !flag, "data_overrun");
    check_true(sensor.set_averaging(1, 1) && sensor.read_field(x, y, z), "averaging_1x");
    check_true(!sensor.set_averaging(3, 1), "averaging_invalid");
    sensor.set_offset(1.0f, 2.0f, 3.0f);
    sensor.get_offset(x, y, z);
    check_true(x == 1.0f && y == 2.0f && z == 3.0f, "offset");
    sensor.set_offset(0.0f, 0.0f, 0.0f);
    check_true(sensor.soft_reset() && sensor.who_am_i(id) && id == 0x10, "soft_reset");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
