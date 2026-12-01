#include <Wire.h>
#include <Periph.h>
#include <stdio.h>

I2CConnection connection(Wire, Veml6075Minimal::I2C_ADDRESS);
Veml6075Minimal sensor(connection);                     // Create VEML6075 driver, (connection)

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
    sensor.init();                                      // Check ID 0x0026, 100 ms, continuous, power on, () → bool
    Veml6075Reading reading;
    for (int i = 0; i < 20; i++) {
        sensor.read(reading);                           // Read UV, (out) → bool {uva, uvb, uvIndex}
        show("uva", reading.uva);
        show("uvb", reading.uvb);
        showf("uv_index", reading.uvIndex);
        waitMs(1000);
    }
}

void loop() {
}
