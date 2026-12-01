#include <stdio.h>
#include <stdint.h>
#include <cmath>
#include <map>
#include "I2CConnectionMock.h"
#include "Veml7700.h"

// Unit test for the VEML7700. The chip addresses 16-bit registers by command
// code (low byte first), so WordMock keeps one word per command on top of
// I2CConnectionMock (which still logs every transfer).

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static bool near(float a, float b, float eps = 1e-4f) { return fabsf(a - b) <= eps * fmaxf(1.0f, fabsf(b)); }

class WordMock : public I2CConnectionMock {
public:
    std::map<uint8_t, uint16_t> words;
    WordMock() : I2CConnectionMock(1) { words[0x00] = 0x0001; words[0x07] = 0xC481; }
    uint16_t word(uint8_t cmd) { return words.count(cmd) ? words[cmd] : 0; }
protected:
    void _write(const uint8_t* data, size_t len) override {
        I2CConnectionMock::_write(data, len);
        if (len == 3) words[data[0]] = (uint16_t)(data[1] | (data[2] << 8));
    }
    void _write_read(const uint8_t* data, size_t dlen, uint8_t* buf, size_t blen) override {
        I2CConnectionMock::_write_read(data, dlen, buf, blen);
        uint16_t w = value(data[0]);
        if (blen > 0) buf[0] = (uint8_t)(w & 0xFF);
        if (blen > 1) buf[1] = (uint8_t)(w >> 8);
    }
    virtual uint16_t value(uint8_t cmd) { return word(cmd); }
};

// Returns an ALS count proportional to gain × integration time.
class LightMock : public WordMock {
public:
    float lux;
    explicit LightMock(float l) : lux(l) {}
protected:
    uint16_t value(uint8_t cmd) override {
        if (cmd != 0x04) return word(cmd);
        const uint16_t conf = word(0x00);
        static const float gains[4] = { 1.0f, 2.0f, 0.125f, 0.25f };
        const float gain = gains[(conf >> 11) & 3];
        uint16_t it = 0;
        switch ((conf >> 6) & 15) {
            case 12: it = 25; break; case 8: it = 50; break; case 0: it = 100; break;
            case 1: it = 200; break; case 2: it = 400; break; case 3: it = 800; break;
        }
        const float counts = lux / Veml7700Minimal::resolutionFor(gain, it);
        return counts > 65535.0f ? 65535 : (uint16_t)counts;
    }
};

typedef Veml7700Minimal M;
typedef Veml7700Full F;

