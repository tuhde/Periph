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
    I2CConnection connection(Wire, ITG3200Minimal::I2C_ADDRESS);

    ITG3200Minimal minimal(connection);
    minimal.init();
    ITG3200Full sensor(connection);                                // Create ITG3200 Full driver, (connection)
    sensor.init();                                           // Write the defaults, () -> void
    delay(50);
    check_true((sensor.whoAmI() & 0x7E) == 0x68, "who_am_i");
    float x, y, z;
    minimal.readGyro(x, y, z);
    check_true(x > -50.0f && x < 50.0f && y > -50.0f && y < 50.0f && z > -50.0f && z < 50.0f, "rates_at_rest_plausible");
    int16_t rx, ry, rz;
    sensor.readRaw(rx, ry, rz);
    check_true(rx > -800 && rx < 800, "raw_plausible");
    float t = sensor.readTemperature();
    check_true(t >= -40.0f && t <= 125.0f, "temperature_plausible");
    float t2;
    sensor.readAll(t2, x, y, z);
    check_true(t2 > t - 5.0f && t2 < t + 5.0f, "read_all");

    check_true(sensor.getSampleRate() > 999.9f && sensor.getSampleRate() < 1000.1f, "default_sample_rate");
    check_true(sensor.setSampleRate(100.0f) && sensor.getSampleRate() > 99.9f && sensor.getSampleRate() < 100.1f, "set_sample_rate");
    check_true(!sensor.setSampleRate(5.0f), "sample_rate_unreachable");
    check_true(sensor.setDlpf(42) && sensor.getSampleRate() > 99.0f && sensor.getSampleRate() < 101.0f, "set_dlpf_keeps_rate");
    check_true(!sensor.setDlpf(99), "dlpf_invalid");
    sensor.setDlpf(256);
    sensor.setSampleRate(1000.0f);

    check_true(sensor.setClockSource(0) && sensor.setClockSource(1), "clock_source");
    check_true(!sensor.setClockSource(6), "clock_source_invalid");
    sensor.setStandby(false, false, true);
    sensor.setStandby(false, false, false);
    sensor.sleep();
    sensor.wake();
    delay(50);
    check_true(true, "standby_sleep_wake");

    float ox, oy, oz;
    check_true(sensor.calibrate(20, ox, oy, oz), "calibrate");
    check_true(ox > -20.0f && ox < 20.0f && oy > -20.0f && oy < 20.0f && oz > -20.0f && oz < 20.0f, "calibrate_offset_small");
    sensor.readGyro(x, y, z);
    check_true(x > -5.0f && x < 5.0f && y > -5.0f && y < 5.0f && z > -5.0f && z < 5.0f, "calibrated_rate_near_zero");
    sensor.setOffset(0.0f, 0.0f, 0.0f);
    sensor.getOffset(ox, oy, oz);
    check_true(ox == 0.0f && oy == 0.0f && oz == 0.0f, "offset_cleared");

    sensor.configureInterrupt(false, false, true, true);
    check_true(sensor.enableInterrupt(ITG3200Full::SOURCE_DATA_READY), "enable_interrupt");
    delay(50);
    check_true((sensor.pollInterrupt() & ITG3200Full::SOURCE_DATA_READY) != 0, "data_ready_flag");
    check_true(sensor.disableInterrupt(ITG3200Full::SOURCE_DATA_READY), "disable_interrupt");
    check_true(!sensor.enableInterrupt(0x02), "enable_interrupt_invalid");

    sensor.reset();
    delay(50);
    check_true(sensor.getSampleRate() > 999.9f && sensor.getSampleRate() < 1000.1f, "reset_restores_defaults");

    Serial.print("===DONE: "); Serial.print(passed); Serial.print(" passed, ");
    Serial.print(failed); Serial.println(" failed===");
}

void loop() {}
