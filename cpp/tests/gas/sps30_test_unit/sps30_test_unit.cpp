#include <stdio.h>
#include <string.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "Sps30.h"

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

// split data into 2-byte words, each followed by its CRC
static std::vector<uint8_t> words(const std::vector<uint8_t>& data) {
    std::vector<uint8_t> out;
    for (size_t i = 0; i + 1 < data.size(); i += 2) {
        out.push_back(data[i]);
        out.push_back(data[i + 1]);
        out.push_back(SPS30Minimal::crc8(&data[i], 2));
    }
    return out;
}

static std::vector<uint8_t> ptr(uint16_t p, const std::vector<uint8_t>& data = {}) {
    std::vector<uint8_t> out = {(uint8_t)(p >> 8), (uint8_t)(p & 0xFF)};
    auto w = words(data);
    out.insert(out.end(), w.begin(), w.end());
    return out;
}

static std::vector<uint8_t> string_response(const char* s) {
    std::vector<uint8_t> raw(32, 0);
    memcpy(raw.data(), s, strlen(s) < 32 ? strlen(s) : 32);
    return words(raw);
}

static std::vector<uint8_t> measured() {
    const float values[10] = {1.5f, 2.25f, 3.0f, 4.75f, 10.0f, 12.5f, 13.0f, 13.5f, 14.0f, 0.5f};
    std::vector<uint8_t> raw;
    for (float v : values) {
        uint32_t u;
        memcpy(&u, &v, 4);
        raw.push_back((uint8_t)(u >> 24));
        raw.push_back((uint8_t)(u >> 16));
        raw.push_back((uint8_t)(u >> 8));
        raw.push_back((uint8_t)u);
    }
    return words(raw);
}

static bool writes_are(const I2CConnectionMock& c, std::initializer_list<std::vector<uint8_t>> expect) {
    return c.writes() == std::vector<std::vector<uint8_t>>(expect);
}

static bool last_is(const I2CConnectionMock& c, const std::vector<uint8_t>& expect) {
    return !c.writes().empty() && c.writes().back() == expect;
}

static const std::vector<uint8_t> READY = words({0x00, 0x01});
static const std::vector<uint8_t> NOT_READY = words({0x00, 0x00});
static const std::vector<uint8_t> START = {0x00, 0x10, 0x03, 0x00, 0xAC};

