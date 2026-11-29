#include <Wire.h>
#include <Periph.h>
#include <stdio.h>

I2CConnection connection(Wire, Tsl2591Minimal::I2C_ADDRESS);
Tsl2591Minimal sensor(connection);                  // Create TSL2591 driver, (connection)

void setup() {
    Wire.begin();
    Serial.begin(115200);
    sensor.init();                                      // Check ID, medium gain, 100 ms, wait for AVALID, () → bool
    for (int i = 0; i < 10; i++) {
        float lx = sensor.read();                       // Read illuminance, () → float lux
        Serial.print("lux "); Serial.print((double)lx, 2); Serial.println(" lx");
        delay(1000);
    }
}

void loop() {
}
