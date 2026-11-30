#include <Wire.h>
#include <Periph.h>

I2CConnection connection(Wire, 0x38);
I2CConnection connectionMsb(Wire, 0x39);
I2CConnection ara(Wire, 0x18);
VEML6070Full sensor(connection, connectionMsb, &ara);               // Create VEML6070 driver, (connection, connectionMsb, araConnection=nullptr) → void
                                                                    // araConnection is only needed by pollInterrupt()

static void onAck(uint8_t status) {
    Serial.print("ACK callback "); Serial.println(status);
}

void setup() {
    Serial.begin(115200);
    Wire.begin();
    sensor.init();                                                  // Clear ACK, start at 1T, () → bool
                                                                    // writes command 0x06

    Serial.print("refresh time "); Serial.print(sensor.refreshTime(300.0f), 3); Serial.println(" s");  // Refresh time, (rsetKohm=300) → float s
                                                                    // RSET / 2.4 ms x IT factor
    delay(200);
    uint16_t steps = 0;
    sensor.readUva(steps);                                          // Read UVA, (steps&) → bool
                                                                    // MSB from 0x39, then LSB from 0x38
    Serial.print("UVA "); Serial.print(steps); Serial.println(" steps");
    float irradiance = 0;
    sensor.readIrradiance(irradiance, 300.0f);                      // Read irradiance, (irradiance&, rsetKohm=300) → bool
                                                                    // W/m², 0.05 W/m² per step at 100 ms refresh
    Serial.print("irradiance "); Serial.print(irradiance, 3); Serial.println(" W/m2");

    sensor.setIntegrationTime(2.0f);                                // Set integration time, (factor 0.5|1|2|4) → bool
    Serial.print("integration time "); Serial.print(sensor.getIntegrationTime(), 1); Serial.println(" T");  // Get integration time, () → float
                                                                    // from the shadow command (no read-back)
    Serial.print("command 0x"); Serial.println(sensor.command(), HEX);  // Last command byte, () → uint8_t
                                                                    // 0x0A at 2T

    sensor.shutdown();                                              // Enter shutdown, () → bool
                                                                    // 1 µA, SD = 1
    sensor.wake();                                                  // Leave shutdown, () → bool
                                                                    // wait one refresh time before reading

    sensor.setAck(true, 145);                                       // Configure ACK, (enabled, thresholdSteps=102) → bool
                                                                    // threshold 102 or 145 steps
    sensor.setAck(false);

    bool subscribed = sensor.onInterrupt(onAck);                    // Subscribe, (callback, intPin=nullptr) → bool
                                                                    // false without an INT pin wired to ACK
    Serial.print("subscribed "); Serial.println((int)subscribed);
    sensor.enableInterrupt(102);                                    // Enable ACK, (thresholdSteps=102) → bool
    Serial.print("ARA "); Serial.println(sensor.pollInterrupt());   // Read the ARA, () → int
                                                                    // 1 if the sensor was alerting (releases ACK), -1 without ARA connection
    sensor.disableInterrupt();                                      // Disable ACK, () → bool
    sensor.offInterrupt();                                          // Unsubscribe, () → void
}

void loop() {
    delay(1000);
}
