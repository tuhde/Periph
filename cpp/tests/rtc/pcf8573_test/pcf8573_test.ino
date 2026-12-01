#ifndef TEST_SDA
#define TEST_SDA 8
#endif
#ifndef TEST_SCL
#define TEST_SCL 9
#endif

#include <Arduino.h>
#include <Wire.h>
#include <Periph.h>

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { Serial.print("PASS "); Serial.println(label); passed++; }
    else       { Serial.print("FAIL "); Serial.println(label); failed++; }
}

void setup() {
    Serial.begin(115200);
    delay(2000);
    Wire.begin(TEST_SDA, TEST_SCL, 100000);
    I2CConnection connection(Wire, PCF8573Minimal::I2C_ADDRESS);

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

    Serial.print("===DONE: "); Serial.print(passed); Serial.print(" passed, ");
    Serial.print(failed); Serial.println(" failed===");
}

void loop() {}
