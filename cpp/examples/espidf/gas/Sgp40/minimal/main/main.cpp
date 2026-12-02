#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Sgp40.h"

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

    SGP40Minimal sensor(connection);                         // Create SGP40 driver, (connection)
    sensor.init();                                           // Read serial number, () → bool

    for (int i = 0; i < 60; ++i) {
        SGP40Measurement m;
        if (sensor.read(m)) {                                // Measure VOC signal, (measurement&) → bool {voc_raw ticks, voc_index}
            printf("raw %u  VOC index %ld\n", (unsigned)m.voc_raw, (long)m.voc_index);
        } else {
            printf("read failed (error %d)\n", sensor.last_error());   // Reason of the last failure, () → int
        }
        vTaskDelay(pdMS_TO_TICKS(1000));
    }
}
