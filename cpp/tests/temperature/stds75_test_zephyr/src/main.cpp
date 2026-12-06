#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "STDS75.h"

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
    I2CConnectionZephyr connection(i2c_dev, STDS75Minimal::I2C_ADDRESS);

    STDS75Minimal minimal(connection);
    minimal.init();
    STDS75Full sensor(connection);                            // Create STDS75 driver, (connection)
    sensor.init();                                           // Read CONF into the shadow, () → void
    sensor.writeConfig(0x00);
    k_sleep(K_MSEC(150));
    float t = minimal.readTemperature();
    check_true(t >= -40.0f && t <= 125.0f, "temperature_plausible");
    float d = sensor.readRaw() / 256.0f - t;
    check_true(d < 1.0f && d > -1.0f, "raw_matches_temperature");
    check_true(sensor.readConfig() == 0x00, "default_config");
    check_true(sensor.getTos() == 80.0f && sensor.getThys() == 75.0f, "default_limits");

    sensor.setTos(40.5f);
    check_true(sensor.getTos() == 40.5f, "tos_roundtrip");
    sensor.setThys(-10.5f);
    check_true(sensor.getThys() == -10.5f, "thys_roundtrip");
    sensor.setTos(80.0f);
    sensor.setThys(75.0f);

    check_true(sensor.setResolution(12) && sensor.getResolution() == 12 && sensor.conversionTime() == 1.2f, "resolution");
    check_true(!sensor.setResolution(13), "resolution_invalid");
    sensor.setResolution(9);
    check_true(sensor.setFaultTolerance(4) && ((sensor.readConfig() >> 3) & 3) == 2, "fault_tolerance");
    check_true(!sensor.setFaultTolerance(3), "fault_tolerance_invalid");
    sensor.setFaultTolerance(1);
    sensor.setPolarity(true);
    check_true((sensor.readConfig() & 0x04) != 0, "polarity");
    sensor.setPolarity(false);
    sensor.setThermostatMode(true);
    check_true((sensor.readConfig() & 0x02) != 0, "thermostat_mode");
    sensor.setThermostatMode(false);
    check_true(sensor.readConfig() == 0x00, "config_restored");

    sensor.shutdown();
    check_true(sensor.isShutdown(), "shutdown");
    sensor.wake();
    check_true(!sensor.isShutdown(), "wake");
    k_sleep(K_MSEC(150));

    // TOS below ambient makes the alert model active; restoring the defaults clears it.
    sensor.setThys(t - 21.0f);
    sensor.setTos(t - 20.0f);
    check_true(sensor.pollInterrupt(), "poll_interrupt_active");
    sensor.setTos(80.0f);
    sensor.setThys(75.0f);
    check_true(!sensor.pollInterrupt(), "poll_interrupt_clear");

    printk("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
