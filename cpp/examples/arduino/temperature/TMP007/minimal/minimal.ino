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

// Formats v with three decimals using integers only (no %f on AVR / printk).
static const char* fmt3(char* buf, size_t n, float v) {
    long x = (long)(v * 1000 + (v < 0 ? -0.5f : 0.5f));
    const char* sign = x < 0 ? "-" : "";
    if (x < 0) x = -x;
    snprintf(buf, n, "%s%ld.%03ld", sign, x / 1000, x % 1000);
    return buf;
}

void setup() {
    Serial.begin(115200);
    Wire.begin();
    I2CConnection connection(Wire, TMP007Minimal::I2C_ADDRESS);

    TMP007Minimal sensor(connection);                         // Create TMP007 driver, (connection)
    if (!sensor.init()) {                                    // Check the device ID, () → bool
        P("TMP007 not found\n");
        return;
    }

    char a[32], b[32];
    for (int i = 0; i < 60; ++i) {
        float obj = sensor.objectTemperature();              // Read object temperature, () → °C
        float die = sensor.dieTemperature();                 // Read die temperature, () → °C
        P("object %s C, die %s C\n", fmt3(a, sizeof(a), obj), fmt3(b, sizeof(b), die));
        DELAY(1000);
    }
}

void loop() {}
