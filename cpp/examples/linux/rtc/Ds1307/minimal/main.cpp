#include <stdio.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "Ds1307.h"

static void out(const char* fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    vprintf(fmt, ap);
    va_end(ap);
}
static void pause_ms(unsigned ms) { usleep(ms * 1000); }

static void print_dt(const Ds1307Minimal::DateTime& dt) {
    out("%04u-%02u-%02u %02u:%02u:%02u\n", (unsigned)dt.year, (unsigned)dt.month, (unsigned)dt.day,
        (unsigned)dt.hour, (unsigned)dt.minute, (unsigned)dt.second);
}

int main() {
    I2CConnectionLinux connection(1, Ds1307Minimal::I2C_ADDRESS);      // Create I²C connection, (bus, addr=0x68)
    Ds1307Minimal rtc(connection);                                     // Create DS1307 driver, (connection)

    while (true) {
        Ds1307Minimal::DateTime dt;
        rtc.getDatetime(dt);                                            // Read calendar clock, () → DateTime
        print_dt(dt);
        pause_ms(1000);
    }
    return 0;
}
