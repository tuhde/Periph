#include <Wire.h>
#include <Periph.h>
#include <stdio.h>

I2CConnection connection(Wire, MCP7940NMinimal::I2C_ADDRESS);

static void show(const char* label, unsigned long value) {
    Serial.print(label); Serial.print(' '); Serial.println(value);
}
static void showDt(const char* label, const MCP7940NMinimal::DateTime& dt) {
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
    static MCP7940NMinimal rtc(connection);              // Create MCP7940N driver, (connection)
                                                          // constructed after Wire.begin(): the constructor reads the chip
    static bool set = false;
    if (!set) {
        if (!rtc.valid()) show("MCP7940N not found", 0);  // Reads acknowledged, () → bool
        MCP7940NMinimal::DateTime start = {2027, 1, 1, 5, 12, 0, 0};
        rtc.setDatetime(start);                          // Write date/time and start the oscillator, (DateTime) → bool
        set = true;
    }
    MCP7940NMinimal::DateTime dt;
    rtc.getDatetime(dt);                                 // Read date/time, (DateTime&) → void
    showDt("time", dt);
    waitMs(1000);
}
