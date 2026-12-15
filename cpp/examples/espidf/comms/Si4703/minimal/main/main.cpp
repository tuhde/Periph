// Auto-generated ESP-IDF example for Si4703 (Minimal).
// Mirrors the Arduino Si4703_Minimal example using the
// I2CConnectionESPIDF connection.

#include <stdio.h>
#include <string.h>
#include <math.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Si4703.h"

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
    dev_cfg.device_address = 0x10;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    Si4703Minimal fm(connection, 100.0f, 8);                             // Create Si4703 driver, (connection, frequency_mhz=100.0, volume=8, crystal_oscillator=false) → Si4703Minimal
                                                                         // runs the initialization sequence (about 0.3 s) and tunes; check fm.found()

    while (true) {
        float freq;
        if (fm.seek(true, freq)) {                                       // Seek to next station, (up=true, frequency_mhz) → bool
                                                                         // false at the band limit (SF/BL); the chip stops there (SKMODE=1)
            printf("station %d kHz\n", (int)lroundf((freq) * 1000.0f));
        }
        vTaskDelay(pdMS_TO_TICKS(3000));
    }
}
