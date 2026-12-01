// ESP-IDF test for Veml6075.
// Mirrors the Zephyr test for Veml6075; prints PASS/FAIL and exits.

#include <stdio.h>
#include <math.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Veml6075.h"

static int passed = 0, failed = 0;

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
    dev_cfg.device_address = Veml6075Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);

    Veml6075Minimal sensor(connection);                 // Create VEML6075 driver, (connection)
    check_true(sensor.init(), "init");                  // Check ID, 100 ms, continuous, power on, () → bool
    Veml6075Reading reading;
    check_true(sensor.read(reading), "read");           // Read UV, (out) → bool
    check_true(reading.uvIndex == reading.uvIndex, "read_uv_index_not_nan");

    Veml6075Full full(connection);                      // Create VEML6075 Full driver, (connection)
    full.init();
    check_true((full.deviceId() & 0x0FFF) == 0x0026, "device_id");  // Read the ID register, () → uint16_t
    Veml6075Channels channels;
    check_true(full.readAll(channels), "read_all");     // Read all channels, (out) → bool
    uint16_t uvcomp1 = 0, uvcomp2 = 0;
    check_true(full.readComp(uvcomp1, uvcomp2), "read_comp");  // Read compensation, (uvcomp1, uvcomp2) → bool
    check_true(full.readUvaIrradiance() >= 0.0f && full.readUvbIrradiance() >= 0.0f, "irradiance");
    full.setIntegrationTime(200);                       // Integration time, (milliseconds) → bool
    check_true(full.getIntegrationTime() == 200, "integration_roundtrip");
    full.setIntegrationTime(100);
    check_true(full.setHighDynamic(true) && full.setHighDynamic(false), "high_dynamic");
    check_true(full.shutdown() && full.powerOn(), "power_control");
    full.setActiveForce(true);                          // Active-force mode, (on) → bool
    check_true(full.trigger(channels), "trigger");      // Trigger, (out) → bool
    full.setActiveForce(false);

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
