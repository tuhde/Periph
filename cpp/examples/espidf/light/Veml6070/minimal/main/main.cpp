#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Veml6070.h"

#define I2C_SDA  21
#define I2C_SCL  22

extern "C" void app_main(void) {
    i2c_master_bus_config_t bus_cfg = {};
    bus_cfg.i2c_port = I2C_NUM_0;
    bus_cfg.sda_io_num = static_cast<gpio_num_t>(I2C_SDA);
    bus_cfg.scl_io_num = static_cast<gpio_num_t>(I2C_SCL);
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
    VEML6070Minimal sensor(connection, connectionMsb);              // Create VEML6070 driver, (connection, connectionMsb) → void
    sensor.init();                                                  // Start at 1T, ACK off, () → bool
    while (true) {
        vTaskDelay(pdMS_TO_TICKS(200));                             // at least one refresh time (125 ms at RSET 300 kΩ)
        uint16_t steps = 0;
        bool ok = sensor.readUva(steps);                            // Read UVA, (steps&) → bool
        printf("UVA %u steps (ok=%d)\n", (unsigned)steps, (int)ok);
    }
}
