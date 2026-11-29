#include <cstdio>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "Ds1371.h"

static void show(const char* label, unsigned long value) {
    printf("%s %lu\n", label, value);
}
static void showDt(const char* label, const Ds1371Minimal::DateTime& dt) {
    printf("%s %04u-%02u-%02uT%02u:%02u:%02uZ weekday %u\n", label, dt.year, dt.month, dt.day,
           dt.hour, dt.minute, dt.second, dt.weekday);
}
static void waitMs(unsigned ms) {
    usleep(ms * 1000U);
}

int main() {
    I2CConnectionLinux connection(1, Ds1371Minimal::I2C_ADDRESS);
    Ds1371Minimal rtc(connection);                       // Create DS1371 driver, (connection)

    while (true) {
        uint32_t seconds = rtc.getSeconds();                 // Read 32-bit counter, () → uint32_t s since 1970-01-01 UTC
        Ds1371Minimal::DateTime dt;
        rtc.getDatetime(dt);                                 // Read UTC date/time, (DateTime&) → void
        show("seconds", seconds);
        showDt("utc", dt);
        waitMs(1000);
    }
    return 0;
}
