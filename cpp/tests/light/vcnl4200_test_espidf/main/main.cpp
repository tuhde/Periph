// ESP-IDF test for Vcnl4200.
// Mirrors the Zephyr test for Vcnl4200; prints PASS/FAIL and exits.

#include <stdio.h>
#include <math.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Vcnl4200.h"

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
    dev_cfg.device_address = Vcnl4200Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);

    Vcnl4200Minimal sensor(connection);                 // Create VCNL4200 driver, (connection)
    check_true(sensor.init(), "init");                  // Check ID, power on ALS and PS, () → bool
    float lx = sensor.readLux();                        // Read ambient light, () → float lux
    check_true(lx >= 0.0f && lx <= 1573.0f, "read_lux_range");
    sensor.readProximity();                             // Read proximity, () → uint16_t counts
    check_true(sensor.lastError() == Vcnl4200Minimal::ERR_NONE, "read_proximity");

    Vcnl4200Full full(connection);                      // Create VCNL4200 Full driver, (connection)
    full.init();
    check_true((full.deviceId() & 0xF0FF) == 0x1058, "device_id");  // Read the ID register, () → uint16_t
    full.readAls();                                     // Read raw ALS, () → uint16_t counts
    full.setAlsInterruptChannel(false);                // ALS interrupt channel, (white) → bool
    full.readWhite();                                   // Read raw white channel, () → uint16_t counts
    check_true(full.lastError() == Vcnl4200Minimal::ERR_NONE, "read_channels");
    full.setAlsIntegrationTime(100);                    // ALS integration time, (milliseconds) → bool
    check_true(full.getAlsIntegrationTime() == 100, "als_integration_roundtrip");
    full.setAlsIntegrationTime(50);
    check_true(full.setAlsPersistence(2), "set_als_persistence");  // ALS persistence, (count) → bool
    uint16_t low = 0, high = 0;
    full.setAlsThresholds(100, 20000);                  // ALS window, (low, high) → bool
    check_true(full.getAlsThresholds(low, high) && low == 100 && high == 20000, "als_thresholds_roundtrip");
    check_true(full.setPsResolution(16) && full.setPsDuty(160) && full.setPsIntegrationTime(1.0f)
               && full.setPsPersistence(2) && full.setPsMultiPulse(1) && full.setLedCurrent(50), "ps_configuration");
    full.setPsThresholds(300, 1000);                    // PS window, (low, high) → bool
    check_true(full.getPsThresholds(low, high) && low == 300 && high == 1000, "ps_thresholds_roundtrip");
    check_true(full.setPsCancellation(0) && full.setPsSunlight(false) && full.setPsSmartPersistence(false),
               "ps_options");
    full.setPsActiveForce(true);                        // Active-force mode, (on) → bool
    full.triggerPs();                                   // One PS measurement, () → uint16_t counts
    check_true(full.lastError() == Vcnl4200Minimal::ERR_NONE, "trigger_ps");
    full.setPsActiveForce(false);
    check_true(full.setPsLogicOutput(true) && full.setPsLogicOutput(false), "logic_output");
    check_true(full.enableInterrupt(Vcnl4200Minimal::SOURCE_PS_CLOSE | Vcnl4200Minimal::SOURCE_ALS_HIGH), "enable_interrupt");
    full.pollInterrupt();                               // Pending flags, () → uint8_t
    full.status();                                      // Interrupt flags, () → uint8_t
    check_true(full.disableInterrupt(Vcnl4200Minimal::SOURCE_PS_CLOSE | Vcnl4200Minimal::SOURCE_ALS_HIGH), "disable_interrupt");
    check_true(full.psDisable() && full.alsDisable() && full.psEnable() && full.alsEnable(), "power_control");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
