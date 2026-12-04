#include <cstdio>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "IST8310.h"

int main() {
    I2CConnectionLinux connection(1, IST8310Minimal::ADDRESS);

    IST8310Minimal sensor(connection);                       // Create IST8310 driver, (connection)
    sensor.init();                                           // Check WAI, set 16× averaging and normal pulse duration, () → bool

    for (int i = 0; i < 100; ++i) {
        float x, y, z;
        if (sensor.read_field(x, y, z)) {                   // Measure magnetic field, (x&, y&, z&) → bool µT
            printf("X=%.1f uT  Y=%.1f uT  Z=%.1f uT\n", x, y, z);
        } else {
            printf("read failed (error %d)\n", sensor.last_error());   // Reason of the last failure, () → int
        }
        usleep((200) * 1000);
    }
    return 0;
}
