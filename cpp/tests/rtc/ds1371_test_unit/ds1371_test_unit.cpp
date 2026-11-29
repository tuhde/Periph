#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "Ds1371.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static int regValue(const I2CConnectionMock& mock, uint8_t reg) {
    auto it = mock.registers().find(reg);
    return it != mock.registers().end() ? it->second : 0;
}

// Register writes carry the register byte plus at least one data byte.
static std::vector<std::vector<uint8_t>> dataWrites(const I2CConnectionMock& mock) {
    std::vector<std::vector<uint8_t>> out;
    for (const auto& w : mock.writes()) if (w.size() >= 2) out.push_back(w);
    return out;
}

static void preset(I2CConnectionMock& mock, uint8_t control, uint8_t status) {
    mock.setRegister(0x00, {0, 0, 0, 0, 0, 0, 0, control, status});
}

static bool dtEq(const Ds1371Minimal::DateTime& dt, uint16_t y, uint8_t mo, uint8_t d, uint8_t wd,
                 uint8_t h, uint8_t mi, uint8_t s) {
    return dt.year == y && dt.month == mo && dt.day == d && dt.weekday == wd && dt.hour == h &&
           dt.minute == mi && dt.second == s;
}

int main() {
    // Constructor: reads STATUS once, writes nothing.
    {
        I2CConnectionMock mock;
        preset(mock, 0x06, 0x80);
        Ds1371Full rtc(mock);
        check_true(dataWrites(mock).empty(), "init_no_write");
        check_true(mock.writes().size() == 1 && mock.writes()[0] == std::vector<uint8_t>{0x08}, "init_reads_status");
    }

    // Counter: little-endian 32 bit; setSeconds clears OSF with STATUS = 0x01.
    {
        I2CConnectionMock mock;
        preset(mock, 0x06, 0x80);
        mock.setRegister(0x00, {0x80, 0x1C, 0x3E, 0x6B});
        Ds1371Minimal rtc(mock);
        check_true(rtc.getSeconds() == 0x6B3E1C80UL, "get_seconds_little_endian");
        mock.clearWrites();
        rtc.setSeconds(0x12345678UL);
        auto w = dataWrites(mock);
        check_true(w.size() == 2 && w[0] == std::vector<uint8_t>({0x00, 0x78, 0x56, 0x34, 0x12}), "set_seconds_bytes");
        check_true(w.size() == 2 && w[1] == std::vector<uint8_t>({0x08, 0x01}), "set_seconds_clears_osf");
    }

    // Calendar conversion.
    {
        Ds1371Minimal::DateTime dt;
        Ds1371Minimal::secondsToDatetime(0, dt);
        check_true(dtEq(dt, 1970, 1, 1, 4, 0, 0, 0), "epoch");
        Ds1371Minimal::secondsToDatetime(0x7FFFFFFFUL, dt);
        check_true(dtEq(dt, 2038, 1, 19, 2, 3, 14, 7), "y2k38");
        Ds1371Minimal::secondsToDatetime(0xFFFFFFFFUL, dt);
        check_true(dtEq(dt, 2106, 2, 7, 7, 6, 28, 15), "max");
        Ds1371Minimal::secondsToDatetime(951782400UL, dt);
        check_true(dtEq(dt, 2000, 2, 29, 2, 0, 0, 0), "leap_day");
        uint32_t s = 0;
        Ds1371Minimal::DateTime in = {2027, 1, 1, 5, 12, 0, 0};
        check_true(Ds1371Minimal::datetimeToSeconds(in, s) && s == 1798804800UL, "to_seconds");
        in = {2106, 2, 7, 7, 6, 28, 15};
        check_true(Ds1371Minimal::datetimeToSeconds(in, s) && s == 0xFFFFFFFFUL, "to_seconds_max");
        in = {2106, 2, 7, 7, 6, 28, 16};
        check_true(!Ds1371Minimal::datetimeToSeconds(in, s), "to_seconds_overflow");
        in = {2027, 2, 29, 1, 0, 0, 0};
        check_true(!Ds1371Minimal::datetimeToSeconds(in, s), "to_seconds_bad_day");
        in = {1969, 12, 31, 3, 0, 0, 0};
        check_true(!Ds1371Minimal::datetimeToSeconds(in, s), "to_seconds_before_epoch");
    }

    // getDatetime / setDatetime through the mock.
    {
        I2CConnectionMock mock;
        preset(mock, 0x06, 0x00);
        mock.setRegister(0x00, {0xC0, 0x87, 0x37, 0x6B});
        Ds1371Minimal rtc(mock);
        Ds1371Minimal::DateTime dt;
        rtc.getDatetime(dt);
        check_true(dtEq(dt, 2027, 1, 1, 5, 11, 2, 24), "get_datetime");
        Ds1371Minimal::DateTime in = {2027, 1, 1, 5, 12, 0, 0};
        check_true(rtc.setDatetime(in) && rtc.getSeconds() == 1798804800UL, "set_datetime_counter");
        in.weekday = 0;
        mock.clearWrites();
        check_true(!rtc.setDatetime(in) && dataWrites(mock).empty(), "set_datetime_bad_weekday");
    }

    // Oscillator flag and control.
    {
        I2CConnectionMock mock;
        preset(mock, 0x06, 0x81);
        Ds1371Full rtc(mock);
        check_true(rtc.oscillatorStopped(), "oscillator_stopped");
        rtc.clearOscillatorFlag();
        check_true(dataWrites(mock).back() == std::vector<uint8_t>({0x08, 0x01}), "clear_oscillator_flag");
        rtc.stopOscillator();
        check_true(regValue(mock, 0x07) == 0x86, "stop_oscillator");
        rtc.startOscillator();
        check_true(regValue(mock, 0x07) == 0x06, "start_oscillator");
        check_true(rtc.setSquareWave(4096) && regValue(mock, 0x07) == 0x02, "square_wave_4096");
        check_true(rtc.setSquareWave(0) && regValue(mock, 0x07) == 0x0A, "square_wave_off");
        check_true(!rtc.setSquareWave(2), "square_wave_bad");
    }

    // Alarm: WACE cleared before the counter write, set after.
    {
        I2CConnectionMock mock;
        preset(mock, 0x66, 0x00);
        Ds1371Full rtc(mock);
        rtc.setAlarm(5);
        auto w = dataWrites(mock);
        check_true(w.size() == 3 && w[0] == std::vector<uint8_t>({0x07, 0x06}) &&
                   w[1] == std::vector<uint8_t>({0x04, 5, 0, 0}) && w[2] == std::vector<uint8_t>({0x07, 0x4F}),
                   "alarm_sequence");
        rtc.setAlarm(0x123456UL, false);
        check_true(regValue(mock, 0x07) == 0x4E && regValue(mock, 0x06) == 0x12, "alarm_no_interrupt");
        check_true(!rtc.setAlarm(0) && !rtc.setAlarm(0x1000000UL), "alarm_range");
    }

    // Watchdog: WD/ALM set, WACE toggled 0 -> 1, INTCN = AIE = 1.
    {
        I2CConnectionMock mock;
        preset(mock, 0x46, 0x00);
        Ds1371Full rtc(mock);
        rtc.setWatchdog(2048);
        auto w = dataWrites(mock);
        check_true(w.size() == 3 && w[0] == std::vector<uint8_t>({0x07, 0x26}) &&
                   w[1] == std::vector<uint8_t>({0x04, 0x00, 0x08, 0x00}) && w[2] == std::vector<uint8_t>({0x07, 0x6F}),
                   "watchdog_sequence");
        check_true(rtc.getWatchdog() == 2048, "get_watchdog");
        mock.clearWrites();
        rtc.feedWatchdog();
        check_true(mock.writes().size() == 1 && mock.writes()[0] == std::vector<uint8_t>{0x04}, "feed_watchdog_reads");
        check_true(!rtc.setWatchdog(0), "watchdog_range");
        rtc.disableAlarm();
        check_true(regValue(mock, 0x07) == 0x2E, "disable_alarm");
        const uint8_t ram[3] = {1, 2, 3};
        uint8_t back[3] = {0, 0, 0};
        rtc.writeRam(ram);
        rtc.readRam(back);
        check_true(memcmp(ram, back, 3) == 0, "ram_roundtrip");
        check_true(rtc.getControl() == 0x2E, "get_control");
    }

    // Alarm flag and interrupt polling.
    {
        I2CConnectionMock mock;
        preset(mock, 0x06, 0x81);
        Ds1371Full rtc(mock);
        check_true(rtc.alarmFlag(), "alarm_flag");
        rtc.clearAlarmFlag();
        check_true(regValue(mock, 0x08) == 0x80, "clear_alarm_flag_keeps_osf");
        mock.setRegister(0x08, {0x01});
        check_true(rtc.pollInterrupt() == Ds1371Full::STATUS_ALARM && regValue(mock, 0x08) == 0x00, "poll_interrupt_clears");
        mock.clearWrites();
        check_true(rtc.pollInterrupt() == 0 && dataWrites(mock).empty(), "poll_interrupt_idle");
    }

    // enable/disable interrupt.
    {
        I2CConnectionMock mock;
        preset(mock, 0x06, 0x00);
        Ds1371Full rtc(mock);
        rtc.enableInterrupt(Ds1371Full::SOURCE_WATCHDOG);
        auto w = dataWrites(mock);
        check_true(w.size() == 2 && w[0] == std::vector<uint8_t>({0x07, 0x26}) && w[1] == std::vector<uint8_t>({0x07, 0x6F}),
                   "enable_watchdog");
        rtc.enableInterrupt(Ds1371Full::SOURCE_ALARM);
        check_true(regValue(mock, 0x07) == 0x4F, "enable_alarm");
        rtc.disableInterrupt(Ds1371Full::SOURCE_ALARM);
        check_true(regValue(mock, 0x07) == 0x06, "disable_interrupt");
        check_true(!rtc.enableInterrupt(3) && !rtc.disableInterrupt(0), "interrupt_bad_source");
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
