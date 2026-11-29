#include <stdio.h>
#include <stdint.h>
#include <cmath>
#include "I2CConnectionMock.h"
#include "Tsl2591.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static bool near(float a, float b, float rel = 1e-4f) { return fabsf(a - b) <= rel * fmaxf(1.0f, fabsf(b)); }

typedef std::vector<std::vector<uint8_t>> Writes;

static uint8_t reg(const I2CConnectionMock& m, uint16_t r) {
    auto it = m.registers().find(r);
    return it == m.registers().end() ? 0 : it->second;
}

static void setCounts(I2CConnectionMock& m, uint16_t ch0, uint16_t ch1) {
    m.setRegister(0xB4, {(uint8_t)(ch0 & 0xFF), (uint8_t)(ch0 >> 8), (uint8_t)(ch1 & 0xFF), (uint8_t)(ch1 >> 8)});
}

static bool wrote(const I2CConnectionMock& m, std::vector<uint8_t> w) {
    for (const auto& x : m.writes()) if (x == w) return true;
    return false;
}

static Writes regWrites(const I2CConnectionMock& m) {
    Writes out;
    for (const auto& w : m.writes()) if (w.size() > 1) out.push_back(w);
    return out;
}

static std::vector<uint8_t> lastRegWrite(const I2CConnectionMock& m) {
    Writes w = regWrites(m);
    return w.empty() ? std::vector<uint8_t>() : w.back();
}

static float refLux(float ch0, float ch1, float again, float atimeMs) {
    float cpl = atimeMs * again / 408.0f;
    return (ch0 - ch1) * (1.0f - ch1 / ch0) / cpl;
}

// Counts follow the CONFIG register gain: the light level is fixed.
class LightMock : public I2CConnectionMock {
public:
    explicit LightMock(float base) : _base(base) { setRegister(0xB2, {0x50, 0x01}); }
protected:
    void _write_read(const uint8_t* data, size_t dlen, uint8_t* buf, size_t blen) override {
        if (dlen > 0 && data[0] == 0xB4) {
            static const float factor[4] = {1, 25, 428, 9876};
            float f = factor[(reg(*this, 0xA1) >> 4) & 0x03];
            float c0 = fminf(65535.0f, floorf(_base * f));
            float c1 = fminf(65535.0f, floorf(_base * f * 0.2f));
            setCounts(*this, (uint16_t)c0, (uint16_t)c1);
        }
        I2CConnectionMock::_write_read(data, dlen, buf, blen);
    }
private:
    float _base;
};

class FakePin : public InputPin {
public:
    void (*handler)() = nullptr;
    bool isHigh() override { return true; }
    bool onEdge(Handler cb, uint8_t) override { handler = cb; return true; }
    void offEdge(Handler) override { handler = nullptr; }
};

static int g_status = -1;
static int g_calls = 0;
static void onInt(uint8_t status) { g_status = status; g_calls++; }

typedef Tsl2591Minimal M;

