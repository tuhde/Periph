#include <stdio.h>
#include <stdint.h>
#include <cmath>
#include <map>
#include "I2CConnectionMock.h"
#include "Veml6075.h"

// Unit test for the VEML6075. The chip addresses 16-bit registers by command
// code (low byte first), so WordMock keeps one word per command on top of
// I2CConnectionMock (which still logs every transfer).

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static bool near(float a, float b) { return fabsf(a - b) <= 1e-4f * fmaxf(1.0f, fabsf(b)); }

class WordMock : public I2CConnectionMock {
public:
    std::map<uint8_t, uint16_t> words;
    WordMock() : I2CConnectionMock(1) { words[0x0C] = 0x0026; }
    uint16_t word(uint8_t cmd) { return words.count(cmd) ? words[cmd] : 0; }
protected:
    void _write(const uint8_t* data, size_t len) override {
        I2CConnectionMock::_write(data, len);
        if (len == 3) words[data[0]] = (uint16_t)(data[1] | (data[2] << 8));
    }
    void _write_read(const uint8_t* data, size_t dlen, uint8_t* buf, size_t blen) override {
        I2CConnectionMock::_write_read(data, dlen, buf, blen);
        uint16_t w = word(data[0]);
        if (blen > 0) buf[0] = (uint8_t)(w & 0xFF);
        if (blen > 1) buf[1] = (uint8_t)(w >> 8);
    }
};

typedef Veml6075Minimal M;

static void setData(WordMock& mock) {
    mock.words[0x07] = 1000; mock.words[0x09] = 800; mock.words[0x0A] = 100; mock.words[0x0B] = 50;
}

int main() {
    M::waitPercent = 0;
    const float uvaComp = 1000 - 2.22f * 100 - 1.33f * 50;
    const float uvbComp = 800 - 2.95f * 100 - 1.74f * 50;
    const float expected = (uvaComp * 0.001461f + uvbComp * 0.002591f) / 2;

    // --- init
    {
        WordMock mock;
        Veml6075Minimal chip(mock);
        check_true(chip.init(), "init_ok");
        check_true(mock.writes()[0] == std::vector<uint8_t>({0x0C}), "init_reads_id");
        check_true(mock.writes()[1] == std::vector<uint8_t>({0x00, 0x10, 0x00}), "init_writes_conf");
        WordMock masked;
        masked.words[0x0C] = 0x1026;
        Veml6075Minimal maskedChip(masked);
        check_true(maskedChip.init(), "init_id_masked");
        WordMock bad;
        bad.words[0x0C] = 0x0086;
        Veml6075Minimal badChip(bad);
        check_true(!badChip.init() && badChip.lastError() == M::ERR_ID, "init_bad_id");
        WordMock nack;
        nack.failNextWrites(1);
        Veml6075Minimal nackChip(nack);
        check_true(!nackChip.init() && nackChip.lastError() == M::ERR_BUS, "init_bus_error");
    }

    // --- read and UV index
    {
        WordMock mock;
        setData(mock);
        Veml6075Full chip(mock);
        chip.init();
        Veml6075Reading r;
        check_true(chip.read(r) && r.uva == 1000 && r.uvb == 800, "read_counts");
        check_true(near(r.uvIndex, expected), "read_uv_index");
        check_true(near(chip.readUvIndex(), expected), "read_uv_index_method");
        check_true(chip.readUva() == 1000 && chip.readUvb() == 800, "read_single_channels");
        uint16_t c1 = 0, c2 = 0;
        check_true(chip.readComp(c1, c2) && c1 == 100 && c2 == 50, "read_comp");
        Veml6075Channels all;
        check_true(chip.readAll(all) && all.uva == 1000 && all.uvb == 800 && all.uvcomp1 == 100 && all.uvcomp2 == 50, "read_all");
        mock.words[0x07] = 0x1234;
        check_true(chip.readUva() == 0x1234, "read_low_byte_first");
        mock.words[0x07] = 1000;
        chip.setIntegrationTime(200);
        check_true(near(chip.readUvIndex(), expected / 2), "uv_index_scaled_by_it");
        chip.setIntegrationTime(100);
        chip.setCompensationCoefficients(1.0f, 2.0f, 3.0f, 4.0f, 0.01f, 0.02f);
        const float custom = ((1000 - 100 - 100) * 0.01f + (800 - 300 - 200) * 0.02f) / 2;
        check_true(near(chip.readUvIndex(), custom), "custom_coefficients");
    }

    // --- irradiance: counts / (responsivity × IT / 50) × 0.01 W/m²
    {
        WordMock mock;
        mock.words[0x07] = 930; mock.words[0x09] = 2100;
        Veml6075Full chip(mock);
        chip.init();
        check_true(near(chip.readUvaIrradiance(), 930 / (0.93f * 2) * 0.01f), "uva_irradiance_100ms");
        check_true(near(chip.readUvbIrradiance(), 2100 / (2.1f * 2) * 0.01f), "uvb_irradiance_100ms");
        chip.setIntegrationTime(50);
        check_true(near(chip.readUvaIrradiance(), 10.0f), "uva_irradiance_50ms");
    }

    // --- UV_CONF fields
    {
        WordMock mock;
        Veml6075Full chip(mock);
        chip.init();
        mock.words[0x00] = 0x0B;
        check_true(chip.setIntegrationTime(800) && mock.word(0x00) == 0x4B, "it_800_keeps_neighbours");
        check_true(chip.getIntegrationTime() == 800, "get_it_800");
        check_true(chip.setIntegrationTime(50) && mock.word(0x00) == 0x0B, "it_50");
        check_true(!chip.setIntegrationTime(150) && chip.lastError() == M::ERR_ARG, "it_invalid");
        mock.words[0x00] = 0x50;
        check_true(chip.getIntegrationTime() == 0 && chip.lastError() == M::ERR_STATE, "get_it_reserved");

        mock.words[0x00] = 0x33;
        chip.setHighDynamic(true);
        check_true(mock.word(0x00) == 0x3B, "hd_on");
        chip.setHighDynamic(false);
        check_true(mock.word(0x00) == 0x33, "hd_off");
        chip.powerOn();
        check_true(mock.word(0x00) == 0x32, "power_on");
        chip.shutdown();
        check_true(mock.word(0x00) == 0x33, "shutdown");
        chip.setActiveForce(false);
        check_true(mock.word(0x00) == 0x31, "af_off");
        chip.setActiveForce(true);
        check_true(mock.word(0x00) == 0x33, "af_on");

        mock.words[0x00] = 0xFF84;
        chip.setHighDynamic(true);
        check_true(mock.word(0x00) == 0x08, "reserved_and_trig_cleared");
    }

    // --- active force trigger
    {
        WordMock mock;
        setData(mock);
        Veml6075Full chip(mock);
        chip.init();
        chip.setActiveForce(true);
        Veml6075Channels ch;
        check_true(chip.trigger(ch) && ch.uva == 1000 && ch.uvb == 800 && ch.uvcomp1 == 100 && ch.uvcomp2 == 50, "trigger_returns");
        check_true(mock.word(0x00) == 0x16, "trigger_write");
    }

    // --- device ID
    {
        WordMock mock;
        mock.words[0x0C] = 0x1026;
        Veml6075Full chip(mock);
        check_true(chip.deviceId() == 0x1026, "device_id");
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
