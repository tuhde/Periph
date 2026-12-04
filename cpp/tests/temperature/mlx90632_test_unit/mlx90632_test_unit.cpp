#include <stdio.h>
#include <stdint.h>
#include <math.h>
#include <map>
#include <vector>
#include <utility>
#include "I2CConnectionMock.h"
#include "Mlx90632.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char* label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

// MLX90632 model: 16-bit words at 16-bit addresses (bursts auto-increment by
// word), status/control side effects and the EEPROM unlock.
class WordMock : public I2CConnectionMock {
public:
    std::map<uint16_t, uint16_t> words;
    bool unlocked = false, autoNewData = true, eeViolation = false;
    std::vector<std::pair<uint16_t, uint16_t>> eeWrites;
    int resets = 0, socCount = 0;

    WordMock() : I2CConnectionMock(2) {}

    void s32(uint16_t a, int32_t v) { words[a] = (uint16_t)((uint32_t)v & 0xFFFF); words[a + 1] = (uint16_t)((uint32_t)v >> 16); }

    void calibrate() {
        s32(0x240C, 0x00587F5B); s32(0x240E, 0x04A10289); s32(0x2410, -432392); s32(0x2412, 0x00001E0F);
        s32(0x2424, 4859535); s32(0x2426, 5686508); s32(0x2428, 53855361); s32(0x242A, 42874149);
        s32(0x242C, -14556410);
        words[0x242E] = 9728; words[0x242F] = 10752; words[0x2481] = 16384; words[0x2482] = 0;
        words[0x2405] = 0x1111; words[0x2406] = 0x2222; words[0x2407] = 0x3333; words[0x2409] = 0x0105;
        words[0x24E1] = 0x820D; words[0x24E2] = 0x821D; words[0x3001] = 0x0006; words[0x3FFF] = 0;
    }

    void setRam(int n, std::vector<int> vals) {
        for (size_t i = 0; i < vals.size(); i++) words[(uint16_t)(0x4000 + n - 1 + i)] = (uint16_t)(int16_t)vals[i];
    }

protected:
    void _write(const uint8_t* data, size_t len) override {
        if (len != 4) return;
        uint16_t addr = (uint16_t)((data[0] << 8) | data[1]);
        uint16_t v = (uint16_t)((data[2] << 8) | data[3]);
        if (addr == 0x3005) {
            if (v == 0x0006) { resets++; words[0x3001] = 0x0006; words[0x3FFF] &= (uint16_t)~0x0100; }
            else if (v == 0x554C) unlocked = true;
            return;
        }
        if (addr >= 0x2400 && addr <= 0x24FF) {
            if (!unlocked || (words[0x3001] & 0x0006)) eeViolation = true;
            unlocked = false;
            eeWrites.push_back({addr, v});
        } else if (addr == 0x3001 && (v & 0x0008)) {
            socCount++;
            v &= (uint16_t)~0x0008;
            if (autoNewData) words[0x3FFF] |= 0x0001;
        }
        words[addr] = v;
    }

    void _write_read(const uint8_t* data, size_t, uint8_t* buf, size_t len) override {
        uint16_t addr = (uint16_t)((data[0] << 8) | data[1]);
        for (size_t i = 0; i < len / 2; i++) {
            uint16_t w = words[(uint16_t)(addr + i)];
            buf[2 * i] = (uint8_t)(w >> 8);
            buf[2 * i + 1] = (uint8_t)w;
        }
    }
};

static const int RAM6 = 19874, RAM9 = 23030;
static double pre(double num, double amb, double ref, double k) { return ((num / 12) / (ref + k * amb / 12)) * 524288; }
static const double AMB = pre(RAM6, RAM6, RAM9, 9.5);
static const double PR = 0x00587F5B / 256.0;
static const double TA_EXP = 0x1E0F / 256.0 + (AMB - PR) / (0x04A10289 / 1048576.0) + (-432392 / ldexp(1, 44)) * (AMB - PR) * (AMB - PR);
static const double TA_DUT = (AMB - 5686508 / 256.0) / (4859535 / 65536.0) + 25;
static const double FA = 53855361 / ldexp(1, 46);

