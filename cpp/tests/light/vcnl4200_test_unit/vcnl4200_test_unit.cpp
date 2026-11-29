#include <stdio.h>
#include <stdint.h>
#include <cmath>
#include <map>
#include "I2CConnectionMock.h"
#include "Vcnl4200.h"

// Unit test for the VCNL4200. The chip addresses 16-bit registers by command
// code (low byte first), so WordMock keeps one word per command on top of
// I2CConnectionMock (which still logs every transfer); INT_FLAG clears on read.

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static bool near(float a, float b) { return fabsf(a - b) <= 1e-4f * fmaxf(1.0f, fabsf(b)); }

class WordMock : public I2CConnectionMock {
public:
    std::map<uint8_t, uint16_t> words;
    WordMock() : I2CConnectionMock(1) { words[0x0E] = 0x1058; }
    uint16_t word(uint8_t cmd) { return words.count(cmd) ? words[cmd] : 0; }
    std::vector<uint8_t> lastWrite() const {
        for (auto it = writes().rbegin(); it != writes().rend(); ++it) if (it->size() == 3) return *it;
        return {};
    }
    size_t wordWriteCount() const {
        size_t n = 0;
        for (const auto& w : writes()) if (w.size() == 3) n++;
        return n;
    }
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
        if (data[0] == 0x0D) words[0x0D] = 0;
    }
};

typedef Vcnl4200Minimal M;

static uint8_t lastFlags = 0;
static int callbackCount = 0;
static void onFlags(uint8_t flags) { lastFlags = flags; callbackCount++; }

