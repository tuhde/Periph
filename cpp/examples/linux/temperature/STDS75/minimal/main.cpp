#include <cstdio>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "STDS75.h"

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
    I2CConnectionLinux connection(1, STDS75Minimal::I2C_ADDRESS);

    STDS75Minimal sensor(connection);                         // Create STDS75 driver, (connection)
    sensor.init();                                           // No bus access, () → void

    char a[32];
    for (int i = 0; i < 60; ++i) {
        float t = sensor.readTemperature();                  // Read temperature, () → °C
        P("%s C\n", fmt3(a, sizeof(a), t));
        DELAY(1000);
    }
    return 0;
}
