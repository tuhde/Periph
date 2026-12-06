#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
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

static void onAlert(uint16_t status) {
    P("ALERT status 0x%04X\n", (unsigned)status);
}

int main(void) {
    stdio_init_all();
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, TMP007Minimal::I2C_ADDRESS);

    TMP007Full sensor(connection);                           // Create TMP007 Full driver, (connection)
    sensor.init();                                           // Check the device ID, () → bool
    // Reads DEVICE_ID, which must be 0x0078; the power-on configuration is kept.

    char a[32], b[32];
    P("device id 0x%04X\n", sensor.deviceId());              // Read device ID, () → uint16_t
    float obj = sensor.objectTemperature();                  // Read object temperature, () → °C
    // Waits for the first conversion; TOBJ >> 2 x 0.03125 °C, NAN if flagged invalid.
    float die = sensor.dieTemperature();                     // Read die temperature, () → °C
    P("object %s C, die %s C\n", fmt3(a, sizeof(a), obj), fmt3(b, sizeof(b), die));
    P("raw %d %d\n", (int)sensor.objectTemperatureRaw(),     // Read raw object count, () → int16_t
      (int)sensor.dieTemperatureRaw());                      // Read raw die count, () → int16_t
    // Signed 14-bit counts, 0.03125 °C per LSB.
    P("voltage %s uV\n", fmt3(a, sizeof(a), sensor.sensorVoltage() * 1e6f)); // Read thermopile voltage, () → V
    // 156.25 nV per LSB.
    P("valid %d\n", sensor.dataValid() ? 1 : 0);             // Read data validity, () → bool
    // TOBJ bit 0 (nDV) = 0.
    P("ready %d\n", sensor.dataReady() ? 1 : 0);             // Read conversion-ready flag, () → bool
    // CRTF, cleared by the read.
    P("status 0x%04X\n", sensor.readStatus());               // Read STATUS, () → uint16_t
    // Clears latched interrupt-mode flags.

    sensor.setConversionRate(1);                             // Set conversion rate, (rate) → bool
    // 0..7; 1 = 2 averages, 0.51 s; restarts the conversion.
    P("conversion time %s s\n", fmt3(a, sizeof(a), sensor.conversionTime())); // Read conversion time, () → s
    sensor.setTransientCorrection(true);                     // Set transient correction, (enable) → void
    // TC bit, enables the output filter.

    sensor.setObjectLimits(20.0f, 40.0f);                    // Set object limits, (low, high) → void
    // 0.5 °C resolution, -256..+255.5 °C.
    sensor.setDieLimits(0.0f, 60.0f);                        // Set die limits, (low, high) → void
    float lo, hi;
    sensor.getObjectLimits(lo, hi);                          // Read object limits, () → low, high in °C
    P("object limits %s .. %s C\n", fmt3(a, sizeof(a), lo), fmt3(b, sizeof(b), hi));
    sensor.getDieLimits(lo, hi);                             // Read die limits, () → low, high in °C
    P("die limits %s .. %s C\n", fmt3(a, sizeof(a), lo), fmt3(b, sizeof(b), hi));
    sensor.setAlertMode(false);                              // Set alert mode, (comparator) → void
    // false = interrupt mode (flags latch until STATUS is read).

    TMP007Full::Coefficients co;
    sensor.getCoefficients(co);                              // Read coefficients, () → Coefficients
    // S0, A1, A2, B0, B1, B2, C2, TC0, TC1 as floats.
    P("A1 x1e6 = %d\n", (int)(co.a1 * 1e6f));
    sensor.setCoefficients(co);                              // Write all coefficients, (Coefficients) → void
    sensor.setCoefficient(TMP007Full::COEFF_S0, co.s0);      // Write one coefficient, (which, value) → bool
    // Volatile registers only; the nonvolatile store is not supported.

    sensor.enableInterrupt(TMP007Full::SOURCE_CONVERSION_READY); // Enable source, (source) → bool
    // Sets the source bit in STATUS_MASK and ALRTEN.
    sensor.onInterrupt(onAlert);                             // Subscribe to ALERT, (callback, intPin=nullptr) → void
    // Needs an InputPin on the ALERT output (connection.intPin() or the intPin argument); falling edge.
    DELAY(3000);
    P("poll 0x%04X\n", sensor.pollInterrupt());              // Poll STATUS, () → uint16_t
    sensor.offInterrupt();                                   // Unsubscribe, () → void
    sensor.disableInterrupt(TMP007Full::SOURCE_CONVERSION_READY); // Disable source, (source) → bool

    sensor.powerDown();                                      // Power down, () → void
    // MOD = 0, the registers keep their values.
    sensor.powerUp();                                        // Power up, () → void
    // MOD = 1, first result after one conversion time.
    sensor.reset();                                          // Reset, () → bool
    // RST bit, restores the power-on registers and re-checks DEVICE_ID.
    return 0;
}
