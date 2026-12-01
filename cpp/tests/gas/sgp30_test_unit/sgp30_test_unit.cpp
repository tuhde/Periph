#include <stdio.h>
#include <string.h>
#include <math.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "Sgp30.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

// Driver that records the waits instead of sleeping.
template <class Base>
class Fast : public Base {
public:
    explicit Fast(Connection& c) : Base(c) {}
    std::vector<uint32_t> waits;
protected:
    void _delay(uint32_t ms) override { waits.push_back(ms); }
};

static std::vector<uint8_t> word(uint16_t v) {
    uint8_t b[2] = {(uint8_t)(v >> 8), (uint8_t)(v & 0xFF)};
    return {b[0], b[1], SGP30Minimal::crc8(b, 2)};
}

static std::vector<uint8_t> words(std::initializer_list<uint16_t> ws) {
    std::vector<uint8_t> out;
    for (uint16_t w : ws) { auto x = word(w); out.insert(out.end(), x.begin(), x.end()); }
    return out;
}

static std::vector<uint8_t> cmd(uint16_t c, std::initializer_list<uint16_t> args = {}) {
    std::vector<uint8_t> out = {(uint8_t)(c >> 8), (uint8_t)(c & 0xFF)};
    auto w = words(args);
    out.insert(out.end(), w.begin(), w.end());
    return out;
}

static bool writes_are(const I2CConnectionMock& c, std::initializer_list<std::vector<uint8_t>> expect) {
    return c.writes() == std::vector<std::vector<uint8_t>>(expect);
}

static bool last_is(const I2CConnectionMock& c, const std::vector<uint8_t>& expect) {
    return !c.writes().empty() && c.writes().back() == expect;
}

