#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "PCF8573.h"

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);

    stdio_init_all();
    sleep_ms(2000);  // let USB CDC enumerate

    I2CConnectionPicoSDK connection(i2c0, PCF8573Minimal::I2C_ADDRESS);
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

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
