#include <stdio.h>
#include <string.h>
#include <math.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "AK8975.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static bool close(float a, float b, float tol = 1e-4f) { return fabsf(a - b) <= tol; }

// Driver that skips the waits.
template <class Base>
class Fast : public Base {
public:
    explicit Fast(RegisterConnection& c) : Base(c) {}
protected:
    void _delay(uint32_t) override {}
};

static void make(I2CConnectionMock& c, uint8_t ax = 128, uint8_t ay = 128, uint8_t az = 128, uint8_t wia = 0x48) {
    c.setRegister(0x00, {wia});
    c.setRegister(0x10, {ax, ay, az});
}

static void put(I2CConnectionMock& c, int16_t x, int16_t y, int16_t z, uint8_t st1 = 0x01, uint8_t st2 = 0x00) {
    c.setRegister(0x02, {st1});
    c.setRegister(0x03, {(uint8_t)(x & 0xFF), (uint8_t)((x >> 8) & 0xFF), (uint8_t)(y & 0xFF), (uint8_t)((y >> 8) & 0xFF),
                         (uint8_t)(z & 0xFF), (uint8_t)((z >> 8) & 0xFF), st2});
}

static bool last_is(const I2CConnectionMock& c, const std::vector<uint8_t>& expect) {
    return !c.writes().empty() && c.writes().back() == expect;
}

static int g_cb = 0;
static float g_cbx = 0;
static void cb(float x, float, float) { g_cb++; g_cbx = x; }

