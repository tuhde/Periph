#include <stdio.h>
#include <stdint.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "PCF8573.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

typedef std::vector<std::vector<uint8_t>> Writes;

static bool writesAre(const I2CConnectionMock& mock, const Writes& expected) {
    return mock.writes() == expected;
}

int main() {
    check_true(PCF8573Minimal::I2C_ADDRESS == 0x68, "address");

    // Constructor: no bus access.
    {
        I2CConnectionMock mock;
        PCF8573Minimal a(mock);
        PCF8573Full b(mock);
        check_true(mock.writes().empty(), "init_no_bus_access");
    }

    // getTime: hours, minutes, days, months from 0x00; unused bits masked.
    {
        I2CConnectionMock mock;
        mock.setRegister(0x00, {0xD4, 0xB0, 0xE3, 0xE9});
        PCF8573Minimal rtc(mock);
        PCF8573Minimal::Time t;
        rtc.getTime(t);
        check_true(t.month == 9 && t.day == 23 && t.hour == 14 && t.minute == 30, "get_time");
        check_true(writesAre(mock, {{0x00}}), "get_time_mode_pointer");
    }

    // setTime: one BCD burst at 0x00 then the prescaler reset 0x20; range checks.
    {
        I2CConnectionMock mock;
        PCF8573Minimal rtc(mock);
        check_true(rtc.setTime({12, 31, 23, 59}), "set_time_ok");
        check_true(writesAre(mock, {{0x00, 0x23, 0x59, 0x31, 0x12}, {0x20}}), "set_time_writes");
        check_true(!rtc.setTime({0, 1, 0, 0}), "set_time_rejects_month_0");
        check_true(!rtc.setTime({13, 1, 0, 0}), "set_time_rejects_month_13");
        check_true(!rtc.setTime({1, 0, 0, 0}), "set_time_rejects_day_0");
        check_true(!rtc.setTime({1, 32, 0, 0}), "set_time_rejects_day_32");
        check_true(!rtc.setTime({1, 1, 24, 0}), "set_time_rejects_hour_24");
        check_true(!rtc.setTime({1, 1, 0, 60}), "set_time_rejects_minute_60");
        check_true(mock.writes().size() == 2, "set_time_rejected_no_write");
        PCF8573Minimal::Time t;
        rtc.getTime(t);
        check_true(t.month == 12 && t.day == 31 && t.hour == 23 && t.minute == 59, "set_time_roundtrip");
    }

    // Flags.
    {
        I2CConnectionMock mock;
        PCF8573Full rtc(mock);
        mock.setRegister(0x10, {0x01});
        check_true(rtc.powerFailed(), "power_failed_true");
        check_true(mock.writes().back() == std::vector<uint8_t>{0x10}, "power_failed_mode_pointer");
        mock.setRegister(0x10, {0x1E});
        check_true(!rtc.powerFailed(), "power_failed_false");
        PCF8573Full::Flags f;
        rtc.readFlags(f);
        check_true(f.noda && f.comp && !f.powf && f.secLevel && f.minLevel, "read_flags_all_but_powf");
        mock.setRegister(0x10, {0x05});
        rtc.readFlags(f);
        check_true(f.noda && !f.comp && f.powf && !f.secLevel && !f.minLevel, "read_flags_noda_powf");
        mock.setRegister(0x10, {0x02});
        check_true(rtc.alarmFlag(), "alarm_flag_true");
        mock.setRegister(0x10, {0x1D});
        check_true(!rtc.alarmFlag(), "alarm_flag_false");
    }

    // clearPowerFailed: reads the time and writes it back unchanged.
    {
        I2CConnectionMock mock;
        PCF8573Full rtc(mock);
        mock.setRegister(0x00, {0x07, 0x45, 0x28, 0x02});
        rtc.clearPowerFailed();
        check_true(writesAre(mock, {{0x00}, {0x00, 0x07, 0x45, 0x28, 0x02}}), "clear_power_failed");
    }

    // Alarm register.
    {
        I2CConnectionMock mock;
        PCF8573Full rtc(mock);
        check_true(rtc.setAlarm({2, 29, 6, 5}), "set_alarm_ok");
        check_true(writesAre(mock, {{0x04, 0x06, 0x05, 0x29, 0x02}}), "set_alarm_write");
        PCF8573Minimal::Time a;
        rtc.getAlarm(a);
        check_true(a.month == 2 && a.day == 29 && a.hour == 6 && a.minute == 5, "get_alarm");
        check_true(mock.writes().back() == std::vector<uint8_t>{0x04}, "get_alarm_mode_pointer");
        check_true(!rtc.setAlarm({1, 1, 25, 0}), "set_alarm_rejects_hour_25");
    }

    // Single-byte controls.
    {
        I2CConnectionMock mock;
        PCF8573Full rtc(mock);
        rtc.setCompareDate(true);
        rtc.setCompareDate(false);
        rtc.clearAlarmFlag();
        rtc.adjustTime();
        rtc.resetPrescaler();
        check_true(writesAre(mock, {{0x40}, {0x50}, {0x60}, {0x30}, {0x20}}), "controls");
    }

    // setDay: execute address 0x02, one BCD byte.
    {
        I2CConnectionMock mock;
        PCF8573Full rtc(mock);
        check_true(rtc.setDay(29), "set_day_ok");
        check_true(writesAre(mock, {{0x02, 0x29}}), "set_day_write");
        check_true(!rtc.setDay(0) && !rtc.setDay(32) && mock.writes().size() == 1, "set_day_rejects");
    }

    // pollInterrupt: clears COMP only when it is set.
    {
        I2CConnectionMock mock;
        PCF8573Full rtc(mock);
        mock.setRegister(0x10, {0x00});
        check_true(!rtc.pollInterrupt(), "poll_interrupt_none");
        check_true(writesAre(mock, {{0x10}}), "poll_interrupt_none_no_clear");
        mock.setRegister(0x10, {0x0A});
        check_true(rtc.pollInterrupt(), "poll_interrupt_comp");
        check_true(mock.writes().back() == std::vector<uint8_t>{0x60}, "poll_interrupt_clears");
    }

    // onInterrupt without a pin: nothing subscribed, offInterrupt is safe.
    {
        I2CConnectionMock mock;
        PCF8573Full rtc(mock);
        rtc.onInterrupt([](uint8_t) {});
        rtc.offInterrupt();
        check_true(mock.writes().empty(), "on_off_interrupt_no_pin");
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
