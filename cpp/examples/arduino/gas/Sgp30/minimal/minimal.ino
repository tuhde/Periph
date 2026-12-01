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
    I2CConnection connection(Wire, SGP30Minimal::ADDRESS);

    SGP30Minimal sensor(connection);                         // Create SGP30 driver, (connection)
    sensor.init();                                           // Read serial ID, Init_air_quality, () → bool

    for (int i = 0; i < 60; ++i) {
        SGP30Measurement m;
        if (sensor.read(m)) {                                // Measure air quality, (measurement&) → bool {co2eq_ppm ppm, tvoc_ppb ppb}
            logPrintf("CO2eq %u ppm  TVOC %u ppb\n", (unsigned)m.co2eq_ppm, (unsigned)m.tvoc_ppb);
        } else {
            logPrintf("read failed (error %d)\n", sensor.last_error());   // Reason of the last failure, () → int
        }
        delay(1000);
    }
}

void loop() {}
