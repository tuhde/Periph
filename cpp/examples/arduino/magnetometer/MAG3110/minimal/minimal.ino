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
    I2CConnection connection(Wire, MAG3110Minimal::ADDRESS);

    MAG3110Minimal sensor(connection);                       // Create MAG3110 driver, (connection)
    sensor.init();                                           // Check WHO_AM_I, start 80 Hz / OSR 16 with automatic sensor resets, () → bool

    for (int i = 0; i < 100; ++i) {
        float x, y, z;
        if (sensor.read_field(x, y, z)) {                   // Read magnetic field, (x&, y&, z&) → bool µT
            logPrintf("X=%.1f uT  Y=%.1f uT  Z=%.1f uT\n", x, y, z);
        } else {
            logPrintf("read failed (error %d)\n", sensor.last_error());   // Reason of the last failure, () → int
        }
        delay(200);
    }
}

void loop() {}
