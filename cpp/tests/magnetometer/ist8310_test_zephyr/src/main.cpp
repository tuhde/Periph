#include <math.h>
#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "IST8310.h"

#define I2C_NODE DT_NODELABEL(i2c0)

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printk("PASS %s\n", label); passed++; }
    else       { printk("FAIL %s\n", label); failed++; }
}

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    if (!device_is_ready(i2c_dev)) {
        printk("FAIL device_ready\n");
        return 1;
    }
    I2CConnectionZephyr connection(i2c_dev, IST8310Minimal::ADDRESS);
    IST8310Full sensor(connection);                          // Create IST8310 driver, (connection, rstPin = nullptr)
    check_true(sensor.init(), "init");                       // Check WAI, set 16× averaging and normal pulse duration, () → bool

    uint8_t id = 0;
    check_true(sensor.who_am_i(id) && id == 0x10, "who_am_i");
    float x = 0, y = 0, z = 0;
    check_true(sensor.read_field(x, y, z) && fabsf(x) < 1600 && fabsf(y) < 1600 && fabsf(z) < 2500, "read_field");
    float mag = sqrtf(x * x + y * y + z * z);
    check_true(mag > 5.0f && mag < 200.0f, "field_magnitude");
    int16_t rx, ry, rz;
    check_true(sensor.read_raw(rx, ry, rz), "read_raw");
    float heading = -1;
    check_true(sensor.heading(heading) && heading >= 0.0f && heading < 360.0f, "heading");
    bool flag = true;
    check_true(sensor.data_ready(flag) && !flag, "data_ready_cleared");
    check_true(sensor.data_overrun(flag) && !flag, "data_overrun");
    check_true(sensor.set_averaging(1, 1) && sensor.read_field(x, y, z), "averaging_1x");
    check_true(!sensor.set_averaging(3, 1), "averaging_invalid");
    sensor.set_offset(1.0f, 2.0f, 3.0f);
    sensor.get_offset(x, y, z);
    check_true(x == 1.0f && y == 2.0f && z == 3.0f, "offset");
    sensor.set_offset(0.0f, 0.0f, 0.0f);
    check_true(sensor.soft_reset() && sensor.who_am_i(id) && id == 0x10, "soft_reset");

    printk("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
