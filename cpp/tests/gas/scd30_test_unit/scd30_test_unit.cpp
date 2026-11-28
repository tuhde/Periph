#include <stdio.h>
#include <string.h>
#include <math.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "Scd30.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static std::vector<uint8_t> word(uint16_t v) {
    uint8_t b[2] = {(uint8_t)(v >> 8), (uint8_t)(v & 0xFF)};
    return {b[0], b[1], SCD30Minimal::crc8(b, 2)};
}

static std::vector<uint8_t> measurement(float co2, float t, float rh, bool bad = false) {
    float f[3] = {co2, t, rh};
    std::vector<uint8_t> out;
    for (int i = 0; i < 3; i++) {
        uint32_t bits;
        memcpy(&bits, &f[i], 4);
        for (int h = 0; h < 2; h++) {
            uint16_t w = h == 0 ? (uint16_t)(bits >> 16) : (uint16_t)(bits & 0xFFFF);
            auto x = word(w);
            out.insert(out.end(), x.begin(), x.end());
        }
    }
    if (bad) out[17] ^= 0x01;
    return out;
}

static std::vector<uint8_t> cmd(uint16_t c) { return {(uint8_t)(c >> 8), (uint8_t)(c & 0xFF)}; }

static std::vector<uint8_t> cmd(uint16_t c, uint16_t a) {
    auto w = word(a);
    return {(uint8_t)(c >> 8), (uint8_t)(c & 0xFF), w[0], w[1], w[2]};
}

static bool last_is(const I2CConnectionMock& c, const std::vector<uint8_t>& expect) {
    return !c.writes().empty() && c.writes().back() == expect;
}

