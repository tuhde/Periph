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
    I2CConnection connection(Wire, MLX90614Minimal::I2C_ADDRESS);

    MLX90614Minimal sensor(connection);                      // Create MLX90614 driver, (connection, address=0x5A)
    sensor.init();                                           // No bus access, () → void

    char a[32];
    for (int i = 0; i < 60; ++i) {
        float t = sensor.readObjectTemperature();            // Read object temperature, () → °C
        P("%s C\n", fmt3(a, sizeof(a), t));
        DELAY(1000);
    }
}

void loop() {}
