// Auto-generated ESP-IDF test for SGP40.
// Mirrors the Zephyr test for SGP40; prints PASS/FAIL and exits.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Sgp40.h"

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
    dev_cfg.device_address = SGP40Minimal::ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    SGP40Full sensor(connection);                            // Create SGP40 driver, (connection)
    check_true(sensor.init(), "init");                       // Read serial number, () → bool

    uint64_t serial = 0;
    check_true(sensor.serial_number(serial) && serial > 0 && serial < (1ULL << 48), "serial_number");
    bool passed = false;
    check_true(sensor.self_test(passed) && passed, "self_test");
    SGP40Measurement m;
    check_true(sensor.read(m) && m.voc_raw > 0 && m.voc_raw < 0xFFFF && m.voc_index == 0, "read");
    vTaskDelay(pdMS_TO_TICKS(1000));
    uint16_t raw = 0;
    check_true(sensor.read_raw(raw) && raw > 0 && raw < 0xFFFF, "read_raw");
    vTaskDelay(pdMS_TO_TICKS(1000));
    check_true(sensor.read_raw(raw, 45.0f, 22.5f) && raw > 0 && raw < 0xFFFF, "read_raw_compensated");
    vTaskDelay(pdMS_TO_TICKS(1000));
    int32_t index = -1;
    check_true(sensor.read_voc_index(index) && index >= 0 && index <= 500, "read_voc_index");
    sensor.set_compensation(45.0f, 22.5f);
    vTaskDelay(pdMS_TO_TICKS(1000));
    check_true(sensor.read(m) && m.voc_raw > 0, "set_compensation");
    sensor.clear_compensation();
    sensor.reset_algorithm();
    check_true(sensor.read_voc_index(index) && index == 0, "reset_algorithm");
    vTaskDelay(pdMS_TO_TICKS(1000));
    check_true(sensor.read_word(0x3682) == (int32_t)(serial >> 32), "read_word");
    const uint8_t compensation[4] = {0x80, 0x00, 0x66, 0x66};
    check_true(sensor.write_command(0x260F, compensation, 4), "write_command");
    vTaskDelay(pdMS_TO_TICKS(50));
    check_true(sensor.heater_off(), "heater_off");
    vTaskDelay(pdMS_TO_TICKS(1000));
    check_true(sensor.read_raw(raw) && raw > 0 && raw < 0xFFFF, "after_heater_off");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
