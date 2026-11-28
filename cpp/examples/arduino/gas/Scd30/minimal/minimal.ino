#include <Wire.h>
#include <stdarg.h>
#include <stdio.h>
#include <Periph.h>

I2CConnection connection(Wire, 0x61);
SCD30Minimal sensor(connection);                               // Create SCD30 driver, (connection) → void

static void periph_printf(const char* fmt, ...) {
    char buf[128];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(buf, sizeof(buf), fmt, ap);
    va_end(ap);
    Serial.print(buf);
}

#define P(...) periph_printf(__VA_ARGS__)
#define DELAY(ms) delay(ms)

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

void setup() {
    Serial.begin(115200);
    Wire.begin();
    sensor.init();                                                 // Read firmware/interval, start measuring, () → bool
}

void loop() {
    SCD30Measurement m;
    if (sensor.read(m)) print_measurement(m);                      // Wait for the next sample, (measurement&) → bool
    else P("read failed (error %d)\n", sensor.last_error());      // Reason of the last failure, () → int
}
