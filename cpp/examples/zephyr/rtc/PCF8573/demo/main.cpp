#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "PCF8573.h"

#define I2C_NODE DT_NODELABEL(i2c0)

// Minute alarm clock: checks the power-fail flag and sets the clock if it is
// set, prints the time for 10 s, arms an alarm for the next full minute
// (hours and minutes only) and reports it when COMP fires, then rounds the
// time with adjustTime and restarts the seconds with resetPrescaler.

static volatile uint8_t pendingFlags = 0;

static void onAlarm(uint8_t flags) {
    pendingFlags |= flags;
}

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    I2CConnectionZephyr connection(i2c_dev, PCF8573Minimal::I2C_ADDRESS);

    PCF8573Full rtc(connection);                             // Create PCF8573 Full driver, (connection)

    // --- Has the clock kept time? ---
    // POWF is latched after a power failure; the counters are undefined then.
    bool failed = rtc.powerFailed();                         // Read power-fail flag, () → bool
    printk("power failed: %d\n", failed);
    if (failed) {
        rtc.setTime({1, 1, 0, 0});                           // Write clock, (Time {month, day, hour, minute}) → bool
        PCF8573Full::Flags f;
        rtc.readFlags(f);                                    // Read flags byte, () → Flags
        printk("clock set to 01-01 00:00, flags noda %d comp %d powf %d sec %d min %d\n",
            f.noda, f.comp, f.powf, f.secLevel, f.minLevel);
    }

    // --- Show the time ---
    // The chip has no seconds register, so the minute changes without warning.
    PCF8573Minimal::Time t;
    for (int i = 0; i < 10; ++i) {
        rtc.getTime(t);                                      // Read clock, () → Time
        printk("%02u-%02u %02u:%02u\n", t.month, t.day, t.hour, t.minute);
        k_sleep(K_MSEC(1000));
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
    printk("alarm set for %02u:%02u\n", alarm.hour, alarm.minute);

    rtc.onInterrupt(onAlarm);                                // Subscribe to alarms, (callback, intPin=nullptr) → void
    bool fired = false;
    for (int i = 0; i < 130 && !fired; ++i) {
        fired = pendingFlags != 0 || rtc.pollInterrupt();    // Poll & clear COMP, () → bool
        k_sleep(K_MSEC(500));
    }
    rtc.offInterrupt();                                      // Unsubscribe, () → void
    rtc.getTime(t);                                          // Read clock, () → Time
    if (fired) printk("ALARM at %02u:%02u\n", t.hour, t.minute);
    else printk("no alarm within 65 s\n");
    printk("alarm flag now: %d\n", rtc.alarmFlag());         // Read alarm flag, () → bool
    rtc.clearAlarmFlag();                                    // Clear alarm flag, () → void

    // --- Trim the time ---
    // adjustTime rounds to the nearest minute; resetPrescaler restarts the
    // seconds at 0 (call it on a known second boundary).
    rtc.adjustTime();                                        // Round to the nearest minute, () → void
    rtc.resetPrescaler();                                    // Restart the seconds, () → void
    rtc.getTime(t);                                          // Read clock, () → Time
    printk("after adjust: %02u-%02u %02u:%02u\n", t.month, t.day, t.hour, t.minute);

    // --- Leap day ---
    // There is no year register: in a leap year write 29 February yourself
    // on 28 February before midnight. Here only the current day is rewritten.
    rtc.setDay(t.day);                                       // Write days counter, (day 1–31) → bool
    rtc.clearPowerFailed();                                  // Clear power-fail flag, () → void
    printk("done\n");
    return 0;
}
