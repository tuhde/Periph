#include <Wire.h>
#include <Periph.h>
#include <stdio.h>

I2CConnection connection(Wire, Ds1371Minimal::I2C_ADDRESS);
Ds1371Minimal rtc(connection);                       // Create DS1371 driver, (connection)

static void show(const char* label, unsigned long value) {
    Serial.print(label); Serial.print(' '); Serial.println(value);
}
static void showDt(const char* label, const Ds1371Minimal::DateTime& dt) {
    char buf[48];
    snprintf(buf, sizeof(buf), "%04u-%02u-%02uT%02u:%02u:%02uZ weekday %u", dt.year, dt.month, dt.day,
             dt.hour, dt.minute, dt.second, dt.weekday);
    Serial.print(label); Serial.print(' '); Serial.println(buf);
}
static void waitMs(unsigned ms) {
    delay(ms);
}

void setup() {
    Serial.begin(115200);
    Wire.begin();
}

void loop() {
    uint32_t seconds = rtc.getSeconds();                 // Read 32-bit counter, () → uint32_t s since 1970-01-01 UTC
    Ds1371Minimal::DateTime dt;
    rtc.getDatetime(dt);                                 // Read UTC date/time, (DateTime&) → void
    show("seconds", seconds);
    showDt("utc", dt);
    waitMs(1000);
}
