#ifndef TEST_SDA
#define TEST_SDA 8
#endif
#ifndef TEST_SCL
#define TEST_SCL 9
#endif

#include <Arduino.h>
#include <Wire.h>
#include <Periph.h>

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { Serial.print("PASS "); Serial.println(label); passed++; }
    else       { Serial.print("FAIL "); Serial.println(label); failed++; }
}

void setup() {
    Serial.begin(115200);
    delay(2000);
    Wire.begin(TEST_SDA, TEST_SCL, 100000);
    I2CConnection connection(Wire, LM75BMinimal::I2C_ADDRESS);

    LM75BMinimal minimal(connection);
    minimal.init();
    LM75BFull sensor(connection);                            // Create LM75B driver, (connection)
    sensor.init();                                           // Read Conf into the shadow, () → void
    sensor.writeConfig(0x00);
    delay(150);
    float t = minimal.readTemperature();
    check_true(t >= -40.0f && t <= 125.0f, "temperature_plausible");
    float d = sensor.readRaw() * 0.125f - t;
    check_true(d < 1.0f && d > -1.0f, "raw_matches_temperature");
    check_true(sensor.readConfig() == 0x00, "default_config");
    check_true(sensor.getTos() == 80.0f && sensor.getThyst() == 75.0f, "default_limits");

    sensor.setTos(40.5f);
    check_true(sensor.getTos() == 40.5f, "tos_roundtrip");
    sensor.setThyst(-10.5f);
    check_true(sensor.getThyst() == -10.5f, "thyst_roundtrip");
    sensor.setTos(80.0f);
    sensor.setThyst(75.0f);

    check_true(sensor.setFaultQueue(4) && ((sensor.readConfig() >> 3) & 3) == 2, "fault_queue");
    check_true(!sensor.setFaultQueue(3), "fault_queue_invalid");
    sensor.setFaultQueue(1);
    sensor.setOsPolarity(true);
    check_true((sensor.readConfig() & 0x04) != 0, "os_polarity");
    sensor.setOsPolarity(false);
    sensor.setOsMode(true);
    check_true((sensor.readConfig() & 0x02) != 0, "os_mode");
    sensor.setOsMode(false);
    check_true(sensor.readConfig() == 0x00, "config_restored");

    sensor.shutdown();
    check_true(sensor.isShutdown(), "shutdown");
    sensor.wake();
    check_true(!sensor.isShutdown(), "wake");
    delay(150);

    // Tos below ambient makes the OS model active; restoring the defaults clears it.
    sensor.setThyst(t - 21.0f);
    sensor.setTos(t - 20.0f);
    check_true(sensor.pollInterrupt(), "poll_interrupt_active");
    sensor.setTos(80.0f);
    sensor.setThyst(75.0f);
    check_true(!sensor.pollInterrupt(), "poll_interrupt_clear");

    Serial.print("===DONE: "); Serial.print(passed); Serial.print(" passed, ");
    Serial.print(failed); Serial.println(" failed===");
}

void loop() {}
