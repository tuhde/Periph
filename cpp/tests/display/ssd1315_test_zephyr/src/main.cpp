#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "SSD1315.h"
#include "ssd1315_smoke.h"

#ifndef SSD1315_I2C_NODE
#define SSD1315_I2C_NODE DT_NODELABEL(i2c0)
#endif
#ifndef SSD1315_ADDR
#define SSD1315_ADDR 0x3C
#endif

static int passed = 0;
static int failed = 0;

static void report(const char* label, bool ok) {
    if (ok) { printk("PASS %s\n", label); passed++; }
    else    { printk("FAIL %s\n", label); failed++; }
}

int main(void) {
    const struct device *dev = DEVICE_DT_GET(SSD1315_I2C_NODE);
    I2CConnectionZephyr conn(dev, SSD1315_ADDR);
    static SSD1315Full chip(conn);
    ssd1315Checks(chip, report);

    printk("===DONE: %d passed, %d failed===\n", passed, failed);
    return 0;
}
