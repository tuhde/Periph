#include <cstdio>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "MAG3110.h"

int main() {
    I2CConnectionLinux connection(1, MAG3110Minimal::ADDRESS);

    MAG3110Minimal sensor(connection);                       // Create MAG3110 driver, (connection)
    sensor.init();                                           // Check WHO_AM_I, start 80 Hz / OSR 16 with automatic sensor resets, () → bool

    for (int i = 0; i < 100; ++i) {
        float x, y, z;
        if (sensor.read_field(x, y, z)) {                   // Read magnetic field, (x&, y&, z&) → bool µT
            printf("X=%.1f uT  Y=%.1f uT  Z=%.1f uT\n", x, y, z);
        } else {
            printf("read failed (error %d)\n", sensor.last_error());   // Reason of the last failure, () → int
        }
        usleep((200) * 1000);
    }
    return 0;
}
