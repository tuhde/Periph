#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "TEA5767.h"

#define OUT printf
#define DELAY_MS(ms) vTaskDelay(pdMS_TO_TICKS(ms))

// Prints a frequency in MHz as "ddd.dd" with integer formatting only
// (printk and some embedded printf builds have no float support).
static void print_mhz(const char* label, float mhz) {
    int centi = (int)(mhz * 100.0f + 0.5f);
    OUT("%s%d.%02d MHz\n", label, centi / 100, centi % 100);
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
    dev_cfg.device_address = 0x60;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    TEA5767Minimal fm(connection, 100.0f);                     // Create TEA5767 driver, (connection, frequency_mhz=100.0 MHz)

    while (true) {
        float freq;
        if (fm.seek(true, freq)) {                             // Seek next station, (up=true, &frequency_mhz) → bool
            print_mhz("Station: ", freq);
        } else {
            fm.set_frequency(87.5f);                           // Tune to frequency, (frequency_mhz MHz) → bool
        }
        DELAY_MS(3000);
    }
}
