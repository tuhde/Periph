#include <stdio.h>
#include <stdint.h>
#include <string.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "Ds1307.h"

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

static bool onlyWrite(const I2CConnectionMock& mock, const std::vector<uint8_t>& expected) {
    auto w = dataWrites(mock);
    return w.size() == 1 && w[0] == expected;
}

int main() {
    // Constructor: reads SECONDS once, writes nothing.
    {
        I2CConnectionMock mock;
        Ds1307Minimal rtc(mock);
        check_true(dataWrites(mock).empty(), "init_no_write");
        check_true(mock.writes().size() == 1 && mock.writes()[0] == std::vector<uint8_t>{0x00}, "init_reads_seconds");
    }

    // getDatetime: 2026-11-29 Sunday 14:30:45, CH set (masked off); 12-hour decoding.
    {
        I2CConnectionMock mock;
        mock.setRegister(0x00, {0xC5, 0x30, 0x14, 0x07, 0x29, 0x11, 0x26});
        Ds1307Minimal rtc(mock);
        Ds1307Minimal::DateTime dt;
        rtc.getDatetime(dt);
        check_true(dt.second == 45 && dt.minute == 30 && dt.hour == 14, "get_datetime_time");
        check_true(dt.year == 2026 && dt.month == 11 && dt.day == 29 && dt.weekday == 7, "get_datetime_date");
        mock.setRegister(0x02, {0x62});
        rtc.getDatetime(dt);
        check_true(dt.hour == 14, "get_datetime_12h_pm");
        mock.setRegister(0x02, {0x52});
        rtc.getDatetime(dt);
        check_true(dt.hour == 0, "get_datetime_12am");
        mock.setRegister(0x02, {0x72});
        rtc.getDatetime(dt);
        check_true(dt.hour == 12, "get_datetime_12pm");
        mock.setRegister(0x02, {0x51});
        rtc.getDatetime(dt);
        check_true(dt.hour == 11, "get_datetime_11am");
        mock.setRegister(0x02, {0x23});
        rtc.getDatetime(dt);
        check_true(dt.hour == 23, "get_datetime_23h");
    }

    // setDatetime: one 7-byte write at 0x00, CH = 0, 24-hour mode; range checks write nothing.
    {
        I2CConnectionMock mock;
        mock.setRegister(0x00, {0x80, 0x00, 0x40});
        Ds1307Minimal rtc(mock);
        mock.clearWrites();
        Ds1307Minimal::DateTime dt = {2026, 11, 29, 7, 23, 59, 58};
        check_true(rtc.setDatetime(dt), "set_datetime_ok");
        check_true(onlyWrite(mock, {0x00, 0x58, 0x59, 0x23, 0x07, 0x29, 0x11, 0x26}), "set_datetime_one_write");
        mock.clearWrites();
        const Ds1307Minimal::DateTime bad[] = {
            {2100, 1, 1, 5, 0, 0, 0}, {1999, 1, 1, 5, 0, 0, 0}, {2026, 1, 1, 0, 0, 0, 0},
            {2026, 1, 1, 8, 0, 0, 0}, {2026, 13, 1, 1, 0, 0, 0}, {2026, 1, 32, 1, 0, 0, 0},
            {2026, 1, 1, 1, 24, 0, 0}, {2026, 1, 1, 1, 0, 60, 0}, {2026, 1, 1, 1, 0, 0, 60},
        };
        bool allRejected = true;
        for (const auto& b : bad) allRejected = allRejected && !rtc.setDatetime(b);
        check_true(allRejected, "set_datetime_rejects_out_of_range");
        check_true(dataWrites(mock).empty(), "set_datetime_rejected_no_write");
    }

    // CH: halt / start keep the seconds; isRunning / valid follow CH.
    {
        I2CConnectionMock mock;
        mock.setRegister(0x00, {0x42});
        Ds1307Full rtc(mock);
        check_true(rtc.isRunning() && rtc.valid(), "is_running_true");
        rtc.halt();
        check_true(regValue(mock, 0x00) == 0xC2, "halt");
        check_true(!rtc.isRunning() && !rtc.valid(), "is_running_false");
        rtc.start();
        check_true(regValue(mock, 0x00) == 0x42, "start");
    }

    // Partial reads.
    {
        I2CConnectionMock mock;
        mock.setRegister(0x00, {0x05, 0x07, 0x69, 0x03, 0x31, 0x12, 0x99});
        Ds1307Full rtc(mock);
        uint8_t hour, minute, second;
        rtc.getTime(hour, minute, second);
        check_true(hour == 21 && minute == 7 && second == 5, "get_time_12h");
        uint16_t year;
        uint8_t month, day, weekday;
        rtc.getDate(year, month, day, weekday);
        check_true(year == 2099 && month == 12 && day == 31 && weekday == 3, "get_date");
    }

    // setTime keeps CH and the 12-hour mode; setDate writes 0x03-0x06.
    {
        I2CConnectionMock mock;
        mock.setRegister(0x00, {0x80, 0x00, 0x40});
        Ds1307Full rtc(mock);
        mock.clearWrites();
        check_true(rtc.setTime(13, 45, 30), "set_time_ok");
        check_true(onlyWrite(mock, {0x00, 0xB0, 0x45, 0x61}), "set_time_keeps_ch_12h");
        mock.setRegister(0x00, {0x00, 0x00, 0x00});
        mock.clearWrites();
        rtc.setTime(0, 0, 9);
        check_true(onlyWrite(mock, {0x00, 0x09, 0x00, 0x00}), "set_time_24h");
        mock.clearWrites();
        check_true(!rtc.setTime(24, 0, 0) && dataWrites(mock).empty(), "set_time_rejects");
        check_true(rtc.setDate(2024, 2, 29, 4), "set_date_ok");
        check_true(onlyWrite(mock, {0x03, 0x04, 0x29, 0x02, 0x24}), "set_date");
        mock.clearWrites();
        check_true(!rtc.setDate(2026, 0, 1, 1) && dataWrites(mock).empty(), "set_date_rejects");
    }

    // 12/24-hour switch re-enters the hour.
    {
        I2CConnectionMock mock;
        mock.setRegister(0x02, {0x00});
        Ds1307Full rtc(mock);
        rtc.setHourMode(true);
        check_true(regValue(mock, 0x02) == 0x52, "hour_mode_midnight_12h");
        mock.setRegister(0x02, {0x12});
        rtc.setHourMode(true);
        check_true(regValue(mock, 0x02) == 0x72, "hour_mode_noon_12h");
        mock.setRegister(0x02, {0x23});
        rtc.setHourMode(true);
        check_true(regValue(mock, 0x02) == 0x71, "hour_mode_23_12h");
        rtc.setHourMode(false);
        check_true(regValue(mock, 0x02) == 0x23, "hour_mode_back_24h");
    }

    // CONTROL: square wave keeps OUT, setOutput clears SQWE and keeps RS.
    {
        I2CConnectionMock mock;
        mock.setRegister(0x07, {0x83});
        Ds1307Full rtc(mock);
        rtc.setSquareWave(1);
        check_true(regValue(mock, 0x07) == 0x90, "square_wave_1hz");
        rtc.setSquareWave(4096);
        check_true(regValue(mock, 0x07) == 0x91, "square_wave_4096");
        rtc.setSquareWave(8192);
        check_true(regValue(mock, 0x07) == 0x92, "square_wave_8192");
        rtc.setSquareWave(32768);
        check_true(regValue(mock, 0x07) == 0x93, "square_wave_32768");
        rtc.setSquareWave(0);
        check_true(regValue(mock, 0x07) == 0x83, "square_wave_off");
        mock.clearWrites();
        check_true(!rtc.setSquareWave(512) && dataWrites(mock).empty(), "square_wave_rejects");
        rtc.setSquareWave(1);
        rtc.setOutput(false);
        check_true(regValue(mock, 0x07) == 0x00, "output_low");
        rtc.setOutput(true);
        check_true(regValue(mock, 0x07) == 0x80 && rtc.getControl() == 0x80, "output_high");
    }

    // RAM: offset 0x08, range checks, no wrap.
    {
        I2CConnectionMock mock;
        Ds1307Full rtc(mock);
        mock.clearWrites();
        const uint8_t hi[] = {0x48, 0x69};
        check_true(rtc.writeRam(0, hi, 2), "write_ram_ok");
        check_true(onlyWrite(mock, {0x08, 0x48, 0x69}), "write_ram");
        uint8_t buf[2] = {0, 0};
        check_true(rtc.readRam(0, buf, 2) && buf[0] == 0x48 && buf[1] == 0x69, "read_ram");
        const uint8_t a5 = 0xA5;
        rtc.writeRam(55, &a5, 1);
        buf[0] = 0;
        check_true(regValue(mock, 0x3F) == 0xA5 && rtc.readRam(55, buf, 1) && buf[0] == 0xA5, "write_ram_last");
        mock.clearWrites();
        check_true(!rtc.readRam(56, buf, 1), "ram_rejects_address");
        check_true(!rtc.readRam(50, buf, 7) && !rtc.writeRam(55, hi, 2), "ram_rejects_wrap");
        check_true(!rtc.readRam(0, buf, 0) && !rtc.writeRam(0, hi, 0), "ram_rejects_empty");
        check_true(dataWrites(mock).empty(), "ram_rejected_no_write");
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
