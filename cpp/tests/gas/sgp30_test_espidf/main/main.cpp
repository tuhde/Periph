// Auto-generated ESP-IDF test for SGP30.
// Mirrors the Zephyr test for SGP30; prints PASS/FAIL and exits.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Sgp30.h"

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
    dev_cfg.device_address = SGP30Minimal::ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    SGP30Full sensor(connection);                            // Create SGP30 driver, (connection)
    check_true(sensor.init(), "init");                       // Read serial ID, Init_air_quality, () → bool

    uint64_t serial = 0;
    check_true(sensor.serial_id(serial) && serial > 0 && serial < (1ULL << 48), "serial_id");
    int32_t features = sensor.feature_set();
    check_true(features >= 0 && (features & 0xF000) == 0, "feature_set");
    bool passed = false;
    check_true(sensor.self_test(passed) && passed, "self_test");
    sensor.init_air_quality();
    SGP30Measurement m;
    check_true(sensor.read(m) && m.co2eq_ppm == 400 && m.tvoc_ppb == 0, "read_init_phase");
    vTaskDelay(pdMS_TO_TICKS(1000));
    int32_t co2eq = sensor.read_co2eq();
    check_true(co2eq >= 400 && co2eq <= 60000, "read_co2eq");
    vTaskDelay(pdMS_TO_TICKS(1000));
    int32_t tvoc = sensor.read_tvoc();
    check_true(tvoc >= 0 && tvoc <= 60000, "read_tvoc");
    uint16_t h2 = 0, ethanol = 0;
    check_true(sensor.read_raw(h2, ethanol) && h2 > 0 && h2 < 0xFFFF && ethanol > 0 && ethanol < 0xFFFF, "read_raw");
    uint16_t co2eqBase = 0, tvocBase = 0;
    check_true(sensor.get_baseline(co2eqBase, tvocBase), "get_baseline");
    check_true(sensor.set_baseline(co2eqBase, tvocBase) && sensor.read(m), "set_baseline");
    check_true(sensor.set_humidity(11.57f), "set_humidity");
    float ah = sensor.set_humidity_from_rh(50.0f, 25.0f);
    check_true(ah > 11.0f && ah < 12.0f, "set_humidity_from_rh");
    check_true(sensor.read_word(0x202F) == sensor.feature_set(), "read_word");
    const uint8_t humidityDefault[2] = {0x0B, 0x92};
    check_true(sensor.write_command(0x2061, humidityDefault, 2) && sensor.read(m), "write_command");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
