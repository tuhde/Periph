#include <cstdio>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "Max31341.h"

static void show(const char* label, unsigned long value) {
    printf("%s %lu\n", label, value);
}
static void showDt(const char* label, const Max31341Minimal::DateTime& dt) {
    printf("%s %04u-%02u-%02u %02u:%02u:%02u weekday %u\n", label, dt.year, dt.month, dt.day,
           dt.hour, dt.minute, dt.second, dt.weekday);
}
static void waitMs(unsigned ms) {
    usleep(ms * 1000U);
}

int main() {
    I2CConnectionLinux connection(1, Max31341Minimal::I2C_ADDRESS);
    Max31341Minimal rtc(connection);                       // Create MAX31341 driver, (connection)
    if (!rtc.valid()) show("MAX31341 not found, revision check failed", 0);  // Check REVID, () → bool
    while (true) {
        Max31341Minimal::DateTime dt;
        rtc.getDatetime(dt);                               // Read date/time, (DateTime&) → void
        showDt("time", dt);
        waitMs(1000);
    }
    return 0;
}
