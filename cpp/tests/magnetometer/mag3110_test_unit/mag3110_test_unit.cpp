#include <stdio.h>
#include <string.h>
#include <math.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "MAG3110.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static bool close(float a, float b, float tol = 1e-3f) { return fabsf(a - b) <= tol; }

// Drivers that skip the waits.
class FastMinimal : public MAG3110Minimal {
public:
    explicit FastMinimal(RegisterConnection& c) : MAG3110Minimal(c) {}
protected:
    void _delay(uint32_t) override {}
};

class FastFull : public MAG3110Full {
public:
    explicit FastFull(RegisterConnection& c) : MAG3110Full(c) {}
    uint32_t timeout() const { return _timeoutMs; }
protected:
    void _delay(uint32_t) override {}
};

class MockInputPin : public InputPin {
public:
    Handler handler = nullptr;
    bool onEdge(Handler h, uint8_t) override { handler = h; return true; }
    void offEdge(Handler) override { handler = nullptr; }
    bool isHigh() override { return false; }
};

typedef std::vector<uint8_t> Bytes;

static void make(I2CConnectionMock& c, uint8_t who = 0xC4) {
    c.setRegister(0x07, {who});
}

static void put(I2CConnectionMock& c, int16_t x, int16_t y, int16_t z, uint8_t status = 0x0F) {
    c.setRegister(0x00, {status});
    c.setRegister(0x01, {(uint8_t)((x >> 8) & 0xFF), (uint8_t)(x & 0xFF), (uint8_t)((y >> 8) & 0xFF), (uint8_t)(y & 0xFF),
                         (uint8_t)((z >> 8) & 0xFF), (uint8_t)(z & 0xFF)});
}

static uint8_t reg(const I2CConnectionMock& c, uint16_t r) {
    auto it = c.registers().find(r);
    return it == c.registers().end() ? 0 : it->second;
}

static std::vector<Bytes> writes_to(const I2CConnectionMock& c, uint8_t r) {
    std::vector<Bytes> out;
    for (auto& w : c.writes()) if (w.size() >= 2 && w[0] == r) out.push_back(Bytes(w.begin() + 1, w.end()));
    return out;
}

static float g_cb[3];
static int g_cb_count = 0;
static void on_data(float x, float y, float z) { g_cb[0] = x; g_cb[1] = y; g_cb[2] = z; g_cb_count++; }

