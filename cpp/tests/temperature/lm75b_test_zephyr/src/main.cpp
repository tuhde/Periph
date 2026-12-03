#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "LM75B.h"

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
    I2CConnectionZephyr connection(i2c_dev, LM75BMinimal::I2C_ADDRESS);

    LM75BMinimal minimal(connection);
    minimal.init();
    LM75BFull sensor(connection);                            // Create LM75B driver, (connection)
    sensor.init();                                           // Read Conf into the shadow, () → void
    sensor.writeConfig(0x00);
    k_sleep(K_MSEC(150));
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
    k_sleep(K_MSEC(150));

    // Tos below ambient makes the OS model active; restoring the defaults clears it.
    sensor.setThyst(t - 21.0f);
    sensor.setTos(t - 20.0f);
    check_true(sensor.pollInterrupt(), "poll_interrupt_active");
    sensor.setTos(80.0f);
    sensor.setThyst(75.0f);
    check_true(!sensor.pollInterrupt(), "poll_interrupt_clear");

    printk("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
