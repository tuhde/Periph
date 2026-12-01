#include <stdio.h>
#include <stdint.h>
#include "I2CConnectionMock.h"
#include "PCF8563.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static const uint8_t REG_CONTROL_STATUS_1 = 0x00;
static const uint8_t REG_CONTROL_STATUS_2 = 0x01;
static const uint8_t REG_VL_SECONDS       = 0x02;
static const uint8_t REG_CENTURY_MONTHS   = 0x07;
static const uint8_t REG_MINUTE_ALARM     = 0x09;
static const uint8_t REG_CLKOUT_CONTROL   = 0x0D;
static const uint8_t REG_TIMER_CONTROL    = 0x0E;
static const uint8_t REG_TIMER            = 0x0F;

static const uint8_t OFF = PCF8563Full::ALARM_DISABLED;

static int lastWrite(const I2CConnectionMock& mock, uint8_t reg) {
    int value = -1;
    for (const auto& w : mock.writes())
        if (w.size() == 2 && w[0] == reg) value = w[1];
    return value;
}

static int regValue(const I2CConnectionMock& mock, uint8_t reg) {
    auto it = mock.registers().find(reg);
    return it != mock.registers().end() ? it->second : 0;
}

static size_t dataWrites(const I2CConnectionMock& mock) {
    size_t n = 0;
    for (const auto& w : mock.writes()) if (w.size() > 1) n++;
    return n;
}

