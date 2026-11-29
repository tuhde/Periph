#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "Scd40.h"

#ifndef SCD40_I2C_NODE
#define SCD40_I2C_NODE DT_NODELABEL(i2c0)
#endif
#ifndef SCD40_ADDR
#define SCD40_ADDR 0x62
#endif

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printk("PASS %s\n", label); passed++; }
    else       { printk("FAIL %s\n", label); failed++; }
}
#define CHECK(c, l) check_true((c), (l))
#define NEAR(v, lo, hi, l) check_true(((v) >= (lo) && (v) <= (hi)), (l))
#define TEST_DELAY_MS(ms) k_sleep(K_MSEC(ms))



int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(SCD40_I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, SCD40_ADDR);
    SCD40Full sensor(connection);

    CHECK(sensor.init(), "init");                          // Stop, read serial, start periodic, () → bool
    uint64_t serial = 0;
    CHECK(sensor.serial_number(serial) && serial != 0 && serial < (1ull << 48), "serial_number");
    SCD40Measurement m;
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
    CHECK(sensor.start_periodic(), "start_periodic");
    bool ok = false;
    CHECK(sensor.self_test(ok) && ok, "self_test");
    CHECK(sensor.reinit() && sensor.read(m), "reinit_read");

    printk("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
