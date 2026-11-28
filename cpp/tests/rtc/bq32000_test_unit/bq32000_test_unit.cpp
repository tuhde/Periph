#include <stdio.h>
#include <stdint.h>
#include <math.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "BQ32000.h"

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

static bool keySequence(const I2CConnectionMock& mock, uint8_t sfr) {
    auto w = dataWrites(mock);
    return w.size() >= 3
        && w[0] == std::vector<uint8_t>{0x20, 0x5E}
        && w[1] == std::vector<uint8_t>{0x21, 0xC7}
        && w[2] == std::vector<uint8_t>{0x22, sfr};
}

int main() {
    // Constructor: reads the clock block once, writes nothing.
    {
        I2CConnectionMock mock;
        BQ32000Minimal rtc(mock);
        check_true(dataWrites(mock).empty(), "init_no_write");
        check_true(mock.writes().size() == 1 && mock.writes()[0] == std::vector<uint8_t>{0x00}, "init_reads_clock");
    }

    // getDatetime: 2026-11-28 Saturday 14:30:45 with STOP, OF, CENT_EN, CENT set (masked off).
    {
        I2CConnectionMock mock;
        mock.setRegister(0x00, {0xC5, 0xB0, 0xD4, 0x07, 0x28, 0x11, 0x26});
        BQ32000Minimal rtc(mock);
        BQ32000Minimal::DateTime dt;
        rtc.getDatetime(dt);
        check_true(dt.second == 45 && dt.minute == 30 && dt.hour == 14, "get_datetime_time");
        check_true(dt.year == 2026 && dt.month == 11 && dt.day == 28 && dt.weekday == 6, "get_datetime_date");
        mock.setRegister(0x03, {0x01});
        rtc.getDatetime(dt);
        check_true(dt.weekday == 0, "get_datetime_sunday");
    }

    // setDatetime: one 7-byte write at 0x00, STOP = OF = CENT_EN = CENT = 0, weekday + 1.
    {
        I2CConnectionMock mock;
        mock.setRegister(0x00, {0x80, 0x80, 0xC0});
        BQ32000Minimal rtc(mock);
        mock.clearWrites();
        BQ32000Minimal::DateTime dt = {2026, 11, 28, 6, 23, 59, 58};
        check_true(rtc.setDatetime(dt), "set_datetime_ok");
        auto w = dataWrites(mock);
        check_true(w.size() == 1 && w[0] == std::vector<uint8_t>{0x00, 0x58, 0x59, 0x23, 0x07, 0x28, 0x11, 0x26},
                   "set_datetime_one_write");
        BQ32000Minimal::DateTime sun = {2000, 1, 2, 0, 0, 0, 0};
        rtc.setDatetime(sun);
        check_true(regValue(mock, 0x03) == 0x01, "set_datetime_sunday");
        mock.clearWrites();
        BQ32000Minimal::DateTime bad = {2100, 1, 1, 5, 0, 0, 0};
        check_true(!rtc.setDatetime(bad), "set_datetime_rejects_2100");
        bad.year = 1999;
        check_true(!rtc.setDatetime(bad), "set_datetime_rejects_1999");
        bad.year = 2026; bad.weekday = 7;
        check_true(!rtc.setDatetime(bad), "set_datetime_rejects_weekday_7");
        check_true(dataWrites(mock).empty(), "set_datetime_rejected_no_write");
    }

    // Oscillator-fail flag and STOP bit: read-modify-write keeps the BCD values.
    {
        I2CConnectionMock mock;
        mock.setRegister(0x00, {0x42, 0xB7});
        BQ32000Full rtc(mock);
        check_true(rtc.oscillatorFailed(), "oscillator_failed_true");
        rtc.clearOscillatorFail();
        check_true(regValue(mock, 0x01) == 0x37, "clear_oscillator_fail");
        check_true(!rtc.oscillatorFailed(), "oscillator_failed_false");
        rtc.stopOscillator();
        check_true(regValue(mock, 0x00) == 0xC2, "stop_oscillator");
        rtc.startOscillator();
        check_true(regValue(mock, 0x00) == 0x42, "start_oscillator");
    }

    // Century bits keep the hours.
    {
        I2CConnectionMock mock;
        mock.setRegister(0x02, {0x23});
        BQ32000Full rtc(mock);
        rtc.setCentury(true, 1);
        check_true(regValue(mock, 0x02) == 0xE3, "set_century");
        bool en; uint8_t c;
        rtc.getCentury(en, c);
        check_true(en && c == 1, "get_century");
        rtc.setCentury(false);
        rtc.getCentury(en, c);
        check_true(regValue(mock, 0x02) == 0x23 && !en && c == 0, "clear_century");
    }

    // Calibration encoding.
    {
        check_true(BQ32000Full::ppmToCalibration(12.2f) == 0x06, "ppm_positive");
        check_true(BQ32000Full::ppmToCalibration(-20.0f) == 0x25, "ppm_negative");
        check_true(BQ32000Full::ppmToCalibration(63.0f) == 0x1F, "ppm_max");
        check_true(BQ32000Full::ppmToCalibration(-126.0f) == 0x3F, "ppm_min");
        check_true(BQ32000Full::ppmToCalibration(-1.0f) == 0x00, "ppm_small_negative");
        check_true(fabsf(BQ32000Full::calibrationToPpm(0x1E) - 61.035f) < 0.001f, "cal_to_ppm_positive");
        check_true(fabsf(BQ32000Full::calibrationToPpm(0x3F) + 126.139f) < 0.001f, "cal_to_ppm_negative");
        check_true(BQ32000Full::calibrationToPpm(0xC0) == 0.0f, "cal_to_ppm_ignores_out_ft");

        I2CConnectionMock mock;
        mock.setRegister(0x07, {0x80});
        BQ32000Full rtc(mock);
        check_true(rtc.setCalibration(-20.0f), "set_calibration_ok");
        check_true(regValue(mock, 0x07) == 0xA5, "set_calibration_keeps_out");
        check_true(fabsf(rtc.getCalibration() + 20.345f) < 0.001f, "get_calibration");
        mock.clearWrites();
        check_true(!rtc.setCalibration(64.0f) && !rtc.setCalibration(-127.0f), "set_calibration_rejects");
        check_true(dataWrites(mock).empty(), "set_calibration_rejected_no_write");
    }

    // IRQ level and calibration output (key sequence before every SFR write).
    {
        I2CConnectionMock mock;
        mock.setRegister(0x07, {0xC5});
        BQ32000Full rtc(mock);
        rtc.setIrq(false);
        check_true(regValue(mock, 0x07) == 0x05, "set_irq_low");
        rtc.setIrq(true);
        check_true(regValue(mock, 0x07) == 0x85, "set_irq_high");
        mock.clearWrites();
        check_true(rtc.setCalibrationOutput(1), "cal_output_1hz_ok");
        check_true(keySequence(mock, 0x01), "cal_output_key_sequence");
        check_true(regValue(mock, 0x07) == 0xC5, "cal_output_ft");
        mock.clearWrites();
        rtc.setCalibrationOutput(512);
        check_true(keySequence(mock, 0x00), "cal_output_512");
        rtc.setCalibrationOutput(0);
        check_true(regValue(mock, 0x07) == 0x85, "cal_output_off");
        check_true(!rtc.setCalibrationOutput(32768), "cal_output_rejects");
    }

    // Trickle charger: reset values 0x90 / 0xAA keep their reserved bits.
    {
        I2CConnectionMock mock;
        mock.setRegister(0x08, {0x90, 0xAA});
        BQ32000Full rtc(mock);
        rtc.enableTrickleCharge();
        check_true(regValue(mock, 0x09) == 0xA5, "trickle_enable_cfg2");
        check_true(regValue(mock, 0x08) == 0xB0, "trickle_enable_tch2");
        rtc.enableTrickleCharge(true);
        check_true(regValue(mock, 0x09) == 0xE5, "trickle_enable_fet");
        rtc.disableTrickleCharge();
        check_true(regValue(mock, 0x08) == 0x90 && regValue(mock, 0x09) == 0xAA, "trickle_disable");
    }

    // Raw access: reserved bits preserved on 0x08 / 0x09; range check.
    {
        I2CConnectionMock mock;
        mock.setRegister(0x08, {0x90, 0xAA});
        BQ32000Full rtc(mock);
        rtc.writeRegister(0x08, 0xFF);
        check_true(regValue(mock, 0x08) == 0xB0, "write_register_tch2");
        rtc.writeRegister(0x09, 0x00);
        check_true(regValue(mock, 0x09) == 0xA0, "write_register_cfg2");
        rtc.writeRegister(0x07, 0x5A);
        check_true(regValue(mock, 0x07) == 0x5A && rtc.readRegister(0x07) == 0x5A, "write_register_plain");
        check_true(rtc.readRegister(0x0A) == -1 && !rtc.writeRegister(0x22, 1), "register_range");
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
