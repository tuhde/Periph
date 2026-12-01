#include <Wire.h>
#include <Periph.h>
#include <stdio.h>

I2CConnection connection(Wire, Veml7700Minimal::I2C_ADDRESS);
Veml7700Minimal sensor(connection);                     // Create VEML7700 driver, (connection)

static void showf(const char* label, float value) {
    Serial.print(label); Serial.print(' '); Serial.println((double)value, 4);
}
static void waitMs(unsigned ms) {
    delay(ms);
}

void setup() {
    Wire.begin();
    Serial.begin(115200);
    sensor.init();                                      // Check ID, gain ×1, 100 ms, power on, () → bool
    for (int i = 0; i < 20; i++) {
        showf("lux", sensor.readLux());                 // Read illuminance, () → float lx
        waitMs(1000);
    }
}

void loop() {
}
