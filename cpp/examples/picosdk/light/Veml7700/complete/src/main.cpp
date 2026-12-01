#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "Veml7700.h"

static void show(const char* label, long value) {
    printf("%s %ld\n", label, value);
}
static void showf(const char* label, float value) {
    printf("%s %.4f\n", label, (double)value);
}
static void waitMs(unsigned ms) {
    sleep_ms(ms);
}

int main(void) {
    stdio_init_all();
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, Veml7700Minimal::I2C_ADDRESS);
    Veml7700Full sensor(connection);                    // Create VEML7700 Full driver, (connection)
    sensor.init();                                      // Check ID, gain ×1, 100 ms, power on, () → bool
                                                        // waits two integration times
    show("id", sensor.readId());                        // Read the ID register, () → int32_t
                                                        // 0xC481 for the 0x10 part
    showf("lux", sensor.readLux());                     // Read illuminance, () → float lx
                                                        // raw × resolution, linear
    show("raw", sensor.readRaw());                      // Read ALS count, () → int32_t
                                                        // 0–65535, -1 on error
    show("white", sensor.readWhite());                  // Read WHITE count, () → int32_t
                                                        // 0–65535, no lux conversion
    showf("resolution", sensor.resolution());           // Resolution, () → float lx per count
                                                        // 0.0672 at gain ×1, 100 ms

    sensor.setGain(2.0f);                               // Gain, (gain 0.125/0.25/1/2) → bool
                                                        // waits two integration times
    showf("gain", sensor.getGain());                    // Gain, () → float
                                                        // current ALS_GAIN
    sensor.setIntegrationTime(200);                     // Integration time, (ms 25/50/100/200/400/800) → bool
                                                        // waits two integration times
    show("integration_ms", sensor.getIntegrationTime());  // Integration time, () → uint16_t ms
                                                        // current ALS_IT
    sensor.setGain(1.0f);                               // Gain, (gain) → bool
                                                        // back to the default
    sensor.setIntegrationTime(100);                     // Integration time, (ms) → bool
                                                        // back to the default

    sensor.setPersistence(4);                           // Persistence, (count 1/2/4/8) → bool
                                                        // crossings needed before a flag is set
    sensor.setThresholds(100, 20000);                   // Threshold window, (low, high) → bool
                                                        // raw counts, ALS_WL / ALS_WH
    uint16_t low = 0, high = 0;
    sensor.getThresholds(low, high);                    // Threshold window, (low&, high&) → bool
                                                        // raw counts
    show("low", low);
    show("high", high);
    sensor.enableThresholdFlags(true);                  // Threshold flags, (enable) → bool
                                                        // ALS_INT_EN; no interrupt pin
    waitMs(500);
    show("flags", sensor.readInterruptFlags());         // Threshold flags, () → int32_t
                                                        // 0x8000 low, 0x4000 high
    sensor.enableThresholdFlags(false);                 // Threshold flags, (enable) → bool
                                                        // flags off again

    sensor.setPowerSaving(2);                           // Power saving, (mode 1–4, enable = true) → bool
                                                        // refresh 1100 ms at 100 ms integration
    sensor.setPowerSaving(2, false);                    // Power saving, (mode, enable) → bool
                                                        // back to continuous measurement

    sensor.shutdown();                                  // Shut down, () → bool
                                                        // ALS_SD = 1, 0.5 µA, last data kept
    sensor.wake();                                      // Wake, () → bool
                                                        // ALS_SD = 0, waits one integration time

    showf("auto_lux", sensor.autoRange());              // Auto range, () → float lx
                                                        // keeps the count within 1000–30000
    return 0;
}
