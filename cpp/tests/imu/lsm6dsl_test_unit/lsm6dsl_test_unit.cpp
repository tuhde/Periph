#include <stdio.h>
#include <math.h>
#include <string.h>
#include <map>
#include <vector>
#include <deque>
#include "I2CConnectionMock.h"
#include "LSM6DSL.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

typedef std::vector<uint8_t> V;

// SW_RESET self-clears, status always ready, self-test shifts the outputs, FIFO_DATA port.
class LsmMock : public RegisterConnection {
public:
    std::map<uint8_t, uint8_t> regs;
    std::vector<V> log;
    std::deque<uint8_t> fifo;
    bool st_shift = true;

    LsmMock() { regs[0x0F] = 0x6A; regs[0x1E] = 0x07; }

    void set(uint8_t reg, std::initializer_list<uint8_t> values) {
        uint8_t o = 0;
        for (uint8_t v : values) regs[reg + o++] = v;
    }
    void setle(uint8_t reg, std::initializer_list<int16_t> vals) {
        uint8_t o = 0;
        for (int16_t v : vals) {
            uint16_t u = static_cast<uint16_t>(v);
            regs[reg + o] = u & 0xFF; regs[reg + o + 1] = u >> 8;
            o += 2;
        }
    }
    bool wrote(V d) const { for (const auto& w : log) if (w == d) return true; return false; }
    int last(uint8_t reg) const {
        int v = -1;
        for (const auto& w : log) if (w.size() == 2 && w[0] == reg) v = w[1];
        return v;
    }
    size_t count(uint8_t reg) const {
        size_t n = 0;
        for (const auto& w : log) if (w.size() == 2 && w[0] == reg) n++;
        return n;
    }
    void clear() { log.clear(); }

protected:
    void _write(const uint8_t* data, size_t len) override {
        log.push_back(V(data, data + len));
        for (size_t i = 1; i < len; i++) regs[data[0] + i - 1] = data[i];
        if (len == 2 && data[0] == 0x12) regs[0x12] = data[1] & ~0x01;
        if (len == 2 && data[0] == 0x14 && st_shift) {
            uint8_t on = data[1] & 0x0F;
            if (on & 0x01) setle(0x28, {3278, 3278, 3278});
            else if (on & 0x04) setle(0x22, {4286, 4286, 4286});
            else { setle(0x28, {0, 0, 0}); setle(0x22, {0, 0, 0}); }
        }
    }
    void _read(uint8_t* buf, size_t len) override { for (size_t i = 0; i < len; i++) buf[i] = 0; }
    void _write_read(const uint8_t* data, size_t, uint8_t* buf, size_t n) override {
        for (size_t i = 0; i < n; i++) {
            if (data[0] == 0x3E) {
                if (fifo.empty()) buf[i] = 0; else { buf[i] = fifo.front(); fifo.pop_front(); }
            } else {
                auto it = regs.find(data[0] + i);
                buf[i] = it != regs.end() ? it->second : 0;
            }
        }
    }
};

static const float G = 9.80665f;
static const float D2R = 3.14159265358979f / 180.0f;
static bool near(float a, float b, float tol = 1e-3f) { return fabsf(a - b) < tol; }

static uint16_t g_status = 0;
static void on_int(uint16_t s) { g_status = s; }

