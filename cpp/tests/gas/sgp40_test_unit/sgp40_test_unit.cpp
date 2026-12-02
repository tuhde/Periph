#include <stdio.h>
#include <string.h>
#include <math.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "Sgp40.h"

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
    return {b[0], b[1], SGP40Minimal::crc8(b, 2)};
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
    check_true(SGP40Minimal::crc8(beef, 2) == 0x92, "crc8_beef");
    const uint8_t rh[2] = {0x80, 0x00}, t[2] = {0x66, 0x66}, mn[2] = {0, 0}, mx[2] = {0xFF, 0xFF};
    check_true(SGP40Minimal::crc8(rh, 2) == 0xA2 && SGP40Minimal::crc8(t, 2) == 0x93, "crc8_default_compensation");
    check_true(SGP40Minimal::crc8(mn, 2) == 0x81 && SGP40Minimal::crc8(mx, 2) == 0xAC, "crc8_min_max");

    {
        I2CConnectionMock c;
        Fast<SGP40Minimal> m(c);
        check_true(c.writes().empty(), "constructor_no_bus_access");
        c.queueRead(words({0x0000, 0x0123, 0x4567}));
        check_true(m.init(), "init_ok");
        check_true(writes_are(c, {cmd(0x3682)}), "init_sequence");

        c.clearWrites();
        m.waits.clear();
        SGP40Measurement r{};
        c.queueRead(words({30000}));
        check_true(m.read(r) && r.voc_raw == 30000 && r.voc_index == 0, "read_values");
        check_true(writes_are(c, {cmd(0x260F, {0x8000, 0x6666})}) && m.waits == std::vector<uint32_t>({30}),
                   "read_command");
        auto bad = words({31000});
        bad[2] ^= 0xFF;
        c.queueRead(bad);
        check_true(!m.read(r) && m.last_error() == SGP40Minimal::ERR_CRC && r.voc_raw == 30000, "read_crc_error");
        c.failNextReads(1);
        check_true(!m.read(r) && m.last_error() == SGP40Minimal::ERR_BUS, "read_bus_error");
    }

    {
        GasIndexAlgorithm a;
        bool blackout = true;
        for (int i = 0; i < 46; i++) if (a.process(30000) != 0) blackout = false;
        check_true(blackout, "blackout");
        bool inRange = true;
        for (int i = 0; i < 300; i++) { int32_t v = a.process(30000); if (v < 1 || v > 500) inRange = false; }
        check_true(inRange, "index_range");
        GasIndexAlgorithm b;
        for (int i = 0; i < 1500; i++) b.process(30000);
        int32_t steady = b.process(30000);
        check_true(steady >= 50 && steady <= 150, "index_steady_state");
        int32_t drop = 0;
        for (int i = 0; i < 120; i++) drop = b.process(25000);
        check_true(drop > steady, "index_rises_on_voc_event");
        b.reset();
        check_true(b.process(30000) == 0, "algorithm_reset");
    }

    I2CConnectionMock c;
    Fast<SGP40Full> s(c);
    c.queueRead(words({0x0000, 0x0123, 0x4567}));
    s.init();

    c.clearWrites();
    s.waits.clear();
    uint16_t raw = 0;
    c.queueRead(words({31000}));
    check_true(s.read_raw(raw) && raw == 31000, "read_raw_default");
    check_true(writes_are(c, {cmd(0x260F, {0x8000, 0x6666})}) && s.waits == std::vector<uint32_t>({30}),
               "read_raw_default_cmd");

    c.clearWrites();
    c.queueRead(words({31000}));
    s.read_raw(raw, 50.0f, 25.0f);
    check_true(writes_are(c, {cmd(0x260F, {0x8000, 0x6666})}), "compensation_default_values");
    c.queueRead(words({31000}));
    s.read_raw(raw, 100.0f, 130.0f);
    check_true(last_is(c, cmd(0x260F, {0xFFFF, 0xFFFF})), "compensation_max");
    c.queueRead(words({31000}));
    s.read_raw(raw, 0.0f, -45.0f);
    check_true(last_is(c, cmd(0x260F, {0x0000, 0x0000})), "compensation_min");
    c.queueRead(words({31000}));
    s.read_raw(raw, 150.0f, 200.0f);
    check_true(last_is(c, cmd(0x260F, {0xFFFF, 0xFFFF})), "compensation_clamped");
    c.queueRead(words({31000}));
    s.read_raw(raw, 45.0f, 22.5f);
    const std::vector<uint8_t> live = cmd(0x260F, {29491, 25278});
    check_true(last_is(c, live), "compensation_live");

    s.set_compensation(45.0f, 22.5f);
    c.clearWrites();
    int32_t index = -1;
    c.queueRead(words({31000}));
    s.read_raw(raw);
    SGP40Measurement m{};
    c.queueRead(words({31000}));
    s.read(m);
    c.queueRead(words({31000}));
    s.read_voc_index(index);
    check_true(writes_are(c, {live, live, live}), "stored_compensation");
    s.clear_compensation();
    c.clearWrites();
    c.queueRead(words({31000}));
    s.read_raw(raw);
    check_true(writes_are(c, {cmd(0x260F, {0x8000, 0x6666})}), "default_compensation_restored");

    s.reset_algorithm();
    bool allZero = true;
    for (int i = 0; i < 46; i++) {
        c.queueRead(words({30000}));
        if (!s.read_voc_index(index) || index != 0) allZero = false;
    }
    check_true(allZero, "voc_index_blackout");
    c.queueRead(words({30000}));
    check_true(s.read_voc_index(index) && index >= 1 && index <= 500, "voc_index_after_blackout");
    c.queueRead(words({30000}));
    check_true(s.read_voc_index(index, 50.0f, 25.0f) && index >= 1 && index <= 500, "voc_index_compensated");
    s.reset_algorithm();
    c.queueRead(words({30000}));
    check_true(s.read_voc_index(index) && index == 0, "reset_restarts_blackout");

    c.clearWrites();
    s.waits.clear();
    bool passedTest = false;
    c.queueRead(words({0xD400}));
    check_true(s.self_test(passedTest) && passedTest, "self_test_passed");
    check_true(writes_are(c, {cmd(0x280E)}) && s.waits == std::vector<uint32_t>({320}), "self_test_command");
    c.queueRead(words({0x4B00}));
    check_true(s.self_test(passedTest) && !passedTest, "self_test_failed");
    c.queueRead(words({0xD4FF}));
    check_true(s.self_test(passedTest) && passedTest, "self_test_ignores_second_byte");

    c.clearWrites();
    check_true(s.heater_off() && writes_are(c, {cmd(0x3615)}), "heater_off");

    uint64_t serial = 0;
    c.queueRead(words({0x0000, 0x0123, 0x4567}));
    check_true(s.serial_number(serial) && serial == 0x000001234567ULL, "serial_number");
    c.queueRead(words({0xFFFF, 0xFFFF, 0xFFFF}));
    check_true(s.serial_number(serial) && serial == (1ULL << 48) - 1, "serial_number_48bit");

    I2CConnectionMock gc;
    c.clearWrites();
    check_true(s.soft_reset(gc), "soft_reset_ok");
    check_true(gc.writes() == std::vector<std::vector<uint8_t>>({{0x06}}) && c.writes().empty(), "soft_reset_general_call");

    c.clearWrites();
    c.queueRead(word(0xBEEF));
    check_true(s.read_word(0x3682) == 0xBEEF && writes_are(c, {cmd(0x3682)}), "read_word");
    const uint8_t two[2] = {0xBE, 0xEF};
    s.write_command(0x260F, two, 2);
    check_true(last_is(c, {0x26, 0x0F, 0xBE, 0xEF, 0x92}), "write_command_crc");
    s.write_command(0x3615);
    check_true(last_is(c, {0x36, 0x15}), "write_command_no_data");
    const uint8_t one[1] = {0x01};
    check_true(!s.write_command(0x260F, one, 1) && s.last_error() == SGP40Minimal::ERR_ARG, "write_command_odd");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
