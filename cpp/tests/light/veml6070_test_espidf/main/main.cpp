// Auto-generated ESP-IDF test for VEML6070.
// Mirrors the Zephyr test for VEML6070; prints PASS/FAIL and exits.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "esp_idf_version.h"
#include "I2CConnectionESPIDF.h"
#include <math.h>
#include "Veml6070.h"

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

    auto addDevice = [&](uint16_t address) {
        i2c_device_config_t dev_cfg = {};
        dev_cfg.dev_addr_length = I2C_ADDR_BIT_LEN_7;
        dev_cfg.device_address = address;
        dev_cfg.scl_speed_hz = 100000;
        i2c_master_dev_handle_t dev;
        i2c_master_bus_add_device(bus, &dev_cfg, &dev);
        return dev;
    };

    I2CConnectionESPIDF connection(addDevice(0x38));
    I2CConnectionESPIDF connectionMsb(addDevice(0x39));
    I2CConnectionESPIDF ara(addDevice(0x18));
    VEML6070Full sensor(connection, connectionMsb, &ara);

    CHECK(sensor.init(), "init");                           // Clear ACK, start at 1T, () → bool
    CHECK(sensor.command() == 0x06, "init_command");
    CHECK(sensor.getIntegrationTime() == 1.0f, "integration_time_default");
    CHECK(fabsf(sensor.refreshTime(300.0f) - 0.125f) < 1e-6f, "refresh_time_300k");
    TEST_DELAY_MS(250);
    uint16_t steps = 0;
    CHECK(sensor.readUva(steps), "read_uva");               // Read UVA, (steps&) → bool
    float irradiance = -1.0f;
    CHECK(sensor.readIrradiance(irradiance, 300.0f), "read_irradiance");
    NEAR(irradiance, 0.0f, 2000.0f, "read_irradiance_range");
    CHECK(sensor.setIntegrationTime(0.5f) && sensor.getIntegrationTime() == 0.5f, "integration_time_0.5");
    CHECK(sensor.setIntegrationTime(2.0f) && sensor.getIntegrationTime() == 2.0f, "integration_time_2");
    CHECK(sensor.setIntegrationTime(4.0f) && sensor.getIntegrationTime() == 4.0f, "integration_time_4");
    CHECK(sensor.setIntegrationTime(1.0f) && sensor.getIntegrationTime() == 1.0f, "integration_time_1");
    CHECK(!sensor.setIntegrationTime(3.0f), "integration_time_invalid");
    TEST_DELAY_MS(250);
    CHECK(sensor.readUva(steps), "read_uva_after_it");
    CHECK(sensor.shutdown() && (sensor.command() & 0x01) == 0x01, "shutdown_bit");
    CHECK(sensor.wake() && sensor.command() == 0x06, "wake_bit");
    CHECK(sensor.setAck(true, 145) && sensor.command() == 0x36, "set_ack_145");
    CHECK(sensor.disableInterrupt() && sensor.command() == 0x16, "disable_interrupt");
    CHECK(sensor.enableInterrupt(102) && sensor.command() == 0x26, "enable_interrupt_102");
    int p = sensor.pollInterrupt();
    CHECK(p == 0 || p == 1, "poll_interrupt_value");
    CHECK(sensor.disableInterrupt(), "disable_interrupt_final");
    CHECK(sensor.pollInterrupt() == 0, "poll_interrupt_released");
    TEST_DELAY_MS(250);
    CHECK(sensor.readUva(steps), "read_uva_final");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
