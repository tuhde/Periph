#include <cstdio>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "Tsl2591.h"

int main() {
    I2CConnectionLinux connection(1, Tsl2591Minimal::I2C_ADDRESS);
    Tsl2591Minimal sensor(connection);                  // Create TSL2591 driver, (connection)
    sensor.init();                                      // Check ID, medium gain, 100 ms, wait for AVALID, () → bool
    for (int i = 0; i < 10; i++) {
        float lx = sensor.read();                       // Read illuminance, () → float lux
        printf("lux %.2f lx\n", (double)lx);
        usleep(1000UL * 1000);
    }
    return 0;
}
