#include <Wire.h>
#include <Periph.h>
#include <stdio.h>

I2CConnection connection(Wire, Vcnl4040Minimal::I2C_ADDRESS);
Vcnl4040Minimal sensor(connection);                     // Create VCNL4040 driver, (connection)

static void show(const char* label, long value) {
    Serial.print(label); Serial.print(' '); Serial.println(value);
}
static void showf(const char* label, float value) {
    Serial.print(label); Serial.print(' '); Serial.println((double)value, 4);
}
static void waitMs(unsigned ms) {
    delay(ms);
}

void setup() {
    Wire.begin();
    Serial.begin(115200);
    sensor.init();                                      // Check ID 0x0186, power on ALS 80 ms and PS 16 bit, () → bool
    for (int i = 0; i < 50; i++) {
        uint16_t proximity = sensor.readProximity();    // Read proximity, () → uint16_t counts
        float lx = sensor.readLux();                    // Read ambient light, () → float lux
        show("proximity", proximity);
        showf("lux", lx);
        waitMs(200);
    }
}

void loop() {
}
