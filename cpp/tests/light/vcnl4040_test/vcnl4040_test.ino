#ifndef TEST_SDA
#define TEST_SDA 8
#endif
#ifndef TEST_SCL
#define TEST_SCL 9
#endif

#include <Arduino.h>
#include <Wire.h>
#include <Periph.h>
#include <math.h>

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { Serial.print("PASS "); Serial.println(label); passed++; }
    else       { Serial.print("FAIL "); Serial.println(label); failed++; }
}

void setup() {
    Serial.begin(115200);
    delay(2000);
    Wire.begin(TEST_SDA, TEST_SCL, 400000);
    I2CConnection connection(Wire, Vcnl4040Minimal::I2C_ADDRESS);

    Vcnl4040Minimal sensor(connection);                 // Create VCNL4040 driver, (connection)
    check_true(sensor.init(), "init");                  // Check ID, power on ALS and PS, () → bool
    float lx = sensor.readLux();                        // Read ambient light, () → float lux
    check_true(lx >= 0.0f && lx <= 6553.5f, "read_lux_range");
    sensor.readProximity();                             // Read proximity, () → uint16_t counts
    check_true(sensor.lastError() == Vcnl4040Minimal::ERR_NONE, "read_proximity");

    Vcnl4040Full full(connection);                      // Create VCNL4040 Full driver, (connection)
    full.init();
    check_true(full.deviceId() == 0x0186, "device_id");  // Read the ID register, () → uint16_t
    full.readAls();                                     // Read raw ALS, () → uint16_t counts
    full.setWhiteChannel(true);                         // White channel, (on) → bool
    full.readWhite();                                   // Read raw white channel, () → uint16_t counts
    check_true(full.lastError() == Vcnl4040Minimal::ERR_NONE, "read_channels");
    full.setAlsIntegrationTime(160);                    // ALS integration time, (milliseconds) → bool
    check_true(full.getAlsIntegrationTime() == 160, "als_integration_roundtrip");
    full.setAlsIntegrationTime(80);
    check_true(full.setAlsPersistence(2), "set_als_persistence");  // ALS persistence, (count) → bool
    uint16_t low = 0, high = 0;
    full.setAlsThresholds(100, 20000);                  // ALS window, (low, high) → bool
    check_true(full.getAlsThresholds(low, high) && low == 100 && high == 20000, "als_thresholds_roundtrip");
    check_true(full.setPsResolution(16) && full.setPsDuty(160) && full.setPsIntegrationTime(1.0f)
               && full.setPsPersistence(2) && full.setPsMultiPulse(1) && full.setLedCurrent(50), "ps_configuration");
    full.setPsThresholds(300, 1000);                    // PS window, (low, high) → bool
    check_true(full.getPsThresholds(low, high) && low == 300 && high == 1000, "ps_thresholds_roundtrip");
    check_true(full.setPsCancellation(0) && full.setPsSunlightCancel(false) && full.setPsSmartPersistence(false),
               "ps_options");
    full.setPsActiveForce(true);                        // Active-force mode, (on) → bool
    full.triggerPs();                                   // One PS measurement, () → uint16_t counts
    check_true(full.lastError() == Vcnl4040Minimal::ERR_NONE, "trigger_ps");
    full.setPsActiveForce(false);
    check_true(full.setPsLogicOutput(true) && full.setPsLogicOutput(false), "logic_output");
    check_true(full.enableInterrupt(Vcnl4040Minimal::SOURCE_PS_CLOSE | Vcnl4040Minimal::SOURCE_ALS_HIGH), "enable_interrupt");
    full.pollInterrupt();                               // Pending flags, () → uint8_t
    full.status();                                      // Interrupt flags, () → uint8_t
    check_true(full.disableInterrupt(Vcnl4040Minimal::SOURCE_PS_CLOSE | Vcnl4040Minimal::SOURCE_ALS_HIGH), "disable_interrupt");
    check_true(full.psDisable() && full.alsDisable() && full.psEnable() && full.alsEnable(), "power_control");

    Serial.print("===DONE: "); Serial.print(passed); Serial.print(" passed, ");
    Serial.print(failed); Serial.println(" failed===");
}

void loop() {}
