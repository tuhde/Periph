// Auto-generated ESP-IDF test for Mlx90632.
// Mirrors the Zephyr test for Mlx90632; prints PASS/FAIL and exits.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Mlx90632.h"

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
    dev_cfg.device_address = Mlx90632Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev, nullptr, nullptr, 2);

    Mlx90632Minimal minimal(connection);
    check_true(minimal.init(), "minimal_init");
    float obj = 0, amb = 0;
    check_true(minimal.read(obj, amb) && amb > -20.0f && amb < 85.0f && obj > -40.0f && obj < 200.0f, "minimal_read");

    Mlx90632Full sensor(connection);
    check_true(sensor.init(), "full_init");
    uint16_t status = sensor.readRegister(0x3FFF);
    check_true((status & 0x0100) != 0, "brown_out_set");
    check_true((status & 0x0200) == 0, "eeprom_idle");
    uint16_t code = sensor.productCode();
    check_true(code != 0 && code != 0xFFFF, "product_code");
    uint16_t id[3] = {0, 0, 0};
    check_true(sensor.chipId(id) && (id[0] | id[1] | id[2]) != 0, "chip_id");
    float o = sensor.readObject();
    check_true(o > -40.0f && o < 200.0f, "read_object");
    float a = sensor.readAmbient();
    check_true(a > -20.0f && a < 85.0f, "read_ambient");
    int16_t raw[9];
    check_true(sensor.readRaw(raw) == 6, "read_raw");
    uint8_t pos = sensor.cyclePosition();
    check_true(pos == 1 || pos == 2, "cycle_position");
    sensor.clearNewData();
    check_true(!sensor.newData(), "new_data_cleared");
    vTaskDelay(pdMS_TO_TICKS(2500));
    check_true(sensor.newData(), "new_data_set");

    check_true(sensor.setEmissivity(0.95f) && sensor.getEmissivity() > 0.949f && sensor.getEmissivity() < 0.951f, "emissivity_set");
    sensor.setEmissivity(1.0f);
    check_true(!sensor.setEmissivity(0.0f), "emissivity_range");

    sensor.setMode(Mlx90632Mode::STEP);
    check_true((sensor.readRegister(0x3001) & 0x0006) == 0x0004, "mode_step");
    check_true(sensor.measureOnce(o, a) && o > -40.0f && o < 200.0f && a > -20.0f && a < 85.0f, "measure_once");
    sensor.setMode(Mlx90632Mode::CONTINUOUS);
    uint16_t control = sensor.readRegister(0x3001);
    check_true((control & 0x0006) == 0x0006, "mode_continuous");

    float rate = sensor.getRefreshRate();
    check_true(rate >= 0.5f && rate <= 64.0f, "refresh_rate");
    check_true(!sensor.setRefreshRate(2.0f) && sensor.lastError() == Mlx90632Minimal::Error::EEPROM_GUARD, "refresh_rate_guard");
    check_true(!sensor.writeRegister(0x24D5, 0) && sensor.lastError() == Mlx90632Minimal::Error::PROTECTED, "write_register_eeprom");
    check_true(sensor.writeRegister(0x3001, control), "write_register");

    check_true(sensor.softReset(), "soft_reset");
    check_true((sensor.readRegister(0x3FFF) & 0x0100) != 0, "soft_reset_brown_out");
    a = sensor.readAmbient();
    check_true(a > -20.0f && a < 85.0f, "after_reset");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
