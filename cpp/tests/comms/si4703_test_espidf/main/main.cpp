// Auto-generated ESP-IDF test for Si4703.
// Mirrors the Zephyr test for Si4703; prints PASS/FAIL and exits.

#include <stdio.h>
#include <string.h>
#include <math.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Si4703.h"

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static void check_near(float val, float lo, float hi, const char *label) {
    if (val >= lo && val <= hi) { printf("PASS %s\n", label); passed++; }
    else { printf("FAIL %s: %.4f not in [%.4f, %.4f]\n",
                  label, (double)val, (double)lo, (double)hi); failed++; }
}

static void check_eq_u8(uint8_t val, uint8_t expected, const char *label) {
    if (val == expected) { printf("PASS %s\n", label); passed++; }
    else { printf("FAIL %s: 0x%02X != 0x%02X\n", label, val, expected); failed++; }
}


extern "C" void app_main(void) {
    i2c_master_bus_config_t bus_cfg = {};
    bus_cfg.i2c_port = I2C_NUM_0;
    bus_cfg.sda_io_num = static_cast<gpio_num_t>(21);
    bus_cfg.scl_io_num = static_cast<gpio_num_t>(22);
    bus_cfg.clk_source = I2C_CLK_SRC_DEFAULT;
    bus_cfg.glitch_ignore_cnt = 7;
    bus_cfg.flags.enable_internal_pullup = true;
    i2c_master_bus_handle_t bus;
    i2c_new_master_bus(&bus_cfg, &bus);

    i2c_device_config_t dev_cfg = {};
    dev_cfg.dev_addr_length = I2C_ADDR_BIT_LEN_7;
    dev_cfg.device_address = 0x10;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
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

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
