#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "MCP7940N.h"

#define I2C_NODE DT_NODELABEL(i2c0)

static void show(const char* label, unsigned long value) {
    printk("%s %lu\n", label, value);
}
static void showDt(const char* label, const MCP7940NMinimal::DateTime& dt) {
    printk("%s %04u-%02u-%02u %02u:%02u:%02u weekday %u\n", label, dt.year, dt.month, dt.day,
           dt.hour, dt.minute, dt.second, dt.weekday);
}
static void waitMs(unsigned ms) {
    k_sleep(K_MSEC(ms));
}

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, MCP7940NMinimal::I2C_ADDRESS);
    MCP7940NMinimal rtc(connection);                       // Create MCP7940N driver, (connection)
    if (!rtc.valid()) show("MCP7940N not found", 0);     // Reads acknowledged, () → bool
    MCP7940NMinimal::DateTime dt = {2027, 1, 1, 5, 12, 0, 0};
    rtc.setDatetime(dt);                                 // Write date/time and start the oscillator, (DateTime) → bool
    while (true) {
        rtc.getDatetime(dt);                             // Read date/time, (DateTime&) → void
        showDt("time", dt);
        waitMs(1000);
    }
    return 0;
}