int main() {
    const uint8_t beef[2] = {0xBE, 0xEF};
    check_true(SGP30Minimal::crc8(beef, 2) == 0x92, "crc8_beef");

    {
        I2CConnectionMock c;
        Fast<SGP30Minimal> m(c);
        check_true(c.writes().empty(), "constructor_no_bus_access");
        c.queueRead(words({0x0000, 0x0123, 0x4567}));
        check_true(m.init(), "init_ok");
        check_true(writes_are(c, {cmd(0x3682), cmd(0x2003)}), "init_sequence");
        check_true(m.waits == std::vector<uint32_t>({1, 10}), "init_waits");

        c.clearWrites();
        m.waits.clear();
        SGP30Measurement r{};
        c.queueRead(words({400, 0}));
        check_true(m.read(r) && r.co2eq_ppm == 400 && r.tvoc_ppb == 0, "read_init_phase");
        check_true(writes_are(c, {cmd(0x2008)}) && m.waits == std::vector<uint32_t>({12}), "read_command");
        c.queueRead(words({812, 1234}));
        check_true(m.read(r) && r.co2eq_ppm == 812 && r.tvoc_ppb == 1234, "read_values");
        auto bad = words({999, 999});
        bad[5] ^= 0xFF;
        c.queueRead(bad);
        check_true(!m.read(r) && m.last_error() == SGP30Minimal::ERR_CRC && r.co2eq_ppm == 812, "read_crc_error");
        c.failNextReads(1);
        check_true(!m.read(r) && m.last_error() == SGP30Minimal::ERR_BUS, "read_bus_error");
    }

    I2CConnectionMock c;
    Fast<SGP30Full> s(c);
    c.queueRead(words({0x0000, 0x0123, 0x4567}));
    s.init();

    c.queueRead(words({60000, 5}));
    check_true(s.read_co2eq() == 60000, "read_co2eq");
    c.queueRead(words({400, 60000}));
    check_true(s.read_tvoc() == 60000, "read_tvoc");

    c.clearWrites();
    s.waits.clear();
    uint16_t a = 0, b = 0;
    c.queueRead(words({13600, 18200}));
    check_true(s.read_raw(a, b) && a == 13600 && b == 18200, "read_raw");
    check_true(writes_are(c, {cmd(0x2050)}) && s.waits == std::vector<uint32_t>({25}), "read_raw_command");

    c.clearWrites();
    c.queueRead(words({0x8A3C, 0x91B2}));
    check_true(s.get_baseline(a, b) && a == 0x8A3C && b == 0x91B2, "get_baseline");
    check_true(writes_are(c, {cmd(0x2015)}), "get_baseline_command");

    c.clearWrites();
    s.set_baseline(0x8A3C, 0x91B2);
    check_true(writes_are(c, {cmd(0x201E, {0x91B2, 0x8A3C})}), "set_baseline_order");

    c.clearWrites();
    s.set_humidity(15.5f);
    check_true(writes_are(c, {cmd(0x2061, {0x0F80})}), "set_humidity_example");
    s.set_humidity(0.0f);
    check_true(last_is(c, cmd(0x2061, {0x0000})), "set_humidity_off");
    s.set_humidity(11.57f);
    check_true(last_is(c, cmd(0x2061, {0x0B92})), "set_humidity_default");
    s.set_humidity(255.996f);
    check_true(last_is(c, cmd(0x2061, {0xFFFF})), "set_humidity_max");
    check_true(!s.set_humidity(256.0f) && s.last_error() == SGP30Minimal::ERR_ARG, "set_humidity_too_high");
    check_true(!s.set_humidity(-1.0f), "set_humidity_negative");

    float ah = SGP30Minimal::absolute_humidity(50.0f, 25.0f);
    check_true(fabsf(ah - 11.5f) < 0.1f, "absolute_humidity");
    c.clearWrites();
    check_true(fabsf(s.set_humidity_from_rh(50.0f, 25.0f) - ah) < 1e-6f, "set_humidity_from_rh_returns");
    check_true(writes_are(c, {cmd(0x2061, {(uint16_t)floorf(ah * 256.0f + 0.5f)})}), "set_humidity_from_rh_word");

    c.clearWrites();
    s.init_air_quality();
    check_true(writes_are(c, {cmd(0x2003)}), "init_air_quality");

    c.clearWrites();
    s.waits.clear();
    bool ok = false;
    c.queueRead(word(0xD400));
    check_true(s.self_test(ok) && ok, "self_test_passed");
    check_true(writes_are(c, {cmd(0x2032)}) && s.waits == std::vector<uint32_t>({220}), "self_test_command");
    c.queueRead(word(0x0000));
    check_true(s.self_test(ok) && !ok, "self_test_failed");

    c.queueRead(word(0x0020));
    check_true(s.feature_set() == 0x0020, "feature_set");
    uint64_t serial = 0;
    c.queueRead(words({0x0000, 0x0123, 0x4567}));
    check_true(s.serial_id(serial) && serial == 0x000001234567ULL, "serial_id");
    c.queueRead(words({0xFFFF, 0xFFFF, 0xFFFF}));
    check_true(s.serial_id(serial) && serial == 0xFFFFFFFFFFFFULL, "serial_id_48bit");

    I2CConnectionMock gc;
    c.clearWrites();
    check_true(s.soft_reset(gc), "soft_reset_ok");
    check_true(writes_are(gc, {{0x06}}), "soft_reset_general_call");
    check_true(writes_are(c, {cmd(0x2003)}), "soft_reset_reinit");

    c.clearWrites();
    c.queueRead(word(0xBEEF));
    check_true(s.read_word(0x202F) == 0xBEEF && writes_are(c, {cmd(0x202F)}), "read_word");
    c.queueRead({0xBE, 0xEF, 0x00});
    check_true(s.read_word(0x202F) == -1 && s.last_error() == SGP30Minimal::ERR_CRC, "read_word_crc");
    const uint8_t data[2] = {0xBE, 0xEF};
    s.write_command(0x2061, data, 2);
    check_true(last_is(c, {0x20, 0x61, 0xBE, 0xEF, 0x92}), "write_command_crc");
    s.write_command(0x2003);
    check_true(last_is(c, {0x20, 0x03}), "write_command_no_data");
    check_true(!s.write_command(0x2061, data, 1) && s.last_error() == SGP30Minimal::ERR_ARG, "write_command_odd");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
