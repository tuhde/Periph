#include <cstdio>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "Veml7700.h"

static void showf(const char* label, float value) {
    printf("%s %.4f\n", label, (double)value);
}
static void waitMs(unsigned ms) {
    usleep(1000UL * ms);
}

int main() {
    I2CConnectionLinux connection(1, Veml7700Minimal::I2C_ADDRESS);
    Veml7700Minimal sensor(connection);                 // Create VEML7700 driver, (connection)
    sensor.init();                                      // Check ID, gain ×1, 100 ms, power on, () → bool
    for (int i = 0; i < 20; i++) {
        showf("lux", sensor.readLux());                 // Read illuminance, () → float lx
        waitMs(1000);
    }
    return 0;
}
