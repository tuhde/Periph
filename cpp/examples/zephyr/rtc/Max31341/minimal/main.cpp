#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "Max31341.h"

#define I2C_NODE DT_NODELABEL(i2c0)

static void show(const char* label, unsigned long value) {
    printk("%s %lu\n", label, value);
}
static void showDt(const char* label, const Max31341Minimal::DateTime& dt) {
    printk("%s %04u-%02u-%02u %02u:%02u:%02u weekday %u\n", label, dt.year, dt.month, dt.day,
           dt.hour, dt.minute, dt.second, dt.weekday);
}
static void waitMs(unsigned ms) {
    k_sleep(K_MSEC(ms));
}

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, Max31341Minimal::I2C_ADDRESS);
    Max31341Minimal rtc(connection);                       // Create MAX31341 driver, (connection)
    if (!rtc.valid()) show("MAX31341 not found, revision check failed", 0);  // Check REVID, () → bool
    while (true) {
        Max31341Minimal::DateTime dt;
        rtc.getDatetime(dt);                               // Read date/time, (DateTime&) → void
        showDt("time", dt);
        waitMs(1000);
    }
    return 0;
}
