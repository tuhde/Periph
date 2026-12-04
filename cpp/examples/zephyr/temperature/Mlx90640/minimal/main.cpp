#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "Mlx90640.h"

#define I2C_NODE DT_NODELABEL(i2c0)

#define P(...) printk(__VA_ARGS__)
#define DELAY(ms) k_sleep(K_MSEC(ms))

// Formats v with three decimals using integers only (no %f on AVR / printk).
static const char* fmt3(char* buf, size_t n, float v) {
    long x = (long)(v * 1000 + (v < 0 ? -0.5f : 0.5f));
    const char* sign = x < 0 ? "-" : "";
    if (x < 0) x = -x;
    snprintf(buf, n, "%s%ld.%03ld", sign, x / 1000, x % 1000);
    return buf;
}

// Minimum, maximum and hotspot index of the valid pixels.
static void stats(const float* frame, float& lo, float& hi, int& hot) {
    lo = 1e9f; hi = -1e9f; hot = 0;
    for (int p = 0; p < 768; p++) {
        float t = frame[p];
        if (t != t) continue;
        if (t < lo) lo = t;
        if (t > hi) { hi = t; hot = p; }
    }
}

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, Mlx90640Minimal::I2C_ADDRESS, nullptr, nullptr, 2);

    static Mlx90640Minimal sensor(connection);               // Create MLX90640 driver, (connection with 2-byte register address)
    sensor.init();                                           // Read the EEPROM calibration, () → bool

    static float frame[Mlx90640Minimal::PIXELS];
    char a[16], b[16], c[16], d[16];
    for (int i = 0; i < 60; ++i) {
        if (sensor.readFrame(frame)) {                       // Read frame, (float[768]) → bool, °C row-major 24 × 32
            float lo, hi;
            int hot;
            stats(frame, lo, hi, hot);
            float amb = sensor.readAmbient();                // Read ambient, () → float °C
            P("min %s C  max %s C  centre %s C  ambient %s C\n", fmt3(a, sizeof(a), lo), fmt3(b, sizeof(b), hi),
              fmt3(c, sizeof(c), frame[12 * 32 + 16]), fmt3(d, sizeof(d), amb));
        }
    }
    return 0;
}