static double rawS(double to, double eps, double fa) {
    double alpha = eps * fa * (1 + (-14556410 / ldexp(1, 36)) * (to - 25) + (42874149 / ldexp(1, 36)) * (TA_DUT - 25));
    double sto = alpha * (pow(to + 273.15, 4) - pow(TA_DUT + 273.15, 4));
    return sto / 524288 * 12 * (RAM9 + 10.5 * RAM6 / 12);
}

static bool near(float a, double b, double tol) { return fabs(a - b) < tol; }

int main() {
    check_true(fabs(pre(22500, 22500, 23000, 9.5) - 24086.738) < 0.001, "worked_example_amb");
    {
        WordMock c;
        c.calibrate();
        c.s32(0x240C, 0); c.s32(0x240E, 1 << 20); c.s32(0x2410, 0); c.s32(0x2412, 0);
        c.setRam(4, {0, 0, 22500, 0, 0, 23000});
        Mlx90632Minimal m(c);
        check_true(m.init(), "worked_example_init");
        c.words[0x3FFF] |= 0x0005;
        float o, a;
        check_true(m.read(o, a) && near(a, 24086.738, 0.01), "worked_example_ambient");
    }

    WordMock c;
    c.calibrate();
    c.words[0x3FFF] = 0x0001;
    Mlx90632Minimal m(c);
    check_true(c.words.size() > 0 && m.init(), "init");
    check_true((c.words[0x3FFF] & 0x0100) && !(c.words[0x3FFF] & 0x0001), "init_status");
    int s1 = (int)rawS(36.6, 1, FA), s2 = (int)rawS(60, 1, FA);
    c.setRam(4, {s1, s1 + 1, RAM6, s2, s2 + 1, RAM9});
    c.words[0x3FFF] |= 0x0001 | (1 << 2);
    float o, a;
    check_true(m.read(o, a), "read_ok");
    check_true(near(o, 36.6, 0.02), "object_round_trip_pos1");
    check_true(near(a, TA_EXP, 1e-3), "ambient_polynomial");
    check_true(!(c.words[0x3FFF] & 0x0001), "read_clears_new_data");
    c.words[0x3FFF] = (uint16_t)((c.words[0x3FFF] & ~0x7C) | 0x0001 | (2 << 2));
    check_true(m.read(o, a) && near(o, 60, 0.02), "object_round_trip_pos2");
    {
        WordMock b;
        b.calibrate();
        b.words[0x3FFF] = 0x0200;
        Mlx90632Minimal mb(b);
        check_true(!mb.init() && mb.lastError() == Mlx90632Minimal::Error::EEPROM_BUSY, "eeprom_busy_timeout");
    }

    WordMock d;
    d.calibrate();
    Mlx90632Full f(d);
    check_true(f.init(), "full_init");
    d.setRam(4, {s1, s1 + 1, RAM6, s1, s1 + 1, RAM9});
    d.words[0x3FFF] |= 0x0001 | (1 << 2);
    check_true(near(f.readObject(), 36.6, 0.02), "read_object");
    d.words[0x3FFF] |= 0x0001;
    check_true(near(f.readAmbient(), TA_EXP, 1e-3), "read_ambient");
    int16_t raw[9];
    check_true(f.readRaw(raw) == 6 && raw[2] == RAM6 && raw[0] == s1, "read_raw");
    d.words[0x3FFF] = (uint16_t)((d.words[0x3FFF] & ~0x7C) | 0x0001 | (2 << 2));
    check_true(f.newData(), "new_data");
    check_true(f.cyclePosition() == 2, "cycle_position");
    check_true(f.clearNewData() && !f.newData() && (d.words[0x3FFF] & 0x0100), "clear_new_data");

    check_true(!f.setEmissivity(0.05f) && f.lastError() == Mlx90632Minimal::Error::INVALID_ARGUMENT, "emissivity_low");
    check_true(!f.setEmissivity(1.1f), "emissivity_high");
    check_true(f.setEmissivity(0.95f) && near(f.getEmissivity(), 0.95, 1e-6), "emissivity_set");
    int se = (int)rawS(36.6, 0.95f, FA);
    d.setRam(4, {se, se, RAM6, se, se, RAM9});
    d.words[0x3FFF] = (uint16_t)((d.words[0x3FFF] & ~0x7C) | 0x0001 | (1 << 2));
    check_true(near(f.readObject(), 36.6, 0.03), "emissivity_applied");
    f.setEmissivity(1.0f);

    const std::pair<Mlx90632Mode, uint16_t> modes[] = {{Mlx90632Mode::HALT, 0}, {Mlx90632Mode::SLEEP_STEP, 2},
                                                       {Mlx90632Mode::STEP, 4}, {Mlx90632Mode::CONTINUOUS, 6}};
    bool modesOk = true;
    for (auto& md : modes) modesOk &= f.setMode(md.first) && (d.words[0x3001] & 6) == md.second;
    check_true(modesOk, "set_mode");
    check_true(!f.setMode((Mlx90632Mode)4), "mode_invalid");

    f.setMode(Mlx90632Mode::STEP);
    d.setRam(4, {s1, s1 + 1, RAM6, s1, s1 + 1, RAM9});
    d.socCount = 0;
    check_true(f.measureOnce(o, a) && d.socCount == 2 && near(o, 36.6, 0.02) && near(a, TA_EXP, 1e-3), "measure_once");
    check_true((d.words[0x3001] & 6) == 4, "measure_once_mode_kept");

    f.setMode(Mlx90632Mode::CONTINUOUS);
    d.resets = 0;
    check_true(f.setMeasurementType(true), "ext_set");
    check_true(d.resets == 1 && ((d.words[0x3001] >> 4) & 0x1F) == 0x11 && (d.words[0x3001] & 6) == 6, "ext_control");
    check_true(d.words[0x3FFF] & 0x0100, "ext_brown_out");
    double sx = rawS(36.6, 1, FA / 2);
    int half = (int)(sx / 2);
    d.setRam(52, {200, 100, RAM6, 50, 150, RAM9, half, (int)sx - half - 100, 0});
    d.words[0x3FFF] |= 0x0001;
    check_true(f.read(o, a) && near(o, 36.6, 0.02) && near(a, TA_EXP, 1e-3), "ext_read");
    check_true(f.readRaw(raw) == 9, "ext_read_raw");
    check_true(f.setMeasurementType(false) && ((d.words[0x3001] >> 4) & 0x1F) == 0, "medical_type");

    check_true(f.getRefreshRate() == 2.0f, "get_refresh_rate");
    check_true(!f.setRefreshRate(8) && f.lastError() == Mlx90632Minimal::Error::EEPROM_GUARD && d.eeWrites.empty(), "refresh_guard");
    check_true(!f.setRefreshRate(3, true) && f.lastError() == Mlx90632Minimal::Error::INVALID_ARGUMENT, "refresh_invalid");
    check_true(f.setRefreshRate(8, true), "refresh_write");
    std::vector<std::pair<uint16_t, uint16_t>> want = {{0x24E1, 0}, {0x24E1, 0x840D}, {0x24E2, 0}, {0x24E2, 0x841D}};
    check_true(d.eeWrites == want && !d.eeViolation, "refresh_erase_then_write");
    check_true(f.getRefreshRate() == 8.0f && (d.words[0x3001] & 6) == 6, "refresh_after");
    d.eeWrites.clear();
    f.setRefreshRate(8, true);
    check_true(d.eeWrites.empty(), "refresh_unchanged");

    check_true(f.productCode() == 0x0105, "product_code");
    uint16_t id[3];
    check_true(f.chipId(id) && id[0] == 0x1111 && id[1] == 0x2222 && id[2] == 0x3333, "chip_id");
    d.resets = 0;
    d.words[0x3001] = 0x0116;
    check_true(f.softReset() && d.resets == 1 && d.words[0x3001] == 0x0006 && (d.words[0x3FFF] & 0x0100), "soft_reset");
    check_true(f.readRegister(0x2409) == 0x0105, "read_register");
    check_true(!f.writeRegister(0x24C0, 1) && f.lastError() == Mlx90632Minimal::Error::PROTECTED, "write_register_eeprom");
    check_true(f.writeRegister(0x25C0, 0x1234) && d.words[0x25C0] == 0x1234, "write_register");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
