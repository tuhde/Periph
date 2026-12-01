#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "Sgp30.h"

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 400 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);

    stdio_init_all();
    sleep_ms(2000);  // let USB CDC enumerate

    I2CConnectionPicoSDK connection(i2c0, SGP30Minimal::ADDRESS);
    SGP30Full sensor(connection);                            // Create SGP30 driver, (connection)
    check_true(sensor.init(), "init");                       // Read serial ID, Init_air_quality, () → bool

    uint64_t serial = 0;
    check_true(sensor.serial_id(serial) && serial > 0 && serial < (1ULL << 48), "serial_id");
    int32_t features = sensor.feature_set();
    check_true(features >= 0 && (features & 0xF000) == 0, "feature_set");
    bool passed = false;
    check_true(sensor.self_test(passed) && passed, "self_test");
    sensor.init_air_quality();
    SGP30Measurement m;
    check_true(sensor.read(m) && m.co2eq_ppm == 400 && m.tvoc_ppb == 0, "read_init_phase");
    sleep_ms(1000);
    int32_t co2eq = sensor.read_co2eq();
    check_true(co2eq >= 400 && co2eq <= 60000, "read_co2eq");
    sleep_ms(1000);
    int32_t tvoc = sensor.read_tvoc();
    check_true(tvoc >= 0 && tvoc <= 60000, "read_tvoc");
    uint16_t h2 = 0, ethanol = 0;
    check_true(sensor.read_raw(h2, ethanol) && h2 > 0 && h2 < 0xFFFF && ethanol > 0 && ethanol < 0xFFFF, "read_raw");
    uint16_t co2eqBase = 0, tvocBase = 0;
    check_true(sensor.get_baseline(co2eqBase, tvocBase), "get_baseline");
    check_true(sensor.set_baseline(co2eqBase, tvocBase) && sensor.read(m), "set_baseline");
    check_true(sensor.set_humidity(11.57f), "set_humidity");
    float ah = sensor.set_humidity_from_rh(50.0f, 25.0f);
    check_true(ah > 11.0f && ah < 12.0f, "set_humidity_from_rh");
    check_true(sensor.read_word(0x202F) == sensor.feature_set(), "read_word");
    const uint8_t humidityDefault[2] = {0x0B, 0x92};
    check_true(sensor.write_command(0x2061, humidityDefault, 2) && sensor.read(m), "write_command");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
