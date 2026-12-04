// Unit test for the MLX90640 — runs without hardware using the I2C mock.
//
// The EEPROM holds the calibration words of datasheet Table 12 and every
// pixel word of pixel (12, 16); the RAM holds the input data of Table 11.
// The datasheet prints To = 80.36 °C for pixel (12, 16), but that number uses
// pix_OS_CP_SP1 = 21.63, an arithmetic slip (its formula gives 25.78); with the
// pixel's own subpage-0 compensation pixel the same steps give 80.153 °C.
#include <stdio.h>
#include <stdint.h>
#include <math.h>
#include <map>
#include <vector>
#include <utility>
#include "I2CConnectionMock.h"
#include "Mlx90640.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char* label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static bool close(double a, double b, double tol) { return fabs(a - b) <= tol; }

static const uint16_t CAL[48] = {
    0x4210, 0xFFBB, 0x0202, 0xF202, 0xF2F2, 0xE2E2, 0xD1E1, 0xB1D1,
    0xF10F, 0xF00F, 0xE0EF, 0xE0EF, 0xE1E1, 0xF3F2, 0xF404, 0xE504,
    0x79A6, 0x2F44, 0xFFDD, 0x2210, 0x3333, 0x2233, 0xEF01, 0x9ACC,
    0xEEDC, 0x10FF, 0x2221, 0x3333, 0x2333, 0x0112, 0xEEFF, 0xBBDD,
    0x18EF, 0x2FF1, 0x5952, 0x9D68, 0x5454, 0x0994, 0x6956, 0x5354,
    0x2363, 0xE446, 0xFBB5, 0x044B, 0xF020, 0x9797, 0x9797, 0x2889};
static const uint16_t PIXEL_WORD = 0x08A0;
static const uint16_t FAILED_PX = 5, OUTLIER_PX = 100, EXAMPLE = 11 * 32 + 15;
static const double EXAMPLE_TO = 80.153;

// MLX90640 model: 16-bit words at 16-bit addresses; clearing new_data makes
// the other subpage available.
class WordMock : public I2CConnectionMock {
public:
    std::map<uint16_t, uint16_t> words;
    std::vector<std::pair<uint16_t, uint16_t>> wordWrites;
    bool autoNewData = true;
    size_t maxRead = 0;

    WordMock() : I2CConnectionMock(2) {
        words[0x240C] = 0x1901; words[0x240F] = 0xBE33; words[0x800D] = 0x1901; words[0x8000] = 0x0008;
        for (int i = 0; i < 48; i++) words[(uint16_t)(0x2410 + i)] = CAL[i];
        for (int p = 0; p < 768; p++) { words[(uint16_t)(0x2440 + p)] = PIXEL_WORD; words[(uint16_t)(0x0400 + p)] = 609; }
        words[0x2440 + FAILED_PX] = 0;
        words[0x2440 + OUTLIER_PX] = PIXEL_WORD | 1;
        words[0x0700] = 0x4BF2; words[0x0708] = 0xFFCA; words[0x070A] = 0x1881;
        words[0x0720] = 0x06AF; words[0x0728] = 0xFFC8; words[0x072A] = 0xCCC5;
    }

protected:
    void _write(const uint8_t* data, size_t len) override {
        if (len != 4) return;
        uint16_t addr = (uint16_t)((data[0] << 8) | data[1]);
        uint16_t v = (uint16_t)((data[2] << 8) | data[3]);
        wordWrites.push_back({addr, v});
        if (addr == 0x8000) {
            uint16_t old = words[0x8000];
            if (!(v & 0x0008) && (old & 0x0008))
                words[0x8000] = (uint16_t)(((old ^ 1) & 0x0007) | (autoNewData ? 0x0008 : 0));
            return;
        }
        words[addr] = v;
    }

    void _write_read(const uint8_t* data, size_t, uint8_t* buf, size_t len) override {
        if (len > maxRead) maxRead = len;
        uint16_t addr = (uint16_t)((data[0] << 8) | data[1]);
        for (size_t i = 0; i < len / 2; i++) {
            uint16_t w = words[(uint16_t)(addr + i)];
            buf[2 * i] = (uint8_t)(w >> 8);
            buf[2 * i + 1] = (uint8_t)w;
        }
    }
};

// Drivers that skip the waits and expose the restored parameters.
class TestMinimal : public Mlx90640Minimal {
public:
    explicit TestMinimal(RegisterConnection& c) : Mlx90640Minimal(c) {}
    using Mlx90640Minimal::_pixelParams;
    double kVdd() const { return _kVdd; }
    double vdd25() const { return _vdd25; }
    double ktPtat() const { return _ktPtat; }
    double alphaPtat() const { return _alphaPtat; }
    double gainEe() const { return _gainEe; }
    double tgc() const { return _tgc; }
    double ksTa() const { return _ksTa; }
    const double* ct() const { return _ct; }
    const double* ksTo() const { return _ksTo; }
    const double* offsetCp() const { return _offsetCp; }
    const double* alphaCp() const { return _alphaCp; }
    double ktaCp() const { return _ktaCp; }
    double kvCp() const { return _kvCp; }
    const double* ilChess() const { return _ilChess; }
    bool calChess() const { return _calChess; }
    void vddTa(WordMock& c, uint16_t control, double& vdd, double& ta) const {
        int16_t aux[64];
        for (int k = 0; k < 64; k++) aux[k] = (int16_t)c.words[(uint16_t)(0x0700 + k)];
        _vddTa(aux, control, vdd, ta);
    }
protected:
    void _delay(uint32_t) override {}
};

