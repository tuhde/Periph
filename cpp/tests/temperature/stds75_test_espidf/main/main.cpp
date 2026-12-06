// Auto-generated ESP-IDF test for STDS75.
// Mirrors the Zephyr test for STDS75; prints PASS/FAIL and exits.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "STDS75.h"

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
    dev_cfg.device_address = STDS75Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);

    STDS75Minimal minimal(connection);
    minimal.init();
    STDS75Full sensor(connection);                            // Create STDS75 driver, (connection)
    sensor.init();                                           // Read CONF into the shadow, () → void
    sensor.writeConfig(0x00);
    vTaskDelay(pdMS_TO_TICKS(150));
    float t = minimal.readTemperature();
    check_true(t >= -40.0f && t <= 125.0f, "temperature_plausible");
    float d = sensor.readRaw() / 256.0f - t;
    check_true(d < 1.0f && d > -1.0f, "raw_matches_temperature");
    check_true(sensor.readConfig() == 0x00, "default_config");
    check_true(sensor.getTos() == 80.0f && sensor.getThys() == 75.0f, "default_limits");

    sensor.setTos(40.5f);
    check_true(sensor.getTos() == 40.5f, "tos_roundtrip");
    sensor.setThys(-10.5f);
    check_true(sensor.getThys() == -10.5f, "thys_roundtrip");
    sensor.setTos(80.0f);
    sensor.setThys(75.0f);

    check_true(sensor.setResolution(12) && sensor.getResolution() == 12 && sensor.conversionTime() == 1.2f, "resolution");
    check_true(!sensor.setResolution(13), "resolution_invalid");
    sensor.setResolution(9);
    check_true(sensor.setFaultTolerance(4) && ((sensor.readConfig() >> 3) & 3) == 2, "fault_tolerance");
    check_true(!sensor.setFaultTolerance(3), "fault_tolerance_invalid");
    sensor.setFaultTolerance(1);
    sensor.setPolarity(true);
    check_true((sensor.readConfig() & 0x04) != 0, "polarity");
    sensor.setPolarity(false);
    sensor.setThermostatMode(true);
    check_true((sensor.readConfig() & 0x02) != 0, "thermostat_mode");
    sensor.setThermostatMode(false);
    check_true(sensor.readConfig() == 0x00, "config_restored");

    sensor.shutdown();
    check_true(sensor.isShutdown(), "shutdown");
    sensor.wake();
    check_true(!sensor.isShutdown(), "wake");
    vTaskDelay(pdMS_TO_TICKS(150));

    // TOS below ambient makes the alert model active; restoring the defaults clears it.
    sensor.setThys(t - 21.0f);
    sensor.setTos(t - 20.0f);
    check_true(sensor.pollInterrupt(), "poll_interrupt_active");
    sensor.setTos(80.0f);
    sensor.setThys(75.0f);
    check_true(!sensor.pollInterrupt(), "poll_interrupt_clear");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