int main() {
    M::waitPercent = 0;

    // --- init
    {
        WordMock mock;
        mock.words[0x03] = 0x0007;
        Veml7700Minimal chip(mock);
        check_true(chip.init(), "init_ok");
        check_true(mock.writes()[0] == std::vector<uint8_t>({0x07}), "init_reads_id");
        check_true(mock.writes()[1] == std::vector<uint8_t>({0x00, 0x00, 0x00}), "init_writes_conf");
        check_true(mock.word(0x03) == 0x0000, "init_power_saving_off");
        WordMock option;
        option.words[0x07] = 0xD481;
        Veml7700Minimal optionChip(option);
        check_true(optionChip.init(), "init_id_option_0x90");
        WordMock bad;
        bad.words[0x07] = 0x0026;
        Veml7700Minimal badChip(bad);
        check_true(!badChip.init() && badChip.lastError() == M::ERR_ID, "init_bad_id");
        WordMock nack;
        nack.failNextWrites(1);
        Veml7700Minimal nackChip(nack);
        check_true(!nackChip.init() && nackChip.lastError() == M::ERR_BUS, "init_bus_error");
    }

    // --- readLux and the resolution table
    {
        WordMock mock;
        mock.words[0x04] = 1000;
        Veml7700Minimal chip(mock);
        chip.init();
        check_true(near(chip.readLux(), 67.2f), "read_lux_default");
        check_true(near(M::resolutionFor(2, 800), 0.0042f), "res_x2_800");
        check_true(near(M::resolutionFor(2, 100), 0.0336f), "res_x2_100");
        check_true(near(M::resolutionFor(1, 100), 0.0672f), "res_x1_100");
        check_true(near(M::resolutionFor(0.125f, 25), 2.1504f), "res_x1_8_25");
    }

    // --- raw channels
    {
        WordMock mock;
        mock.words[0x04] = 0xABCD;
        mock.words[0x05] = 0x1357;
        Veml7700Full chip(mock);
        chip.init();
        check_true(chip.readRaw() == 0xABCD, "read_raw");
        check_true(chip.readWhite() == 0x1357, "read_white");
        check_true(chip.readId() == 0xC481, "read_id");
    }

    // --- gain and integration time
    {
        WordMock mock;
        mock.words[0x04] = 1000;
        Veml7700Full chip(mock);
        chip.init();
        chip.setPersistence(8);
        chip.enableThresholdFlags(true);
        const float gains[4] = { 2, 0.125f, 0.25f, 1 };
        const uint16_t gcodes[4] = { 1, 2, 3, 0 };
        bool ok = true;
        for (int i = 0; i < 4; i++) {
            ok &= chip.setGain(gains[i]);
            ok &= mock.word(0x00) == ((gcodes[i] << 11) | 0x0032) && chip.getGain() == gains[i];
        }
        check_true(ok, "gain_codes");
        const uint16_t its[6] = { 25, 50, 200, 400, 800, 100 };
        const uint16_t icodes[6] = { 12, 8, 1, 2, 3, 0 };
        ok = true;
        for (int i = 0; i < 6; i++) {
            ok &= chip.setIntegrationTime(its[i]);
            ok &= mock.word(0x00) == ((icodes[i] << 6) | 0x0032) && chip.getIntegrationTime() == its[i];
        }
        check_true(ok, "it_codes");
        chip.setGain(2);
        chip.setIntegrationTime(800);
        check_true(mock.word(0x00) == 0x08F2, "gain_it_combined");
        check_true(near(chip.resolution(), 0.0042f), "resolution_tracks");
        check_true(near(chip.readLux(), 4.2f), "read_lux_tracks");
        check_true(!chip.setGain(4) && chip.lastError() == M::ERR_ARG, "gain_invalid");
        check_true(!chip.setIntegrationTime(150) && chip.lastError() == M::ERR_ARG, "it_invalid");
        check_true(mock.word(0x00) == 0x08F2 && chip.getGain() == 2, "invalid_kept");
    }

    // --- persistence, flags, power
    {
        WordMock mock;
        Veml7700Full chip(mock);
        chip.init();
        chip.setGain(0.25f);
        const uint8_t counts[4] = { 2, 4, 8, 1 };
        const uint16_t codes[4] = { 1, 2, 3, 0 };
        bool ok = true;
        for (int i = 0; i < 4; i++) {
            ok &= chip.setPersistence(counts[i]);
            ok &= mock.word(0x00) == (0x1800 | (codes[i] << 4));
        }
        check_true(ok, "persistence_codes");
        check_true(!chip.setPersistence(3) && chip.lastError() == M::ERR_ARG, "pers_invalid");
        chip.enableThresholdFlags(true);
        check_true(mock.word(0x00) == 0x1802, "int_en_on");
        chip.shutdown();
        check_true(mock.word(0x00) == 0x1803, "shutdown");
        chip.wake();
        check_true(mock.word(0x00) == 0x1802, "wake");
        chip.enableThresholdFlags(false);
        check_true(mock.word(0x00) == 0x1800, "int_en_off");
        ok = true;
        for (uint8_t mode = 1; mode <= 4; mode++) {
            ok &= chip.setPowerSaving(mode);
            ok &= mock.word(0x03) == (((mode - 1) << 1) | 1);
        }
        check_true(ok, "psm_modes");
        chip.setPowerSaving(3, false);
        check_true(mock.word(0x03) == 0x0004, "psm_disabled");
        check_true(!chip.setPowerSaving(0) && !chip.setPowerSaving(5), "psm_invalid");

        // thresholds and flags
        mock.clearWrites();
        check_true(chip.setThresholds(0x0102, 0xFEDC), "set_thresholds");
        check_true(mock.word(0x02) == 0x0102 && mock.word(0x01) == 0xFEDC, "thresholds_regs");
        check_true(mock.writes().back() == std::vector<uint8_t>({0x01, 0xDC, 0xFE}), "thresholds_bytes");
        uint16_t lo = 0, hi = 0;
        check_true(chip.getThresholds(lo, hi) && lo == 0x0102 && hi == 0xFEDC, "get_thresholds");
        mock.words[0x06] = 0xFFFF;
        check_true(chip.readInterruptFlags() == 0xC000, "flags_masked");
        mock.words[0x06] = F::FLAG_HIGH;
        check_true(chip.readInterruptFlags() == 0x4000, "flag_high");
    }

    // --- auto range
    {
        struct Case { float lux; float gain; uint16_t it; const char* label; };
        const Case cases[5] = {
            { 1000.0f, 1.0f, 100, "auto_in_window_kept" },
            { 10.0f, 2.0f, 400, "auto_dark_steps_up" },
            { 30000.0f, 0.25f, 25, "auto_bright_steps_down" },
            { 0.0f, 2.0f, 800, "auto_dark_limit" },
            { 500000.0f, 0.125f, 25, "auto_bright_limit" },
        };
        for (const Case& c : cases) {
            LightMock mock(c.lux);
            Veml7700Full chip(mock);
            chip.init();
            const float lux = chip.autoRange();
            bool ok = chip.getGain() == c.gain && chip.getIntegrationTime() == c.it;
            if (c.lux > 0 && c.lux < 100000) ok &= near(lux, c.lux, 1e-3f);
            check_true(ok, c.label);
        }
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
