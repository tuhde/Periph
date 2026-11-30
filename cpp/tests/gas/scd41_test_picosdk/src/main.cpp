#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "Scd41.h"

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}
#define CHECK(c, l) check_true((c), (l))
#define NEAR(v, lo, hi, l) check_true(((v) >= (lo) && (v) <= (hi)), (l))
#define TEST_DELAY_MS(ms) sleep_ms(ms)



int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, 0x62);
    SCD41Full sensor(connection);

    CHECK(sensor.init(), "init");                          // Stop, read serial, start periodic, () → bool
    uint64_t serial = 0;
    CHECK(sensor.serial_number(serial) && serial != 0 && serial < (1ull << 48), "serial_number");
    SCD41Measurement m;
    CHECK(sensor.read(m), "read");
    NEAR(m.co2_ppm, 0.0f, 40000.0f, "read_co2");
    NEAR(m.temperature_c, -20.0f, 60.0f, "read_temperature");
    NEAR(m.humidity_rh, 0.0f, 100.0f, "read_humidity");
    NEAR(sensor.read_co2(), 0.0f, 40000.0f, "read_co2_single");
    NEAR(sensor.read_temperature(), -20.0f, 60.0f, "read_temperature_single");
    NEAR(sensor.read_humidity(), 0.0f, 100.0f, "read_humidity_single");
    bool ready = false;
    CHECK(sensor.data_ready(ready), "data_ready");
    for (int i = 0; i < 60 && sensor.data_ready(ready) && !ready; i++) TEST_DELAY_MS(100);
    CHECK(sensor.read_measurement(m), "read_measurement");
    float offset = sensor.get_temperature_offset();
    CHECK(sensor.set_temperature_offset(5.4f) && sensor.get_temperature_offset() > 5.39f
          && sensor.get_temperature_offset() < 5.41f, "temperature_offset");
    if (offset >= 0.0f) sensor.set_temperature_offset(offset);
    int32_t altitude = sensor.get_altitude();
    CHECK(sensor.set_altitude(321) && sensor.get_altitude() == 321, "altitude");
    if (altitude >= 0) sensor.set_altitude((uint16_t)altitude);
    CHECK(sensor.set_ambient_pressure(101300) && sensor.read(m), "ambient_pressure_read");
    bool asc = false, asc2 = false;
    sensor.get_auto_calibration(asc);
    CHECK(sensor.set_auto_calibration(!asc) && sensor.get_auto_calibration(asc2) && asc2 == !asc, "auto_calibration");
    sensor.set_auto_calibration(asc);
    CHECK(sensor.read_word(0xE4B8) >= 0, "read_word");
    CHECK(sensor.write_word(0xE000, 1013) && sensor.read(m), "write_word");
    CHECK(sensor.stop_periodic() && sensor.start_low_power_periodic() && sensor.read(m), "low_power_read");
    sensor.stop_periodic();
    sensor.measure_single_shot(m);  // discard the first single shot after idle
    CHECK(sensor.measure_single_shot(m) && m.co2_ppm >= 0.0f && m.co2_ppm <= 40000.0f && m.temperature_c >= -20.0f && m.temperature_c <= 60.0f, "single_shot");
    float shotT = 0.0f, shotRh = 0.0f;
    CHECK(sensor.measure_single_shot_rht_only(shotT, shotRh) && shotT >= -20.0f && shotT <= 60.0f && shotRh >= 0.0f && shotRh <= 100.0f, "single_shot_rht_only");
    CHECK(sensor.start_periodic(), "start_periodic");
    bool ok = false;
    CHECK(sensor.self_test(ok) && ok, "self_test");
    CHECK(sensor.reinit() && sensor.read(m), "reinit_read");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
