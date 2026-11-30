#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <math.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "MCP7940N.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

typedef std::vector<uint8_t> Bytes;

static int reg(const I2CConnectionMock& mock, uint8_t r) {
    auto it = mock.registers().find(r);
    return it != mock.registers().end() ? it->second : 0;
}

static Bytes regs(const I2CConnectionMock& mock, uint8_t start, uint8_t n) {
    Bytes out;
    for (uint8_t i = 0; i < n; i++) out.push_back((uint8_t)reg(mock, (uint8_t)(start + i)));
    return out;
}

// Register writes carry the register byte plus at least one data byte.
static std::vector<Bytes> dataWrites(const I2CConnectionMock& mock) {
    std::vector<Bytes> out;
    for (const auto& w : mock.writes()) if (w.size() >= 2) out.push_back(w);
    return out;
}

static void preset(I2CConnectionMock& mock) {
    for (uint8_t r = 0; r < 0x20; r++) mock.setRegister(r, {0});
    mock.setRegister(0x07, {0x80});
}

class FakePin : public InputPin {
public:
    Handler handler = nullptr;
    uint8_t trigger = 0xFF;
    bool onEdge(Handler h, uint8_t t) override { handler = h; trigger = t; return true; }
    void offEdge(Handler) override { handler = nullptr; }
    bool isHigh() override { return true; }
};

static std::vector<uint8_t> got;
static void onFlags(uint8_t flags) { got.push_back(flags); }

typedef MCP7940NFull F;

static F::Alarm alarm(uint8_t s, uint8_t mi, uint8_t h, uint8_t wd, uint8_t d, uint8_t mo, uint8_t match,
                      bool high = false) {
    F::Alarm a = {s, mi, h, wd, d, mo, match, high, false, false};
    return a;
}

