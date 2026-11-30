#include <stdio.h>
#include <string.h>
#include <math.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "Scd41.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

// Driver with a fake clock: delays advance the clock instead of sleeping.
class FastSCD41 : public SCD41Full {
public:
    explicit FastSCD41(Connection& c) : SCD41Full(c) {}
    uint32_t clock = 0;
protected:
    void _delay(uint32_t ms) override { clock += ms; }
    uint32_t _now() override { return clock; }
};

static std::vector<uint8_t> word(uint16_t v) {
    uint8_t b[2] = {(uint8_t)(v >> 8), (uint8_t)(v & 0xFF)};
    return {b[0], b[1], SCD41Minimal::crc8(b, 2)};
}

static std::vector<uint8_t> words(std::initializer_list<uint16_t> ws) {
    std::vector<uint8_t> out;
    for (uint16_t w : ws) { auto x = word(w); out.insert(out.end(), x.begin(), x.end()); }
    return out;
}

static std::vector<uint8_t> cmd(uint16_t c) { return {(uint8_t)(c >> 8), (uint8_t)(c & 0xFF)}; }

static std::vector<uint8_t> cmd(uint16_t c, uint16_t a) {
    auto w = word(a);
    return {(uint8_t)(c >> 8), (uint8_t)(c & 0xFF), w[0], w[1], w[2]};
}

static bool writes_are(const I2CConnectionMock& c, std::initializer_list<std::vector<uint8_t>> expect) {
    return c.writes() == std::vector<std::vector<uint8_t>>(expect);
}

static bool last_is(const I2CConnectionMock& c, const std::vector<uint8_t>& expect) {
    return !c.writes().empty() && c.writes().back() == expect;
}

