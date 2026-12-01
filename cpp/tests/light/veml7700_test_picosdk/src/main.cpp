#include <stdio.h>
#include <math.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "Veml7700.h"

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

    I2CConnectionPicoSDK connection(i2c0, Veml7700Minimal::I2C_ADDRESS);

    Veml7700Minimal sensor(connection);                 // Create VEML7700 driver, (connection)
    check_true(sensor.init(), "init");                  // Check ID, gain ×1, 100 ms, power on, () → bool
    const float lux = sensor.readLux();                 // Read illuminance, () → float lx
    check_true(lux >= 0.0f && lux <= 4405.0f, "read_lux_range");

    Veml7700Full full(connection);                      // Create VEML7700 Full driver, (connection)
    check_true(full.init(), "init_full");
    check_true((full.readId() & 0xFF) == 0x81, "read_id");  // Read the ID register, () → int32_t
    check_true(full.readRaw() >= 0, "read_raw");        // Read ALS count, () → int32_t
    check_true(full.readWhite() >= 0, "read_white");    // Read WHITE count, () → int32_t
    check_true(fabsf(full.resolution() - 0.0672f) < 1e-5f, "resolution_default");

    check_true(full.setGain(2.0f) && full.getGain() == 2.0f, "gain_roundtrip");
    check_true(full.setIntegrationTime(200) && full.getIntegrationTime() == 200, "integration_roundtrip");
    check_true(fabsf(full.resolution() - 0.0168f) < 1e-5f, "resolution_changed");
    full.setGain(1.0f);
    full.setIntegrationTime(100);

    full.setPersistence(4);
    uint16_t low = 0, high = 0;
    check_true(full.setThresholds(100, 20000) && full.getThresholds(low, high)
               && low == 100 && high == 20000, "thresholds_roundtrip");
    full.enableThresholdFlags(true);
    const int32_t flags = full.readInterruptFlags();    // Threshold flags, () → int32_t
    check_true(flags >= 0 && (flags & ~0xC000) == 0, "interrupt_flags_mask");
    full.enableThresholdFlags(false);
    full.setPersistence(1);

    check_true(full.setPowerSaving(1) && full.setPowerSaving(1, false), "power_saving");
    check_true(full.shutdown() && full.wake() && full.readRaw() >= 0, "shutdown_wake");

    const float autoLux = full.autoRange();             // Auto range, () → float lx
    const int32_t raw = full.readRaw();
    const bool atLimit = (full.getGain() == 0.125f && full.getIntegrationTime() == 25)
                         || (full.getGain() == 2.0f && full.getIntegrationTime() == 800);
    check_true(autoLux >= 0.0f, "auto_range_lux");
    check_true((raw >= 1000 && raw <= 30000) || atLimit, "auto_range_window");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
