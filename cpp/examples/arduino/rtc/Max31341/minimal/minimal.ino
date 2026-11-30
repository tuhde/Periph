#include <Wire.h>
#include <Periph.h>
#include <stdio.h>

I2CConnection connection(Wire, Max31341Minimal::I2C_ADDRESS);

static void show(const char* label, unsigned long value) {
    Serial.print(label); Serial.print(' '); Serial.println(value);
}
static void showDt(const char* label, const Max31341Minimal::DateTime& dt) {
    char buf[40];
    snprintf(buf, sizeof(buf), "%04u-%02u-%02u %02u:%02u:%02u weekday %u", dt.year, dt.month, dt.day,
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
    static Max31341Minimal rtc(connection);              // Create MAX31341 driver, (connection)
                                                          // constructed after Wire.begin(): the constructor writes to the chip
    if (!rtc.valid()) show("MAX31341 not found, revision check failed", 0);  // Check REVID, () → bool
    Max31341Minimal::DateTime dt;
    rtc.getDatetime(dt);                               // Read date/time, (DateTime&) → void
    showDt("time", dt);
    waitMs(1000);
}
