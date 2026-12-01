#include <cstdio>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "PCF8573.h"

int main() {
    I2CConnectionLinux connection(1, PCF8573Minimal::I2C_ADDRESS);

    PCF8573Minimal rtc(connection);                          // Create PCF8573 driver, (connection)

    for (int i = 0; i < 10; ++i) {
        PCF8573Minimal::Time t;
        rtc.getTime(t);                                      // Read clock, () → Time {month, day, hour, minute}
        printf("%02u-%02u %02u:%02u\n", t.month, t.day, t.hour, t.minute);
        usleep((1000) * 1000);
    }
    return 0;
}