int main() {
    M::waitPercent = 0;

    // --- init
    {
        WordMock mock;
        Vcnl4200Full chip(mock);
        check_true(chip.init(), "init_ok");
        check_true(mock.writes()[0] == std::vector<uint8_t>({0x0E}), "init_reads_id");
        check_true(mock.word(0x00) == 0x0100 && mock.word(0x03) == 0x0800 && mock.word(0x04) == 0x0000, "init_words");
        check_true(mock.writes()[2] == std::vector<uint8_t>({0x03, 0x00, 0x08}), "init_low_byte_first");
        check_true(mock.writes()[1] == std::vector<uint8_t>({0x00, 0x00, 0x01}), "init_reserved_byte");
        WordMock bad;
        bad.words[0x0E] = 0x0186;
        Vcnl4200Minimal badChip(bad);
        check_true(!badChip.init() && badChip.lastError() == M::ERR_ID, "init_bad_id");
        WordMock version;
        version.words[0x0E] = 0x1358;
        Vcnl4200Minimal versionChip(version);
        check_true(versionChip.init(), "init_accepts_version_code");
        WordMock nack;
        nack.failNextWrites(1);
        Vcnl4200Minimal nackChip(nack);
        check_true(!nackChip.init() && nackChip.lastError() == M::ERR_BUS, "init_bus_error");
    }

    // --- data
    {
        WordMock mock;
        mock.words[0x08] = 0x1234; mock.words[0x09] = 1000; mock.words[0x0A] = 777;
        Vcnl4200Full chip(mock);
        chip.init();
        check_true(chip.readProximity() == 0x1234, "read_proximity");
        check_true(near(chip.readLux(), 24.0f), "read_lux_default");
        check_true(chip.readAls() == 1000, "read_als");
        check_true(chip.readWhite() == 777, "read_white");
        check_true(near(M::alsSensitivity(400), 0.003f) && std::isnan(M::alsSensitivity(80)), "als_sensitivity");
        check_true(near(M::alsMaxRange(50), 1573.0f) && near(M::alsMaxRange(400), 197.0f), "als_max_range");
    }

    // --- ALS_CONF fields
    {
        WordMock mock;
        Vcnl4200Full chip(mock);
        chip.init();
        mock.words[0x00] = 0x012E;
        check_true(chip.setAlsIntegrationTime(200) && mock.word(0x00) == 0x01AE, "als_it_field");
        check_true(chip.getAlsIntegrationTime() == 200, "als_it_read_back");
        mock.words[0x09] = 4000;
        check_true(near(chip.readLux(), 24.0f), "read_lux_200ms");
        check_true(chip.setAlsPersistence(2) && mock.word(0x00) == 0x01A6, "als_pers_field");
        check_true(chip.alsDisable() && mock.word(0x00) == 0x01A7, "als_disable");
        check_true(chip.alsEnable() && mock.word(0x00) == 0x01A6, "als_enable");
        check_true(chip.setAlsInterruptChannel(false) && mock.word(0x00) == 0x0186, "als_int_channel_als");
        check_true(chip.setAlsInterruptChannel(true) && mock.word(0x00) == 0x01A6, "als_int_channel_white");
        check_true(!chip.setAlsIntegrationTime(80) && chip.lastError() == M::ERR_ARG, "als_it_invalid");
        check_true(!chip.setAlsPersistence(3), "als_pers_invalid");
        mock.words[0x00] = 0x01C0;
        check_true(chip.getAlsIntegrationTime() == 400, "get_als_it_400");
        uint16_t lo = 0, hi = 0;
        check_true(chip.setAlsThresholds(100, 50000) && mock.word(0x02) == 100 && mock.word(0x01) == 50000, "als_thresholds_regs");
        check_true(chip.getAlsThresholds(lo, hi) && lo == 100 && hi == 50000, "get_als_thresholds");
    }

    // --- PS_CONF1/2 fields
    {
        WordMock mock;
        Vcnl4200Full chip(mock);
        chip.init();
        mock.words[0x03] = 0x0B3A;
        check_true(chip.setPsDuty(160) && mock.word(0x03) == 0x0B3A, "ps_duty_160");
        check_true(chip.setPsDuty(1280) && mock.word(0x03) == 0x0BFA, "ps_duty_1280");
        check_true(chip.setPsIntegrationTime(1.5f) && mock.word(0x03) == 0x0BF2, "ps_it_field");
        check_true(chip.setPsIntegrationTime(9.0f) && mock.word(0x03) == 0x0BFA, "ps_it_9t");
        check_true(chip.setPsPersistence(2) && mock.word(0x03) == 0x0BDA, "ps_pers_field");
        check_true(chip.setPsResolution(12) && mock.word(0x03) == 0x03DA, "ps_resolution_12");
        check_true(chip.setPsResolution(16) && mock.word(0x03) == 0x0BDA, "ps_resolution_16");
        check_true(chip.psDisable() && mock.word(0x03) == 0x0BDB, "ps_disable");
        check_true(chip.psEnable() && mock.word(0x03) == 0x0BDA, "ps_enable");
        check_true(!chip.setPsDuty(40) && !chip.setPsIntegrationTime(2.5f) && !chip.setPsPersistence(5)
                   && !chip.setPsResolution(14), "ps_invalid_args");
    }

    // --- PS_CONF3 / PS_MS fields
    {
        WordMock mock;
        Vcnl4200Full chip(mock);
        chip.init();
        mock.words[0x04] = 0x1F1B;
        check_true(chip.setPsMultiPulse(8) && mock.word(0x04) == 0x1F7B, "ps_mps_field");
        check_true(chip.setLedCurrent(75) && mock.word(0x04) == 0x197B, "led_current_field");
        check_true(chip.setPsSunlight(false) && mock.word(0x04) == 0x0178, "sunlight_off");
        check_true(chip.setPsSunlight(true, true, true, true) && mock.word(0x04) == 0x197B, "sunlight_all");
        check_true(chip.setPsSunlight(true, false, false, true) && mock.word(0x04) == 0x0979, "sunlight_cancel_ff");
        check_true(chip.setPsSmartPersistence(false) && mock.word(0x04) == 0x0969, "smart_pers_off");
        check_true(chip.setPsActiveForce(false) && mock.word(0x04) == 0x0961, "active_force_off");
        check_true(chip.setPsLogicOutput(true) && mock.word(0x04) == 0x2961, "logic_output_on");
        check_true(chip.setPsLogicOutput(false) && mock.word(0x04) == 0x0961, "logic_output_off");
        check_true(!chip.setPsMultiPulse(3) && !chip.setLedCurrent(60), "conf3_invalid_args");
    }

    // --- active force trigger
    {
        WordMock mock;
        mock.words[0x08] = 4321;
        Vcnl4200Full chip(mock);
        chip.init();
        chip.setPsActiveForce(true);
        uint16_t value = chip.triggerPs();
        check_true(mock.word(0x04) == 0x000C, "trigger_writes_trig");
        check_true(value == 4321, "trigger_returns_data");
    }

    // --- PS thresholds and cancellation
    {
        WordMock mock;
        Vcnl4200Full chip(mock);
        chip.init();
        uint16_t lo = 0, hi = 0;
        check_true(chip.setPsThresholds(300, 60000) && mock.word(0x06) == 300 && mock.word(0x07) == 60000, "ps_thresholds_regs");
        check_true(chip.getPsThresholds(lo, hi) && lo == 300 && hi == 60000, "get_ps_thresholds");
        chip.setPsResolution(12);
        check_true(!chip.setPsThresholds(0, 4096) && chip.lastError() == M::ERR_ARG, "ps_thresholds_12bit_limit");
        check_true(chip.setPsThresholds(0, 4095) && mock.word(0x07) == 4095, "ps_thresholds_12bit_max");
        check_true(chip.setPsCancellation(0xABCD) && mock.lastWrite() == std::vector<uint8_t>({0x05, 0xCD, 0xAB}), "ps_cancellation");
    }

    // --- identity and status
    {
        WordMock mock;
        mock.words[0x0D] = 0xF300;
        Vcnl4200Full chip(mock);
        chip.init();
        check_true(chip.deviceId() == 0x1058, "device_id");
        check_true(chip.status() == 0xF3, "status_high_byte");
        check_true(chip.status() == 0, "status_clears");
        check_true(M::FLAG_PS_SATURATED == 0x80 && M::FLAG_SUNLIGHT_PROTECT == 0x40, "flag_constants");
    }

    // --- interrupt enable / disable
    {
        WordMock mock;
        Vcnl4200Full chip(mock);
        chip.init();
        mock.words[0x00] = 0x0140;
        mock.words[0x03] = 0x0800;
        check_true(chip.enableInterrupt(M::SOURCE_ALS_HIGH) && mock.word(0x00) == 0x0142, "enable_als");
        check_true(chip.enableInterrupt(M::SOURCE_PS_CLOSE) && mock.word(0x03) == 0x0900, "enable_ps_close");
        check_true(chip.enableInterrupt(M::SOURCE_PS_AWAY) && mock.word(0x03) == 0x0B00, "enable_ps_away");
        check_true(chip.disableInterrupt(M::SOURCE_PS_CLOSE) && mock.word(0x03) == 0x0A00, "disable_ps_close");
        check_true(chip.disableInterrupt(M::SOURCE_ALS_LOW | M::SOURCE_PS_AWAY)
                   && mock.word(0x00) == 0x0140 && mock.word(0x03) == 0x0800, "disable_als_and_away");
        check_true(!chip.enableInterrupt(0x04) && chip.lastError() == M::ERR_ARG, "enable_invalid_source");
        check_true(!chip.enableInterrupt(0), "enable_zero_source");
        chip.setPsLogicOutput(true);
        check_true(!chip.enableInterrupt(M::SOURCE_ALS_LOW) && chip.lastError() == M::ERR_MODE, "als_refused_in_logic_mode");
        check_true(chip.enableInterrupt(M::SOURCE_PS_CLOSE) && (mock.word(0x03) & 0x0100), "ps_allowed_in_logic_mode");
    }

    // --- poll and service delivery
    {
        WordMock mock;
        mock.words[0x0D] = 0x0200;
        Vcnl4200Full chip(mock);
        chip.init();
        check_true(chip.pollInterrupt() == 0x02, "poll_interrupt");
        check_true(chip.pollInterrupt() == 0, "poll_interrupt_none");
        chip.onInterrupt(onFlags);
        mock.words[0x0D] = 0x1100;
        chip.service();
        check_true(lastFlags == 0x11 && callbackCount == 1, "service_callback");
        chip.service();
        check_true(callbackCount == 1, "service_skips_empty");
        chip.offInterrupt();
        mock.words[0x0D] = 0x0100;
        chip.service();
        check_true(callbackCount == 1, "off_interrupt");
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
