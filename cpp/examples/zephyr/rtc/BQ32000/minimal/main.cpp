#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include <zephyr/sys/printk.h>
#include <stdio.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include "I2CConnectionZephyr.h"
#include "BQ32000.h"

#define I2C_NODE DT_NODELABEL(i2c0)

static void out(const char* fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    vprintk(fmt, ap);
    va_end(ap);
}
static void pause_ms(unsigned ms) { k_sleep(K_MSEC(ms)); }

static void print_dt(const BQ32000Minimal::DateTime& dt) {
    out("%04u-%02u-%02u %02u:%02u:%02u\n", (unsigned)dt.year, (unsigned)dt.month, (unsigned)dt.day,
        (unsigned)dt.hour, (unsigned)dt.minute, (unsigned)dt.second);
}

int main(void) {
    const struct device* i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, BQ32000Minimal::I2C_ADDRESS); // Create I²C connection, (dev, addr=0x68)
    BQ32000Minimal rtc(connection);                                     // Create BQ32000 driver, (connection)

    while (true) {
        BQ32000Minimal::DateTime dt;
        rtc.getDatetime(dt);                                            // Read calendar clock, () → DateTime
        print_dt(dt);
        pause_ms(1000);
    }
    return 0;
}
