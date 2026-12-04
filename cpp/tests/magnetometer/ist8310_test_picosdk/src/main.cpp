#include <stdio.h>
#include <math.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "IST8310.h"

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 400 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);

    stdio_init_all();
    sleep_ms(2000);  // let USB CDC enumerate

    I2CConnectionPicoSDK connection(i2c0, IST8310Minimal::ADDRESS);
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

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
