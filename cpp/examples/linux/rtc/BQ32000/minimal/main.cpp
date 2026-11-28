#include <stdio.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "BQ32000.h"

static void out(const char* fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    vprintf(fmt, ap);
    va_end(ap);
}
static void pause_ms(unsigned ms) { usleep(ms * 1000); }

static void print_dt(const BQ32000Minimal::DateTime& dt) {
    out("%04u-%02u-%02u %02u:%02u:%02u\n", (unsigned)dt.year, (unsigned)dt.month, (unsigned)dt.day,
        (unsigned)dt.hour, (unsigned)dt.minute, (unsigned)dt.second);
}

int main() {
    I2CConnectionLinux connection(1, BQ32000Minimal::I2C_ADDRESS);      // Create I²C connection, (bus, addr=0x68)
    BQ32000Minimal rtc(connection);                                     // Create BQ32000 driver, (connection)

    while (true) {
        BQ32000Minimal::DateTime dt;
        rtc.getDatetime(dt);                                            // Read calendar clock, () → DateTime
        print_dt(dt);
        pause_ms(1000);
    }
    return 0;
}
