#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Ds1371.h"

static void show(const char* label, unsigned long value) {
    printf("%s %lu\n", label, value);
}
static void showDt(const char* label, const Ds1371Minimal::DateTime& dt) {
    printf("%s %04u-%02u-%02uT%02u:%02u:%02uZ weekday %u\n", label, dt.year, dt.month, dt.day,
           dt.hour, dt.minute, dt.second, dt.weekday);
}
static void waitMs(unsigned ms) {
    vTaskDelay(pdMS_TO_TICKS(ms));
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
    dev_cfg.device_address = Ds1371Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    Ds1371Minimal rtc(connection);                       // Create DS1371 driver, (connection)

    while (true) {
        uint32_t seconds = rtc.getSeconds();                 // Read 32-bit counter, () → uint32_t s since 1970-01-01 UTC
        Ds1371Minimal::DateTime dt;
        rtc.getDatetime(dt);                                 // Read UTC date/time, (DateTime&) → void
        show("seconds", seconds);
        showDt("utc", dt);
        waitMs(1000);
    }
}