int main() {
    // Constructor: reads only, no writes.
    {
        I2CConnectionMock mock;
        PCF8563Minimal rtc(mock);
        check_true(dataWrites(mock) == 0, "init_no_writes");
    }

    // getDatetime: 2026-09-23 Wednesday(3) 14:30:45; VL and C masked off.
    {
        I2CConnectionMock mock;
        mock.setRegister(REG_VL_SECONDS, {0xC5, 0x30, 0x14, 0x23, 0x03, 0x89, 0x26});
        PCF8563Minimal rtc(mock);
        PCF8563Minimal::DateTime dt;
        rtc.getDatetime(dt);
        check_true(dt.second == 45 && dt.minute == 30 && dt.hour == 14, "get_datetime_time");
        check_true(dt.year == 2026 && dt.month == 9 && dt.day == 23 && dt.weekday == 3, "get_datetime_date");
    }

    // setDatetime: one 7-byte BCD burst at 0x02, VL = 0, C = 0.
    {
        I2CConnectionMock mock;
        PCF8563Minimal rtc(mock);
        PCF8563Minimal::DateTime dt{2026, 12, 31, 4, 23, 59, 58};
        check_true(rtc.setDatetime(dt), "set_datetime_accepts_2026");
        const uint8_t expected[8] = {REG_VL_SECONDS, 0x58, 0x59, 0x23, 0x31, 0x04, 0x12, 0x26};
        bool ok = dataWrites(mock) == 1;
        for (const auto& w : mock.writes()) {
            if (w.size() <= 1) continue;
            ok = ok && w.size() == 8;
            for (size_t i = 0; ok && i < 8; ++i) ok = w[i] == expected[i];
        }
        check_true(ok, "set_datetime_single_burst");
        PCF8563Minimal::DateTime bad{2100, 1, 1, 5, 0, 0, 0};
        check_true(!rtc.setDatetime(bad), "set_datetime_rejects_2100");
        bad.year = 1999;
        check_true(!rtc.setDatetime(bad) && dataWrites(mock) == 1, "set_datetime_rejects_1999");
    }

    // VL: clockValid and clearVl keep the seconds value.
    {
        I2CConnectionMock mock;
        PCF8563Full rtc(mock);
        mock.setRegister(REG_VL_SECONDS, {0xD9});
        check_true(!rtc.clockValid(), "clock_invalid");
        rtc.clearVl();
        check_true(regValue(mock, REG_VL_SECONDS) == 0x59, "clear_vl_keeps_seconds");
        check_true(rtc.clockValid(), "clock_valid");
    }

    // STOP: set/clear, TESTC preserved, TEST1 written 0.
    {
        I2CConnectionMock mock;
        PCF8563Full rtc(mock);
        mock.setRegister(REG_CONTROL_STATUS_1, {0x88});
        rtc.stop();
        check_true(regValue(mock, REG_CONTROL_STATUS_1) == 0x28, "stop");
        rtc.start();
        check_true(regValue(mock, REG_CONTROL_STATUS_1) == 0x08, "start");
    }

    // Alarm: disabled fields bit 7 set, BCD values with AE = 0; AF cleared, TF kept.
    {
        I2CConnectionMock mock;
        PCF8563Full rtc(mock);
        mock.setRegister(REG_CONTROL_STATUS_2, {0x0E});
        rtc.setAlarm(PCF8563Full::Alarm{45, OFF, OFF, 6});
        check_true(regValue(mock, 0x09) == 0x45 && regValue(mock, 0x0A) == 0x80
                   && regValue(mock, 0x0B) == 0x80 && regValue(mock, 0x0C) == 0x06, "set_alarm_registers");
        PCF8563Full::Alarm a;
        rtc.getAlarm(a);
        check_true(a.minute == 45 && a.hour == OFF && a.day == OFF && a.weekday == 6, "get_alarm_roundtrip");
        check_true(lastWrite(mock, REG_CONTROL_STATUS_2) == 0x06, "set_alarm_clears_af_keeps_tf_aie");
        rtc.setAlarm(PCF8563Full::Alarm{0, 23, 31, OFF});
        rtc.getAlarm(a);
        check_true(a.minute == 0 && a.hour == 23 && a.day == 31 && a.weekday == OFF, "get_alarm_full");
        mock.setRegister(REG_CONTROL_STATUS_2, {0x02});
        rtc.disableAlarm();
        bool all = true;
        for (uint8_t r = REG_MINUTE_ALARM; r < REG_MINUTE_ALARM + 4; ++r) all = all && regValue(mock, r) == 0x80;
        check_true(all, "disable_alarm_registers");
        check_true(lastWrite(mock, REG_CONTROL_STATUS_2) == 0x0C, "disable_alarm_aie");
    }

    // Timer: Timer_control, value, TI_TP, TE; disable -> TD = 11.
    {
        I2CConnectionMock mock;
        PCF8563Full rtc(mock);
        check_true(rtc.configureTimer(30, PCF8563Full::SourceClock::Hz1, true), "timer_accepts_30");
        check_true(regValue(mock, REG_TIMER) == 30, "timer_value");
        check_true(regValue(mock, REG_TIMER_CONTROL) == 0x82, "timer_control");
        check_true(regValue(mock, REG_CONTROL_STATUS_2) == 0x1C, "timer_ti_tp");
        rtc.configureTimer(3, PCF8563Full::SourceClock::Hz1_60);
        check_true(regValue(mock, REG_TIMER_CONTROL) == 0x83, "timer_control_1_60");
        check_true(regValue(mock, REG_CONTROL_STATUS_2) == 0x0C, "timer_level");
        rtc.configureTimer(255, PCF8563Full::SourceClock::Hz4096);
        check_true(regValue(mock, REG_TIMER_CONTROL) == 0x80, "timer_control_4096");
        rtc.disableTimer();
        check_true(regValue(mock, REG_TIMER_CONTROL) == 0x03, "timer_disabled");
        mock.setRegister(REG_TIMER, {17});
        check_true(rtc.readTimer() == 17, "read_timer");
        check_true(!rtc.configureTimer(0, PCF8563Full::SourceClock::Hz1), "timer_rejects_0");
    }

    // CLKOUT: FE + FD, 0 disables, unsupported rejected.
    {
        I2CConnectionMock mock;
        PCF8563Full rtc(mock);
        rtc.setClockOutput(1);
        check_true(regValue(mock, REG_CLKOUT_CONTROL) == 0x83, "clkout_1hz");
        rtc.setClockOutput(1024);
        check_true(regValue(mock, REG_CLKOUT_CONTROL) == 0x81, "clkout_1024");
        rtc.setClockOutput(32768);
        check_true(regValue(mock, REG_CLKOUT_CONTROL) == 0x80, "clkout_32768");
        rtc.setClockOutput(0);
        check_true(regValue(mock, REG_CLKOUT_CONTROL) == 0x00, "clkout_off");
        check_true(!rtc.setClockOutput(2048), "clkout_rejects_2048");
    }

    // Century bit keeps the month.
    {
        I2CConnectionMock mock;
        PCF8563Full rtc(mock);
        mock.setRegister(REG_CENTURY_MONTHS, {0x12});
        rtc.setCentury(1);
        check_true(regValue(mock, REG_CENTURY_MONTHS) == 0x92, "century_set");
        rtc.setCentury(0);
        check_true(regValue(mock, REG_CENTURY_MONTHS) == 0x12, "century_clear");
    }

    // Flags: read and clear; the other flag is written 1.
    {
        I2CConnectionMock mock;
        PCF8563Full rtc(mock);
        mock.setRegister(REG_CONTROL_STATUS_2, {0x1F});
        check_true(rtc.alarmFlag(), "alarm_flag");
        check_true(rtc.timerFlag(), "timer_flag");
        rtc.clearAlarmFlag();
        check_true(lastWrite(mock, REG_CONTROL_STATUS_2) == 0x17, "clear_alarm_flag");
        mock.setRegister(REG_CONTROL_STATUS_2, {0x1F});
        rtc.clearTimerFlag();
        check_true(lastWrite(mock, REG_CONTROL_STATUS_2) == 0x1B, "clear_timer_flag");
        mock.setRegister(REG_CONTROL_STATUS_2, {0x00});
        check_true(!rtc.alarmFlag() && !rtc.timerFlag(), "no_flags");
    }

    // pollInterrupt: returns AF/TF, clears only the flags seen set, keeps enables.
    {
        I2CConnectionMock mock;
        PCF8563Full rtc(mock);
        mock.setRegister(REG_CONTROL_STATUS_2, {0x1B});
        check_true(rtc.pollInterrupt() == PCF8563Full::SOURCE_ALARM, "poll_interrupt_alarm");
        check_true(lastWrite(mock, REG_CONTROL_STATUS_2) == 0x17, "poll_interrupt_write");
        mock.setRegister(REG_CONTROL_STATUS_2, {0x0C});
        check_true(rtc.pollInterrupt() == (PCF8563Full::SOURCE_ALARM | PCF8563Full::SOURCE_TIMER), "poll_interrupt_both");
        check_true(lastWrite(mock, REG_CONTROL_STATUS_2) == 0x00, "poll_interrupt_clears_both");
        mock.setRegister(REG_CONTROL_STATUS_2, {0x03});
        mock.clearWrites();
        check_true(rtc.pollInterrupt() == 0 && dataWrites(mock) == 0, "poll_interrupt_none");
    }

    // enable / disable interrupt: AIE / TIE, flags written 1.
    {
        I2CConnectionMock mock;
        PCF8563Full rtc(mock);
        rtc.enableInterrupt(PCF8563Full::SOURCE_ALARM | PCF8563Full::SOURCE_TIMER);
        check_true(regValue(mock, REG_CONTROL_STATUS_2) == 0x0F, "enable_interrupt");
        mock.setRegister(REG_CONTROL_STATUS_2, {0x13});
        rtc.disableInterrupt(PCF8563Full::SOURCE_ALARM);
        check_true(regValue(mock, REG_CONTROL_STATUS_2) == 0x1D, "disable_interrupt_alarm");
        rtc.disableInterrupt(PCF8563Full::SOURCE_TIMER);
        check_true(regValue(mock, REG_CONTROL_STATUS_2) == 0x1C, "disable_interrupt_timer");
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
