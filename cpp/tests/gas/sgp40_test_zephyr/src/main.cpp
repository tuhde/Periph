#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "Sgp40.h"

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
    I2CConnectionZephyr connection(i2c_dev, SGP40Minimal::ADDRESS);
    SGP40Full sensor(connection);                            // Create SGP40 driver, (connection)
    check_true(sensor.init(), "init");                       // Read serial number, () → bool

    uint64_t serial = 0;
    check_true(sensor.serial_number(serial) && serial > 0 && serial < (1ULL << 48), "serial_number");
    bool passed = false;
    check_true(sensor.self_test(passed) && passed, "self_test");
    SGP40Measurement m;
    check_true(sensor.read(m) && m.voc_raw > 0 && m.voc_raw < 0xFFFF && m.voc_index == 0, "read");
    k_sleep(K_MSEC(1000));
    uint16_t raw = 0;
    check_true(sensor.read_raw(raw) && raw > 0 && raw < 0xFFFF, "read_raw");
    k_sleep(K_MSEC(1000));
    check_true(sensor.read_raw(raw, 45.0f, 22.5f) && raw > 0 && raw < 0xFFFF, "read_raw_compensated");
    k_sleep(K_MSEC(1000));
    int32_t index = -1;
    check_true(sensor.read_voc_index(index) && index >= 0 && index <= 500, "read_voc_index");
    sensor.set_compensation(45.0f, 22.5f);
    k_sleep(K_MSEC(1000));
    check_true(sensor.read(m) && m.voc_raw > 0, "set_compensation");
    sensor.clear_compensation();
    sensor.reset_algorithm();
    check_true(sensor.read_voc_index(index) && index == 0, "reset_algorithm");
    k_sleep(K_MSEC(1000));
    check_true(sensor.read_word(0x3682) == (int32_t)(serial >> 32), "read_word");
    const uint8_t compensation[4] = {0x80, 0x00, 0x66, 0x66};
    check_true(sensor.write_command(0x260F, compensation, 4), "write_command");
    k_sleep(K_MSEC(50));
    check_true(sensor.heater_off(), "heater_off");
    k_sleep(K_MSEC(1000));
    check_true(sensor.read_raw(raw) && raw > 0 && raw < 0xFFFF, "after_heater_off");

    printk("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
