#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include <math.h>
#include "TMP007.h"

#define P(...) printf(__VA_ARGS__)
#define DELAY(ms) sleep_ms(ms)

// Formats v with three decimals using integers only (no %f on AVR / printk).
static const char* fmt3(char* buf, size_t n, float v) {
    long x = (long)(v * 1000 + (v < 0 ? -0.5f : 0.5f));
    const char* sign = x < 0 ? "-" : "";
    if (x < 0) x = -x;
    snprintf(buf, n, "%s%ld.%03ld", sign, x / 1000, x % 1000);
    return buf;
}

int main(void) {
    stdio_init_all();
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, TMP007Minimal::I2C_ADDRESS);

    // Resolution sweep (9-12 bit, one reading per conversion time), then thermal watchdog: TOS 30 °C, THYS 28 °C, fault tolerance 2, OS in interrupt mode.
    // Warm the sensor with a finger to trigger it; then shutdown/wake and the
    // defaults (TOS 80 °C, THYS 75 °C) are restored.
    TMP007Full sensor(connection);                           // Create TMP007 Full driver, (connection)
    sensor.init();                                           // Check the device ID, () → bool

    char a[32], b[32], c[32];
    // --- Four averages (1.01 s), transient correction on ---
    sensor.setConversionRate(2);                             // Set conversion rate, (rate) → bool
    sensor.setTransientCorrection(true);                     // Set transient correction, (enable) → void
    P("conversion time %s s\n", fmt3(a, sizeof(a), sensor.conversionTime())); // Read conversion time, () → s

    // --- Object limits 20..40 C, interrupt mode, object high/low sources only ---
    sensor.setObjectLimits(20.0f, 40.0f);                    // Set object limits, (low, high) → void
    sensor.setDieLimits(-20.0f, 80.0f);                      // Set die limits, (low, high) → void
    sensor.setAlertMode(false);                              // Set alert mode, (comparator) → void
    sensor.enableInterrupt(TMP007Full::SOURCE_OBJECT_HIGH | TMP007Full::SOURCE_OBJECT_LOW); // Enable sources, (source) → bool

    // --- Monitor for 30 s ---
    for (int i = 0; i < 30; ++i) {
        while (!sensor.dataReady()) DELAY(50);               // Read conversion-ready flag, () → bool
        if (!sensor.dataValid()) {                           // Read data validity, () → bool
            P("invalid sample\n");
            continue;
        }
        float obj = sensor.objectTemperature();              // Read object temperature, () → °C
        float die = sensor.dieTemperature();                 // Read die temperature, () → °C
        float volts = sensor.sensorVoltage();                // Read thermopile voltage, () → V
        uint16_t status = sensor.readStatus();               // Read STATUS, () → uint16_t
        P("object %s C  die %s C  %s uV  status 0x%04X\n", fmt3(a, sizeof(a), obj), fmt3(b, sizeof(b), die),
          fmt3(c, sizeof(c), volts * 1e6f), status);
        uint16_t flags = sensor.pollInterrupt();             // Poll STATUS, () → uint16_t
        if ((flags | status) & TMP007Full::SOURCE_OBJECT_HIGH) P("ALERT: object above limit, %s C\n", fmt3(a, sizeof(a), obj));
        if ((flags | status) & TMP007Full::SOURCE_OBJECT_LOW) P("ALERT: object below limit, %s C\n", fmt3(a, sizeof(a), obj));
    }

    // --- Comparator mode: 35 C high, 30 C low (hysteresis) ---
    sensor.setObjectLimits(30.0f, 35.0f);
    sensor.setAlertMode(true);                               // Set alert mode, (comparator) → void
    sensor.disableInterrupt(TMP007Full::SOURCE_OBJECT_HIGH | TMP007Full::SOURCE_OBJECT_LOW); // Disable sources, (source) → bool
    P("comparator mode\n");

    // --- Power down, then resume and reset ---
    sensor.powerDown();                                      // Power down, () → void
    DELAY(1000);
    sensor.powerUp();                                        // Power up, () → void
    sensor.reset();                                          // Reset, () → bool
    return 0;
}
