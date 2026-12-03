#include <stdarg.h>
#include <Wire.h>
#include <Periph.h>

static void logPrintf(const char* fmt, ...) {
    char buf[128];
    va_list args;
    va_start(args, fmt);
    vsnprintf(buf, sizeof(buf), fmt, args);
    va_end(args);
    Serial.print(buf);
}

#define P(...) logPrintf(__VA_ARGS__)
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

void setup() {
    Serial.begin(115200);
    Wire.begin();
    I2CConnection connection(Wire, SPS30Minimal::ADDRESS);

    SPS30Minimal sensor(connection);                         // Create SPS30 driver, (connection)
    sensor.init();                                           // Read article code, start measurement, () → bool

    for (int i = 0; i < 60; ++i) {
        SPS30Mass m;
        if (sensor.read(m)) {                                // Wait for next sample, (mass&) → bool {pm1_0, pm2_5, pm4_0, pm10} µg/m³
            char a[16], b[16], c[16], d[16];
            P("PM1.0 %s  PM2.5 %s  PM4.0 %s  PM10 %s ug/m3\n", fix(a, 16, m.pm1_0, 1), fix(b, 16, m.pm2_5, 1),
              fix(c, 16, m.pm4_0, 1), fix(d, 16, m.pm10, 1));
        } else {
            P("read failed (error %d)\n", sensor.last_error());   // Reason of the last failure, () → int
        }
    }
}

void loop() {}
