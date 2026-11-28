#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "Scd30.h"

#define P(...) printf(__VA_ARGS__)
#define DELAY(ms) sleep_ms(ms)

// Formats v with `dec` decimals (0–2) using integers only (no %f on AVR / printk).
static const char* fix(char* buf, size_t n, float v, int dec) {
    long scale = dec == 2 ? 100 : dec == 1 ? 10 : 1;
    long x = (long)(v * scale + (v < 0 ? -0.5f : 0.5f));
    const char* sign = x < 0 ? "-" : "";
    if (x < 0) x = -x;
    if (dec == 0) snprintf(buf, n, "%s%ld", sign, x);
    else snprintf(buf, n, dec == 2 ? "%s%ld.%02ld" : "%s%ld.%01ld", sign, x / scale, x % scale);
    return buf;
}

static void print_measurement(const SCD30Measurement& m) {
    char c[24], t[24], h[24];
    P("CO2 %s ppm  %s C  %s %%RH\n", fix(c, 24, m.co2_ppm, 0), fix(t, 24, m.temperature_c, 2),
      fix(h, 24, m.humidity_rh, 1));
}

int main(void) {
    stdio_init_all();
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, 0x61);
    SCD30Full sensor(connection);                                  // Create SCD30 driver, (connection) → void
    // No bus access yet; the bus must support clock stretching (≤ 100 kHz).
    sensor.init();                                                 // Read firmware/interval, start measuring, () → bool
    // Starts the continuous measurement without pressure compensation; stored settings are kept.
    uint8_t major = 0, minor = 0;
    sensor.firmware_version(major, minor);                         // Firmware version, (major&, minor&) → bool
    // Command 0xD100.
    P("firmware %u.%u\n", major, minor);

    SCD30Measurement m;
    char x[24];
    if (sensor.read(m)) print_measurement(m);                      // Next sample, (measurement&) → bool
    // Polls the data-ready status, then reads 18 bytes with six CRCs.
    P("CO2 %s ppm\n", fix(x, 24, sensor.read_co2(), 0));           // CO₂ of a fresh sample, () → float ppm
    // Each single-value call waits for its own sample (one interval); NAN on failure.
    P("%s C\n", fix(x, 24, sensor.read_temperature(), 2));         // Temperature of a fresh sample, () → float °C
    // The temperature offset has already been subtracted.
    P("%s %%RH\n", fix(x, 24, sensor.read_humidity(), 1));         // Humidity of a fresh sample, () → float %RH
    // Compensated for the temperature offset.
    bool ready = false;
    sensor.data_ready(ready);                                      // New sample available, (ready&) → bool
    // Command 0x0202; usually false right after a read.
    P("data ready %d\n", ready);
    if (sensor.read_measurement(m)) print_measurement(m);          // Current sample without waiting, (measurement&) → bool
    // Call after data_ready(); otherwise the values may be stale.

    sensor.stop();                                                 // Stop measuring, () → bool
    // Command 0x0104.
    sensor.start(101325);                                          // Start measuring, (pressurePa=0 or 70000–140000) → bool
    // Pressure compensation with 1013 mbar; overrides the altitude until the next start.
    sensor.start();                                                // Start measuring, (pressurePa=0) → bool
    // 0 switches the pressure compensation off again.

    sensor.set_interval(5);                                        // Measurement interval, (seconds 2–1800) → bool
    // Stored in non-volatile memory; read() waits up to the interval plus 1 s.
    P("interval %ld s\n", (long)sensor.get_interval());           // Measurement interval, () → int32_t s
    // 5.
    sensor.set_interval(2);                                        // Measurement interval, (seconds 2–1800) → bool
    // Back to the default.
    sensor.set_auto_calibration(false);                            // Automatic self-calibration, (enabled) → bool
    // ASC needs fresh air (≈ 400 ppm) regularly; off is the module default.
    bool asc = false;
    sensor.get_auto_calibration(asc);                              // Automatic self-calibration, (enabled&) → bool
    // false.
    P("ASC %d\n", asc);
    P("FRC %ld ppm\n", (long)sensor.get_forced_calibration());    // FRC reference, () → int32_t ppm
    // 400 unless a forced recalibration was applied.
    // sensor.set_forced_calibration(420);                         // Forced recalibration, (ppm 400–2000) → bool
    // Only at a known reference concentration after ≥ 2 minutes of stable measurement.
    sensor.set_temperature_offset(1.5f);                           // Temperature offset, (kelvin 0–655.35) → bool
    // Compensates self-heating; sent in 0.01 K units.
    P("offset %s K\n", fix(x, 24, sensor.get_temperature_offset(), 2));  // Temperature offset, () → float K
    // 1.50.
    sensor.set_altitude(250);                                      // Altitude compensation, (metres) → bool
    // Used while no pressure is given to start().
    P("altitude %ld m\n", (long)sensor.get_altitude());           // Altitude compensation, () → int32_t m
    // 250.

    P("raw 0x%04lX\n", (long)sensor.read_word(0x4600));            // Raw read, (command) → int32_t
    // Writes the command, waits 3 ms, reads one word and checks its CRC.
    sensor.write_word(0x4600, 2);                                  // Raw write, (command, value) → bool
    // Appends the argument and its CRC.
    sensor.soft_reset();                                           // Soft reset, () → bool
    // Waits 2 s and restarts the measurement; stored settings survive.
    if (sensor.read(m)) print_measurement(m);                      // Next sample, (measurement&) → bool
    // First sample after the reset.
    P("done (error %d)\n", sensor.last_error());                  // Reason of the last failure, () → int
    // 0 when the last call succeeded.
    return 0;
}
