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
    I2CConnection connection(Wire, Veml6075Minimal::I2C_ADDRESS);

    Veml6075Minimal sensor(connection);                 // Create VEML6075 driver, (connection)
    check_true(sensor.init(), "init");                  // Check ID, 100 ms, continuous, power on, () → bool
    Veml6075Reading reading;
    check_true(sensor.read(reading), "read");           // Read UV, (out) → bool
    check_true(reading.uvIndex == reading.uvIndex, "read_uv_index_not_nan");

    Veml6075Full full(connection);                      // Create VEML6075 Full driver, (connection)
    full.init();
    check_true((full.deviceId() & 0x0FFF) == 0x0026, "device_id");  // Read the ID register, () → uint16_t
    Veml6075Channels channels;
    check_true(full.readAll(channels), "read_all");     // Read all channels, (out) → bool
    uint16_t uvcomp1 = 0, uvcomp2 = 0;
    check_true(full.readComp(uvcomp1, uvcomp2), "read_comp");  // Read compensation, (uvcomp1, uvcomp2) → bool
    check_true(full.readUvaIrradiance() >= 0.0f && full.readUvbIrradiance() >= 0.0f, "irradiance");
    full.setIntegrationTime(200);                       // Integration time, (milliseconds) → bool
    check_true(full.getIntegrationTime() == 200, "integration_roundtrip");
    full.setIntegrationTime(100);
    check_true(full.setHighDynamic(true) && full.setHighDynamic(false), "high_dynamic");
    check_true(full.shutdown() && full.powerOn(), "power_control");
    full.setActiveForce(true);                          // Active-force mode, (on) → bool
    check_true(full.trigger(channels), "trigger");      // Trigger, (out) → bool
    full.setActiveForce(false);

    Serial.print("===DONE: "); Serial.print(passed); Serial.print(" passed, ");
    Serial.print(failed); Serial.println(" failed===");
}

void loop() {}