class TestFull : public Mlx90640Full {
public:
    explicit TestFull(RegisterConnection& c) : Mlx90640Full(c) {}
    void vddTa(WordMock& c, uint16_t control, double& vdd, double& ta) const {
        int16_t aux[64];
        for (int k = 0; k < 64; k++) aux[k] = (int16_t)c.words[(uint16_t)(0x0700 + k)];
        _vddTa(aux, control, vdd, ta);
    }
protected:
    void _delay(uint32_t) override {}
};

static float frame[768], plain[768];

int main() {
    {
        WordMock c;
        TestMinimal m(c);
        check_true(c.writes().empty(), "constructor_no_bus_access");
        check_true(m.init(), "init_ok");
        check_true(c.maxRead <= 32 && c.wordWrites.empty(), "init_chunked_no_writes");
        double vdd, ta;
        m.vddTa(c, 0x1901, vdd, ta);
        check_true(close(vdd, 3.3186237, 1e-6) && close(ta, 39.184, 1e-3), "vdd_ta_example");
        check_true(m.kVdd() == -3168 && m.vdd25() == -13056 && m.ktPtat() == 42.25 && m.alphaPtat() == 9, "vdd_ptat_params");
        double off, alpha, kta, kv;
        m._pixelParams(EXAMPLE, off, alpha, kta, kv);
        check_true(off == -75 && close(alpha, 1.26223312690854e-07, 1e-15) && kta == 0.005126953125 && kv == 0.5, "pixel_params_example");
        check_true(m.gainEe() == 6383 && m.tgc() == 1 && m.ksTa() == -0.001953125, "gain_tgc_ksta");
        check_true(m.ct()[0] == -40 && m.ct()[1] == 0 && m.ct()[2] == 160 && m.ct()[3] == 320, "corner_temps");
        check_true(close(m.ksTo()[1], -0.00080108642578125, 1e-12), "ksto");
        check_true(m.offsetCp()[0] == -75 && m.offsetCp()[1] == -77, "cp_offsets");
        check_true(close(m.alphaCp()[0], 4.07453626394272e-09, 1e-18) && close(m.alphaCp()[1], 3.85171006200835e-09, 1e-18), "cp_alpha");
        check_true(m.ktaCp() == 0.00457763671875 && m.kvCp() == 0.5, "cp_kta_kv");
        check_true(m.ilChess()[0] == 1.25 && m.ilChess()[1] == 3 && m.ilChess()[2] == 0.125 && m.calChess(), "il_chess");

        check_true(m.readFrame(frame), "read_frame_ok");
        check_true(close(frame[EXAMPLE], EXAMPLE_TO, 0.01), "frame_example_pixel");
        check_true(isnan(frame[FAILED_PX]), "frame_failed_nan");
        int valid = 0;
        for (int p = 0; p < 768; p++) if (!isnan(frame[p])) valid++;
        check_true(valid == 767, "frame_all_valid");
        int clears = 0;
        for (auto& w : c.wordWrites) if (w.first == 0x8000 && !(w.second & 0x0008)) clears++;
        check_true(clears == 2, "frame_clears_new_data");
        check_true(c.maxRead <= 32, "frame_ram_chunked");
        check_true(close(m.readAmbient(), 39.184, 1e-3), "ambient");
        c.autoNewData = false;
        c.words[0x8000] = 0;
        check_true(!m.readFrame(frame) && m.lastError() == Mlx90640Minimal::Error::TIMEOUT, "new_data_timeout");
    }
    {
        WordMock c;
        TestFull f(c);
        f.init();
        int sp = f.readSubpage(frame);
        check_true(sp == 0 && isnan(frame[EXAMPLE - 1]) && close(frame[EXAMPLE], EXAMPLE_TO, 0.01), "subpage0");
        sp = f.readSubpage(frame);
        check_true(sp == 1 && !isnan(frame[EXAMPLE - 1]) && isnan(frame[EXAMPLE]), "subpage1");
        c.words[0x8000] = 0x0008;
        check_true(close(f.readPixel(11, 15), EXAMPLE_TO, 0.01), "read_pixel_no_frame");
        check_true(isnan(f.readPixel(24, 0)) && f.lastError() == Mlx90640Minimal::Error::INVALID_ARGUMENT, "read_pixel_range");
        c.words[0x8000] = 0x0008;
        f.readFrame(frame);
        check_true(f.readPixel(11, 15) == frame[EXAMPLE], "read_pixel_frame");
        static int16_t raw[832];
        check_true(f.readRaw(raw) && raw[810] == -13115 && raw[367] == 609, "read_raw");

        c.words[0x8000] = 0x0009;
        check_true(f.dataReady(), "data_ready_true");
        f.clearDataReady();
        check_true(c.wordWrites.back() == std::make_pair((uint16_t)0x8000, (uint16_t)0x0001), "clear_data_ready");
        c.words[0x8000] = 0;
        check_true(!f.dataReady(), "data_ready_false");

        f.setRefreshRate(4);
        check_true(c.words[0x800D] == 0x1981 && f.getRefreshRate() == 4.0f, "refresh_rate");
        check_true(!f.setRefreshRate(3) && f.lastError() == Mlx90640Minimal::Error::INVALID_ARGUMENT, "refresh_rate_bad");
        f.setRefreshRate(2);
        f.setResolution(16);
        check_true(c.words[0x800D] == 0x1101 && f.getResolution() == 16, "resolution");
        double vdd, ta;
        f.vddTa(c, c.words[0x800D], vdd, ta);
        check_true(close(vdd, (4 * -13115.0 + 13056) / -3168.0 + 3.3, 1e-9), "resolution_correction");
        check_true(!f.setResolution(20), "resolution_bad");
        f.setResolution(18);
        f.setChessMode(false);
        check_true(c.words[0x800D] == 0x0901, "chess_off");
        f.setChessMode(true);
        f.setSubpageMode(Mlx90640SubpageMode::SUBPAGE1);
        check_true(c.words[0x800D] == 0x1919, "subpage1_mode");
        f.setSubpageMode(Mlx90640SubpageMode::SUBPAGE0);
        check_true(c.words[0x800D] == 0x1909, "subpage0_mode");
        f.setSubpageMode(Mlx90640SubpageMode::ALTERNATE);
        check_true(c.words[0x800D] == 0x1901, "alternate_mode");

        check_true(!f.setEmissivity(0.05f) && !f.setEmissivity(1.1f), "emissivity_range");
        f.setEmissivity(0.95f);
        check_true(close(f.getEmissivity(), 0.95, 1e-6), "emissivity_get");
        c.words[0x8000] = 0x0008;
        f.readSubpage(frame);
        check_true(frame[EXAMPLE] > EXAMPLE_TO + 0.5, "emissivity_raises_to");
        f.setEmissivity(0.9f);
        f.setReflectedTemperature(60.0f);
        c.words[0x8000] = 0x0008;
        f.readSubpage(frame);
        float hot = frame[EXAMPLE];
        f.setReflectedTemperature(NAN);
        c.words[0x8000] = 0x0008;
        f.readSubpage(frame);
        check_true(hot < frame[EXAMPLE], "reflected_temperature");
        f.setEmissivity(1.0f);

        c.words[0x8000] = 0;
        f.stepMeasurement();
        check_true(c.wordWrites.back() == std::make_pair((uint16_t)0x8000, (uint16_t)0x0020), "step_measurement");

        uint16_t bad[4];
        check_true(f.badPixels(bad, 4) == 2 && bad[0] == FAILED_PX && bad[1] == OUTLIER_PX, "bad_pixels");
        c.words[0x8000] = 0x0008;
        f.readFrame(plain);
        f.correctBadPixels(true);
        c.words[0x8000] = 0x0008;
        f.readFrame(frame);
        double want = (plain[FAILED_PX - 1] + plain[FAILED_PX + 1] + plain[FAILED_PX + 32]) / 3.0;
        check_true(close(frame[FAILED_PX], want, 1e-4), "failed_corrected");
        want = (plain[OUTLIER_PX - 32] + plain[OUTLIER_PX + 32] + plain[OUTLIER_PX - 1] + plain[OUTLIER_PX + 1]) / 4.0;
        check_true(!isnan(plain[OUTLIER_PX]) && close(frame[OUTLIER_PX], want, 1e-4), "outlier_corrected");
        f.correctBadPixels(false);

        check_true(!f.setI2cAddress(0x34) && f.lastError() == Mlx90640Minimal::Error::EEPROM_GUARD, "i2c_address_guard");
        check_true(!f.setI2cAddress(0x80, true) && f.lastError() == Mlx90640Minimal::Error::INVALID_ARGUMENT, "i2c_address_range");
        c.wordWrites.clear();
        f.setI2cAddress(0x34, true);
        check_true(c.wordWrites.size() == 2 && c.wordWrites[0] == std::make_pair((uint16_t)0x240F, (uint16_t)0)
                   && c.wordWrites[1] == std::make_pair((uint16_t)0x240F, (uint16_t)0xBE34), "i2c_address_write");

        check_true(f.readRegister(0x800D) == 0x1901, "read_register");
        f.writeRegister(0x800D, 0x1981);
        check_true(c.words[0x800D] == 0x1981, "write_register");
        check_true(!f.writeRegister(0x2410, 0) && f.lastError() == Mlx90640Minimal::Error::PROTECTED, "write_register_eeprom");
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
