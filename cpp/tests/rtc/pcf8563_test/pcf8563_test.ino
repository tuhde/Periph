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
    Wire.begin(TEST_SDA, TEST_SCL, 400000);
    I2CConnection connection(Wire, PCF8563Minimal::I2C_ADDRESS);

    PCF8563Minimal rtc(connection);                          // Create PCF8563 driver, (connection)

    PCF8563Minimal::DateTime dt{2026, 9, 23, 3, 12, 0, 0};
    check_true(rtc.setDatetime(dt), "set_datetime");        // Write calendar clock, (year, month, day, weekday 0=Sun, hour, minute, second) → bool

    PCF8563Minimal::DateTime readBack;
    rtc.getDatetime(readBack);                              // Read calendar clock, () → DateTime
    check_true(readBack.year == 2026 && readBack.month == 9 && readBack.day == 23 && readBack.weekday == 3,
               "datetime_roundtrip_date");
    check_true(readBack.hour == 12 && readBack.minute == 0, "datetime_roundtrip_time");

    PCF8563Full rtc_full(connection);                       // Create PCF8563 Full driver, (connection)
    check_true(rtc_full.clockValid(), "clock_valid_after_set_datetime");  // Query clock integrity, () → bool

    PCF8563Full::Alarm alarm{15, 6, PCF8563Full::ALARM_DISABLED, PCF8563Full::ALARM_DISABLED};
    rtc_full.setAlarm(alarm);                               // Configure alarm, (minute, hour, day, weekday) → void
    PCF8563Full::Alarm alarmBack;
    rtc_full.getAlarm(alarmBack);                           // Read alarm, () → Alarm
    check_true(alarmBack.minute == 15 && alarmBack.hour == 6
               && alarmBack.day == PCF8563Full::ALARM_DISABLED
               && alarmBack.weekday == PCF8563Full::ALARM_DISABLED, "alarm_roundtrip");
    rtc_full.disableAlarm();                                // Disable alarm, () → void
    rtc_full.getAlarm(alarmBack);
    check_true(alarmBack.minute == PCF8563Full::ALARM_DISABLED, "alarm_disabled");
    rtc_full.clearAlarmFlag();                              // Clear alarm flag, () → void
    check_true(!rtc_full.alarmFlag(), "alarm_flag_clear");  // Read alarm flag, () → bool

    rtc_full.configureTimer(30, PCF8563Full::SourceClock::Hz1);  // Start countdown timer, (value, sourceClock, pulsed=false) → bool
    uint8_t remaining = rtc_full.readTimer();               // Read timer counter, () → uint8_t
    check_true(remaining > 0 && remaining <= 30, "timer_running");
    rtc_full.disableTimer();                                // Stop timer, () → void
    rtc_full.clearTimerFlag();                              // Clear timer flag, () → void
    check_true(!rtc_full.timerFlag(), "timer_flag_clear");  // Read timer flag, () → bool

    rtc_full.setCentury(1);                                 // Write century bit, (value 0|1) → void
    rtc_full.getDatetime(readBack);
    check_true(readBack.month == 9, "century_keeps_month");
    rtc_full.setCentury(0);
    check_true(rtc_full.setClockOutput(0), "clock_output_off");  // Drive CLKOUT, (frequencyHz) → bool

    Serial.print("===DONE: "); Serial.print(passed); Serial.print(" passed, ");
    Serial.print(failed); Serial.println(" failed===");
}

void loop() {}
