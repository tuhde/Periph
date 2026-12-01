#include <cstdio>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "Veml6075.h"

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
    I2CConnectionLinux connection(1, Veml6075Minimal::I2C_ADDRESS);
    Veml6075Minimal sensor(connection);                 // Create VEML6075 driver, (connection)
    sensor.init();                                      // Check ID 0x0026, 100 ms, continuous, power on, () → bool
    Veml6075Reading reading;
    for (int i = 0; i < 20; i++) {
        sensor.read(reading);                           // Read UV, (out) → bool {uva, uvb, uvIndex}
        show("uva", reading.uva);
        show("uvb", reading.uvb);
        showf("uv_index", reading.uvIndex);
        waitMs(1000);
    }
    return 0;
}
