#include <cstdio>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "Vcnl4040.h"

static void show(const char* label, long value) {
    printf("%s %ld\n", label, value);
}
static void showf(const char* label, float value) {
    printf("%s %.4f\n", label, (double)value);
}
static void waitMs(unsigned ms) {
    usleep(1000UL * ms);
}

int main() {
    I2CConnectionLinux connection(1, Vcnl4040Minimal::I2C_ADDRESS);
    Vcnl4040Minimal sensor(connection);                 // Create VCNL4040 driver, (connection)
    sensor.init();                                      // Check ID 0x0186, power on ALS 80 ms and PS 16 bit, () → bool
    for (int i = 0; i < 50; i++) {
        uint16_t proximity = sensor.readProximity();    // Read proximity, () → uint16_t counts
        float lx = sensor.readLux();                    // Read ambient light, () → float lux
        show("proximity", proximity);
        showf("lux", lx);
        waitMs(200);
    }
    return 0;
}
