#include <stdio.h>
#include <stdint.h>
#include <cmath>
#include <map>
#include "I2CConnectionMock.h"
#include "Vcnl4040.h"

// Unit test for the VCNL4040. The chip addresses 16-bit registers by command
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
    WordMock() : I2CConnectionMock(1) { words[0x0C] = 0x0186; }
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
        if (data[0] == 0x0B) words[0x0B] = 0;
    }
};

typedef Vcnl4040Minimal M;

static uint8_t lastFlags = 0;
static int callbackCount = 0;
static void onFlags(uint8_t flags) { lastFlags = flags; callbackCount++; }

int main() {
    M::waitPercent = 0;

    // --- init
    {
        WordMock mock;
        Vcnl4040Full chip(mock);
        check_true(chip.init(), "init_ok");
        check_true(mock.writes()[0] == std::vector<uint8_t>({0x0C}), "init_reads_id");
        check_true(mock.word(0x00) == 0x0000 && mock.word(0x03) == 0x0880 && mock.word(0x04) == 0x8000, "init_words");
        check_true(mock.writes()[2] == std::vector<uint8_t>({0x03, 0x80, 0x08}), "init_low_byte_first");
        WordMock bad;
        bad.words[0x0C] = 0;
        Vcnl4040Minimal badChip(bad);
        check_true(!badChip.init() && badChip.lastError() == M::ERR_ID, "init_bad_id");
        WordMock nack;
        nack.failNextWrites(1);
        Vcnl4040Minimal nackChip(nack);
        check_true(!nackChip.init() && nackChip.lastError() == M::ERR_BUS, "init_bus_error");
    }

    // --- data
    {
        WordMock mock;
        mock.words[0x08] = 0x1234; mock.words[0x09] = 1000; mock.words[0x0A] = 777;
        Vcnl4040Full chip(mock);
        chip.init();
        check_true(chip.readProximity() == 0x1234, "read_proximity");
        check_true(near(chip.readLux(), 100.0f), "read_lux_default");
        check_true(chip.readAls() == 1000, "read_als");
        check_true(chip.readWhite() == 777, "read_white");
        check_true(near(M::alsSensitivity(640), 0.0125f) && std::isnan(M::alsSensitivity(100)), "als_sensitivity");
        check_true(near(M::alsMaxRange(80), 6553.5f), "als_max_range");
    }

    // --- ALS_CONF fields
    {
        WordMock mock;
        Vcnl4040Full chip(mock);
        chip.init();
        mock.words[0x00] = 0x000E;
        check_true(chip.setAlsIntegrationTime(320) && mock.word(0x00) == 0x008E, "als_it_field");
        check_true(chip.getAlsIntegrationTime() == 320, "als_it_read_back");
        mock.words[0x09] = 4000;
        check_true(near(chip.readLux(), 100.0f), "read_lux_320ms");
        check_true(chip.setAlsPersistence(2) && mock.word(0x00) == 0x0086, "als_pers_field");
        check_true(chip.alsDisable() && mock.word(0x00) == 0x0087, "als_disable");
        check_true(chip.alsEnable() && mock.word(0x00) == 0x0086, "als_enable");
        check_true(!chip.setAlsIntegrationTime(100) && chip.lastError() == M::ERR_ARG, "als_it_invalid");
        check_true(!chip.setAlsPersistence(3), "als_pers_invalid");
        mock.words[0x00] = 0x00C0;
        check_true(chip.getAlsIntegrationTime() == 640, "get_als_it_640");
        uint16_t lo = 0, hi = 0;
        check_true(chip.setAlsThresholds(100, 50000) && mock.word(0x02) == 100 && mock.word(0x01) == 50000, "als_thresholds_regs");
        check_true(chip.getAlsThresholds(lo, hi) && lo == 100 && hi == 50000, "get_als_thresholds");
    }

    // --- PS_CONF1/2 fields
    {
        WordMock mock;
        Vcnl4040Full chip(mock);
        chip.init();
        mock.words[0x03] = 0x0B3E;
        check_true(chip.setPsDuty(40) && mock.word(0x03) == 0x0B3E, "ps_duty_40");
        check_true(chip.setPsDuty(320) && mock.word(0x03) == 0x0BFE, "ps_duty_320");
        check_true(chip.setPsIntegrationTime(1.5f) && mock.word(0x03) == 0x0BF2, "ps_it_field");
        check_true(chip.setPsIntegrationTime(8.0f) && mock.word(0x03) == 0x0BFE, "ps_it_8t");
        check_true(chip.setPsPersistence(2) && mock.word(0x03) == 0x0BDE, "ps_pers_field");
        check_true(chip.setPsResolution(12) && mock.word(0x03) == 0x03DE, "ps_resolution_12");
        check_true(chip.setPsResolution(16) && mock.word(0x03) == 0x0BDE, "ps_resolution_16");
        check_true(chip.psDisable() && mock.word(0x03) == 0x0BDF, "ps_disable");
        check_true(chip.psEnable() && mock.word(0x03) == 0x0BDE, "ps_enable");
        check_true(!chip.setPsDuty(100) && !chip.setPsIntegrationTime(5.0f) && !chip.setPsPersistence(5)
                   && !chip.setPsResolution(14), "ps_invalid_args");
    }

    // --- PS_CONF3 / PS_MS fields
    {
        WordMock mock;
        Vcnl4040Full chip(mock);
        chip.init();
        mock.words[0x04] = 0x8719;
        check_true(chip.setPsMultiPulse(8) && mock.word(0x04) == 0x8779, "ps_mps_field");
        check_true(chip.setLedCurrent(75) && mock.word(0x04) == 0x8179, "led_current_field");
        check_true(chip.setWhiteChannel(true) && mock.word(0x04) == 0x0179, "white_on");
        check_true(chip.setWhiteChannel(false) && mock.word(0x04) == 0x8179, "white_off");
        check_true(chip.setPsSunlightCancel(false) && mock.word(0x04) == 0x8178, "sunlight_off");
        check_true(chip.setPsSmartPersistence(false) && mock.word(0x04) == 0x8168, "smart_pers_off");
        check_true(chip.setPsActiveForce(false) && mock.word(0x04) == 0x8160, "active_force_off");
        check_true(chip.setPsLogicOutput(true) && mock.word(0x04) == 0xC160, "logic_output_on");
        check_true(chip.setPsLogicOutput(false) && mock.word(0x04) == 0x8160, "logic_output_off");
        check_true(!chip.setPsMultiPulse(3) && !chip.setLedCurrent(60), "conf3_invalid_args");
    }

    // --- active force trigger
    {
        WordMock mock;
        mock.words[0x08] = 4321;
        Vcnl4040Full chip(mock);
        chip.init();
        chip.setPsActiveForce(true);
        uint16_t value = chip.triggerPs();
        check_true(mock.word(0x04) == 0x800C, "trigger_writes_trig");
        check_true(value == 4321, "trigger_returns_data");
    }

    // --- PS thresholds and cancellation
    {
        WordMock mock;
        Vcnl4040Full chip(mock);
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
        mock.words[0x0B] = 0x7300;
        Vcnl4040Full chip(mock);
        chip.init();
        check_true(chip.deviceId() == 0x0186, "device_id");
        check_true(chip.status() == 0x73, "status_high_byte");
        check_true(chip.status() == 0, "status_clears");
    }

    // --- interrupt enable / disable
    {
        WordMock mock;
        Vcnl4040Full chip(mock);
        chip.init();
        mock.words[0x00] = 0x0040;
        mock.words[0x03] = 0x0880;
        check_true(chip.enableInterrupt(M::SOURCE_ALS_HIGH) && mock.word(0x00) == 0x0042, "enable_als");
        check_true(chip.enableInterrupt(M::SOURCE_PS_CLOSE) && mock.word(0x03) == 0x0980, "enable_ps_close");
        check_true(chip.enableInterrupt(M::SOURCE_PS_AWAY) && mock.word(0x03) == 0x0B80, "enable_ps_away");
        check_true(chip.disableInterrupt(M::SOURCE_PS_CLOSE) && mock.word(0x03) == 0x0A80, "disable_ps_close");
        check_true(chip.disableInterrupt(M::SOURCE_ALS_LOW | M::SOURCE_PS_AWAY)
                   && mock.word(0x00) == 0x0040 && mock.word(0x03) == 0x0880, "disable_als_and_away");
        check_true(!chip.enableInterrupt(0x04) && chip.lastError() == M::ERR_ARG, "enable_invalid_source");
        check_true(!chip.enableInterrupt(0), "enable_zero_source");
        chip.setPsLogicOutput(true);
        check_true(!chip.enableInterrupt(M::SOURCE_ALS_LOW) && chip.lastError() == M::ERR_MODE, "als_refused_in_logic_mode");
        check_true(chip.enableInterrupt(M::SOURCE_PS_CLOSE) && (mock.word(0x03) & 0x0100), "ps_allowed_in_logic_mode");
    }

    // --- poll and service delivery
    {
        WordMock mock;
        mock.words[0x0B] = 0x0200;
        Vcnl4040Full chip(mock);
        chip.init();
        check_true(chip.pollInterrupt() == 0x02, "poll_interrupt");
        check_true(chip.pollInterrupt() == 0, "poll_interrupt_none");
        chip.onInterrupt(onFlags);
        mock.words[0x0B] = 0x1100;
        chip.service();
        check_true(lastFlags == 0x11 && callbackCount == 1, "service_callback");
        chip.service();
        check_true(callbackCount == 1, "service_skips_empty");
        chip.offInterrupt();
        mock.words[0x0B] = 0x0100;
        chip.service();
        check_true(callbackCount == 1, "off_interrupt");
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
