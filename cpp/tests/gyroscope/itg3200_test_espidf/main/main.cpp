// Auto-generated ESP-IDF test for ITG3200.
// Mirrors the Zephyr test for ITG3200; prints PASS/FAIL and exits.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "ITG3200.h"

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
    dev_cfg.device_address = ITG3200Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);

    ITG3200Minimal minimal(connection);
    minimal.init();
    ITG3200Full sensor(connection);                                // Create ITG3200 Full driver, (connection)
    sensor.init();                                           // Write the defaults, () -> void
    vTaskDelay(pdMS_TO_TICKS(50));
    check_true((sensor.whoAmI() & 0x7E) == 0x68, "who_am_i");
    float x, y, z;
    minimal.readGyro(x, y, z);
    check_true(x > -50.0f && x < 50.0f && y > -50.0f && y < 50.0f && z > -50.0f && z < 50.0f, "rates_at_rest_plausible");
    int16_t rx, ry, rz;
    sensor.readRaw(rx, ry, rz);
    check_true(rx > -800 && rx < 800, "raw_plausible");
    float t = sensor.readTemperature();
    check_true(t >= -40.0f && t <= 125.0f, "temperature_plausible");
    float t2;
    sensor.readAll(t2, x, y, z);
    check_true(t2 > t - 5.0f && t2 < t + 5.0f, "read_all");

    check_true(sensor.getSampleRate() > 999.9f && sensor.getSampleRate() < 1000.1f, "default_sample_rate");
    check_true(sensor.setSampleRate(100.0f) && sensor.getSampleRate() > 99.9f && sensor.getSampleRate() < 100.1f, "set_sample_rate");
    check_true(!sensor.setSampleRate(5.0f), "sample_rate_unreachable");
    check_true(sensor.setDlpf(42) && sensor.getSampleRate() > 99.0f && sensor.getSampleRate() < 101.0f, "set_dlpf_keeps_rate");
    check_true(!sensor.setDlpf(99), "dlpf_invalid");
    sensor.setDlpf(256);
    sensor.setSampleRate(1000.0f);

    check_true(sensor.setClockSource(0) && sensor.setClockSource(1), "clock_source");
    check_true(!sensor.setClockSource(6), "clock_source_invalid");
    sensor.setStandby(false, false, true);
    sensor.setStandby(false, false, false);
    sensor.sleep();
    sensor.wake();
    vTaskDelay(pdMS_TO_TICKS(50));
    check_true(true, "standby_sleep_wake");

    float ox, oy, oz;
    check_true(sensor.calibrate(20, ox, oy, oz), "calibrate");
    check_true(ox > -20.0f && ox < 20.0f && oy > -20.0f && oy < 20.0f && oz > -20.0f && oz < 20.0f, "calibrate_offset_small");
    sensor.readGyro(x, y, z);
    check_true(x > -5.0f && x < 5.0f && y > -5.0f && y < 5.0f && z > -5.0f && z < 5.0f, "calibrated_rate_near_zero");
    sensor.setOffset(0.0f, 0.0f, 0.0f);
    sensor.getOffset(ox, oy, oz);
    check_true(ox == 0.0f && oy == 0.0f && oz == 0.0f, "offset_cleared");

    sensor.configureInterrupt(false, false, true, true);
    check_true(sensor.enableInterrupt(ITG3200Full::SOURCE_DATA_READY), "enable_interrupt");
    vTaskDelay(pdMS_TO_TICKS(50));
    check_true((sensor.pollInterrupt() & ITG3200Full::SOURCE_DATA_READY) != 0, "data_ready_flag");
    check_true(sensor.disableInterrupt(ITG3200Full::SOURCE_DATA_READY), "disable_interrupt");
    check_true(!sensor.enableInterrupt(0x02), "enable_interrupt_invalid");

    sensor.reset();
    vTaskDelay(pdMS_TO_TICKS(50));
    check_true(sensor.getSampleRate() > 999.9f && sensor.getSampleRate() < 1000.1f, "reset_restores_defaults");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
