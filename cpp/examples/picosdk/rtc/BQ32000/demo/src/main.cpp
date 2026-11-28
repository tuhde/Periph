#include <stdio.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "BQ32000.h"

static void out(const char* fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    vprintf(fmt, ap);
    va_end(ap);
}
static void pause_ms(unsigned ms) { sleep_ms(ms); }

static void print_dt(const BQ32000Minimal::DateTime& dt) {
    out("%04u-%02u-%02u %02u:%02u:%02u\n", (unsigned)dt.year, (unsigned)dt.month, (unsigned)dt.day,
        (unsigned)dt.hour, (unsigned)dt.minute, (unsigned)dt.second);
}

// Build with -DSUPERCAP=1 to enable the trickle charger (only with a supercap on VBACK).
#ifndef SUPERCAP
#define SUPERCAP 0
#endif

// Build-host time from __DATE__ ("Nov 28 2026") and __TIME__ ("14:30:00").
static BQ32000Minimal::DateTime host_time() {
    static const char months[] = "JanFebMarAprMayJunJulAugSepOctNovDec";
    const char* d = __DATE__;
    const char* t = __TIME__;
    BQ32000Minimal::DateTime dt;
    int m = 0;
    while (m < 12 && strncmp(months + 3 * m, d, 3) != 0) m++;
    dt.month = (uint8_t)(m + 1);
    dt.day = (uint8_t)((d[4] == ' ' ? 0 : d[4] - '0') * 10 + (d[5] - '0'));
    dt.year = (uint16_t)atoi(d + 7);
    dt.hour = (uint8_t)((t[0] - '0') * 10 + (t[1] - '0'));
    dt.minute = (uint8_t)((t[3] - '0') * 10 + (t[4] - '0'));
    dt.second = (uint8_t)((t[6] - '0') * 10 + (t[7] - '0'));
    // Sakamoto's day-of-week, 0 = Sunday.
    static const int k[] = {0, 3, 2, 5, 0, 3, 5, 1, 4, 6, 2, 4};
    int y = dt.year - (dt.month < 3 ? 1 : 0);
    dt.weekday = (uint8_t)((y + y / 4 - y / 100 + y / 400 + k[dt.month - 1] + dt.day) % 7);
    return dt;
}

static void show(BQ32000Full& rtc) {
    BQ32000Minimal::DateTime dt;
    rtc.getDatetime(dt);                                                // Read calendar clock, () → DateTime
    print_dt(dt);
}

static void run(BQ32000Full& rtc) {
    // --- Is the stored time valid? ---
    // OF is always set after the very first power-up and after any oscillator dropout. Then
    // the oscillator is force-started (STOP 1 → 0) and the clock seeded from the build-host
    // time; setDatetime also clears OF.
    bool failed = rtc.oscillatorFailed();                               // Query oscillator-fail flag, () → bool
    out("oscillator_failed: %d\n", failed ? 1 : 0);
    if (failed) {
        rtc.stopOscillator();                                           // Stop the oscillator, () → void
        rtc.startOscillator();                                          // Start the oscillator, () → void
        rtc.setDatetime(host_time());                                   // Write calendar clock, (DateTime) → bool
        out("clock seeded from build-host time\n");
    }

    // --- Watch it tick ---
    for (int i = 0; i < 10; i++) {
        show(rtc);
        pause_ms(1000);
    }

    // --- Trim the crystal ---
    // +12.2 ppm slows the clock by the nearest step (6 × 2.03 ppm = +12.21 ppm). Verify the
    // direction with a frequency counter on the 1 Hz output.
    rtc.setCalibration(12.2f);                                          // Set calibration, (ppm −126.5…+63.5) → bool
    out("calibration: %.2f ppm\n", (double)rtc.getCalibration());       // Read calibration, () → float ppm

    // --- 1 Hz calibration signal on IRQ for 5 s ---
    // Connect a frequency counter or scope to IRQ (pull-up to VCC). The 1 Hz output includes
    // the ppm adjustment; 512 Hz would not.
    rtc.setCalibrationOutput(1);                                        // Output test signal on IRQ, (hz 512|1|0=off) → bool
    pause_ms(5000);
    rtc.setCalibrationOutput(0);                                        // Turn the test signal off, (0) → bool

    // --- Optional: charge a supercap ---
#if SUPERCAP
    rtc.enableTrickleCharge();                                          // Enable trickle charger, (fetBypass=false) → void
    out("trickle charger enabled (supercap)\n");
#endif

    // --- Backup switchover ---
    // Manual step: disconnect VCC for a few seconds while VBACK (coin cell or supercap) stays
    // connected, then reconnect it. The clock keeps running; wait > 1 s after VCC returns
    // before trusting the registers.
    out("disconnect VCC briefly now, then reconnect it ...\n");
    pause_ms(16100);
    show(rtc);
}

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 400 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    stdio_init_all();
    sleep_ms(2000);  // let USB CDC enumerate
    I2CConnectionPicoSDK connection(i2c0, BQ32000Minimal::I2C_ADDRESS); // Create I²C connection, (i2c, addr=0x68)
    BQ32000Full rtc(connection);                                        // Create BQ32000 Full driver, (connection)
    run(rtc);
    return 0;
}
