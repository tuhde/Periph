#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "Max31341.h"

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

// Register writes carry the register byte plus at least one data byte.
static std::vector<Bytes> dataWrites(const I2CConnectionMock& mock) {
    std::vector<Bytes> out;
    for (const auto& w : mock.writes()) if (w.size() >= 2) out.push_back(w);
    return out;
}

static void preset(I2CConnectionMock& mock, uint8_t cfg1 = 0x0E, uint8_t cfg2 = 0x0C, uint8_t revid = 0x10) {
    mock.setRegister(0x00, {cfg1, cfg2, 0, 0, 0, 0});
    mock.setRegister(0x59, {revid});
}

static std::vector<uint32_t> delays;

class TestRtc : public Max31341Full {
public:
    explicit TestRtc(RegisterConnection& c) : Max31341Full(c) {}
protected:
    void _delay(uint32_t ms) override { delays.push_back(ms); }
};

static bool alarmEq(const Max31341Full::Alarm& a, int8_t s, int8_t mi, int8_t h, int8_t d, int8_t dt) {
    return a.second == s && a.minute == mi && a.hour == h && a.day == d && a.date == dt;
}

int main() {
    const int8_t ANY = Max31341Full::ANY;

    // Init from the power-up state: SWRSTN = 1, OSCONZ = 0, other bits kept.
    {
        I2CConnectionMock mock;
        preset(mock);
        Max31341Minimal rtc(mock);
        auto w = dataWrites(mock);
        check_true(rtc.valid() && w.size() == 1 && w[0] == Bytes({0x00, 0x07}), "init_leaves_reset");
    }
    {
        I2CConnectionMock mock;
        preset(mock, 0x07);
        Max31341Minimal rtc(mock);
        check_true(dataWrites(mock).empty(), "init_running_no_write");
    }
    {
        I2CConnectionMock mock;
        preset(mock, 0x07, 0x08);
        Max31341Minimal rtc(mock);
        auto w = dataWrites(mock);
        check_true(w.size() == 1 && w[0] == Bytes({0x01, 0x0C}), "init_sets_rd_rtc");
    }
    {
        I2CConnectionMock mock;
        preset(mock, 0x0E, 0x0C, 0x20);
        Max31341Minimal rtc(mock);
        check_true(!rtc.valid() && dataWrites(mock).empty(), "init_bad_revid");
    }

    // Calendar.
    {
        I2CConnectionMock mock;
        preset(mock, 0x07);
        mock.setRegister(0x06, {0x07, 0x45, 0x13, 0x01, 0x30, 0x11, 0x26});
        Max31341Minimal rtc(mock);
        Max31341Minimal::DateTime dt;
        rtc.getDatetime(dt);
        check_true(dt.year == 2026 && dt.month == 11 && dt.day == 30 && dt.weekday == 1 && dt.hour == 13 &&
                   dt.minute == 45 && dt.second == 7, "get_datetime");
        mock.setRegister(0x0B, {0x82, 0x05});
        rtc.getDatetime(dt);
        check_true(dt.year == 2105 && dt.month == 2, "get_datetime_century");
    }
    {
        I2CConnectionMock mock;
        preset(mock, 0x07);
        TestRtc rtc(mock);
        delays.clear();
        Max31341Minimal::DateTime dt = {2026, 11, 30, 1, 23, 59, 58};
        check_true(rtc.setDatetime(dt), "set_datetime_ok");
        auto w = dataWrites(mock);
        check_true(w.size() == 3 && w[0] == Bytes({0x06, 0x58, 0x59, 0x23, 0x01, 0x30, 0x11, 0x26}),
                   "set_datetime_burst");
        check_true(w.size() == 3 && w[1] == Bytes({0x01, 0x0E}) && w[2] == Bytes({0x01, 0x0C}) &&
                   delays == std::vector<uint32_t>({10}), "set_datetime_set_rtc_pulse");
        mock.clearWrites();
        Max31341Minimal::DateTime late = {2199, 12, 31, 7, 0, 0, 0};
        rtc.setDatetime(late);
        w = dataWrites(mock);
        check_true(w[0] == Bytes({0x06, 0x00, 0x00, 0x00, 0x07, 0x31, 0x92, 0x99}), "set_datetime_century");
        mock.clearWrites();
        Max31341Minimal::DateTime bad1 = {1999, 1, 1, 1, 0, 0, 0}, bad2 = {2200, 1, 1, 1, 0, 0, 0},
                                  bad3 = {2026, 13, 1, 1, 0, 0, 0}, bad4 = {2026, 1, 1, 0, 0, 0, 0},
                                  bad5 = {2026, 1, 1, 1, 24, 0, 0};
        check_true(!rtc.setDatetime(bad1) && !rtc.setDatetime(bad2) && !rtc.setDatetime(bad3) &&
                   !rtc.setDatetime(bad4) && !rtc.setDatetime(bad5) && dataWrites(mock).empty(),
                   "set_datetime_range");
    }

    // Full.
    I2CConnectionMock mock;
    preset(mock, 0x07);
    TestRtc rtc(mock);

    mock.setRegister(0x05, {Max31341Full::STATUS_OSC_STOP | Max31341Full::SOURCE_ALARM1});
    check_true(rtc.oscillatorStopped(), "oscillator_stopped_true");
    mock.setRegister(0x05, {0x00});
    check_true(!rtc.oscillatorStopped(), "oscillator_stopped_consumed");
    check_true(rtc.alarmFlag(1), "alarm_flag_kept");
    check_true(!rtc.alarmFlag(1), "alarm_flag_consumed");
    mock.setRegister(0x05, {Max31341Full::SOURCE_TIMER});
    check_true(!rtc.alarmFlag(2), "alarm2_flag_false");
    mock.setRegister(0x05, {Max31341Full::SOURCE_ALARM2});
    check_true(rtc.clearFlags() == (Max31341Full::SOURCE_TIMER | Max31341Full::SOURCE_ALARM2), "clear_flags_merged");
    mock.setRegister(0x05, {0x00});
    check_true(rtc.pollInterrupt() == 0, "clear_flags_empty");

    mock.clearWrites();
    rtc.stopOscillator();
    rtc.startOscillator();
    rtc.softReset();
    {
        auto w = dataWrites(mock);
        check_true(w == std::vector<Bytes>({{0x00, 0x0F}, {0x00, 0x07}, {0x00, 0x06}, {0x00, 0x07}}),
                   "oscillator_and_reset");
    }

    // Alarms.
    Max31341Full::Alarm a;
    mock.clearWrites();
    check_true(rtc.setAlarm(1, {30, 15, 7, ANY, ANY}), "set_alarm1_ok");
    check_true(dataWrites(mock)[0] == Bytes({0x0D, 0x30, 0x15, 0x07, 0x80}) && (reg(mock, 0x04) & 0x01),
               "set_alarm1_hms");
    rtc.getAlarm(1, a);
    check_true(alarmEq(a, 30, 15, 7, ANY, ANY), "get_alarm1_hms");
    mock.clearWrites();
    rtc.setAlarm(1, {0, 0, 12, 5, ANY});
    check_true(dataWrites(mock)[0] == Bytes({0x0D, 0x00, 0x00, 0x12, 0x45}), "set_alarm1_day");
    rtc.getAlarm(1, a);
    check_true(alarmEq(a, 0, 0, 12, 5, ANY), "get_alarm1_day");
    mock.clearWrites();
    rtc.setAlarm(1, {ANY, ANY, ANY, ANY, ANY});
    check_true(dataWrites(mock)[0] == Bytes({0x0D, 0x80, 0x80, 0x80, 0x80}), "set_alarm1_every_second");
    mock.clearWrites();
    rtc.setAlarm(2, {ANY, 5, 6, ANY, 31});
    check_true(dataWrites(mock)[0] == Bytes({0x11, 0x05, 0x06, 0x31}) && (reg(mock, 0x04) & 0x02),
               "set_alarm2_date");
    rtc.getAlarm(2, a);
    check_true(alarmEq(a, ANY, 5, 6, ANY, 31), "get_alarm2_date");
    rtc.disableAlarm(2);
    check_true((reg(mock, 0x04) & 0x03) == 0x01, "disable_alarm2");
    mock.clearWrites();
    check_true(!rtc.setAlarm(3, {ANY, ANY, ANY, ANY, ANY}) && !rtc.setAlarm(2, {1, ANY, ANY, ANY, ANY}) &&
               !rtc.setAlarm(1, {ANY, 1, ANY, ANY, ANY}) && !rtc.setAlarm(1, {0, 0, 0, 1, 1}) &&
               !rtc.setAlarm(1, {60, ANY, ANY, ANY, ANY}) && !rtc.setAlarm(2, {ANY, 0, 0, 8, ANY}) &&
               !rtc.getAlarm(0, a) && !rtc.disableAlarm(3) && dataWrites(mock).empty(), "alarm_invalid");

    // Square wave and external clock.
    rtc.setSquareWave(1);
    check_true(reg(mock, 0x00) == 0x01, "square_wave_1hz");
    rtc.setSquareWave(8192);
    check_true(reg(mock, 0x00) == 0x05, "square_wave_8192");
    rtc.setSquareWave(0);
    check_true(reg(mock, 0x00) == 0x45, "square_wave_off");
    check_true(!rtc.setSquareWave(2), "square_wave_invalid");
    mock.setRegister(0x00, {0x07});
    rtc.setExternalClock(50);
    check_true(reg(mock, 0x00) == 0x97 && reg(mock, 0x58) == 0x01, "ext_clock_50");
    rtc.setExternalClock(1);
    check_true(reg(mock, 0x00) == 0x87 && reg(mock, 0x58) == 0x00, "ext_clock_1");
    rtc.setExternalClock(0);
    check_true(reg(mock, 0x00) == 0x07 && reg(mock, 0x58) == 0x02, "ext_clock_off");
    check_true(!rtc.setExternalClock(100), "ext_clock_invalid");

    // Timer.
    mock.clearWrites();
    rtc.setTimer(32, 16, true);
    check_true(dataWrites(mock) == std::vector<Bytes>({{0x03, 0x07}, {0x15, 32}, {0x03, 0x17}}), "set_timer_sequence");
    rtc.pauseTimer();
    check_true(reg(mock, 0x03) == 0x37, "pause_timer");
    rtc.resumeTimer();
    check_true(reg(mock, 0x03) == 0x17, "resume_timer");
    rtc.stopTimer();
    check_true(reg(mock, 0x03) == 0x07, "stop_timer");
    mock.setRegister(0x14, {0x2A});
    check_true(rtc.readTimer() == 0x2A, "read_timer");
    check_true(!rtc.setTimer(0, 16) && !rtc.setTimer(10, 100), "timer_invalid");

    // Comparator, power management, trickle charger.
    mock.setRegister(0x56, {0x0D});
    rtc.setComparator(2.0f, true);
    check_true(reg(mock, 0x56) == 0x0C && (reg(mock, 0x01) & 0x30) == 0x20 && (reg(mock, 0x02) & 0x40), "comparator");
    rtc.setComparator(1.3f);
    check_true((reg(mock, 0x01) & 0x30) == 0x00 && !(reg(mock, 0x02) & 0x40), "comparator_falling");
    check_true(!rtc.setComparator(1.5f), "comparator_invalid");
    rtc.setPowerManagement();
    check_true(reg(mock, 0x56) == 0x01, "power_management_auto");
    rtc.setPowerManagement(Max31341Full::SUPPLY_BACKUP);
    check_true(reg(mock, 0x56) == 0x0D, "power_management_backup");
    rtc.setPowerManagement(Max31341Full::SUPPLY_VCC);
    check_true(reg(mock, 0x56) == 0x05, "power_management_vcc");
    check_true(!rtc.setPowerManagement(2), "power_management_invalid");
    rtc.setTrickleCharger(3);
    check_true(reg(mock, 0x57) == 0x08, "trickle_3k");
    rtc.setTrickleCharger(11, true);
    check_true(reg(mock, 0x57) == 0x0F, "trickle_11k_diode");
    rtc.setTrickleCharger(0);
    check_true(reg(mock, 0x57) == 0x00, "trickle_off");
    check_true(!rtc.setTrickleCharger(4), "trickle_invalid");

    rtc.setDigitalInterruptPolarity(true);
    check_true(reg(mock, 0x02) & 0x20, "eip1_rising");
    rtc.setDigitalInterruptPolarity(false);
    check_true(!(reg(mock, 0x02) & 0x20), "eip1_falling");
    mock.setRegister(0x01, {0x0C});
    rtc.setTimeout(false);
    check_true(reg(mock, 0x01) == 0x04, "timeout_off");
    rtc.setTimeout(true);
    check_true(reg(mock, 0x01) == 0x0C, "timeout_on");

    mock.clearWrites();
    rtc.enterDataRetention();
    rtc.exitDataRetention();
    check_true(dataWrites(mock) == std::vector<Bytes>({{0x01, 0x4C}, {0x00, 0x0F}, {0x01, 0x0C}, {0x00, 0x07}}),
               "data_retention");

    // RAM.
    mock.clearWrites();
    const uint8_t msg[4] = {'a', 'b', 'c', 'd'};
    rtc.writeRam(60, msg, 4);
    check_true(dataWrites(mock) == std::vector<Bytes>({{0x52, 'a', 'b', 'c', 'd'}}), "write_ram");
    uint8_t buf[4] = {0};
    check_true(rtc.readRam(60, buf, 4) && memcmp(buf, msg, 4) == 0, "read_ram");
    check_true(!rtc.readRam(61, buf, 4) && !rtc.readRam(64, buf, 1) && !rtc.readRam(0, buf, 0) &&
               !rtc.writeRam(63, msg, 2), "ram_invalid");

    check_true(rtc.revision() == 0x1, "revision");

    // Interrupt enable.
    mock.setRegister(0x00, {0x07});
    mock.setRegister(0x04, {0x00});
    rtc.enableInterrupt(Max31341Full::SOURCE_TIMER | Max31341Full::SOURCE_DIGITAL | Max31341Full::SOURCE_ANALOG);
    check_true(reg(mock, 0x04) == 0x34 && reg(mock, 0x00) == 0x47, "enable_interrupt");
    rtc.disableInterrupt(Max31341Full::SOURCE_DIGITAL);
    check_true(reg(mock, 0x04) == 0x24, "disable_interrupt");
    check_true(!rtc.enableInterrupt(0) && !rtc.enableInterrupt(0x08) && !rtc.disableInterrupt(0x40),
               "interrupt_invalid");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