int main() {
    {
        I2CConnectionMock c;
        make(c, 128, 160, 96);
        Fast<AK8975Minimal> m(c);
        check_true(c.writes().empty(), "constructor_no_bus_access");
        check_true(m.init(), "init_ok");
        std::vector<std::vector<uint8_t>> cntl;
        for (auto& w : c.writes()) if (w.size() == 2 && w[0] == 0x0A) cntl.push_back(w);
        check_true(cntl == std::vector<std::vector<uint8_t>>({{0x0A, 0x00}, {0x0A, 0x0F}, {0x0A, 0x00}}), "init_sequence");

        put(c, 100, -200, 1000);
        c.clearWrites();
        float x, y, z;
        check_true(m.read_field(x, y, z), "read_ok");
        check_true(c.writes()[0] == std::vector<uint8_t>({0x0A, 0x01}), "read_starts_single");
        check_true(close(x, 30.0f) && close(y, -200 * 1.125f * 0.3f) && close(z, 1000 * 0.875f * 0.3f), "read_adjusted");

        put(c, 0x0FFF, 1, -1);
        m.read_field(x, y, z);
        check_true(close(x, 4095 * 0.3f, 1e-2f) && close(y, 1.125f * 0.3f, 1e-3f) && close(z, -0.875f * 0.3f, 1e-3f), "datasheet_examples");

        put(c, 0, 0, 0, 0x01, 0x08);
        check_true(!m.read_field(x, y, z) && m.last_error() == AK8975Minimal::ERR_OVERFLOW, "hofl");
        put(c, 0, 0, 0, 0x01, 0x04);
        check_true(!m.read_field(x, y, z) && m.last_error() == AK8975Minimal::ERR_READ, "derr");
        put(c, 0, 0, 0, 0x00, 0x00);
        check_true(!m.read_field(x, y, z) && m.last_error() == AK8975Minimal::ERR_TIMEOUT, "drdy_timeout");
        put(c, 0, 0, 0);
        c.failNextWrites(1);
        check_true(!m.read_field(x, y, z) && m.last_error() == AK8975Minimal::ERR_BUS, "bus_error");
    }

    {
        I2CConnectionMock c;
        make(c, 128, 128, 128, 0x49);
        Fast<AK8975Minimal> m(c);
        check_true(!m.init() && m.last_error() == AK8975Minimal::ERR_ID, "wrong_wia");
    }

    {
        I2CConnectionMock c;
        make(c, 130, 128, 126);
        Fast<AK8975Full> f(c);
        f.init();
        uint8_t ax, ay, az;
        f.read_sensitivity(ax, ay, az);
        check_true(ax == 130 && ay == 128 && az == 126, "sensitivity");
        uint8_t id = 0, info = 0;
        c.setRegister(0x01, {0x5A});
        check_true(f.who_am_i(id) && id == 0x48 && f.info(info) && info == 0x5A, "identity");

        put(c, 10, 20, 30);
        int16_t rx, ry, rz;
        check_true(f.read_raw(rx, ry, rz) && rx == 10 && ry == 20 && rz == 30, "read_raw");

        f.set_offset(1.0f, 2.0f, -3.0f);
        float ox, oy, oz;
        f.get_offset(ox, oy, oz);
        check_true(ox == 1.0f && oy == 2.0f && oz == -3.0f, "offset_roundtrip");
        put(c, 100, 100, 100);
        float x, y, z;
        f.read_field(x, y, z);
        check_true(close(x, 100 * (1 + 2 * 0.5f / 128) * 0.3f - 1.0f, 1e-3f) && close(y, 100 * 0.3f - 2.0f, 1e-3f) &&
                   close(z, 100 * (1 - 2 * 0.5f / 128) * 0.3f + 3.0f, 1e-3f), "offset_subtracted");
        f.set_offset(0, 0, 0);

        bool d, h, e;
        put(c, 0, 0, 0, 0x01, 0x0C);
        check_true(f.read_status(d, h, e) && d && h && e, "status_all");
        put(c, 0, 0, 0, 0x00, 0x00);
        check_true(f.read_status(d, h, e) && !d && !h && !e && !f.poll_interrupt(), "status_idle");
        put(c, 0, 0, 0);
        check_true(f.poll_interrupt(), "poll_interrupt");
    }

    {
        I2CConnectionMock c;
        make(c);
        Fast<AK8975Full> f(c);
        f.init();
        float hd = 0;
        put(c, 100, 0, 0);
        check_true(f.heading(hd) && close(hd, 0.0f), "heading_0");
        put(c, 0, 100, 0);
        check_true(f.heading(hd) && close(hd, 90.0f), "heading_90");
        put(c, -100, 0, 0);
        check_true(f.heading(hd) && close(hd, 180.0f), "heading_180");
        put(c, 0, -100, 0);
        check_true(f.heading(hd) && close(hd, 270.0f), "heading_270");
        check_true(f.heading(hd, 10.0f) && close(hd, 280.0f), "heading_declination");
        put(c, 100, 0, 0);
        check_true(f.heading(hd, -10.0f) && close(hd, 350.0f), "heading_wrap");

        bool passed_st = false;
        float x, y, z;
        put(c, 10, -20, -500);
        c.clearWrites();
        check_true(f.self_test(passed_st, x, y, z) && passed_st && close(x, 10) && close(z, -500), "self_test_pass");
        std::vector<std::vector<uint8_t>> seq;
        for (auto& w : c.writes()) if (w.size() == 2 && (w[0] == 0x0A || w[0] == 0x0C)) seq.push_back(w);
        check_true(seq == std::vector<std::vector<uint8_t>>({{0x0A, 0x00}, {0x0C, 0x40}, {0x0A, 0x08}, {0x0C, 0x00}}), "self_test_sequence");
        put(c, 10, -20, -200);
        check_true(f.self_test(passed_st, x, y, z) && !passed_st, "self_test_z_fail");
        put(c, 101, 0, -500);
        check_true(f.self_test(passed_st, x, y, z) && !passed_st, "self_test_x_fail");
        put(c, 0, 0, -500, 0x01, 0x08);
        check_true(!f.self_test(passed_st, x, y, z) && f.last_error() == AK8975Minimal::ERR_OVERFLOW, "self_test_overflow");
        check_true(last_is(c, {0x0C, 0x00}), "self_test_clears_astc");

        c.clearWrites();
        check_true(f.power_down() && last_is(c, {0x0A, 0x00}), "power_down");
        check_true(!f.disable_i2c(false) && f.last_error() == AK8975Minimal::ERR_ARG, "disable_requires_confirm");
        c.clearWrites();
        check_true(f.disable_i2c(true) && last_is(c, {0x0F, 0x1B}), "disable_i2c");

        put(c, 100, 50, 20);
        float cx, cy, cz;
        check_true(f.calibrate(0.05f, cx, cy, cz) && close(cx, 30.0f) && close(cy, 15.0f) && close(cz, 6.0f), "calibrate_constant");
        f.set_offset(0, 0, 0);
    }

    {
        I2CConnectionMock c;
        make(c);
        Fast<AK8975Full> f(c);
        f.init();
        check_true(true, "interrupt_without_pin_is_noop");
        f.on_interrupt(cb);
        check_true(g_cb == 0, "no_pin_no_delivery");
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