int main() {
    LsmMock c;
    LSM6DSLFull s(c);

    // init sequence
    check_true(c.log[0] == V({0x12, 0x01}), "init_reset");
    check_true(c.wrote({0x12, 0x44}), "init_ctrl3");
    check_true(c.wrote({0x10, 0x40}), "init_ctrl1");
    check_true(c.log.back() == V({0x11, 0x40}), "init_ctrl2");

    // accel / gyro conversion (±2 g, ±250 dps)
    float x, y, z;
    c.setle(0x28, {16384, -8192, 0});
    s.accel(x, y, z);
    check_true(near(x, 16384 * 0.061f / 1000 * G) && near(y, -8192 * 0.061f / 1000 * G) && near(z, 0.0f), "accel");
    c.setle(0x22, {1000, -2000, 0});
    s.gyro(x, y, z);
    check_true(near(x, 1000 * 8.75f / 1000 * D2R, 1e-4f) && near(y, -2000 * 8.75f / 1000 * D2R, 1e-4f), "gyro");

    // raw / read_all / temperature / data_ready
    int16_t rx, ry, rz;
    s.accel_raw(rx, ry, rz);
    check_true(rx == 16384 && ry == -8192 && rz == 0, "accel_raw");
    s.gyro_raw(rx, ry, rz);
    check_true(rx == 1000 && ry == -2000 && rz == 0, "gyro_raw");
    c.setle(0x20, {512, 1, 2, 3, 4, 5, 6});
    float a[3], g[3], t;
    s.read_all(a, g, t);
    check_true(near(t, 27.0f), "read_all_temp");
    check_true(near(g[0], 1 * 8.75f / 1000 * D2R, 1e-5f), "read_all_gyro_x");
    check_true(near(a[2], 6 * 0.061f / 1000 * G, 1e-5f), "read_all_accel_z");
    check_true(near(s.temperature(), 27.0f), "temperature");
    c.set(0x1E, {0x05});
    bool dx, dg, dt;
    s.data_ready(dx, dg, dt);
    check_true(dx && !dg && dt, "data_ready");

    // configure_accel / configure_gyro
    c.clear();
    s.configure_accel(3, 6);
    check_true(c.last(0x10) == 0x64, "accel_fs16_code");
    c.setle(0x28, {1000, 0, 0});
    s.accel(x, y, z);
    check_true(near(x, 1000 * 0.488f / 1000 * G), "accel_fs16_sens");
    s.configure_accel(1, 4);
    check_true(c.last(0x10) == 0x48, "accel_fs4_code");
    s.configure_accel(0, 11);
    check_true((c.last(0x15) & 0x10) == 0x10, "accel_lowpower_flag");
    s.configure_accel(0, 4);
    check_true((c.last(0x15) & 0x10) == 0, "accel_hp_flag_cleared");
    s.configure_gyro(0, 3);
    check_true(c.last(0x11) == 0x32, "gyro_125_code");
    s.configure_gyro(4, 7, true);
    check_true(c.last(0x11) == 0x7C, "gyro_2000_code");
    check_true((c.last(0x16) & 0x80) == 0x80, "gyro_lowpower_flag");
    c.setle(0x22, {100, 0, 0});
    s.gyro(x, y, z);
    check_true(near(x, 100 * 70.0f / 1000 * D2R, 1e-4f), "gyro_2000_sens");
    size_t before = c.log.size();
    s.configure_accel(4, 4);
    check_true(c.log.size() == before, "accel_bad_fs_ignored");
    s.configure_accel(0, 4);
    s.configure_gyro(1, 4);

    // filters
    c.clear();
    s.configure_accel_filters(true, true, true, 2, false, true);
    check_true((c.last(0x10) & 0x03) == 0x03, "accel_filter_ctrl1");
    check_true(c.last(0x17) == 0xC8, "accel_filter_ctrl8");
    check_true((c.last(0x19) & 0x04) == 0x04, "accel_filter_func_en");
    s.configure_accel_filters();
    check_true((c.last(0x19) & 0x04) == 0, "accel_filter_func_en_cleared");
    s.configure_gyro_filters(true, 2, true, 3);
    check_true((c.last(0x13) & 0x02) == 0x02, "gyro_filter_ctrl4");
    check_true((c.last(0x15) & 0x03) == 0x02, "gyro_filter_ctrl6");
    check_true((c.last(0x16) & 0x70) == 0x70, "gyro_filter_ctrl7");
    s.set_gyro_sleep(true);
    check_true((c.last(0x13) & 0x40) == 0x40, "gyro_sleep");

    // timestamp
    s.enable_timestamp(true, true);
    check_true((c.last(0x19) & 0x20) == 0x20, "timestamp_en");
    check_true((c.last(0x5C) & 0x10) == 0x10, "timestamp_hr");
    c.set(0x40, {0x01, 0x02, 0x03});
    check_true(s.timestamp() == 0x030201, "timestamp_read");
    s.reset_timestamp();
    check_true(c.last(0x42) == 0xAA, "timestamp_reset");

    // offsets
    s.set_accel_offset(G * 0.0625f, 0.0f, G * 0.0625f);
    check_true(c.last(0x73) == 64, "offset_fine_x");
    check_true(c.last(0x75) == 0xC0, "offset_fine_z_negated");
    check_true((c.last(0x15) & 0x08) == 0, "offset_fine_weight");
    s.set_accel_offset(G * 1.0f, 0.0f, 0.0f);
    check_true(c.last(0x73) == 64, "offset_coarse_x");
    check_true((c.last(0x15) & 0x08) == 0x08, "offset_coarse_weight");

    // FIFO
    c.clear();
    s.configure_fifo(6, 4, 1, 2, 300, true, true);
    check_true(c.log[0] == V({0x0A, 0x00}), "fifo_bypass_first");
    check_true(c.last(0x06) == (300 & 0xFF), "fifo_wtm_low");
    check_true(c.last(0x07) == 0x09, "fifo_ctrl2");
    check_true(c.last(0x08) == 0x0A, "fifo_ctrl3");
    check_true(c.last(0x09) == 0x88, "fifo_ctrl4");
    check_true(c.last(0x0A) == 0x26, "fifo_ctrl5");
    c.set(0x3A, {0x03, 0x01, 0x05, 0x01});
    check_true(s.fifo_count() == 0x103, "fifo_count");
    check_true(s.fifo_pattern() == 0x105, "fifo_pattern");
    c.set(0x3B, {0xA0});
    check_true(s.fifo_status() == 0xA0, "fifo_status");
    c.set(0x3A, {0x02, 0x00});
    c.fifo = std::deque<uint8_t>({1, 2, 3, 4});
    uint8_t fb[8] = {0};
    check_true(s.read_fifo(fb, 4) == 2 && fb[0] == 1 && fb[3] == 4, "read_fifo");
    c.set(0x3A, {0x05, 0x00});
    check_true(s.read_fifo(fb, 1) == 1, "read_fifo_limit");
    c.clear();
    s.reset_fifo();
    check_true(c.count(0x0A) == 2 && c.last(0x0A) == 0x26, "fifo_reset");
    s.configure_fifo(0);
    check_true(c.last(0x0A) == 0x00, "fifo_mode0");
    before = c.log.size();
    s.configure_fifo(2);
    check_true(c.log.size() == before, "fifo_bad_mode_ignored");

    // wake-up, free-fall, tap, orientation, inactivity
    c.clear();
    s.configure_wake_up(0.5f, 2, false);
    check_true(c.last(0x5B) == 16, "wake_ths");
    check_true((c.last(0x5C) & 0x60) == 0x40, "wake_dur");
    check_true((c.last(0x58) & 0x90) == 0x90, "wake_hpf");
    s.configure_free_fall(300, 35);
    check_true(c.last(0x5D) == (((35 & 0x1F) << 3) | 3), "ff_reg");
    check_true((c.last(0x5C) & 0x80) == 0x80, "ff_dur5");
    s.configure_tap(1.0f, 0x05, 1, 2, 5, true);
    check_true((c.last(0x59) & 0x1F) == 16, "tap_ths");
    check_true((c.last(0x58) & 0x0E) == 0x0A, "tap_axes");
    check_true(c.last(0x5A) == 0x59, "tap_dur2");
    check_true((c.last(0x5B) & 0x80) == 0x80, "tap_double_en");
    uint8_t cnt, axes; bool neg;
    c.set(0x1C, {0x3C});
    s.tap_status(cnt, axes, neg);
    check_true(cnt == 2 && axes == 1 && neg, "tap_status_double");
    c.set(0x1C, {0x21});
    s.tap_status(cnt, axes, neg);
    check_true(cnt == 1 && axes == 4 && !neg, "tap_status_single");
    s.configure_orientation(60, true);
    check_true((c.last(0x59) & 0xE0) == 0xC0, "orientation_cfg");
    c.set(0x1D, {0x42});
    check_true(s.orientation() == 0x42, "orientation_read");
    s.configure_inactivity(2, 3);
    check_true((c.last(0x58) & 0x60) == 0x40, "inact_cfg");
    check_true((c.last(0x5C) & 0x0F) == 3, "inact_dur");

    // pedometer / tilt / significant motion
    c.clear();
    s.configure_pedometer(20, true, 10, 5);
    check_true(c.wrote({0x01, 0x80}), "pedo_bank_open");
    check_true(c.wrote({0x0F, 0x94}), "pedo_ths");
    check_true(c.wrote({0x14, 0x55}), "pedo_deb");
    check_true(c.last(0x01) == 0x00, "pedo_bank_closed");
    check_true((c.log[0][1] & 0xF0) == 0, "pedo_power_down");
    s.enable_pedometer(true);
    check_true((c.last(0x19) & 0x14) == 0x14, "pedo_enable");
    s.enable_tilt(true);
    check_true((c.last(0x19) & 0x0C) == 0x0C, "tilt_enable");
    s.enable_pedometer(false);
    check_true((c.last(0x19) & 0x04) == 0x04, "func_en_kept_for_tilt");
    s.enable_tilt(false);
    check_true((c.last(0x19) & 0x04) == 0, "func_en_cleared");
    c.clear();
    s.configure_significant_motion(10);
    check_true(c.wrote({0x13, 0x0A}), "sm_ths");
    s.enable_significant_motion(true);
    check_true((c.last(0x19) & 0x05) == 0x05, "sm_enable");
    c.set(0x4B, {0x34, 0x12});
    check_true(s.step_count() == 0x1234, "step_count");
    c.clear();
    s.reset_step_count();
    check_true(c.count(0x19) == 2 && (c.last(0x19) & 0x02) == 0, "step_reset");

    // self-test
    c.set(0x1E, {0x07});
    float d[3];
    check_true(s.self_test_accel(d), "self_test_accel_pass");
    check_true(near(d[0], 3278 * 0.061f / 1000 * G, 0.01f), "self_test_accel_x");
    check_true(s.self_test_gyro(d), "self_test_gyro_pass");
    c.st_shift = false;
    check_true(!s.self_test_accel(d), "self_test_accel_fail");

    // interrupts
    c.clear();
    s.enable_interrupt(LSM6DSLFull::SOURCE_DATA_READY_XL, 1);
    check_true(c.last(0x0D) == 0x01, "int1_drdy");
    s.enable_interrupt(LSM6DSLFull::SOURCE_FIFO_THRESHOLD, 2);
    check_true(c.last(0x0E) == 0x08, "int2_fth");
    s.enable_interrupt(LSM6DSLFull::SOURCE_SINGLE_TAP, 1);
    check_true(c.last(0x5E) == 0x40, "md1_tap");
    s.enable_interrupt(LSM6DSLFull::SOURCE_STEP_DETECTED, 1);
    check_true(c.last(0x0D) == 0x81, "int1_step");
    before = c.log.size();
    s.enable_interrupt(LSM6DSLFull::SOURCE_STEP_DETECTED, 2);
    check_true(c.log.size() == before, "int_bad_pin_ignored");
    s.disable_interrupt(LSM6DSLFull::SOURCE_SINGLE_TAP, 1);
    check_true(c.last(0x5E) == 0x00, "md1_cleared");
    check_true((c.last(0x58) & 0x80) == 0, "basic_ints_off");
    s.configure_interrupt_pins(true, true, true, true, true);
    check_true((c.last(0x12) & 0x30) == 0x30, "pins_ctrl3");
    check_true((c.last(0x58) & 0x01) == 0x01, "pins_lir");
    check_true(c.last(0x0B) == 0x80, "pins_pulsed");
    check_true((c.last(0x13) & 0x20) == 0x20, "pins_int2_on_int1");

    c.set(0x1B, {0x28, 0x20, 0x40, 0x07});
    c.set(0x3B, {0xE0});
    c.set(0x53, {0x78});
    uint16_t expect = LSM6DSLFull::SOURCE_DATA_READY_XL | LSM6DSLFull::SOURCE_DATA_READY_G |
                      LSM6DSLFull::SOURCE_DATA_READY_TEMP | LSM6DSLFull::SOURCE_FIFO_THRESHOLD |
                      LSM6DSLFull::SOURCE_FIFO_OVERRUN | LSM6DSLFull::SOURCE_FIFO_FULL |
                      LSM6DSLFull::SOURCE_WAKE_UP | LSM6DSLFull::SOURCE_FREE_FALL |
                      LSM6DSLFull::SOURCE_SINGLE_TAP | LSM6DSLFull::SOURCE_ORIENTATION |
                      LSM6DSLFull::SOURCE_TILT | LSM6DSLFull::SOURCE_STEP_DETECTED |
                      LSM6DSLFull::SOURCE_SIGNIFICANT_MOTION | LSM6DSLFull::SOURCE_STEP_OVERFLOW;
    check_true(s.poll_interrupt() == expect, "poll_interrupt");
    s.on_interrupt(on_int);
    s.off_interrupt();
    check_true(g_status == 0, "on_off_interrupt_no_pin");

    // reset
    c.clear();
    s.reset();
    check_true(c.log[0] == V({0x12, 0x01}), "reset");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
