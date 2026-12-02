#ifndef TEST_I2C_BUS
#define TEST_I2C_BUS 1
#endif

#include <stdio.h>
#include <math.h>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "AK8975.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

int main() {
    I2CConnectionLinux connection(TEST_I2C_BUS, AK8975Minimal::ADDRESS);

    AK8975Full sensor(connection);                           // Create AK8975 driver, (connection)
    check_true(sensor.init(), "init");                       // Check WIA, read the fuse-ROM sensitivity, () → bool

    uint8_t id = 0;
    check_true(sensor.who_am_i(id) && id == 0x48, "who_am_i");
    uint8_t asax, asay, asaz;
    sensor.read_sensitivity(asax, asay, asaz);
    check_true(asax > 0 && asay > 0 && asaz > 0, "sensitivity");
    float x = 0, y = 0, z = 0;
    check_true(sensor.read_field(x, y, z) && fabsf(x) < 1300 && fabsf(y) < 1300 && fabsf(z) < 1300, "read_field");
    float mag = sqrtf(x * x + y * y + z * z);
    check_true(mag > 5.0f && mag < 200.0f, "field_magnitude");
    int16_t rx, ry, rz;
    check_true(sensor.read_raw(rx, ry, rz) && rx >= -4096 && rx <= 4095, "read_raw");
    float heading = -1;
    check_true(sensor.heading(heading) && heading >= 0.0f && heading < 360.0f, "heading");
    bool passed = false;
    check_true(sensor.self_test(passed, x, y, z) && passed, "self_test");
    sensor.set_offset(1.0f, 2.0f, 3.0f);
    sensor.get_offset(x, y, z);
    check_true(x == 1.0f && y == 2.0f && z == 3.0f, "offset");
    sensor.set_offset(0.0f, 0.0f, 0.0f);
    bool drdy, hofl, derr;
    sensor.read_status(drdy, hofl, derr);
    check_true(sensor.read_status(drdy, hofl, derr) && !drdy, "status_cleared");
    check_true(sensor.power_down(), "power_down");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