int main() {
    const uint8_t beef[2] = {0xBE, 0xEF}, offs[2] = {0x07, 0xE6};
    check_true(SCD41Minimal::crc8(beef, 2) == 0x92, "crc8_beef");
    check_true(SCD41Minimal::crc8(offs, 2) == 0x48, "crc8_offset_example");

    const auto STOP = cmd(0x3F86), START = cmd(0x21B1), START_LP = cmd(0x21AC);

    I2CConnectionMock c;
    FastSCD41 s(c);
    check_true(c.writes().empty(), "constructor_no_bus_access");
    c.queueRead(words({0x1234, 0x5678, 0x9ABC}));
    check_true(s.init(), "init");
    check_true(writes_are(c, {STOP, cmd(0x3682), START}), "init_sequence");

    c.clearWrites();
    c.queueRead(word(0x0000));
    c.queueRead(word(0x8000));
    c.queueRead(word(0x8006));
    c.queueRead({0x01, 0xF4, 0x33, 0x66, 0x67, 0xA2, 0x5E, 0xB9, 0x3C});
    SCD41Measurement m;
    check_true(s.read(m), "read");
    check_true(m.co2_ppm == 500.0f && fabsf(m.temperature_c - 25.0f) < 0.01f && fabsf(m.humidity_rh - 37.0f) < 0.01f,
               "read_values");
    check_true(writes_are(c, {cmd(0xE4B8), cmd(0xE4B8), cmd(0xE4B8), cmd(0xEC05)}), "read_polls_until_ready");

    c.queueRead(word(1)); c.queueRead(words({812, 0x6667, 0x5EB9}));
    check_true(s.read_co2() == 812.0f, "read_co2");
    c.queueRead(word(1)); c.queueRead(words({400, 0x0000, 0x5EB9}));
    check_true(s.read_temperature() == -45.0f, "read_temperature_min");
    c.queueRead(word(1)); c.queueRead(words({400, 0x6667, 0x8000}));
    check_true(s.read_humidity() == 50.0f, "read_humidity");

    bool ready = false;
    c.queueRead(word(0x07FF));
    check_true(s.data_ready(ready) && ready, "data_ready_true");
    c.queueRead(word(0xF800));
    check_true(s.data_ready(ready) && !ready, "data_ready_false");
    c.clearWrites();
    c.queueRead(words({1000, 0x6667, 0x5EB9}));
    check_true(s.read_measurement(m) && m.co2_ppm == 1000.0f, "read_measurement");
    check_true(writes_are(c, {cmd(0xEC05)}), "read_measurement_no_poll");

    auto bad = words({1, 2, 3});
    bad[8] ^= 0x01;
    c.queueRead(bad);
    check_true(!s.read_measurement(m) && s.last_error() == SCD41Minimal::ERR_CRC, "crc_error");
    c.failNextReads(1);
    check_true(s.read_word(0xE4B8) == -1 && s.last_error() == SCD41Minimal::ERR_BUS, "bus_error");

    c.clearWrites();
    check_true(s.set_temperature_offset(5.4f), "set_offset");
    check_true(writes_are(c, {STOP, cmd(0x241D, 0x07E6), START}), "set_offset_stop_restart");
    c.queueRead(word(1498));
    check_true(fabsf(s.get_temperature_offset() - 4.0f) < 0.01f, "get_offset");
    size_t n = c.writes().size();
    check_true(!s.set_temperature_offset(-0.5f) && s.last_error() == SCD41Minimal::ERR_ARG, "offset_negative_rejected");
    check_true(!s.set_temperature_offset(175.0f), "offset_high_rejected");
    check_true(!s.set_temperature_offset(NAN), "offset_nan_rejected");
    check_true(c.writes().size() == n, "offset_rejected_no_traffic");

    check_true(s.set_altitude(520) && c.writes()[c.writes().size() - 2] == cmd(0x2427, 520), "set_altitude");
    c.queueRead(word(520));
    check_true(s.get_altitude() == 520, "get_altitude");

    c.clearWrites();
    check_true(s.set_ambient_pressure(101325) && writes_are(c, {cmd(0xE000, 1013)}), "ambient_pressure_no_stop");
    check_true(s.set_ambient_pressure(101350) && last_is(c, cmd(0xE000, 1014)), "ambient_pressure_rounds_up");
    check_true(!s.set_ambient_pressure(6553550) && s.last_error() == SCD41Minimal::ERR_ARG, "ambient_pressure_high");

    check_true(s.set_auto_calibration(false) && c.writes()[c.writes().size() - 2] == cmd(0x2416, 0), "set_asc_off");
    check_true(s.set_auto_calibration(true) && c.writes()[c.writes().size() - 2] == cmd(0x2416, 1), "set_asc_on");
    bool asc = false;
    c.queueRead(word(1));
    check_true(s.get_auto_calibration(asc) && asc, "get_asc");
    c.queueRead(word(0));
    check_true(s.get_auto_calibration(asc) && !asc, "get_asc_off");

    c.clearWrites();
    int32_t corr = 0;
    c.queueRead(word(0x8000 - 20));
    check_true(s.force_recalibration(420, corr) && corr == -20, "frc_correction");
    check_true(writes_are(c, {STOP, cmd(0x362F, 420), START}), "frc_sequence");
    c.clearWrites();
    c.queueRead(word(0xFFFF));
    check_true(!s.force_recalibration(420, corr) && s.last_error() == SCD41Minimal::ERR_FRC, "frc_failed");
    check_true(last_is(c, START), "frc_failed_restarts");

    uint64_t serial = 0;
    c.queueRead(words({0x1234, 0x5678, 0x9ABC}));
    check_true(s.serial_number(serial) && serial == 0x123456789ABCull, "serial_number");
    bool ok = false;
    c.queueRead(word(0));
    check_true(s.self_test(ok) && ok, "self_test_ok");
    c.queueRead(word(1));
    check_true(s.self_test(ok) && !ok, "self_test_fail");

    c.clearWrites();
    check_true(s.persist_settings() && s.factory_reset() && s.reinit(), "maintenance");
    check_true(writes_are(c, {STOP, cmd(0x3615), START, STOP, cmd(0x3632), START, STOP, cmd(0x3646), START}),
               "maintenance_commands");

    c.clearWrites();
    check_true(s.start_low_power_periodic() && writes_are(c, {STOP, START_LP}), "start_low_power");
    check_true(s.set_altitude(0) && last_is(c, START_LP), "restart_low_power");

    check_true(s.stop_periodic(), "stop_periodic");
    c.clearWrites();
    check_true(s.set_altitude(100) && writes_are(c, {cmd(0x2427, 100)}), "idle_no_stop");
    check_true(s.start_periodic() && last_is(c, START), "start_periodic_from_idle");

    // single shot: periodic mode is stopped and restarted around the measurement
    c.clearWrites();
    c.queueRead(words({650, 0x6667, 0x5EB9}));
    check_true(s.measure_single_shot(m) && m.co2_ppm == 650.0f && fabsf(m.temperature_c - 25.0f) < 0.01f
               && fabsf(m.humidity_rh - 37.0f) < 0.01f, "single_shot_values");
    check_true(writes_are(c, {STOP, cmd(0x219D), cmd(0xEC05), START}), "single_shot_sequence");
    c.clearWrites();
    c.queueRead(words({0, 0x6667, 0x8000}));
    float t = 0, rh = 0;
    check_true(s.measure_single_shot_rht_only(t, rh) && fabsf(t - 25.0f) < 0.01f && rh == 50.0f,
               "single_shot_rht_values");
    check_true(writes_are(c, {STOP, cmd(0x2196), cmd(0xEC05), START}), "single_shot_rht_sequence");
    check_true(s.stop_periodic(), "stop_before_single_shot");
    c.clearWrites();
    c.queueRead(words({700, 0x6667, 0x5EB9}));
    check_true(s.measure_single_shot(m) && writes_are(c, {cmd(0x219D), cmd(0xEC05)}), "single_shot_idle_no_restart");
    auto bad2 = words({1, 2, 3});
    bad2[2] ^= 0x01;
    c.queueRead(bad2);
    m.co2_ppm = -1.0f;
    check_true(!s.measure_single_shot(m) && s.last_error() == SCD41Minimal::ERR_CRC && m.co2_ppm == -1.0f,
               "single_shot_crc_error");
    check_true(s.start_periodic(), "restart_after_single_shot");

    c.queueRead(word(0xBEEF));
    check_true(s.read_word(0x1234) == 0xBEEF && last_is(c, cmd(0x1234)), "read_word");
    check_true(s.write_word(0x2427, 0xBEEF) && last_is(c, {0x24, 0x27, 0xBE, 0xEF, 0x92}), "write_word_crc");

    // timeout: 6 s in periodic mode on the fake clock
    s.clock = 0;
    for (int i = 0; i < 80; i++) c.queueRead(word(0));
    check_true(!s.read(m) && s.last_error() == SCD41Minimal::ERR_TIMEOUT, "read_timeout");
    check_true(s.clock >= 6000 && s.clock < 6300, "read_timeout_after_6s");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
