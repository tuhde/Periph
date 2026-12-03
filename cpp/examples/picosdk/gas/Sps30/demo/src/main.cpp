#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "Sps30.h"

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

int main(void) {
    stdio_init_all();
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, SPS30Minimal::ADDRESS);

    SPS30Full sensor(connection);                            // Create SPS30 driver, (connection)
    char text[33];
    char a[16], b[16], c[16], d[16], e[16];

    // --- Identity and configuration ---
    // The article code doubles as the presence check; the cleaning interval is
    // stored in the module (default 7 days).
    if (!sensor.init()) {                                    // Read article code, start measurement, () → bool
        P("SPS30 not found (error %d)\n", sensor.last_error()); // Reason of the last failure, () → int
    }
    sensor.article_code(text, sizeof(text));                 // Article code, (buf, len) → bool
    P("article code  %s\n", text);
    sensor.serial_number(text, sizeof(text));                // Serial number, (buf, len) → bool
    P("serial number %s\n", text);
    uint32_t interval = 0;
    sensor.get_cleaning_interval(interval);                  // Auto-cleaning interval, (seconds&) → bool s
    P("cleaning every %lu s\n", (unsigned long)interval);

    // --- Dust monitor: 30 s of samples ---
    // init() started the measurement; the fan needs < 8 s before the values are
    // valid. One sample per second, printed every 2 s with a PM2.5 band.
    sensor.start();                                          // Start measurement, () → bool
    for (int i = 0; i < 15; ++i) {
        SPS30Measurement v;
        if (!sensor.read_all(v)) continue;                   // All ten values, (measurement&) → bool µg/m³, 1/cm³, µm
        const char* band = v.pm2_5 < 12.0f ? "good" : v.pm2_5 < 35.0f ? "moderate"
                         : v.pm2_5 < 55.0f ? "unhealthy for sensitive groups" : "unhealthy";
        P("PM1.0 %s  PM2.5 %s  PM4.0 %s  PM10 %s ug/m3  size %s um  -> %s\n", fix(a, 16, v.pm1_0, 1),
          fix(b, 16, v.pm2_5, 1), fix(c, 16, v.pm4_0, 1), fix(d, 16, v.pm10, 1), fix(e, 16, v.typical_size_um, 2), band);
        SPS30Mass m;
        if (sensor.read(m)) {                                // Mass concentrations, (mass&) → bool µg/m³
            P("mass only: PM2.5 %s ug/m3\n", fix(a, 16, m.pm2_5, 1));
        }
    }

    // --- Particle counts ---
    // The number-concentration bins are cumulative: nc2_5 counts every particle
    // from 0.3 µm to 2.5 µm, so the values never decrease from left to right.
    SPS30NumberConcentration n;
    if (sensor.read_number_concentration(n)) {               // Number concentrations, (bins&) → bool 1/cm³
        P("per cm3: <0.5 %s  <1.0 %s  <2.5 %s  <4.0 %s  <10 %s\n", fix(a, 16, n.nc0_5, 1), fix(b, 16, n.nc1_0, 1),
          fix(c, 16, n.nc2_5, 1), fix(d, 16, n.nc4_0, 1), fix(e, 16, n.nc10, 1));
    }

    // --- Manual fan cleaning ---
    // The fan runs at full speed for 10 s and the values are not updated; the
    // call blocks for that time, so no output is printed meanwhile.
    P("fan cleaning (10 s) ...\n");
    sensor.start_fan_cleaning();                             // Manual fan cleaning, () → bool
    bool ready = false;
    for (int i = 0; i < 20 && sensor.data_ready(ready) && !ready; ++i) {   // Data-ready flag, (ready&) → bool
        DELAY(200);
    }
    SPS30Mass after;
    if (sensor.read(after)) {                                // Mass concentrations, (mass&) → bool µg/m³
        P("after cleaning: PM2.5 %s ug/m3\n", fix(a, 16, after.pm2_5, 1));
    }

    // --- Auto-cleaning interval ---
    // PERMANENT WRITE: the interval lives in non-volatile memory, so it is set
    // to 4 days and restored right away. A read returns the old value until the
    // next start or reset.
    uint32_t old = 0;
    if (sensor.get_cleaning_interval(old)) {                 // Auto-cleaning interval, (seconds&) → bool s
        sensor.set_cleaning_interval(4UL * 24UL * 3600UL);   // Set auto-cleaning interval, (seconds) → bool
        sensor.set_cleaning_interval(old);                   // Set auto-cleaning interval, (seconds) → bool
        P("cleaning interval restored to %lu s\n", (unsigned long)old);
    }

    // --- Raw pointer access ---
    // read_word / write_command handle the CRCs; here the data-ready flag and a
    // Stop Measurement command.
    P("raw data-ready word 0x%04lx\n", (unsigned long)sensor.read_word(0x0202));   // Raw read, (pointer) → int32_t
    sensor.write_command(0x0104);                            // Raw write, (pointer, data=nullptr, len=0) → bool

    // --- Idle mode and reset ---
    // Stopped, the module draws < 8 mA and the fan rests; the data-ready flag
    // stays clear. reset() returns to the power-on state (Idle mode).
    sensor.stop();                                           // Stop measurement, () → bool
    DELAY(2000);
    sensor.data_ready(ready);                                // Data-ready flag, (ready&) → bool
    P("data ready while idle: %d\n", ready ? 1 : 0);
    sensor.reset();                                          // Software reset, () → bool
    P("reset done, module idle\n");
    return 0;
}
