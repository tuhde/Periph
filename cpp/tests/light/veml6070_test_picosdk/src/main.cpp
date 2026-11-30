#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include <math.h>
#include "Veml6070.h"

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}
#define CHECK(c, l) check_true((c), (l))
#define NEAR(v, lo, hi, l) check_true(((v) >= (lo) && (v) <= (hi)), (l))
#define TEST_DELAY_MS(ms) sleep_ms(ms)



int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, 0x38);
    I2CConnectionPicoSDK connectionMsb(i2c0, 0x39);
    I2CConnectionPicoSDK ara(i2c0, 0x18);
    VEML6070Full sensor(connection, connectionMsb, &ara);

    CHECK(sensor.init(), "init");                           // Clear ACK, start at 1T, () → bool
    CHECK(sensor.command() == 0x06, "init_command");
    CHECK(sensor.getIntegrationTime() == 1.0f, "integration_time_default");
    CHECK(fabsf(sensor.refreshTime(300.0f) - 0.125f) < 1e-6f, "refresh_time_300k");
    TEST_DELAY_MS(250);
    uint16_t steps = 0;
    CHECK(sensor.readUva(steps), "read_uva");               // Read UVA, (steps&) → bool
    float irradiance = -1.0f;
    CHECK(sensor.readIrradiance(irradiance, 300.0f), "read_irradiance");
    NEAR(irradiance, 0.0f, 2000.0f, "read_irradiance_range");
    CHECK(sensor.setIntegrationTime(0.5f) && sensor.getIntegrationTime() == 0.5f, "integration_time_0.5");
    CHECK(sensor.setIntegrationTime(2.0f) && sensor.getIntegrationTime() == 2.0f, "integration_time_2");
    CHECK(sensor.setIntegrationTime(4.0f) && sensor.getIntegrationTime() == 4.0f, "integration_time_4");
    CHECK(sensor.setIntegrationTime(1.0f) && sensor.getIntegrationTime() == 1.0f, "integration_time_1");
    CHECK(!sensor.setIntegrationTime(3.0f), "integration_time_invalid");
    TEST_DELAY_MS(250);
    CHECK(sensor.readUva(steps), "read_uva_after_it");
    CHECK(sensor.shutdown() && (sensor.command() & 0x01) == 0x01, "shutdown_bit");
    CHECK(sensor.wake() && sensor.command() == 0x06, "wake_bit");
    CHECK(sensor.setAck(true, 145) && sensor.command() == 0x36, "set_ack_145");
    CHECK(sensor.disableInterrupt() && sensor.command() == 0x16, "disable_interrupt");
    CHECK(sensor.enableInterrupt(102) && sensor.command() == 0x26, "enable_interrupt_102");
    int p = sensor.pollInterrupt();
    CHECK(p == 0 || p == 1, "poll_interrupt_value");
    CHECK(sensor.disableInterrupt(), "disable_interrupt_final");
    CHECK(sensor.pollInterrupt() == 0, "poll_interrupt_released");
    TEST_DELAY_MS(250);
    CHECK(sensor.readUva(steps), "read_uva_final");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
