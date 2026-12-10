#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "SH1107.h"
#include "sh1107_smoke.h"

#ifndef SH1107_I2C_NODE
#define SH1107_I2C_NODE DT_NODELABEL(i2c0)
#endif
#ifndef SH1107_ADDR
#define SH1107_ADDR 0x3C
#endif

static int passed = 0;
static int failed = 0;

static void report(const char* label, bool ok) {
    if (ok) { printk("PASS %s\n", label); passed++; }
    else    { printk("FAIL %s\n", label); failed++; }
}

int main(void) {
    const struct device *dev = DEVICE_DT_GET(SH1107_I2C_NODE);
    I2CConnectionZephyr conn(dev, SH1107_ADDR);
    static SH1107Full chip(conn);
    sh1107Checks(chip, report);

    printk("===DONE: %d passed, %d failed===\n", passed, failed);
    return 0;
}
