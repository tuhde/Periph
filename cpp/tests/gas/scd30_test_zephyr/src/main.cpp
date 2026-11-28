#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "Scd30.h"

#ifndef SCD30_I2C_NODE
#define SCD30_I2C_NODE DT_NODELABEL(i2c0)
#endif
#ifndef SCD30_ADDR
#define SCD30_ADDR 0x61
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
    const struct device *i2c_dev = DEVICE_DT_GET(SCD30_I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, SCD30_ADDR);
    SCD30Full sensor(connection);

    CHECK(sensor.init(), "init");                          // Read firmware/interval, start measuring, () → bool
    uint8_t fw_major = 0, fw_minor = 0;
    CHECK(sensor.firmware_version(fw_major, fw_minor), "firmware_version");
    SCD30Measurement m;
    CHECK(sensor.read(m), "read");
    NEAR(m.co2_ppm, 0.0f, 40000.0f, "read_co2");
    NEAR(m.temperature_c, -20.0f, 60.0f, "read_temperature");
    NEAR(m.humidity_rh, 0.0f, 100.0f, "read_humidity");
    NEAR(sensor.read_co2(), 0.0f, 40000.0f, "read_co2_single");
    NEAR(sensor.read_temperature(), -20.0f, 60.0f, "read_temperature_single");
    NEAR(sensor.read_humidity(), 0.0f, 100.0f, "read_humidity_single");
    bool ready = false;
    CHECK(sensor.data_ready(ready), "data_ready");
    for (int i = 0; i < 40 && sensor.data_ready(ready) && !ready; i++) TEST_DELAY_MS(100);
    CHECK(sensor.read_measurement(m), "read_measurement");
    int32_t interval = sensor.get_interval();
    CHECK(sensor.set_interval(3) && sensor.get_interval() == 3, "interval");
    if (interval >= 2) sensor.set_interval((uint16_t)interval);
    bool asc = false, asc2 = false;
    sensor.get_auto_calibration(asc);
    CHECK(sensor.set_auto_calibration(!asc) && sensor.get_auto_calibration(asc2) && asc2 == !asc, "auto_calibration");
    sensor.set_auto_calibration(asc);
    int32_t frc = sensor.get_forced_calibration();
    CHECK(frc >= 400 && frc <= 2000, "forced_calibration");
    float offset = sensor.get_temperature_offset();
    CHECK(sensor.set_temperature_offset(1.23f) && sensor.get_temperature_offset() > 1.225f
          && sensor.get_temperature_offset() < 1.235f, "temperature_offset");
    if (offset >= 0.0f) sensor.set_temperature_offset(offset);
    int32_t altitude = sensor.get_altitude();
    CHECK(sensor.set_altitude(321) && sensor.get_altitude() == 321, "altitude");
    if (altitude >= 0) sensor.set_altitude((uint16_t)altitude);
    CHECK(sensor.read_word(0x4600) == sensor.get_interval(), "read_word");
    CHECK(sensor.write_word(0x4600, (uint16_t)(interval >= 2 ? interval : 2)) && sensor.get_interval() >= 2, "write_word");
    CHECK(sensor.stop() && sensor.start(101300) && sensor.read(m), "start_pressure_read");
    CHECK(sensor.start(), "start");
    CHECK(sensor.soft_reset() && sensor.read(m), "soft_reset_read");

    printk("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
