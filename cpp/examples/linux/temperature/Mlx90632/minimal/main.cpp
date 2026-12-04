#include <cstdio>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "Mlx90632.h"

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
    I2CConnectionLinux connection(1, Mlx90632Minimal::I2C_ADDRESS, nullptr, nullptr, 2);

    Mlx90632Minimal sensor(connection);                      // Create MLX90632 driver, (connection with 2-byte register address)
    sensor.init();                                           // Read calibration, () → bool

    char a[32], b[32];
    for (int i = 0; i < 60; ++i) {
        float obj, amb;
        if (sensor.read(obj, amb)) {                         // Read temperatures, (objectC&, ambientC&) → bool
            P("object %s C  ambient %s C\n", fmt3(a, sizeof(a), obj), fmt3(b, sizeof(b), amb));
        }
        DELAY(1000);
    }
    return 0;
}
