#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "PCF8573.h"

static void onAlarm(uint8_t flags) {
    printf("alarm, flags=0x%02X\n", flags);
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
                                                             // no bus access in the constructor

    rtc.setTime({9, 23, 14, 30});                            // Write clock, (Time {month 1–12, day 1–31, hour 0–23, minute 0–59}) → bool
                                                             // one execute-address write, then prescaler reset; clears POWF
    PCF8573Minimal::Time now;
    rtc.getTime(now);                                        // Read clock, () → Time
                                                             // no seconds, weekday or year on this chip
    bool failed = rtc.powerFailed();                         // Read power-fail flag, () → bool
                                                             // latched; the counters are undefined after a power failure
    rtc.clearPowerFailed();                                  // Clear power-fail flag, () → void
                                                             // rewrites the time counter unchanged
    PCF8573Full::Flags flags;
    rtc.readFlags(flags);                                    // Read flags byte, () → Flags {noda, comp, powf, secLevel, minLevel}
                                                             // secLevel / minLevel are the SEC and MIN output levels

    rtc.setAlarm({9, 24, 7, 0});                             // Write alarm, (Time {month, day, hour, minute}) → bool
                                                             // compared with the time counter once per minute
    PCF8573Minimal::Time alarm;
    rtc.getAlarm(alarm);                                     // Read alarm, () → Time
    rtc.setCompareDate(false);                               // Select date compare, (compareDate) → void
                                                             // false sets NODA: the alarm matches hours and minutes every day
    bool alarmSet = rtc.alarmFlag();                         // Read alarm flag, () → bool
                                                             // COMP; the COMP output is high while it is set
    rtc.clearAlarmFlag();                                    // Clear alarm flag, () → void
                                                             // control 0x60

    rtc.adjustTime();                                        // Round to the nearest minute, () → void
                                                             // seconds < 30: −seconds, ≥ 30: carry into the minutes
    rtc.resetPrescaler();                                    // Restart the seconds, () → void
                                                             // seconds count from 0, no minute carry
    rtc.setDay(29);                                          // Write days counter, (day 1–31) → bool
                                                             // inserts 29 February in a leap year

    rtc.onInterrupt(onAlarm);                                // Subscribe to alarms, (callback, intPin=nullptr) → void
                                                             // COMP rising edge; without a pin call pollInterrupt()
    bool fired = rtc.pollInterrupt();                        // Poll & clear COMP, () → bool
    rtc.offInterrupt();                                      // Unsubscribe, () → void

    printf("%02u-%02u %02u:%02u power failed %d flags noda %d comp %d powf %d sec %d min %d\n",
        now.month, now.day, now.hour, now.minute, failed,
        flags.noda, flags.comp, flags.powf, flags.secLevel, flags.minLevel);
    printf("alarm %02u-%02u %02u:%02u comp %d fired %d\n",
        alarm.month, alarm.day, alarm.hour, alarm.minute, alarmSet, fired);
    return 0;
}
