#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "PCF8573.h"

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
    I2CConnectionZephyr connection(i2c_dev, PCF8573Minimal::I2C_ADDRESS);
    PCF8573Minimal rtc(connection);                          // Create PCF8573 driver, (connection)

    check_true(rtc.setTime({9, 23, 12, 0}), "set_time");     // Write clock, (Time {month, day, hour, minute}) → bool
    PCF8573Minimal::Time t;
    rtc.getTime(t);                                          // Read clock, () → Time
    check_true(t.month == 9 && t.day == 23 && t.hour == 12 && t.minute == 0, "time_roundtrip");

    PCF8573Full rtc_full(connection);                        // Create PCF8573 Full driver, (connection)
    check_true(!rtc_full.powerFailed(), "power_failed_clear_after_set_time");  // Read power-fail flag, () → bool

    check_true(rtc_full.setAlarm({12, 31, 6, 15}), "set_alarm");  // Write alarm, (Time) → bool
    PCF8573Minimal::Time a;
    rtc_full.getAlarm(a);                                    // Read alarm, () → Time
    check_true(a.month == 12 && a.day == 31 && a.hour == 6 && a.minute == 15, "alarm_roundtrip");
    PCF8573Full::Flags f;
    rtc_full.setCompareDate(false);                          // Select date compare, (compareDate) → void
    rtc_full.readFlags(f);                                   // Read flags byte, () → Flags
    check_true(f.noda, "noda_set");
    rtc_full.setCompareDate(true);
    rtc_full.readFlags(f);
    check_true(!f.noda, "noda_reset");
    rtc_full.clearAlarmFlag();                               // Clear alarm flag, () → void
    check_true(!rtc_full.alarmFlag(), "alarm_flag_clear");   // Read alarm flag, () → bool

    check_true(rtc_full.setDay(29), "set_day");              // Write days counter, (day 1–31) → bool
    rtc_full.getTime(t);
    check_true(t.day == 29, "set_day_readback");
    rtc_full.clearPowerFailed();                             // Clear power-fail flag, () → void
    rtc_full.getTime(t);
    check_true(t.month == 9 && t.day == 29, "time_kept_after_clear_power_failed");
    rtc_full.resetPrescaler();                               // Restart the seconds, () → void

    printk("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
