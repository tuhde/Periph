#include <Wire.h>
#include <Periph.h>

#ifndef TEST_SDA
#define TEST_SDA 8
#endif
#ifndef TEST_SCL
#define TEST_SCL 9
#endif
#ifndef TEST_I2C_FREQ
#define TEST_I2C_FREQ 100000
#endif

I2CConnection connection(Wire, 0x38);
I2CConnection connectionMsb(Wire, 0x39);
I2CConnection ara(Wire, 0x18);
VEML6070Full sensor(connection, connectionMsb, &ara);

static int passed = 0;
static int failed = 0;

static void check_true(const char* label, bool condition) {
    if (condition) {
        Serial.print("PASS "); Serial.println(label);
        passed++;
    } else {
        Serial.print("FAIL "); Serial.println(label);
        failed++;
    }
}
#define CHECK(c, l) check_true((l), (c))
#define NEAR(v, lo, hi, l) check_true((l), ((v) >= (lo) && (v) <= (hi)))
#define TEST_DELAY_MS(ms) delay(ms)

void setup() {
    Serial.begin(115200);
    delay(2000);

    Wire.begin(TEST_SDA, TEST_SCL, TEST_I2C_FREQ);

    CHECK(sensor.init(), "init");                           // Clear ACK, start at 1T, () → bool
    CHECK(sensor.command() == 0x06, "init_command");
    CHECK(sensor.getIntegrationTime() == 1.0f, "integration_time_default");
    CHECK(fabsf(sensor.refreshTime(300.0f) - 0.125f) < 1e-6f, "refresh_time_300k");
    TEST_DELAY_MS(250);
    uint16_t steps = 0;
    CHECK(sensor.readUva(steps), "read_uva");               // Read UVA, (steps&) → bool
    float irradiance = -1.0f;
    CHECK(sensor.readIrradiance(irradiance, 300.0f), "read_irradiance");
    NEAR(irradiance, 0.0f, 2000.0f, "read_irradiance_range");
    CHECK(sensor.setIntegrationTime(0.5f) && sensor.getIntegrationTime() == 0.5f, "integration_time_0.5");
    CHECK(sensor.setIntegrationTime(2.0f) && sensor.getIntegrationTime() == 2.0f, "integration_time_2");
    CHECK(sensor.setIntegrationTime(4.0f) && sensor.getIntegrationTime() == 4.0f, "integration_time_4");
    CHECK(sensor.setIntegrationTime(1.0f) && sensor.getIntegrationTime() == 1.0f, "integration_time_1");
    CHECK(!sensor.setIntegrationTime(3.0f), "integration_time_invalid");
    TEST_DELAY_MS(250);
    CHECK(sensor.readUva(steps), "read_uva_after_it");
    CHECK(sensor.shutdown() && (sensor.command() & 0x01) == 0x01, "shutdown_bit");
    CHECK(sensor.wake() && sensor.command() == 0x06, "wake_bit");
    CHECK(sensor.setAck(true, 145) && sensor.command() == 0x36, "set_ack_145");
    CHECK(sensor.disableInterrupt() && sensor.command() == 0x16, "disable_interrupt");
    CHECK(sensor.enableInterrupt(102) && sensor.command() == 0x26, "enable_interrupt_102");
    int p = sensor.pollInterrupt();
    CHECK(p == 0 || p == 1, "poll_interrupt_value");
    CHECK(sensor.disableInterrupt(), "disable_interrupt_final");
    CHECK(sensor.pollInterrupt() == 0, "poll_interrupt_released");
    TEST_DELAY_MS(250);
    CHECK(sensor.readUva(steps), "read_uva_final");


    Serial.print("===DONE: ");
    Serial.print(passed); Serial.print(" passed, ");
    Serial.print(failed); Serial.println(" failed===");
}

void loop() {
    delay(1000);
}
