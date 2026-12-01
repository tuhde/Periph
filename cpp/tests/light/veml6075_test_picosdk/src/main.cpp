#include <stdio.h>
#include <math.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "Veml6075.h"

static int passed = 0, failed = 0;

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

    I2CConnectionPicoSDK connection(i2c0, Veml6075Minimal::I2C_ADDRESS);

    Veml6075Minimal sensor(connection);                 // Create VEML6075 driver, (connection)
    check_true(sensor.init(), "init");                  // Check ID, 100 ms, continuous, power on, () → bool
    Veml6075Reading reading;
    check_true(sensor.read(reading), "read");           // Read UV, (out) → bool
    check_true(reading.uvIndex == reading.uvIndex, "read_uv_index_not_nan");

    Veml6075Full full(connection);                      // Create VEML6075 Full driver, (connection)
    full.init();
    check_true((full.deviceId() & 0x0FFF) == 0x0026, "device_id");  // Read the ID register, () → uint16_t
    Veml6075Channels channels;
    check_true(full.readAll(channels), "read_all");     // Read all channels, (out) → bool
    uint16_t uvcomp1 = 0, uvcomp2 = 0;
    check_true(full.readComp(uvcomp1, uvcomp2), "read_comp");  // Read compensation, (uvcomp1, uvcomp2) → bool
    check_true(full.readUvaIrradiance() >= 0.0f && full.readUvbIrradiance() >= 0.0f, "irradiance");
    full.setIntegrationTime(200);                       // Integration time, (milliseconds) → bool
    check_true(full.getIntegrationTime() == 200, "integration_roundtrip");
    full.setIntegrationTime(100);
    check_true(full.setHighDynamic(true) && full.setHighDynamic(false), "high_dynamic");
    check_true(full.shutdown() && full.powerOn(), "power_control");
    full.setActiveForce(true);                          // Active-force mode, (on) → bool
    check_true(full.trigger(channels), "trigger");      // Trigger, (out) → bool
    full.setActiveForce(false);

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
