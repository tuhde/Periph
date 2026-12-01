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
static void showText(const char* label, const char* value) {
    printf("%s %s\n", label, value);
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
    show("id", sensor.readId());                        // Read the ID register, () → int32_t

    // --- Daylight logger ---
    // autoRange() picks the gain and integration time that keep the count in
    // 1000–30000, so the same code works from a dark room to direct sunlight.
    for (int i = 0; i < 30; i++) {
        showf("lux", sensor.autoRange());               // Auto range, () → float lx
        show("white", sensor.readWhite());              // Read WHITE count, () → int32_t
        showf("gain", sensor.getGain());                // Gain, () → float
        show("integration_ms", sensor.getIntegrationTime());  // Integration time, () → uint16_t ms
        waitMs(1000);
    }

    // --- Threshold window ---
    // The VEML7700 has no interrupt pin: crossing the window sets flags in
    // ALS_INT, which the driver polls. Persistence 4 ignores brief flickers.
    int32_t raw = sensor.readRaw();                     // Read ALS count, () → int32_t
    if (raw < 0) raw = 0;
    const uint16_t low = (uint16_t)(raw / 2);
    const uint16_t high = (uint16_t)(raw * 2 > 65535 ? 65535 : raw * 2);
    sensor.setThresholds(low, high);                    // Threshold window, (low, high) → bool
    sensor.setPersistence(4);                           // Persistence, (count) → bool
    sensor.enableThresholdFlags(true);                  // Threshold flags, (enable) → bool
    show("window_low", low);
    show("window_high", high);
    showText("action", "cover and uncover the sensor");
    for (int i = 0; i < 20; i++) {
        const int32_t flags = sensor.readInterruptFlags();  // Threshold flags, () → int32_t
        show("count", sensor.readRaw());
        showText("state", (flags & Veml7700Full::FLAG_LOW) ? "below"
                          : (flags & Veml7700Full::FLAG_HIGH) ? "above" : "inside");
        waitMs(500);
    }
    sensor.enableThresholdFlags(false);

    // --- Power saving ---
    // Mode 4 refreshes the result only every few seconds and draws a few µA.
    sensor.setPowerSaving(4);                           // Power saving, (mode, enable = true) → bool
    for (int i = 0; i < 10; i++) {
        showf("lux_psm4", sensor.readLux());            // Read illuminance, () → float lx
        waitMs(1000);
    }
    sensor.setPowerSaving(4, false);

    // --- Shutdown ---
    // In shutdown the sensor draws 0.5 µA and keeps the last value readable.
    sensor.shutdown();                                  // Shut down, () → bool
    showf("last_lux", sensor.readLux());
    return 0;
}
