// Auto-generated ESP-IDF test for SCD30.
// Mirrors the Zephyr test for SCD30; prints PASS/FAIL and exits.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "esp_idf_version.h"
#include "I2CConnectionESPIDF.h"
#include "Scd30.h"

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}
#define CHECK(c, l) check_true((c), (l))
#define NEAR(v, lo, hi, l) check_true(((v) >= (lo) && (v) <= (hi)), (l))
#define TEST_DELAY_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms))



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
    dev_cfg.device_address = 0x61;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    SCD30Full sensor(connection);

    CHECK(sensor.init(), "init");                          // Read firmware/interval, start measuring, () → bool
    uint8_t fw_major = 0, fw_minor = 0;
    CHECK(sensor.firmware_version(fw_major, fw_minor), "firmware_version");
    SCD30Measurement m;
    CHECK(sensor.read(m), "read");
    NEAR(m.co2_ppm, 0.0f, 40000.0f, "read_co2");
    NEAR(m.temperature_c, -20.0f, 60.0f, "read_temperature");
    NEAR(m.humidity_rh, 0.0f, 100.0f, "read_humidity");
    NEAR(sensor.read_co2(), 0.0f, 40000.0f, "read_co2_single");
    NEAR(sensor.read_temperature(), -20.0f, 60.0f, "read_temperature_single");
    NEAR(sensor.read_humidity(), 0.0f, 100.0f, "read_humidity_single");
    bool ready = false;
    CHECK(sensor.data_ready(ready), "data_ready");
    for (int i = 0; i < 40 && sensor.data_ready(ready) && !ready; i++) TEST_DELAY_MS(100);
    CHECK(sensor.read_measurement(m), "read_measurement");
    int32_t interval = sensor.get_interval();
    CHECK(sensor.set_interval(3) && sensor.get_interval() == 3, "interval");
    if (interval >= 2) sensor.set_interval((uint16_t)interval);
    bool asc = false, asc2 = false;
    sensor.get_auto_calibration(asc);
    CHECK(sensor.set_auto_calibration(!asc) && sensor.get_auto_calibration(asc2) && asc2 == !asc, "auto_calibration");
    sensor.set_auto_calibration(asc);
    int32_t frc = sensor.get_forced_calibration();
    CHECK(frc >= 400 && frc <= 2000, "forced_calibration");
    float offset = sensor.get_temperature_offset();
    CHECK(sensor.set_temperature_offset(1.23f) && sensor.get_temperature_offset() > 1.225f
          && sensor.get_temperature_offset() < 1.235f, "temperature_offset");
    if (offset >= 0.0f) sensor.set_temperature_offset(offset);
    int32_t altitude = sensor.get_altitude();
    CHECK(sensor.set_altitude(321) && sensor.get_altitude() == 321, "altitude");
    if (altitude >= 0) sensor.set_altitude((uint16_t)altitude);
    CHECK(sensor.read_word(0x4600) == sensor.get_interval(), "read_word");
    CHECK(sensor.write_word(0x4600, (uint16_t)(interval >= 2 ? interval : 2)) && sensor.get_interval() >= 2, "write_word");
    CHECK(sensor.stop() && sensor.start(101300) && sensor.read(m), "start_pressure_read");
    CHECK(sensor.start(), "start");
    CHECK(sensor.soft_reset() && sensor.read(m), "soft_reset_read");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
