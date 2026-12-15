#include <stdio.h>
#include <string.h>
#include <math.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "Si4703.h"

int passed = 0;
int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static void check_near(float v, float lo, float hi, const char *label) {
    if (v >= lo && v <= hi) { printf("PASS %s\n", label); passed++; }
    else { printf("FAIL %s: %.4f not in [%.4f, %.4f]\n", label, (double)v, (double)lo, (double)hi); failed++; }
}

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, 0x10);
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
    while (1) sleep_ms(1000);
    return 0;
}
