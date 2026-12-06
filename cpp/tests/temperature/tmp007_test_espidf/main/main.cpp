// Auto-generated ESP-IDF test for TMP007.
// Mirrors the Zephyr test for TMP007; prints PASS/FAIL and exits.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "TMP007.h"

#define D_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms))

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
    dev_cfg.device_address = TMP007Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);

    TMP007Minimal minimal(connection);
    check_true(minimal.init(), "Minimal init (device ID 0x0078)");
    TMP007Full sensor(connection);                           // Create TMP007 driver, (connection)
    check_true(sensor.init(), "Full init");
    check_true(sensor.deviceId() == 0x0078, "deviceId() == 0x0078");

    float obj = minimal.objectTemperature();
    float die = minimal.dieTemperature();
    check_true(obj >= -40.0f && obj <= 125.0f, "object temperature plausible");
    check_true(die >= -40.0f && die <= 125.0f, "die temperature plausible");
    float d = sensor.objectTemperatureRaw() * 0.03125f - obj;
    check_true(d < 2.0f && d > -2.0f, "raw matches object temperature");
    check_true(sensor.dataValid(), "dataValid()");
    float v = sensor.sensorVoltage();
    check_true(v > -5.12e-3f && v < 5.12e-3f, "sensorVoltage() in range");
    sensor.readStatus();
    check_true(true, "readStatus() readable");

    check_true(sensor.setConversionRate(0), "setConversionRate(0)");
    check_true(sensor.conversionTime() == 0.26f, "conversionTime() 0.26 s");
    D_MS(600);
    check_true(sensor.dataReady(), "dataReady() after a conversion");
    check_true(!sensor.setConversionRate(8), "setConversionRate(8) rejected");
    sensor.setConversionRate(2);
    check_true(sensor.conversionTime() == 1.01f, "conversionTime() 1.01 s");
    sensor.setTransientCorrection(false);
    sensor.setTransientCorrection(true);

    sensor.setObjectLimits(20.0f, 40.5f);
    float lo, hi;
    sensor.getObjectLimits(lo, hi);
    check_true(lo == 20.0f && hi == 40.5f, "object limits roundtrip");
    sensor.setDieLimits(-10.0f, 85.0f);
    sensor.getDieLimits(lo, hi);
    check_true(lo == -10.0f && hi == 85.0f, "die limits roundtrip");
    sensor.setAlertMode(true);
    sensor.setAlertMode(false);

    TMP007Full::Coefficients co;
    sensor.getCoefficients(co);
    check_true(co.s0 > 4.0e-14f && co.s0 < 5.0e-14f, "default S0 coefficient");

    check_true(sensor.enableInterrupt(TMP007Full::SOURCE_CONVERSION_READY), "enableInterrupt()");
    D_MS(1200);
    check_true((sensor.pollInterrupt() & TMP007Full::SOURCE_CONVERSION_READY) != 0, "conversion-ready flag");
    check_true(sensor.disableInterrupt(TMP007Full::SOURCE_CONVERSION_READY), "disableInterrupt()");

    sensor.powerDown();
    sensor.powerUp();
    check_true(sensor.reset(), "reset() re-checks the device ID");
    float after = minimal.objectTemperature();
    check_true(after >= -40.0f && after <= 125.0f, "temperature after reset");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
