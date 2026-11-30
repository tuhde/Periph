#include <cstdio>
#include <cmath>
#include <cstdlib>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "Veml6070.h"

int main() {
    const char* bus_env = getenv("I2C_BUS");
    int bus = bus_env ? atoi(bus_env) : 1;
    I2CConnectionLinux connection(bus, 0x38);
    I2CConnectionLinux connectionMsb(bus, 0x39);

    VEML6070Minimal sensor(connection, connectionMsb);              // Create VEML6070 driver, (connection, connectionMsb) → void
    sensor.init();                                                  // Start at 1T, ACK off, () → bool
    while (true) {
        usleep(200 * 1000);                                         // at least one refresh time (125 ms at RSET 300 kΩ)
        uint16_t steps = 0;
        bool ok = sensor.readUva(steps);                            // Read UVA, (steps&) → bool
        printf("UVA %u steps (ok=%d)\n", (unsigned)steps, (int)ok);
    }
    return 0;
}
