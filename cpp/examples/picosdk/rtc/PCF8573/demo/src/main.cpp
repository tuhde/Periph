#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "PCF8573.h"

// Minute alarm clock: checks the power-fail flag and sets the clock if it is
// set, prints the time for 10 s, arms an alarm for the next full minute
// (hours and minutes only) and reports it when COMP fires, then rounds the
// time with adjustTime and restarts the seconds with resetPrescaler.

static volatile uint8_t pendingFlags = 0;

static void onAlarm(uint8_t flags) {
    pendingFlags |= flags;
}

int main(void) {
    stdio_init_all();
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, PCF8573Minimal::I2C_ADDRESS);

    PCF8573Full rtc(connection);                             // Create PCF8573 Full driver, (connection)

    // --- Has the clock kept time? ---
    // POWF is latched after a power failure; the counters are undefined then.
    bool failed = rtc.powerFailed();                         // Read power-fail flag, () → bool
    printf("power failed: %d\n", failed);
    if (failed) {
        rtc.setTime({1, 1, 0, 0});                           // Write clock, (Time {month, day, hour, minute}) → bool
        PCF8573Full::Flags f;
        rtc.readFlags(f);                                    // Read flags byte, () → Flags
        printf("clock set to 01-01 00:00, flags noda %d comp %d powf %d sec %d min %d\n",
            f.noda, f.comp, f.powf, f.secLevel, f.minLevel);
    }

    // --- Show the time ---
    // The chip has no seconds register, so the minute changes without warning.
    PCF8573Minimal::Time t;
    for (int i = 0; i < 10; ++i) {
        rtc.getTime(t);                                      // Read clock, () → Time
        printf("%02u-%02u %02u:%02u\n", t.month, t.day, t.hour, t.minute);
        sleep_ms(1000);
    }

    // --- Alarm at the next full minute ---
    // With NODA set only hours and minutes are compared; COMP is set 4 ms
    // after the minute counter advances and stays set until cleared.
    rtc.getTime(t);                                          // Read clock, () → Time
    PCF8573Minimal::Time alarm = t;
    alarm.minute = (uint8_t)((t.minute + 1) % 60);
    if (alarm.minute == 0) alarm.hour = (uint8_t)((t.hour + 1) % 24);
    rtc.clearAlarmFlag();                                    // Clear alarm flag, () → void
    rtc.setAlarm(alarm);                                     // Write alarm, (Time) → bool
    rtc.setCompareDate(false);                               // Select date compare, (compareDate) → void
    rtc.getAlarm(alarm);                                     // Read alarm, () → Time
    printf("alarm set for %02u:%02u\n", alarm.hour, alarm.minute);

    rtc.onInterrupt(onAlarm);                                // Subscribe to alarms, (callback, intPin=nullptr) → void
    bool fired = false;
    for (int i = 0; i < 130 && !fired; ++i) {
        fired = pendingFlags != 0 || rtc.pollInterrupt();    // Poll & clear COMP, () → bool
        sleep_ms(500);
    }
    rtc.offInterrupt();                                      // Unsubscribe, () → void
    rtc.getTime(t);                                          // Read clock, () → Time
    if (fired) printf("ALARM at %02u:%02u\n", t.hour, t.minute);
    else printf("no alarm within 65 s\n");
    printf("alarm flag now: %d\n", rtc.alarmFlag());         // Read alarm flag, () → bool
    rtc.clearAlarmFlag();                                    // Clear alarm flag, () → void

    // --- Trim the time ---
    // adjustTime rounds to the nearest minute; resetPrescaler restarts the
    // seconds at 0 (call it on a known second boundary).
    rtc.adjustTime();                                        // Round to the nearest minute, () → void
    rtc.resetPrescaler();                                    // Restart the seconds, () → void
    rtc.getTime(t);                                          // Read clock, () → Time
    printf("after adjust: %02u-%02u %02u:%02u\n", t.month, t.day, t.hour, t.minute);

    // --- Leap day ---
    // There is no year register: in a leap year write 29 February yourself
    // on 28 February before midnight. Here only the current day is rewritten.
    rtc.setDay(t.day);                                       // Write days counter, (day 1–31) → bool
    rtc.clearPowerFailed();                                  // Clear power-fail flag, () → void
    printf("done\n");
    return 0;
}
