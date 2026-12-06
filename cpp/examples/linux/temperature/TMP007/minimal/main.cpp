#include <cstdio>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "TMP007.h"

#define P(...) printf(__VA_ARGS__)
#define DELAY(ms) usleep((ms) * 1000)

// Formats v with three decimals using integers only (no %f on AVR / printk).
static const char* fmt3(char* buf, size_t n, float v) {
    long x = (long)(v * 1000 + (v < 0 ? -0.5f : 0.5f));
    const char* sign = x < 0 ? "-" : "";
    if (x < 0) x = -x;
    snprintf(buf, n, "%s%ld.%03ld", sign, x / 1000, x % 1000);
    return buf;
}

int main() {
    I2CConnectionLinux connection(1, TMP007Minimal::I2C_ADDRESS);

    TMP007Minimal sensor(connection);                         // Create TMP007 driver, (connection)
    if (!sensor.init()) {                                    // Check the device ID, () → bool
        P("TMP007 not found\n");
        return 1;
    }

    char a[32], b[32];
    for (int i = 0; i < 60; ++i) {
        float obj = sensor.objectTemperature();              // Read object temperature, () → °C
        float die = sensor.dieTemperature();                 // Read die temperature, () → °C
        P("object %s C, die %s C\n", fmt3(a, sizeof(a), obj), fmt3(b, sizeof(b), die));
        DELAY(1000);
    }
    return 0;
}
