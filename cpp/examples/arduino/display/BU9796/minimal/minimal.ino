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
    I2CConnection connection(Wire, BU9796Minimal::I2C_ADDRESS);

    BU9796Minimal lcd(connection);                           // Create BU9796 driver, (connection)
    lcd.init();                                              // Run start sequence, () → bool

    for (uint8_t seg = 0; seg < BU9796Minimal::SEGMENTS; seg++) {
        lcd.setSegment(seg, 0, true);                        // Set one segment, (seg 0–14, com 0–7, on) → bool
        logPrintf("segment %u on\n", seg);
        delay(200);
    }
    lcd.clear();                                             // Clear all segments, () → bool
}

void loop() {}
