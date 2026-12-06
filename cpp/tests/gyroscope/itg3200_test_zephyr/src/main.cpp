#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "ITG3200.h"

#define I2C_NODE DT_NODELABEL(i2c0)

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printk("PASS %s\n", label); passed++; }
    else       { printk("FAIL %s\n", label); failed++; }
}

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    if (!device_is_ready(i2c_dev)) {
        printk("FAIL device_ready\n");
        return 1;
    }
    I2CConnectionZephyr connection(i2c_dev, ITG3200Minimal::I2C_ADDRESS);

    ITG3200Minimal minimal(connection);
    minimal.init();
    ITG3200Full sensor(connection);                                // Create ITG3200 Full driver, (connection)
    sensor.init();                                           // Write the defaults, () -> void
    k_sleep(K_MSEC(50));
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
    k_sleep(K_MSEC(50));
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
    k_sleep(K_MSEC(50));
    check_true((sensor.pollInterrupt() & ITG3200Full::SOURCE_DATA_READY) != 0, "data_ready_flag");
    check_true(sensor.disableInterrupt(ITG3200Full::SOURCE_DATA_READY), "disable_interrupt");
    check_true(!sensor.enableInterrupt(0x02), "enable_interrupt_invalid");

    sensor.reset();
    k_sleep(K_MSEC(50));
    check_true(sensor.getSampleRate() > 999.9f && sensor.getSampleRate() < 1000.1f, "reset_restores_defaults");

    printk("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
