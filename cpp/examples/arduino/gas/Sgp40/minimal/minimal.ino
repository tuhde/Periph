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
    I2CConnection connection(Wire, SGP40Minimal::ADDRESS);

    SGP40Minimal sensor(connection);                         // Create SGP40 driver, (connection)
    sensor.init();                                           // Read serial number, () → bool

    for (int i = 0; i < 60; ++i) {
        SGP40Measurement m;
        if (sensor.read(m)) {                                // Measure VOC signal, (measurement&) → bool {voc_raw ticks, voc_index}
            logPrintf("raw %u  VOC index %ld\n", (unsigned)m.voc_raw, (long)m.voc_index);
        } else {
            logPrintf("read failed (error %d)\n", sensor.last_error());   // Reason of the last failure, () → int
        }
        delay(1000);
    }
}

void loop() {}