int main() {
    Tsl2591Minimal::waitPercent = 0;   // skip the waits

    // Init sequence
    {
        I2CConnectionMock mock;
        mock.setRegister(0xB2, {0x50, 0x01});
        Tsl2591Full chip(mock);
        check_true(mock.writes().empty(), "constructor_no_bus_traffic");
        check_true(chip.init(), "init_ok");
        check_true(wrote(mock, {0xB2}), "init_reads_id");
        check_true(regWrites(mock) == Writes({{0xA1, 0x10}, {0xA0, 0x03}}), "init_sequence");
        check_true(wrote(mock, {0xB3}), "init_polls_status");
        check_true(chip.getGain() == M::GAIN_MEDIUM && chip.getIntegrationTime() == M::ATIME_100MS, "init_defaults");
    }
    {
        I2CConnectionMock mock;
        mock.setRegister(0xB2, {0x00, 0x01});
        Tsl2591Minimal chip(mock);
        check_true(!chip.init() && chip.lastError() == M::ERR_ID, "init_bad_id");
    }
    {
        I2CConnectionMock mock;
        mock.setRegister(0xB2, {0x50, 0x00});
        Tsl2591Minimal chip(mock);
        check_true(!chip.init() && chip.lastError() == M::ERR_TIMEOUT, "init_avalid_timeout");
    }
    {
        I2CConnectionMock mock;
        mock.failNextWrites(1);
        Tsl2591Minimal chip(mock);
        check_true(!chip.init() && chip.lastError() == M::ERR_BUS, "init_bus_error");
    }

    // read and the lux formula
    {
        I2CConnectionMock mock;
        mock.setRegister(0xB2, {0x50, 0x01});
        setCounts(mock, 1000, 200);
        Tsl2591Full chip(mock);
        chip.init();
        float lux = chip.read();
        check_true(near(lux, refLux(1000, 200, 25, 100)), "read_lux_formula");
        check_true(fabsf(lux - 104.448f) < 0.01f, "read_lux_value");
        check_true(wrote(mock, {0xB4}), "read_block_command");
        check_true(near(chip.readLux(), lux), "read_lux_alias");
        uint16_t c0 = 0, c1 = 0;
        check_true(chip.readRaw(c0, c1) && c0 == 1000 && c1 == 200, "read_raw");
        setCounts(mock, 0, 0);
        check_true(chip.read() == 0.0f && chip.lastError() == M::ERR_NONE, "read_zero_ch0");
        setCounts(mock, 36863, 100);
        check_true(std::isnan(chip.read()) && chip.lastError() == M::ERR_SATURATED, "read_saturated_100ms");
        setCounts(mock, 1000, 36863);
        check_true(std::isnan(chip.read()) && chip.lastError() == M::ERR_SATURATED, "read_saturated_ch1");
        setCounts(mock, 40000, 100);
        chip.setIntegrationTime(M::ATIME_200MS);
        check_true(chip.read() > 0.0f, "read_not_saturated_200ms");
        setCounts(mock, 65535, 100);
        chip.setIntegrationTime(M::ATIME_600MS);
        check_true(std::isnan(chip.read()), "read_saturated_600ms");
    }
    check_true(M::saturationCount(0) == 36863 && M::saturationCount(1) == 65535 && M::saturationCount(5) == 65535,
               "saturation_count");
    {
        static const uint8_t gains[4] = {M::GAIN_LOW, M::GAIN_MEDIUM, M::GAIN_HIGH, M::GAIN_MAX};
        static const float factors[4] = {1, 25, 428, 9876};
        bool ok = true;
        for (int g = 0; g < 4; g++)
            for (uint8_t a = 0; a < 6; a++)
                if (!near(M::calculateLux(5000, 1200, gains[g], a), refLux(5000, 1200, factors[g], (a + 1) * 100.0f))) ok = false;
        check_true(ok, "calculate_lux_all_settings");
        check_true(std::isnan(M::calculateLux(1, 0, 0x40, 0)) && std::isnan(M::calculateLux(1, 0, 0x15, 0)), "calculate_lux_bad_gain");
        check_true(std::isnan(M::calculateLux(1, 0, 0, 6)), "calculate_lux_bad_atime");
    }

    // gain / integration time
    {
        I2CConnectionMock mock;
        mock.setRegister(0xB2, {0x50, 0x01});
        Tsl2591Full chip(mock);
        chip.init();
        check_true(near(chip.luxFromRaw(1000, 200, M::GAIN_MEDIUM, 0), 104.448f), "lux_from_raw");
        mock.clearWrites();
        chip.setGain(M::GAIN_HIGH);
        check_true(regWrites(mock) == Writes({{0xA1, 0x20}, {0xA0, 0x01}, {0xA0, 0x03}}), "set_gain_writes");
        check_true(chip.getGain() == M::GAIN_HIGH, "get_gain");
        check_true(!chip.setGain(0x15) && chip.lastError() == M::ERR_ARG, "set_gain_invalid");
        mock.clearWrites();
        chip.setIntegrationTime(M::ATIME_300MS);
        check_true(regWrites(mock).size() == 3 && regWrites(mock)[0] == std::vector<uint8_t>({0xA1, 0x22}), "set_integration_time_writes");
        check_true(chip.getIntegrationTime() == 2, "get_integration_time");
        check_true(near(chip.integrationTime(), 0.3f), "integration_time_s");
        check_true(!chip.setIntegrationTime(6) && chip.lastError() == M::ERR_ARG, "set_integration_time_invalid");
        chip.disable();
        mock.clearWrites();
        chip.setGain(M::GAIN_LOW);
        check_true(regWrites(mock) == Writes({{0xA1, 0x02}}), "set_gain_disabled_no_restart");
    }

    // auto-gain
    {
        struct Case { float base; uint16_t lo, hi; int expected; const char* label; };
        const Case cases[] = {
            {0.5f, 100, 30000, M::GAIN_HIGH, "auto_gain_dim"},
            {2000.0f, 100, 30000, M::GAIN_LOW, "auto_gain_bright"},
            {100.0f, 100, 30000, M::GAIN_MEDIUM, "auto_gain_stays"},
            {0.001f, 100, 30000, M::GAIN_MAX, "auto_gain_darkness"},
            {1e6f, 100, 30000, M::GAIN_LOW, "auto_gain_saturated_low"},
            {10.0f, 10, 100, M::GAIN_LOW, "auto_gain_custom_limits"},
        };
        for (const Case& c : cases) {
            LightMock mock(c.base);
            Tsl2591Full chip(mock);
            chip.init();
            check_true(chip.autoGain(c.lo, c.hi) == c.expected && chip.getGain() == c.expected, c.label);
        }
    }

    // power, status, thresholds, persistence, SAI, interrupts
    {
        I2CConnectionMock mock;
        mock.setRegister(0xB2, {0x50, 0x01});
        Tsl2591Full chip(mock);
        chip.init();
        mock.clearWrites();
        chip.disable();
        chip.enable();
        check_true(regWrites(mock) == Writes({{0xA0, 0x00}, {0xA0, 0x03}}), "disable_enable");
        check_true(chip.dataValid(), "data_valid");
        mock.setRegister(0xB3, {0x00});
        check_true(!chip.dataValid(), "data_invalid");
        mock.setRegister(0xB3, {0x31});
        Tsl2591Full::Status st = chip.status();
        check_true(st.avalid && st.aint && st.npintr, "status_decoded");
        mock.setRegister(0xB3, {0x10});
        st = chip.status();
        check_true(!st.avalid && st.aint && !st.npintr, "status_aint_only");
        check_true(chip.deviceId() == 0x50, "device_id");

        chip.setThresholds(0x1234, 0xABCD);
        check_true(lastRegWrite(mock) == std::vector<uint8_t>({0xA4, 0x34, 0x12, 0xCD, 0xAB}), "thresholds_persist");
        chip.setThresholds(100, 200, true);
        check_true(lastRegWrite(mock) == std::vector<uint8_t>({0xA8, 100, 0, 200, 0}), "thresholds_no_persist");
        chip.setPersistence(3);
        check_true(lastRegWrite(mock) == std::vector<uint8_t>({0xAC, 0x03}), "persistence_3");
        chip.setPersistence(60);
        check_true(lastRegWrite(mock) == std::vector<uint8_t>({0xAC, 0x0F}), "persistence_60");
        chip.setPersistence(4);
        check_true(lastRegWrite(mock) == std::vector<uint8_t>({0xAC, 0x03}), "persistence_nearest_tie_down");
        chip.setPersistence(12);
        check_true(lastRegWrite(mock) == std::vector<uint8_t>({0xAC, 0x05}), "persistence_nearest");
        check_true(!chip.setPersistence(61) && chip.lastError() == M::ERR_ARG, "persistence_invalid");
        chip.setSleepAfterInterrupt(true);
        check_true(lastRegWrite(mock) == std::vector<uint8_t>({0xA0, 0x43}), "sai_on");
        chip.setSleepAfterInterrupt(false);
        check_true(lastRegWrite(mock) == std::vector<uint8_t>({0xA0, 0x03}), "sai_off");

        chip.enableInterrupt(M::SOURCE_ALS);
        check_true(lastRegWrite(mock) == std::vector<uint8_t>({0xA0, 0x13}), "enable_interrupt_als");
        chip.enableInterrupt(M::SOURCE_NO_PERSIST);
        check_true(lastRegWrite(mock) == std::vector<uint8_t>({0xA0, 0x93}), "enable_interrupt_np");
        chip.disable();
        check_true(lastRegWrite(mock) == std::vector<uint8_t>({0xA0, 0x90}), "disable_keeps_int_enables");
        chip.enable();
        chip.disableInterrupt(M::SOURCE_ALS | M::SOURCE_NO_PERSIST);
        check_true(lastRegWrite(mock) == std::vector<uint8_t>({0xA0, 0x03}), "disable_interrupt_both");

        mock.clearWrites();
        chip.forceInterrupt();
        chip.clearInterrupt();
        chip.clearInterrupt(true);
        chip.clearInterrupt(false, true);
        check_true(mock.writes() == Writes({{0xE4}, {0xE6}, {0xEA}, {0xE7}}), "special_functions");

        struct P { uint8_t status, expected; int clear; const char* label; };
        const P polls[] = {{0x01, 0x00, -1, "poll_interrupt_none"}, {0x11, 0x10, 0xE6, "poll_interrupt_als"},
                           {0x21, 0x20, 0xEA, "poll_interrupt_np"}, {0x31, 0x30, 0xE7, "poll_interrupt_both"}};
        for (const P& p : polls) {
            mock.setRegister(0xB3, {p.status});
            mock.clearWrites();
            uint8_t r = chip.pollInterrupt();
            std::vector<uint8_t> single;
            for (const auto& w : mock.writes()) if (w.size() == 1 && w[0] >= 0xE0) single.push_back(w[0]);
            std::vector<uint8_t> exp;
            if (p.clear >= 0) exp.push_back((uint8_t)p.clear);
            check_true(r == p.expected && single == exp, p.label);
        }

        FakePin pin;
        chip.onInterrupt(onInt, &pin);
        mock.setRegister(0xB3, {0x11});
        if (pin.handler) pin.handler();
        check_true(g_status == 0x10 && g_calls == 1, "on_interrupt_callback");
        mock.setRegister(0xB3, {0x01});
        if (pin.handler) pin.handler();
        check_true(g_calls == 1, "on_interrupt_no_spurious");
        chip.offInterrupt();
        check_true(pin.handler == nullptr, "off_interrupt");

        g_calls = 0;
        chip.onInterrupt(onInt);
        mock.setRegister(0xB3, {0x21});
        chip.service();
        check_true(g_calls == 1 && g_status == 0x20, "service_polls");
        chip.offInterrupt();
    }

    // reset
    {
        I2CConnectionMock mock;
        mock.setRegister(0xB2, {0x50, 0x01});
        Tsl2591Full chip(mock);
        chip.init();
        chip.setGain(M::GAIN_MAX);
        chip.enableInterrupt(M::SOURCE_ALS);
        mock.clearWrites();
        mock.failNextWrites(1);
        check_true(chip.reset(), "reset_ok_despite_nack");
        check_true(regWrites(mock) == Writes({{0xA1, 0x80}, {0xA1, 0x10}, {0xA0, 0x03}}), "reset_sequence");
        check_true(chip.getGain() == M::GAIN_MEDIUM && chip.getIntegrationTime() == 0, "reset_defaults");
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
