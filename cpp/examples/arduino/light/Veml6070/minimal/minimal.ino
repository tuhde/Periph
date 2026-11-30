#include <Wire.h>
#include <Periph.h>

I2CConnection connection(Wire, 0x38);
I2CConnection connectionMsb(Wire, 0x39);
VEML6070Minimal sensor(connection, connectionMsb);                  // Create VEML6070 driver, (connection, connectionMsb) → void

void setup() {
    Serial.begin(115200);
    Wire.begin();
    sensor.init();                                                  // Start at 1T, ACK off, () → bool
}

void loop() {
    delay(200);                                                     // at least one refresh time (125 ms at RSET 300 kΩ)
    uint16_t steps = 0;
    bool ok = sensor.readUva(steps);                                // Read UVA, (steps&) → bool
    Serial.print("UVA "); Serial.print(steps); Serial.print(" steps (ok="); Serial.print((int)ok); Serial.println(")");
}
