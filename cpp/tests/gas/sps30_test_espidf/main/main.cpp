// Auto-generated ESP-IDF test for SPS30.
// Mirrors the Zephyr test for SPS30; prints PASS/FAIL and exits.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Sps30.h"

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
    dev_cfg.device_address = SPS30Minimal::ADDRESS;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);

    SPS30Full sensor(connection);                            // Create SPS30 driver, (connection)
    check_true(sensor.init(), "init");                       // Read article code, start measurement, () → bool

    char text[33];
    check_true(sensor.article_code(text, sizeof(text)) && text[0] != 0, "article_code");
    check_true(sensor.serial_number(text, sizeof(text)) && text[0] != 0, "serial_number");
    uint32_t interval = 0;
    check_true(sensor.get_cleaning_interval(interval), "get_cleaning_interval");
    SPS30Mass m;
    check_true(sensor.read(m) && m.pm1_0 >= 0.0f && m.pm10 <= 1000.0f, "read");
    check_true(m.pm1_0 <= m.pm2_5 && m.pm2_5 <= m.pm4_0 && m.pm4_0 <= m.pm10, "read_order");
    SPS30Measurement a;
    check_true(sensor.read_all(a) && a.typical_size_um >= 0.0f && a.typical_size_um <= 10.0f, "read_all");
    SPS30NumberConcentration n;
    check_true(sensor.read_number_concentration(n) && n.nc0_5 >= 0.0f && n.nc0_5 <= n.nc1_0 && n.nc1_0 <= n.nc10 &&
               n.nc10 <= 3000.0f, "read_number_concentration");
    bool ready = true;
    check_true(sensor.data_ready(ready) && !ready, "data_ready_after_read");
    vTaskDelay(pdMS_TO_TICKS(1500));
    check_true(sensor.data_ready(ready) && ready, "data_ready");
    check_true(sensor.read_word(0x0202) >= 0, "read_word");
    check_true(sensor.stop(), "stop");
    vTaskDelay(pdMS_TO_TICKS(1500));
    check_true(sensor.data_ready(ready) && !ready, "stopped");
    const uint8_t start_arg[2] = {0x03, 0x00};
    check_true(sensor.write_command(0x0010, start_arg, 2), "write_command");
    check_true(sensor.read(m), "read_after_write_command");
    check_true(sensor.reset(), "reset");
    check_true(sensor.start(), "start");
    check_true(sensor.read(m), "read_after_reset");
    check_true(sensor.stop(), "stop_end");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
