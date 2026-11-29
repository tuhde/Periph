#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "Ds1371.h"

#define I2C_NODE DT_NODELABEL(i2c0)

static void show(const char* label, unsigned long value) {
    printk("%s %lu\n", label, value);
}
static void showDt(const char* label, const Ds1371Minimal::DateTime& dt) {
    printk("%s %04u-%02u-%02uT%02u:%02u:%02uZ weekday %u\n", label, dt.year, dt.month, dt.day,
           dt.hour, dt.minute, dt.second, dt.weekday);
}
static void waitMs(unsigned ms) {
    k_sleep(K_MSEC(ms));
}

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, Ds1371Minimal::I2C_ADDRESS);
    Ds1371Minimal rtc(connection);                       // Create DS1371 driver, (connection)

    while (true) {
        uint32_t seconds = rtc.getSeconds();                 // Read 32-bit counter, () → uint32_t s since 1970-01-01 UTC
        Ds1371Minimal::DateTime dt;
        rtc.getDatetime(dt);                                 // Read UTC date/time, (DateTime&) → void
        show("seconds", seconds);
        showDt("utc", dt);
        waitMs(1000);
    }
    return 0;
}
