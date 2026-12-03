// Auto-generated ESP-IDF test for MLX90614.
// Mirrors the Zephyr test for MLX90614; prints PASS/FAIL and exits.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "MLX90614.h"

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
    dev_cfg.device_address = MLX90614Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);

    // SMBus part: bus at 100 kHz or less. Sleep is not exercised (no wake pin).
    MLX90614Minimal minimal(connection);
    minimal.init();
    MLX90614Full sensor(connection);                         // Create MLX90614 driver, (connection)
    sensor.init();                                           // No bus access, () → void
    vTaskDelay(pdMS_TO_TICKS(300));
    float obj = minimal.readObjectTemperature();
    check_true(obj >= -70.0f && obj <= 380.0f, "object_plausible");
    float amb = sensor.readAmbientTemperature();
    check_true(amb >= -40.0f && amb <= 125.0f, "ambient_plausible");
    float d = sensor.readRam(0x06) * 0.02f - 273.15f - amb;
    check_true(d < 1.0f && d > -1.0f, "ram_matches_ambient");
    sensor.readRawIr(1);
    check_true(sensor.lastError() == MLX90614Minimal::Error::OK, "raw_ir_read");
    uint16_t flags = sensor.readFlags();
    check_true((flags & MLX90614Full::FLAG_INIT) != 0, "flags_init");
    check_true((flags & MLX90614Full::FLAG_EEBUSY) == 0, "flags_not_busy");
    check_true(sensor.getAddress() == MLX90614Minimal::I2C_ADDRESS, "address_matches");
    check_true(sensor.readId() != 0, "id_nonzero");
    uint16_t config = sensor.getConfig();
    check_true(config == sensor.readEeprom(0x05), "config_matches_eeprom");
    check_true(((config >> 8) & 7) >= 4, "fir_code_valid");
    if (config & 0x40) {
        float t2 = sensor.readObject2Temperature();
        check_true(t2 >= -70.0f && t2 <= 380.0f, "object2_plausible");
    } else {
        sensor.readObject2Temperature();
        check_true(sensor.lastError() == MLX90614Minimal::Error::SINGLE_ZONE, "object2_single_zone");
    }
    float lo = 0, hi = 0;
    check_true(sensor.getRange(lo, hi) && lo <= hi, "range_ordered");

    float eps = sensor.getEmissivity();
    check_true(eps >= 0.1f && eps <= 1.0f, "emissivity_range");
    uint16_t word = sensor.readEeprom(0x04);
    check_true(sensor.writeEeprom(0x04, word) && sensor.readEeprom(0x04) == word, "emissivity_roundtrip");

    check_true(!sensor.writeEeprom(0x0F, 0) && sensor.lastError() == MLX90614Minimal::Error::PROTECTED, "write_eeprom_protected");
    check_true(!sensor.writeEeprom(0x1C, 0) && sensor.lastError() == MLX90614Minimal::Error::PROTECTED, "write_eeprom_id");
    sensor.readRawIr(3);
    check_true(sensor.lastError() == MLX90614Minimal::Error::INVALID_ARGUMENT, "raw_ir_channel");
    check_true(!sensor.wake() && sensor.lastError() == MLX90614Minimal::Error::NO_WAKE_PIN, "wake_without_pin");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
