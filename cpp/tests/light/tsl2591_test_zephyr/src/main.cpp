#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include <math.h>
#include "Tsl2591.h"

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
    I2CConnectionZephyr connection(i2c_dev, Tsl2591Minimal::I2C_ADDRESS);

    Tsl2591Minimal sensor(connection);                     // Create TSL2591 driver, (connection)
    check_true(sensor.init(), "init");                     // Check ID, medium gain, 100 ms, () → bool
    float lx = sensor.read();                              // Read illuminance, () → float lux
    check_true((lx >= 0.0f && lx <= 100000.0f) || sensor.lastError() == Tsl2591Minimal::ERR_SATURATED, "read_lux_in_range");

    Tsl2591Full full(connection);                          // Create TSL2591 Full driver, (connection)
    full.init();
    check_true(full.deviceId() == 0x50, "device_id");      // Read the ID register, () → int
    check_true(full.dataValid(), "data_valid");            // Integration complete, () → bool
    uint16_t ch0 = 0, ch1 = 0;
    check_true(full.readRaw(ch0, ch1), "read_raw");        // Read both channels, (ch0&, ch1&) → bool
    full.setGain(Tsl2591Minimal::GAIN_LOW);                // Set ADC gain, (gain) → bool
    full.setIntegrationTime(Tsl2591Minimal::ATIME_200MS);  // Set integration time, (atime 0–5) → bool
    check_true(full.getGain() == Tsl2591Minimal::GAIN_LOW && full.getIntegrationTime() == Tsl2591Minimal::ATIME_200MS,
               "gain_integration_roundtrip");
    check_true(fabsf(full.integrationTime() - 0.2f) < 1e-4f, "integration_time_s");  // Integration time, () → float s
    full.setIntegrationTime(Tsl2591Minimal::ATIME_100MS);
    int gain = full.autoGain();                            // Auto-gain, (minCount=100, maxCount=30000) → int
    check_true(gain >= 0 && gain <= Tsl2591Minimal::GAIN_MAX, "auto_gain_valid");
    full.setThresholds(0, 65535);                          // Set persist window, (low, high, noPersist=false) → bool
    full.setThresholds(0, 65535, true);                    // Set no-persist window, (low, high, noPersist=true) → bool
    check_true(full.setPersistence(3), "set_persistence"); // Persist filter, (cycles 0–60) → bool
    full.forceInterrupt();                                 // Force an interrupt, () → bool
    check_true(full.status().aint, "force_interrupt_status");  // Decoded status, () → Status
    full.clearInterrupt(false, true);                      // Clear interrupts, (noPersist=false, both=false) → bool
    Tsl2591Full::Status st = full.status();
    check_true(!st.aint && !st.npintr, "clear_interrupt_status");
    check_true(full.pollInterrupt() == 0, "poll_interrupt_none");  // Pending sources, () → uint8_t
    full.disable();                                        // Power down, () → bool
    full.enable();                                         // Power up, () → bool
    check_true(full.readRaw(ch0, ch1), "enable_reads");
    check_true(full.reset() && full.getGain() == Tsl2591Minimal::GAIN_MEDIUM, "reset_defaults");  // Reset the chip, () → bool

    printk("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
