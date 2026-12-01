#include <stdarg.h>
#include <Wire.h>
#include <Periph.h>

static void logPrintf(const char* fmt, ...) {
    char buf[128];
    va_list args;
    va_start(args, fmt);
    vsnprintf(buf, sizeof(buf), fmt, args);
    va_end(args);
    Serial.print(buf);
}

void setup() {
    Serial.begin(115200);
    Wire.begin();
    I2CConnection connection(Wire, PCF8573Minimal::I2C_ADDRESS);

    PCF8573Minimal rtc(connection);                          // Create PCF8573 driver, (connection)

    for (int i = 0; i < 10; ++i) {
        PCF8573Minimal::Time t;
        rtc.getTime(t);                                      // Read clock, () → Time {month, day, hour, minute}
        logPrintf("%02u-%02u %02u:%02u\n", t.month, t.day, t.hour, t.minute);
        delay(1000);
    }
}

void loop() {}