int main() {
    {
        I2CConnectionMock c;
        make(c);
        FastMinimal m(c);
        check_true(c.writes().empty(), "constructor_no_bus_access");
        check_true(m.init(), "init_ok");
        check_true(writes_to(c, 0x11) == std::vector<Bytes>({{0x80}}), "init_ctrl2");
        check_true(reg(c, 0x10) == 0x01, "init_ctrl1");

        put(c, 4660, -1000, 10000);
        c.clearWrites();
        float x, y, z;
        check_true(m.read_field(x, y, z), "read_ok");
        check_true(close(x, 466.0f) && close(y, -100.0f) && close(z, 1000.0f), "read_converted");
        int16_t rx, ry, rz;
        put(c, 32767, -32768, -1, 0x08);
        check_true(m.read_raw(rx, ry, rz) && rx == 32767 && ry == -32768 && rz == -1, "read_raw_limits");

        put(c, 0, 0, 0, 0x07);
        check_true(!m.read_field(x, y, z) && m.last_error() == MAG3110Minimal::ERR_TIMEOUT, "zyxdr_timeout");

        I2CConnectionMock bad;
        make(bad, 0x48);
        FastMinimal mb(bad);
        check_true(!mb.init() && mb.last_error() == MAG3110Minimal::ERR_ID, "wrong_who_am_i");
    }
    {
        I2CConnectionMock c;
        make(c);
        FastFull f(c);
        f.init();
        uint8_t id = 0;
        check_true(f.who_am_i(id) && id == 0xC4, "who_am_i");

        c.clearWrites();
        check_true(f.set_rate(0.63f, 32), "set_rate_ok");
        auto w = writes_to(c, 0x10);
        check_true(w.size() == 2 && w[0] == Bytes({0x00}) && w[1] == Bytes({0xC9}), "set_rate_standby_then_0xC9");
        float odr; uint8_t osr;
        check_true(f.get_rate(odr, osr) && close(odr, 0.625f) && osr == 32, "get_rate");
        check_true(f.timeout() >= 3200, "rate_timeout");
        f.set_rate(5.0f, 128);
        check_true(reg(c, 0x10) == ((1 << 5) | (3 << 3) | 0x01), "set_rate_nearest");
        check_true(!f.set_rate(10.0f, 48) && f.last_error() == MAG3110Minimal::ERR_ARG, "set_rate_bad_osr");
        check_true(!f.set_rate(0.0f, 16) && f.last_error() == MAG3110Minimal::ERR_ARG, "set_rate_bad_odr");
        f.set_rate(80.0f, 16);
        check_true(reg(c, 0x10) == 0x01, "set_rate_80");

        f.standby();
        check_true((reg(c, 0x10) & 0x01) == 0, "standby");
        f.active();
        check_true((reg(c, 0x10) & 0x01) == 1, "active");

        put(c, 100, 200, 300, 0x08);
        c.clearWrites();
        float x, y, z;
        check_true(f.trigger(x, y, z), "trigger_ok");
        w = writes_to(c, 0x10);
        check_true(!w.empty() && w.back() == Bytes({0x02}), "trigger_tm");
        check_true(close(x, 10.0f) && close(y, 20.0f) && close(z, 30.0f), "trigger_value");
        f.active();

        f.set_fast_read(true);
        check_true(reg(c, 0x10) == 0x05, "fast_read_bit");
        c.setRegister(0x00, {0x08});
        c.setRegister(0x01, {0x12, 0xFE, 0x7F});  // FR: the burst skips the LSB registers
        int16_t rx, ry, rz;
        check_true(f.read_raw(rx, ry, rz) && rx == 0x12 * 256 && ry == -2 * 256 && rz == 0x7F * 256, "fast_read_raw");
        f.set_fast_read(false);
        check_true(reg(c, 0x10) == 0x01, "fast_read_off");

        f.set_raw_mode(true);
        check_true(reg(c, 0x11) == 0xA0, "raw_on");
        f.set_raw_mode(false);
        check_true(reg(c, 0x11) == 0x80, "raw_off");

        c.clearWrites();
        check_true(f.set_offsets(1000, -1, -10000), "set_offsets_ok");
        check_true(c.writes().back() == Bytes({0x09, 0x07, 0xD0, 0xFF, 0xFE, 0xB1, 0xE0}), "set_offsets_bytes");
        int16_t ox, oy, oz;
        check_true(f.get_offsets(ox, oy, oz) && ox == 1000 && oy == -1 && oz == -10000, "get_offsets");
        check_true(!f.set_offsets(10001, 0, 0) && f.last_error() == MAG3110Minimal::ERR_ARG, "set_offsets_range");

        put(c, 300, -50, 21, 0x08);
        c.clearWrites();
        check_true(f.calibrate_offsets(3, ox, oy, oz) && ox == 300 && oy == -50 && oz == 21, "calibrate_offsets");
        auto w2 = writes_to(c, 0x11);
        check_true(w2.size() == 2 && w2[0] == Bytes({0xA0}) && w2[1] == Bytes({0x80}), "calibrate_raw_mode");
        int16_t gx, gy, gz;
        check_true(f.get_offsets(gx, gy, gz) && gx == 300 && gy == -50 && gz == 21, "calibrate_stored");
        check_true(!f.calibrate_offsets(0, ox, oy, oz) && f.last_error() == MAG3110Minimal::ERR_ARG, "calibrate_samples");

        float t;
        c.setRegister(0x0F, {0xF6});
        check_true(f.read_temperature(t) && t == -10.0f, "temperature");
        uint8_t s;
        c.setRegister(0x00, {0x88});
        check_true(f.read_status(s) && s == 0x88, "read_status");
        check_true(f.poll_interrupt(), "poll_interrupt_true");
        c.setRegister(0x00, {0x07});
        check_true(!f.poll_interrupt(), "poll_interrupt_false");

        c.clearWrites();
        check_true(!f.sensor_reset() && f.last_error() == MAG3110Minimal::ERR_TIMEOUT, "sensor_reset_timeout");
        check_true(writes_to(c, 0x11).front() == Bytes({0x90}), "sensor_reset_write");

        const int16_t hx[4] = {100, 0, -100, 0}, hy[4] = {0, 100, 0, -100};
        const float want[4] = {0.0f, 90.0f, 180.0f, 270.0f};
        bool hok = true;
        for (int i = 0; i < 4; i++) {
            put(c, hx[i], hy[i], 0, 0x08);
            float h;
            hok = hok && f.heading(h) && close(h, want[i], 1e-2f);
        }
        check_true(hok, "heading");

        MockInputPin pin;
        f.on_interrupt(on_data, &pin);
        check_true(pin.handler != nullptr, "interrupt_subscribed");
        put(c, 10, 20, 30, 0x08);
        pin.handler();
        check_true(g_cb_count == 1 && close(g_cb[0], 1.0f) && close(g_cb[2], 3.0f), "interrupt_callback");
        f.off_interrupt();
        check_true(pin.handler == nullptr, "interrupt_off");
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