int main() {
    const uint8_t beef[2] = {0xBE, 0xEF}, zero[2] = {0, 0};
    check_true(SCD30Minimal::crc8(beef, 2) == 0x92, "crc8_beef");
    check_true(SCD30Minimal::crc8(zero, 2) == 0x81, "crc8_zero");

    I2CConnectionMock c;
    SCD30Full s(c);
    check_true(c.writes().empty(), "constructor_no_bus_access");
    c.queueRead(word(0x0342));
    c.queueRead(word(2));
    check_true(s.init(), "init");
    check_true(c.writes().size() == 3 && c.writes()[0] == cmd(0xD100) && c.writes()[1] == cmd(0x4600)
               && c.writes()[2] == cmd(0x0010, 0), "init_sequence");

    c.clearWrites();
    c.queueRead(word(0));
    c.queueRead(word(1));
    c.queueRead(measurement(812.5f, 23.25f, 45.5f));
    SCD30Measurement m;
    check_true(s.read(m), "read");
    check_true(m.co2_ppm == 812.5f && m.temperature_c == 23.25f && m.humidity_rh == 45.5f, "read_values");
    check_true(c.writes().size() == 3 && c.writes()[0] == cmd(0x0202) && c.writes()[1] == cmd(0x0202)
               && c.writes()[2] == cmd(0x0300), "read_polls_until_ready");

    c.queueRead(word(1)); c.queueRead(measurement(400.0f, 20.0f, 50.0f));
    check_true(s.read_co2() == 400.0f, "read_co2");
    c.queueRead(word(1)); c.queueRead(measurement(400.0f, -5.5f, 50.0f));
    check_true(s.read_temperature() == -5.5f, "read_temperature_negative");
    c.queueRead(word(1)); c.queueRead(measurement(400.0f, 20.0f, 61.25f));
    check_true(s.read_humidity() == 61.25f, "read_humidity");

    bool ready = false;
    c.queueRead(word(1));
    check_true(s.data_ready(ready) && ready, "data_ready_true");
    c.queueRead(word(0));
    check_true(s.data_ready(ready) && !ready, "data_ready_false");
    c.clearWrites();
    c.queueRead(measurement(1000.0f, 21.0f, 40.0f));
    check_true(s.read_measurement(m) && m.co2_ppm == 1000.0f && m.humidity_rh == 40.0f, "read_measurement");
    check_true(c.writes().size() == 1 && c.writes()[0] == cmd(0x0300), "read_measurement_no_poll");

    c.queueRead(measurement(1.0f, 2.0f, 3.0f, true));
    check_true(!s.read_measurement(m) && s.last_error() == SCD30Minimal::ERR_CRC, "crc_error");
    c.failNextReads(1);
    check_true(s.read_word(0x0202) == -1 && s.last_error() == SCD30Minimal::ERR_BUS, "bus_error");

    check_true(s.start(101325) && last_is(c, cmd(0x0010, 1013)), "start_pressure_mbar");
    check_true(s.start(70049) && last_is(c, cmd(0x0010, 700)), "start_pressure_rounds_down");
    check_true(s.start(70050) && last_is(c, cmd(0x0010, 701)), "start_pressure_rounds_up");
    check_true(s.start() && last_is(c, cmd(0x0010, 0)), "start_no_pressure");
    size_t n = c.writes().size();
    check_true(!s.start(69999) && s.last_error() == SCD30Minimal::ERR_ARG, "start_low_rejected");
    check_true(!s.start(140001), "start_high_rejected");
    check_true(c.writes().size() == n, "start_rejected_no_traffic");
    check_true(s.stop() && last_is(c, cmd(0x0104)), "stop");

    check_true(s.set_interval(5) && last_is(c, cmd(0x4600, 5)), "set_interval");
    c.queueRead(word(5));
    check_true(s.get_interval() == 5, "get_interval");
    check_true(!s.set_interval(1) && !s.set_interval(1801), "interval_rejected");

    check_true(s.set_auto_calibration(true) && last_is(c, cmd(0x5306, 1)), "set_asc_on");
    check_true(s.set_auto_calibration(false) && last_is(c, cmd(0x5306, 0)), "set_asc_off");
    bool asc = false;
    c.queueRead(word(1));
    check_true(s.get_auto_calibration(asc) && asc, "get_asc");

    check_true(s.set_forced_calibration(420) && last_is(c, cmd(0x5204, 420)), "set_frc");
    c.queueRead(word(400));
    check_true(s.get_forced_calibration() == 400, "get_frc");
    check_true(!s.set_forced_calibration(399) && !s.set_forced_calibration(2001), "frc_rejected");

    check_true(s.set_temperature_offset(1.5f) && last_is(c, cmd(0x5403, 150)), "set_offset");
    check_true(s.set_temperature_offset(0.014f) && last_is(c, cmd(0x5403, 1)), "set_offset_rounds");
    c.queueRead(word(275));
    check_true(fabsf(s.get_temperature_offset() - 2.75f) < 1e-6f, "get_offset");
    check_true(!s.set_temperature_offset(-0.5f) && !s.set_temperature_offset(655.36f), "offset_rejected");
    check_true(!s.set_temperature_offset(NAN), "offset_nan_rejected");

    check_true(s.set_altitude(520) && last_is(c, cmd(0x5102, 520)), "set_altitude");
    c.queueRead(word(520));
    check_true(s.get_altitude() == 520, "get_altitude");

    uint8_t major = 0, minor = 0;
    c.queueRead(word(0x0342));
    check_true(s.firmware_version(major, minor) && major == 3 && minor == 66, "firmware_version");

    c.queueRead(word(0xBEEF));
    check_true(s.read_word(0x1234) == 0xBEEF && last_is(c, cmd(0x1234)), "read_word");
    check_true(s.write_word(0x5102, 0xBEEF) && last_is(c, {0x51, 0x02, 0xBE, 0xEF, 0x92}), "write_word_crc");

    s.start(95000);
    c.clearWrites();
    check_true(s.soft_reset(), "soft_reset");
    check_true(c.writes().size() == 2 && c.writes()[0] == cmd(0xD304) && c.writes()[1] == cmd(0x0010, 950),
               "soft_reset_restarts");
    s.stop();
    c.clearWrites();
    s.soft_reset();
    check_true(c.writes().size() == 1 && c.writes()[0] == cmd(0xD304), "soft_reset_stopped");

    // timeout: interval 2 s + 1 s margin (empty queue reads as 0x0000 with a bad CRC → use words)
    s.set_interval(2);
    for (int i = 0; i < 40; i++) c.queueRead(word(0));
    check_true(!s.read(m) && s.last_error() == SCD30Minimal::ERR_TIMEOUT, "read_timeout");

    I2CConnectionMock c2;
    SCD30Full s2(c2);
    c2.queueRead(word(0x0342));
    c2.queueRead(word(0));
    c2.queueRead(word(1));
    c2.queueRead(measurement(1.0f, 2.0f, 3.0f));
    check_true(s2.init() && s2.read(m), "bad_interval_fallback");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
