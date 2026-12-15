#include <zephyr/kernel.h>
#include <string.h>
#include <math.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "Si4703.h"

#ifndef Si4703_I2C_NODE
#define Si4703_I2C_NODE DT_NODELABEL(i2c0)
#endif
#ifndef Si4703_ADDR
#define Si4703_ADDR 0x10
#endif

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printk("PASS %s\n", label); passed++; }
    else       { printk("FAIL %s\n", label); failed++; }
}

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(Si4703_I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, Si4703_ADDR);
    Si4703Full fm(connection, 100.0f, 8);                                // Create Si4703 driver, (connection, frequency_mhz=100.0, volume=8, crystal_oscillator=false) → Si4703Full
                                                                         // runs the initialization sequence (about 0.3 s) and tunes; check fm.found()

    check_true(fm.found(), "found");                                     // Initialization check, () → bool
    uint8_t part_dev, part_rev, part_fw;
    fm.part_info(part_dev, part_rev, part_fw);                           // Part identification, (device, revision, firmware) → void
    check_true(part_dev == 1 || part_dev == 9, "part_info device is Si4702 or Si4703");
    float f = fm.frequency();                                            // Read tuned frequency, () → float MHz
    check_true(f > 99.8f && f < 100.2f, "frequency near 100.0 MHz");
    fm.set_frequency(97.5f);                                             // Tune to frequency, (frequency_mhz) → bool
    f = fm.frequency();
    check_true(f > 97.3f && f < 97.7f, "set_frequency: frequency near 97.5 MHz");
    fm.set_volume(10);                                                   // Set volume, (level) → void
    check_true(fm.signal_strength() <= 75, "signal_strength in range");  // Read RSSI, () → uint8_t
    fm.mute(true);                                                       // Mute, (enable) → void
    fm.mute(false);
    float next;
    fm.seek(true, next);                                                 // Seek next station, (up, frequency_mhz) → bool
    check_true(true, "seek: returns without hang");
    fm.set_mono(true);
    fm.set_mono(false);
    fm.configure_seek(25, 4, 8);
    check_true(fm.poll_interrupt() <= 3, "poll_interrupt callable");
    fm.standby(true);                                                    // Power down, (enable) → void
    fm.standby(false);
    f = fm.frequency();
    check_true(f > 87.4f && f < 108.1f, "standby/wake: frequency still valid");

    printk("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
