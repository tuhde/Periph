#include <stdio.h>
#include <string.h>
#include <math.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "IST8310.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static bool close(float a, float b, float tol = 1e-3f) { return fabsf(a - b) <= tol; }

// Drivers that skip the waits.
class FastMinimal : public IST8310Minimal {
public:
    explicit FastMinimal(RegisterConnection& c) : IST8310Minimal(c) {}
protected:
    void _delay(uint32_t) override {}
};

class FastFull : public IST8310Full {
public:
    explicit FastFull(RegisterConnection& c, OutputPin* p = nullptr) : IST8310Full(c, p) {}
protected:
    void _delay(uint32_t) override {}
};

class MockPin : public OutputPin {
public:
    std::vector<bool> log;
    void set(bool high) override { log.push_back(high); }
};

typedef std::vector<uint8_t> Bytes;

static void make(I2CConnectionMock& c, uint8_t wai = 0x10) {
    c.setRegister(0x00, {wai});
}

static void put(I2CConnectionMock& c, int16_t x, int16_t y, int16_t z, uint8_t stat1 = 0x01) {
    c.setRegister(0x02, {stat1});
    c.setRegister(0x03, {(uint8_t)(x & 0xFF), (uint8_t)((x >> 8) & 0xFF), (uint8_t)(y & 0xFF), (uint8_t)((y >> 8) & 0xFF),
                         (uint8_t)(z & 0xFF), (uint8_t)((z >> 8) & 0xFF)});
}

static std::vector<Bytes> reg_writes(const I2CConnectionMock& c) {
    std::vector<Bytes> out;
    for (auto& w : c.writes()) if (w.size() == 2) out.push_back(w);
    return out;
}

static bool last_is(const I2CConnectionMock& c, const Bytes& expect) {
    return !c.writes().empty() && c.writes().back() == expect;
}

int main() {
    {
        I2CConnectionMock c;
        make(c);
        FastMinimal m(c);
        check_true(c.writes().empty(), "constructor_no_bus_access");
        check_true(m.init(), "init_ok");
        check_true(reg_writes(c) == std::vector<Bytes>({{0x41, 0x24}, {0x42, 0xC0}}), "init_defaults");

        put(c, 330, -660, 3300);
        c.clearWrites();
        float x, y, z;
        check_true(m.read_field(x, y, z), "read_ok");
        check_true(c.writes()[0] == Bytes({0x0A, 0x01}), "read_starts_single");
        check_true(close(x, 100.0f) && close(y, -200.0f) && close(z, 1000.0f), "read_converted");

        put(c, 32767, -32768, -1);
        m.read_field(x, y, z);
        check_true(close(x, 32767 / 3.3f, 1e-2f) && close(y, -32768 / 3.3f, 1e-2f) && close(z, -1 / 3.3f), "read_limits");

        put(c, 0, 0, 0, 0x00);
        check_true(!m.read_field(x, y, z) && m.last_error() == IST8310Minimal::ERR_TIMEOUT, "drdy_timeout");
        put(c, 0, 0, 0);
        c.failNextWrites(1);
        check_true(!m.read_field(x, y, z) && m.last_error() == IST8310Minimal::ERR_BUS, "bus_error");
    }

    {
        I2CConnectionMock c;
        make(c, 0x48);
        FastMinimal m(c);
        check_true(!m.init() && m.last_error() == IST8310Minimal::ERR_ID, "wrong_wai");
    }

    {
        I2CConnectionMock c;
        make(c);
        FastFull f(c);
        f.init();
        uint8_t id = 0;
        check_true(f.who_am_i(id) && id == 0x10, "who_am_i");
        put(c, 10, 20, -30);
        int16_t rx, ry, rz;
        check_true(f.read_raw(rx, ry, rz) && rx == 10 && ry == 20 && rz == -30, "read_raw");

        f.set_offset(1.0f, 2.0f, -3.0f);
        float ox, oy, oz;
        f.get_offset(ox, oy, oz);
        check_true(ox == 1.0f && oy == 2.0f && oz == -3.0f, "get_offset");
        put(c, 330, 330, 330);
        float x, y, z;
        f.read_field(x, y, z);
        check_true(close(x, 99.0f) && close(y, 98.0f) && close(z, 103.0f), "offset_subtracted");
        f.set_offset(0, 0, 0);

        bool b = true;
        c.setRegister(0x02, {0x00});
        check_true(f.data_ready(b) && !b, "data_ready_false");
        check_true(f.data_overrun(b) && !b, "data_overrun_false");
        c.setRegister(0x02, {0x02});
        check_true(f.data_ready(b) && !b, "data_ready_dor_only");
        check_true(f.data_overrun(b) && b, "data_overrun_true");
        c.setRegister(0x02, {0x01});
        check_true(f.data_ready(b) && b, "data_ready_true");

        check_true(f.set_averaging(1, 1) && last_is(c, {0x41, 0x00}), "avg_1_1");
        check_true(f.set_averaging(16, 2) && last_is(c, {0x41, 0x0C}), "avg_16_2");
        check_true(f.set_averaging(4, 8) && last_is(c, {0x41, 0x1A}), "avg_4_8");
        check_true(!f.set_averaging(3, 1) && f.last_error() == IST8310Minimal::ERR_ARG, "avg_invalid_xz");
        check_true(!f.set_averaging(1, 32) && f.last_error() == IST8310Minimal::ERR_ARG, "avg_invalid_y");

        c.clearWrites();
        check_true(f.soft_reset(), "soft_reset_ok");
        check_true(reg_writes(c) == std::vector<Bytes>({{0x0B, 0x01}, {0x41, 0x24}, {0x42, 0xC0}}), "soft_reset_sequence");
        check_true(!f.reset_pin() && f.last_error() == IST8310Minimal::ERR_NO_PIN, "reset_pin_missing");

        put(c, 100, 0, 0);
        float h;
        check_true(f.heading(h) && close(h, 0.0f), "heading_0");
        put(c, 0, 100, 0);
        f.heading(h);
        check_true(close(h, 90.0f), "heading_90");
        put(c, -100, 0, 0);
        f.heading(h);
        check_true(close(h, 180.0f), "heading_180");
        put(c, 0, -100, 0);
        f.heading(h);
        check_true(close(h, 270.0f), "heading_270");
        f.heading(h, 10.0f);
        check_true(close(h, 280.0f), "heading_declination");
        put(c, 100, 0, 0);
        f.heading(h, -10.0f);
        check_true(close(h, 350.0f), "heading_wraps");

        put(c, 99, 33, 66);
        float cx, cy, cz;
        check_true(f.calibrate(0.05f, cx, cy, cz) && close(cx, 30.0f) && close(cy, 10.0f) && close(cz, 20.0f), "calibrate_constant");
        f.get_offset(ox, oy, oz);
        check_true(ox == cx && oy == cy && oz == cz, "calibrate_stored");
        put(c, 0, 0, 0, 0x00);
        check_true(!f.calibrate(0.0f, cx, cy, cz), "calibrate_no_samples");
    }

    {
        I2CConnectionMock c;
        make(c);
        MockPin pin;
        FastFull f(c, &pin);
        check_true(pin.log == std::vector<bool>({true}), "rst_pin_idle_high");
        f.init();
        c.clearWrites();
        check_true(f.reset_pin(), "reset_pin_ok");
        check_true(pin.log == std::vector<bool>({true, false, true}), "reset_pin_pulse");
        check_true(reg_writes(c) == std::vector<Bytes>({{0x41, 0x24}, {0x42, 0xC0}}), "reset_pin_defaults");
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
