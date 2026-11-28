#include <cstdio>
#include <cstdlib>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "Scd30.h"

#define P(...) printf(__VA_ARGS__)
#define DELAY(ms) usleep((ms) * 1000)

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

int main() {
    const char* bus_env  = getenv("I2C_BUS");
    const char* addr_env = getenv("I2C_ADDR");
    int     bus  = bus_env  ? atoi(bus_env)       : 1;
    uint8_t addr = addr_env ? (uint8_t)strtol(addr_env, nullptr, 0) : 0x61;
    I2CConnectionLinux connection(bus, addr);

    SCD30Minimal sensor(connection);                               // Create SCD30 driver, (connection) → void
    sensor.init();                                                 // Read firmware/interval, start measuring, () → bool
    while (true) {
        SCD30Measurement m;
        if (sensor.read(m)) print_measurement(m);                      // Wait for the next sample, (measurement&) → bool
        else P("read failed (error %d)\n", sensor.last_error());      // Reason of the last failure, () → int
    }
    return 0;
}
