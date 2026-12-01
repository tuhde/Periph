// ESP-IDF test for Veml7700.
// Mirrors the Zephyr test for Veml7700; prints PASS/FAIL and exits.

#include <stdio.h>
#include <math.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Veml7700.h"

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
    dev_cfg.device_address = Veml7700Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);

    Veml7700Minimal sensor(connection);                 // Create VEML7700 driver, (connection)
    check_true(sensor.init(), "init");                  // Check ID, gain ×1, 100 ms, power on, () → bool
    const float lux = sensor.readLux();                 // Read illuminance, () → float lx
    check_true(lux >= 0.0f && lux <= 4405.0f, "read_lux_range");

    Veml7700Full full(connection);                      // Create VEML7700 Full driver, (connection)
    check_true(full.init(), "init_full");
    check_true((full.readId() & 0xFF) == 0x81, "read_id");  // Read the ID register, () → int32_t
    check_true(full.readRaw() >= 0, "read_raw");        // Read ALS count, () → int32_t
    check_true(full.readWhite() >= 0, "read_white");    // Read WHITE count, () → int32_t
    check_true(fabsf(full.resolution() - 0.0672f) < 1e-5f, "resolution_default");

    check_true(full.setGain(2.0f) && full.getGain() == 2.0f, "gain_roundtrip");
    check_true(full.setIntegrationTime(200) && full.getIntegrationTime() == 200, "integration_roundtrip");
    check_true(fabsf(full.resolution() - 0.0168f) < 1e-5f, "resolution_changed");
    full.setGain(1.0f);
    full.setIntegrationTime(100);

    full.setPersistence(4);
    uint16_t low = 0, high = 0;
    check_true(full.setThresholds(100, 20000) && full.getThresholds(low, high)
               && low == 100 && high == 20000, "thresholds_roundtrip");
    full.enableThresholdFlags(true);
    const int32_t flags = full.readInterruptFlags();    // Threshold flags, () → int32_t
    check_true(flags >= 0 && (flags & ~0xC000) == 0, "interrupt_flags_mask");
    full.enableThresholdFlags(false);
    full.setPersistence(1);

    check_true(full.setPowerSaving(1) && full.setPowerSaving(1, false), "power_saving");
    check_true(full.shutdown() && full.wake() && full.readRaw() >= 0, "shutdown_wake");

    const float autoLux = full.autoRange();             // Auto range, () → float lx
    const int32_t raw = full.readRaw();
    const bool atLimit = (full.getGain() == 0.125f && full.getIntegrationTime() == 25)
                         || (full.getGain() == 2.0f && full.getIntegrationTime() == 800);
    check_true(autoLux >= 0.0f, "auto_range_lux");
    check_true((raw >= 1000 && raw <= 30000) || atLimit, "auto_range_window");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