int main() {
    const uint8_t beef[2] = {0xBE, 0xEF}, arg[2] = {0x03, 0x00};
    check_true(SPS30Minimal::crc8(beef, 2) == 0x92, "crc8_beef");
    check_true(SPS30Minimal::crc8(arg, 2) == 0xAC, "crc8_start_argument");

    {
        I2CConnectionMock c;
        Fast<SPS30Minimal> m(c);
        check_true(c.writes().empty(), "constructor_no_bus_access");
        c.queueRead(string_response("00080000"));
        check_true(m.init(), "init_ok");
        check_true(writes_are(c, {ptr(0xD025), START}) && m.waits == std::vector<uint32_t>({20}), "init_sequence");

        c.clearWrites();
        m.waits.clear();
        SPS30Mass r{};
        c.queueRead(READY);
        c.queueRead(measured());
        check_true(m.read(r) && r.pm1_0 == 1.5f && r.pm2_5 == 2.25f && r.pm4_0 == 3.0f && r.pm10 == 4.75f,
                   "read_values");
        check_true(writes_are(c, {ptr(0x0202), ptr(0x0300)}) && m.waits.empty(), "read_commands");

        c.clearWrites();
        m.waits.clear();
        c.queueRead(NOT_READY);
        c.queueRead(NOT_READY);
        c.queueRead(READY);
        c.queueRead(measured());
        check_true(m.read(r), "read_after_polls");
        check_true(writes_are(c, {ptr(0x0202), ptr(0x0202), ptr(0x0202), ptr(0x0300)}) &&
                   m.waits == std::vector<uint32_t>({100, 100}), "read_polls_100ms");

        m.waits.clear();
        for (int i = 0; i < 40; i++) c.queueRead(NOT_READY);
        check_true(!m.read(r) && m.last_error() == SPS30Minimal::ERR_TIMEOUT, "read_timeout");
        uint32_t total = 0;
        for (uint32_t w : m.waits) total += w;
        check_true(total == 4000, "read_timeout_4s");

        auto bad = measured();
        bad[58] ^= 0x01;
        c.queueRead(READY);
        c.queueRead(bad);
        r.pm1_0 = 99.0f;
        check_true(!m.read(r) && m.last_error() == SPS30Minimal::ERR_CRC && r.pm1_0 == 99.0f, "read_crc_error");
        c.failNextReads(1);
        check_true(!m.read(r) && m.last_error() == SPS30Minimal::ERR_BUS, "read_bus_error");

        I2CConnectionMock c2;
        Fast<SPS30Minimal> m2(c2);
        auto badArticle = string_response("00080000");
        badArticle[2] ^= 0xFF;
        c2.queueRead(badArticle);
        check_true(!m2.init() && m2.last_error() == SPS30Minimal::ERR_CRC && c2.writes().size() == 1,
                   "init_crc_error_no_start");
    }

    {
        I2CConnectionMock c;
        Fast<SPS30Full> s(c);
        c.queueRead(string_response("00080000"));
        s.init();

        SPS30Measurement a{};
        c.queueRead(READY);
        c.queueRead(measured());
        check_true(s.read_all(a) && a.pm1_0 == 1.5f && a.pm10 == 4.75f && a.nc0_5 == 10.0f && a.nc1_0 == 12.5f &&
                   a.nc2_5 == 13.0f && a.nc4_0 == 13.5f && a.nc10 == 14.0f && a.typical_size_um == 0.5f, "read_all");
        SPS30NumberConcentration n{};
        c.queueRead(READY);
        c.queueRead(measured());
        check_true(s.read_number_concentration(n) && n.nc0_5 == 10.0f && n.nc1_0 == 12.5f && n.nc2_5 == 13.0f &&
                   n.nc4_0 == 13.5f && n.nc10 == 14.0f, "read_number_concentration");

        c.clearWrites();
        bool ready = false;
        c.queueRead(READY);
        check_true(s.data_ready(ready) && ready && writes_are(c, {ptr(0x0202)}), "data_ready_true");
        c.queueRead(NOT_READY);
        check_true(s.data_ready(ready) && !ready, "data_ready_false");
        c.queueRead(words({0x01, 0x00}));
        check_true(s.data_ready(ready) && !ready, "data_ready_byte1_only");

        c.clearWrites();
        s.waits.clear();
        check_true(s.stop() && s.start(), "stop_start_ok");
        check_true(writes_are(c, {ptr(0x0104), START}) && s.waits == std::vector<uint32_t>({20, 20}), "stop_start");

        c.clearWrites();
        check_true(s.set_cleaning_interval(345600), "set_cleaning_interval_ok");
        check_true(writes_are(c, {ptr(0x8004, {0x00, 0x05, 0x46, 0x00})}), "set_cleaning_interval");
        s.set_cleaning_interval(0xFFFFFFFFu);
        check_true(last_is(c, ptr(0x8004, {0xFF, 0xFF, 0xFF, 0xFF})), "set_cleaning_interval_max");
        s.set_cleaning_interval(0);
        check_true(last_is(c, ptr(0x8004, {0, 0, 0, 0})), "set_cleaning_interval_disable");

        c.clearWrites();
        uint32_t interval = 0;
        c.queueRead(words({0x00, 0x09, 0x3A, 0x80}));
        check_true(s.get_cleaning_interval(interval) && interval == 604800 && writes_are(c, {ptr(0x8004)}),
                   "get_cleaning_interval");
        c.queueRead(words({0xFF, 0xFF, 0xFF, 0xFF}));
        check_true(s.get_cleaning_interval(interval) && interval == 0xFFFFFFFFu, "get_cleaning_interval_32bit");

        c.clearWrites();
        s.waits.clear();
        check_true(s.start_fan_cleaning() && writes_are(c, {ptr(0x5607)}) &&
                   s.waits == std::vector<uint32_t>({10000}), "start_fan_cleaning");

        char buf[33];
        c.clearWrites();
        c.queueRead(string_response("00080000"));
        check_true(s.article_code(buf, sizeof(buf)) && strcmp(buf, "00080000") == 0 && writes_are(c, {ptr(0xD025)}),
                   "article_code");
        c.clearWrites();
        c.queueRead(string_response("AB12CD34EF56GH78"));
        check_true(s.serial_number(buf, sizeof(buf)) && strcmp(buf, "AB12CD34EF56GH78") == 0 &&
                   writes_are(c, {ptr(0xD033)}), "serial_number");
        c.queueRead(string_response("XXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXX"));
        check_true(s.serial_number(buf, sizeof(buf)) && strlen(buf) == 32, "serial_number_32_chars");
        char small[5];
        c.queueRead(string_response("AB12CD34"));
        check_true(s.serial_number(small, sizeof(small)) && strcmp(small, "AB12") == 0, "serial_number_truncated");
        check_true(!s.serial_number(nullptr, 0) && s.last_error() == SPS30Minimal::ERR_ARG, "serial_number_no_buffer");

        c.clearWrites();
        s.waits.clear();
        check_true(s.reset() && writes_are(c, {ptr(0xD304)}) && s.waits == std::vector<uint32_t>({100}), "reset");

        c.clearWrites();
        c.queueRead(words({0xBE, 0xEF}));
        check_true(s.read_word(0x0202) == 0xBEEF && writes_are(c, {ptr(0x0202)}), "read_word");
        c.queueRead({0xBE, 0xEF, 0x00});
        check_true(s.read_word(0x0202) == -1 && s.last_error() == SPS30Minimal::ERR_CRC, "read_word_crc");
        const uint8_t startArg[2] = {0x03, 0x00};
        check_true(s.write_command(0x0010, startArg, 2) && last_is(c, START), "write_command_crc");
        check_true(s.write_command(0x0104) && last_is(c, {0x01, 0x04}), "write_command_no_data");
        check_true(!s.write_command(0x0010, startArg, 1) && s.last_error() == SPS30Minimal::ERR_ARG,
                   "write_command_odd");
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
