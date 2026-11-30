#include <Wire.h>
#include <Periph.h>

const float RSET_KOHM = 300.0f;                                     // resistor on the RSET pin of the board

I2CConnection connection(Wire, 0x38);
I2CConnection connectionMsb(Wire, 0x39);
I2CConnection ara(Wire, 0x18);
VEML6070Full sensor(connection, connectionMsb, &ara);               // Create VEML6070 driver, (connection, connectionMsb, araConnection) → void

static void onAck(uint8_t status) {
    Serial.print("  ACK callback "); Serial.println(status);
}

void setup() {
    Serial.begin(115200);
    Wire.begin();
    sensor.init();                                                  // Clear ACK, start at 1T, () → bool

    // --- UVA monitor -----------------------------------------------------
    // Refresh time for the configured RSET
    float period = sensor.refreshTime(RSET_KOHM);                   // Refresh time, (rsetKohm) → float s
    unsigned periodMs = (unsigned)(period * 1000.0f + 0.5f);
    Serial.print("refresh time "); Serial.print(periodMs); Serial.print(" ms at RSET "); Serial.print(RSET_KOHM, 0); Serial.println(" kOhm");

    // UVA steps and irradiance every refresh period for 20 s
    uint16_t steps = 0;
    for (unsigned t = 0; t < 20000; t += periodMs) {
        delay(periodMs);
        sensor.readUva(steps);                                      // Read UVA, (steps&) → bool
        Serial.print(steps); Serial.print(" steps  ");
        Serial.print(steps * 0.05f * 100.0f / (period * 1000.0f), 3); Serial.println(" W/m2");
    }
    float irradiance = 0;
    delay(periodMs);
    sensor.readIrradiance(irradiance, RSET_KOHM);                   // Read irradiance, (irradiance&, rsetKohm) → bool
    Serial.print("irradiance "); Serial.print(irradiance, 3); Serial.println(" W/m2");

    // Step through the integration times: the count scales with the time
    const float factors[4] = {0.5f, 1.0f, 2.0f, 4.0f};
    for (int i = 0; i < 4; i++) {
        sensor.setIntegrationTime(factors[i]);                      // Set integration time, (factor) → bool
        delay((unsigned long)(2000.0f * sensor.refreshTime(RSET_KOHM)));  // discard the sample in progress
        sensor.readUva(steps);
        Serial.print("IT "); Serial.print(sensor.getIntegrationTime(), 1);
        Serial.print("T (cmd 0x"); Serial.print(sensor.command(), HEX); Serial.print("): ");
        Serial.print(steps); Serial.println(" steps");
    }
    sensor.setIntegrationTime(1.0f);

    // Shutdown and wake
    sensor.shutdown();                                              // Enter shutdown, () → bool
    Serial.print("shut down, cmd 0x"); Serial.println(sensor.command(), HEX);  // Last command byte, () → uint8_t
    delay(1000);
    sensor.wake();                                                  // Leave shutdown, () → bool
    delay(periodMs);
    sensor.readUva(steps);
    Serial.print("awake: "); Serial.print(steps); Serial.println(" steps");

    // ACK output at 102 steps: hold a UV source near the sensor
    sensor.setAck(true, 145);                                       // Configure ACK, (enabled, thresholdSteps) → bool
    sensor.enableInterrupt(102);                                    // Enable ACK, (thresholdSteps=102) → bool
    for (int i = 0; i < 20; i++) {                                  // 10 s of explicit ARA reads
        delay(500);
        sensor.readUva(steps);
        Serial.print(steps); Serial.print(" steps  ARA ");
        Serial.println(sensor.pollInterrupt());                     // Read the ARA, () → int
    }
    if (sensor.onInterrupt(onAck)) {                                // Subscribe, (callback, intPin=nullptr) → bool
        delay(10000);                                               // 10 s of callbacks from the ACK pin
    }
    sensor.offInterrupt();                                          // Unsubscribe, () → void
    sensor.disableInterrupt();                                      // Disable ACK, () → bool
    Serial.println("done");
}

void loop() {
    delay(1000);
}
