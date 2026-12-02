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
    Wire.begin(TEST_SDA, TEST_SCL, 400000);
    I2CConnection connection(Wire, SGP40Minimal::ADDRESS);

    SGP40Full sensor(connection);                            // Create SGP40 driver, (connection)
    check_true(sensor.init(), "init");                       // Read serial number, () → bool

    uint64_t serial = 0;
    check_true(sensor.serial_number(serial) && serial > 0 && serial < (1ULL << 48), "serial_number");
    bool passed = false;
    check_true(sensor.self_test(passed) && passed, "self_test");
    SGP40Measurement m;
    check_true(sensor.read(m) && m.voc_raw > 0 && m.voc_raw < 0xFFFF && m.voc_index == 0, "read");
    delay(1000);
    uint16_t raw = 0;
    check_true(sensor.read_raw(raw) && raw > 0 && raw < 0xFFFF, "read_raw");
    delay(1000);
    check_true(sensor.read_raw(raw, 45.0f, 22.5f) && raw > 0 && raw < 0xFFFF, "read_raw_compensated");
    delay(1000);
    int32_t index = -1;
    check_true(sensor.read_voc_index(index) && index >= 0 && index <= 500, "read_voc_index");
    sensor.set_compensation(45.0f, 22.5f);
    delay(1000);
    check_true(sensor.read(m) && m.voc_raw > 0, "set_compensation");
    sensor.clear_compensation();
    sensor.reset_algorithm();
    check_true(sensor.read_voc_index(index) && index == 0, "reset_algorithm");
    delay(1000);
    check_true(sensor.read_word(0x3682) == (int32_t)(serial >> 32), "read_word");
    const uint8_t compensation[4] = {0x80, 0x00, 0x66, 0x66};
    check_true(sensor.write_command(0x260F, compensation, 4), "write_command");
    delay(50);
    check_true(sensor.heater_off(), "heater_off");
    delay(1000);
    check_true(sensor.read_raw(raw) && raw > 0 && raw < 0xFFFF, "after_heater_off");

    Serial.print("===DONE: "); Serial.print(passed); Serial.print(" passed, ");
    Serial.print(failed); Serial.println(" failed===");
}

void loop() {}