int main() {
    // Constructor: reads only.
    {
        I2CConnectionMock mock;
        preset(mock);
        MCP7940NMinimal rtc(mock);
        check_true(rtc.valid() && dataWrites(mock).empty() && mock.writes().size() == 2, "init_no_write");
    }

    // getDatetime: 2026-11-29 Sun 13:45:07; 12-hour conversion.
    {
        I2CConnectionMock mock;
        preset(mock);
        mock.setRegister(0x00, {0x87, 0x45, 0x13, 0x29, 0x29, 0x11, 0x26});
        MCP7940NMinimal rtc(mock);
        MCP7940NMinimal::DateTime dt;
        rtc.getDatetime(dt);
        check_true(dt.year == 2026 && dt.month == 11 && dt.day == 29 && dt.weekday == 0 && dt.hour == 13 &&
                   dt.minute == 45 && dt.second == 7, "get_datetime");
        mock.setRegister(0x03, {0x07});
        rtc.getDatetime(dt);
        check_true(dt.weekday == 6, "weekday_saturday");
        mock.setRegister(0x02, {0x52});
        rtc.getDatetime(dt);
        check_true(dt.hour == 0, "hour_12am");
        mock.setRegister(0x02, {0x72});
        rtc.getDatetime(dt);
        check_true(dt.hour == 12, "hour_12pm");
        mock.setRegister(0x02, {0x71});
        rtc.getDatetime(dt);
        check_true(dt.hour == 23, "hour_11pm");
    }

    // setDatetime: ST, WKDAY = weekday + 1, VBATEN kept, PWRFAIL cleared.
    {
        I2CConnectionMock mock;
        preset(mock);
        mock.setRegister(0x03, {0x1B});
        MCP7940NMinimal rtc(mock);
        MCP7940NMinimal::DateTime dt = {2027, 1, 2, 6, 23, 59, 58};
        check_true(rtc.setDatetime(dt), "set_datetime_ok");
        auto w = dataWrites(mock);
        check_true(w.size() == 1 && w[0] == Bytes({0x00, 0xD8, 0x59, 0x23, 0x0F, 0x02, 0x01, 0x27}),
                   "set_datetime_burst");
        mock.clearWrites();
        mock.setRegister(0x03, {0x00});
        MCP7940NMinimal::DateTime d2 = {2000, 12, 31, 0, 0, 0, 0};
        rtc.setDatetime(d2);
        w = dataWrites(mock);
        check_true(w.size() == 1 && w[0] == Bytes({0x00, 0x80, 0x00, 0x00, 0x01, 0x31, 0x12, 0x00}),
                   "set_datetime_no_vbat");
        mock.clearWrites();
        MCP7940NMinimal::DateTime bad1 = {2100, 1, 1, 0, 0, 0, 0}, bad2 = {2027, 1, 1, 7, 0, 0, 0},
                                  bad3 = {2027, 13, 1, 0, 0, 0, 0};
        check_true(!rtc.setDatetime(bad1) && !rtc.setDatetime(bad2) && !rtc.setDatetime(bad3) &&
                   mock.writes().empty(), "set_datetime_invalid");
    }

    // Oscillator, battery, power fail, leap year, time-stamps.
    {
        I2CConnectionMock mock;
        preset(mock);
        mock.setRegister(0x00, {0x45});
        mock.setRegister(0x03, {0x14});
        F rtc(mock);
        check_true(!rtc.oscillatorRunning(), "oscillator_not_running");
        mock.setRegister(0x03, {0x34});
        check_true(rtc.oscillatorRunning(), "oscillator_running");
        rtc.startOscillator();
        check_true(reg(mock, 0x00) == 0xC5, "start_oscillator");
        rtc.stopOscillator();
        check_true(reg(mock, 0x00) == 0x45, "stop_oscillator");
        check_true(rtc.powerFailed(), "power_failed");
        rtc.enableBattery(true);
        check_true(reg(mock, 0x03) == 0x2C, "enable_battery");
        rtc.enableBattery(false);
        check_true(reg(mock, 0x03) == 0x24, "disable_battery");
        mock.setRegister(0x03, {0x1C});
        rtc.clearPowerFail();
        check_true(reg(mock, 0x03) == 0x0C, "clear_power_fail");
        mock.setRegister(0x05, {0x22});
        check_true(rtc.isLeapYear(), "leap_year");
        mock.setRegister(0x05, {0x02});
        check_true(!rtc.isLeapYear(), "not_leap_year");
        mock.setRegister(0x18, {0x26, 0x09, 0x14, 0x63, 0x05, 0x69, 0x15, 0x63});
        F::PowerFailTime dn, up;
        rtc.readPowerFailTimes(dn, up);
        check_true(dn.month == 3 && dn.day == 14 && dn.hour == 9 && dn.minute == 26 && up.month == 3 &&
                   up.day == 15 && up.hour == 21 && up.minute == 5, "power_fail_times");
    }

    // Alarms.
    {
        I2CConnectionMock mock;
        preset(mock);
        F rtc(mock);
        check_true(rtc.setAlarm(0, alarm(30, 15, 7, 1, 24, 12, F::MATCH_ALL)), "alarm0_ok");
        check_true(regs(mock, 0x0A, 6) == Bytes({0x30, 0x15, 0x07, 0x72, 0x24, 0x12}), "alarm0_regs");
        check_true(reg(mock, 0x07) == 0x90, "alarm0_enabled");
        F::Alarm a;
        rtc.getAlarm(0, a);
        check_true(a.second == 30 && a.minute == 15 && a.hour == 7 && a.weekday == 1 && a.date == 24 &&
                   a.month == 12 && a.match == F::MATCH_ALL && !a.activeHigh && !a.flag && a.enabled, "get_alarm0");
        mock.setRegister(0x0D, {0x7A});
        rtc.setAlarm(1, alarm(5, 0, 0, 0, 1, 1, F::MATCH_SECONDS, true));
        check_true(regs(mock, 0x11, 6) == Bytes({0x05, 0x00, 0x00, 0x01, 0x01, 0x01}), "alarm1_regs");
        check_true(reg(mock, 0x0D) == 0xFA, "alarm_polarity_shared");
        check_true(reg(mock, 0x07) == 0xB0, "alarm1_enabled");
        const uint8_t codes[5] = {F::MATCH_SECONDS, F::MATCH_MINUTES, F::MATCH_HOURS, F::MATCH_WEEKDAY, F::MATCH_DATE};
        bool codesOk = true;
        for (uint8_t i = 0; i < 5; i++) {
            rtc.setAlarm(0, alarm(0, 0, 0, 0, 1, 1, codes[i]));
            codesOk = codesOk && ((reg(mock, 0x0D) & 0x70) >> 4) == i;
        }
        check_true(codesOk, "match_codes");
        mock.clearWrites();
        check_true(!rtc.setAlarm(2, alarm(0, 0, 0, 0, 1, 1, F::MATCH_ALL)) &&
                   !rtc.setAlarm(0, alarm(0, 0, 0, 0, 1, 1, 5)) &&
                   !rtc.setAlarm(0, alarm(0, 0, 24, 0, 1, 1, F::MATCH_HOURS)) &&
                   !rtc.setAlarm(0, alarm(0, 0, 0, 7, 1, 1, F::MATCH_ALL)) &&
                   !rtc.setAlarm(0, alarm(0, 0, 0, 0, 0, 1, F::MATCH_ALL)) &&
                   !rtc.setAlarm(0, alarm(0, 0, 0, 0, 1, 13, F::MATCH_ALL)) && mock.writes().empty(),
                   "alarm_invalid");
        mock.setRegister(0x0D, {0x7B});
        check_true(rtc.alarmFlag(0) && !rtc.alarmFlag(1), "alarm_flag");
        rtc.clearAlarmFlag(0);
        check_true(reg(mock, 0x0D) == 0x73, "clear_alarm_flag");
        mock.setRegister(0x07, {0xB0});
        rtc.disableAlarm(1);
        check_true(reg(mock, 0x07) == 0x90, "disable_alarm");
        check_true(!rtc.disableAlarm(2) && !rtc.clearAlarmFlag(2) && !rtc.getAlarm(2, a), "alarm_bad_index");
    }

    // MFP, trim, external clock, SRAM.
    {
        I2CConnectionMock mock;
        preset(mock);
        F rtc(mock);
        mock.setRegister(0x07, {0xB4});
        rtc.setSquareWave(4096);
        check_true(reg(mock, 0x07) == 0xC1, "square_wave_4096");
        rtc.setSquareWave(64);
        check_true(reg(mock, 0x07) == 0xC4, "square_wave_64");
        rtc.setSquareWave(1);
        check_true(reg(mock, 0x07) == 0xC0, "square_wave_1");
        rtc.setSquareWave(0);
        check_true(reg(mock, 0x07) == 0x80, "square_wave_off");
        check_true(!rtc.setSquareWave(2), "square_wave_bad");
        rtc.setOutput(false);
        check_true(reg(mock, 0x07) == 0x00, "output_low");
        rtc.setOutput(true);
        check_true(reg(mock, 0x07) == 0x80, "output_high");
        rtc.useExternalClock(true);
        check_true(reg(mock, 0x07) == 0x88, "external_clock");
        rtc.useExternalClock(false);
        check_true(reg(mock, 0x07) == 0x80, "crystal");

        rtc.setTrim(10.0f);
        check_true(reg(mock, 0x08) == 0x8A && reg(mock, 0x07) == 0x80, "trim_plus_10");
        check_true(fabsf(rtc.getTrim() - 10 * F::TRIM_FINE_PPM) < 1e-4f, "trim_read");
        rtc.setTrim(-5.2f);
        check_true(reg(mock, 0x08) == 0x05, "trim_minus");
        rtc.setTrim(2 * F::TRIM_COARSE_PPM, true);
        check_true(reg(mock, 0x08) == 0x82 && reg(mock, 0x07) == 0x84, "trim_coarse");
        check_true(fabsf(rtc.getTrim() - 2 * F::TRIM_COARSE_PPM) < 0.1f, "trim_coarse_read");
        check_true(!rtc.setTrim(130.0f) && rtc.setTrim(-129.0f), "trim_range");
        check_true(fabsf(F::TRIM_FINE_PPM - 1.0173f) < 1e-4f, "trim_step");

        const uint8_t data[3] = {1, 2, 3};
        rtc.writeSram(0, data, 3);
        check_true(regs(mock, 0x20, 3) == Bytes({1, 2, 3}), "sram_write");
        uint8_t buf[2] = {0};
        check_true(rtc.readSram(1, buf, 2) && buf[0] == 2 && buf[1] == 3, "sram_read");
        const uint8_t last = 0xAA;
        rtc.writeSram(63, &last, 1);
        check_true(reg(mock, 0x5F) == 0xAA, "sram_last");
        check_true(!rtc.readSram(64, buf, 1) && !rtc.readSram(60, buf, 5) && !rtc.writeSram(63, data, 2) &&
                   !rtc.readSram(0, buf, 0), "sram_range");
    }

    // Interrupts.
    {
        I2CConnectionMock mock;
        preset(mock);
        F rtc(mock);
        mock.setRegister(0x07, {0x40});
        rtc.enableInterrupt(F::SOURCE_ALARM0 | F::SOURCE_ALARM1);
        check_true(reg(mock, 0x07) == 0x30, "enable_interrupt");
        rtc.disableInterrupt(F::SOURCE_ALARM1);
        check_true(reg(mock, 0x07) == 0x10, "disable_interrupt");
        check_true(!rtc.enableInterrupt(0) && !rtc.disableInterrupt(4), "interrupt_bad_source");
        mock.setRegister(0x0D, {0xF9});
        mock.setRegister(0x14, {0x09});
        check_true(rtc.pollInterrupt() == (F::SOURCE_ALARM0 | F::SOURCE_ALARM1), "poll_interrupt");
        check_true(reg(mock, 0x0D) == 0xF1 && reg(mock, 0x14) == 0x01, "poll_clears");
        check_true(rtc.pollInterrupt() == 0, "poll_empty");

        FakePin pin;
        mock.setRegister(0x0D, {0x80});
        rtc.onInterrupt(onFlags, &pin);
        check_true(pin.trigger == InputPin::kRising && pin.handler, "on_interrupt_rising");
        mock.setRegister(0x14, {0x08});
        pin.handler();
        check_true(got.size() == 1 && got[0] == F::SOURCE_ALARM1, "callback_flags");
        rtc.offInterrupt();
        check_true(pin.handler == nullptr, "off_interrupt");
        mock.setRegister(0x0D, {0x00});
        rtc.onInterrupt(onFlags, &pin);
        check_true(pin.trigger == InputPin::kFalling, "on_interrupt_falling");
        rtc.offInterrupt();
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
