// Auto-generated ESP-IDF example for PCF8566 (Minimal).
// Mirrors the Arduino PCF8566_Minimal example using the
// I2CConnectionESPIDF connection.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "PCF8566.h"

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
    dev_cfg.device_address = 0x3E;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    PCF8566Minimal lcd(connection);                           // Create PCF8566 driver, (connection) 1:4 mux, 1/3 bias, display on, RAM cleared

    // Four-digit counter, once per second.
    for (int n = 0; n < 20; n++) {
        int v = n;
        for (int pos = 3; pos >= 0; pos--) {
            lcd.set_digit_7seg(pos, PCF8566Minimal::SEVEN_SEG[v % 10]);  // Write one digit, (position 0–11, segments) → bool
            v /= 10;
        }
        vTaskDelay(pdMS_TO_TICKS(1000));
    }

    printf("===DONE: 0 passed, 0 failed===\n");
    while (1) vTaskDelay(pdMS_TO_TICKS(1000));
}
