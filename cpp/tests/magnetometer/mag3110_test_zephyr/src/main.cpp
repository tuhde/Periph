#include <math.h>
#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "MAG3110.h"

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
    I2CConnectionZephyr connection(i2c_dev, MAG3110Minimal::ADDRESS);
    MAG3110Full sensor(connection);                          // Create MAG3110 driver, (connection)
    check_true(sensor.init(), "init");                       // Check WHO_AM_I, start 80 Hz / OSR 16 with automatic sensor resets, () → bool

    uint8_t id = 0;
    check_true(sensor.who_am_i(id) && id == 0xC4, "who_am_i");
    float x = 0, y = 0, z = 0;
    check_true(sensor.read_field(x, y, z) && fabsf(x) <= 1000 && fabsf(y) <= 1000 && fabsf(z) <= 1000, "read_field");
    float mag = sqrtf(x * x + y * y + z * z);
    check_true(mag > 5.0f && mag < 200.0f, "field_magnitude");
    int16_t rx, ry, rz;
    check_true(sensor.read_raw(rx, ry, rz), "read_raw");
    float heading = -1;
    check_true(sensor.heading(heading) && heading >= 0.0f && heading < 360.0f, "heading");
    float temp = -100;
    check_true(sensor.read_temperature(temp) && temp >= -40.0f && temp <= 125.0f, "temperature");
    float odr = 0;
    uint8_t osr = 0;
    check_true(sensor.set_rate(10.0f, 32) && sensor.get_rate(odr, osr) && fabsf(odr - 10.0f) < 0.01f && osr == 32, "rate");
    check_true(sensor.read_field(x, y, z), "rate_read");
    check_true(!sensor.set_rate(10.0f, 48), "rate_invalid");
    sensor.set_rate(80.0f, 16);
    int16_t ox = 0, oy = 0, oz = 0;
    check_true(sensor.set_offsets(100, -200, 300) && sensor.get_offsets(ox, oy, oz) && ox == 100 && oy == -200 && oz == 300, "offsets");
    sensor.set_offsets(0, 0, 0);
    check_true(sensor.set_raw_mode(true) && sensor.read_field(x, y, z), "raw_mode");
    sensor.set_raw_mode(false);
    check_true(sensor.set_fast_read(true) && sensor.read_raw(rx, ry, rz) && rx % 256 == 0 && ry % 256 == 0 && rz % 256 == 0, "fast_read");
    sensor.set_fast_read(false);
    uint8_t status = 0xFF;
    check_true(sensor.trigger(x, y, z) && sensor.read_status(status) && (status & 0x08) == 0, "trigger");
    check_true(sensor.active(), "active");
    check_true(sensor.sensor_reset(), "sensor_reset");
    sensor.poll_interrupt();
    check_true(sensor.last_error() == 0, "poll_interrupt");

    printk("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
