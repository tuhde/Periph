#include <stdio.h>
#include <stdint.h>
#include <map>
#include <vector>
#include "I2CConnectionMock.h"
#include "STDS75.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

// Pointer-addressed variant of the byte-slot mock: TEMP/THYS/TOS are 16 bits
// wide at consecutive pointer values and CONF is one byte, which would overlap
// in the shared mock's byte-slot model. Each pointer owns its bytes here.
class PointerMock : public I2CConnectionMock {
public:
    std::map<uint8_t, std::vector<uint8_t>> regs;
    std::vector<std::vector<uint8_t>> log;

    PointerMock() {
        regs[0x00] = {0x00, 0x00}; regs[0x01] = {0x00}; regs[0x02] = {0x4B, 0x00}; regs[0x03] = {0x50, 0x00};
    }

    void temp(uint16_t w) { regs[0x00] = {(uint8_t)(w >> 8), (uint8_t)(w & 0xFF)}; }
    uint16_t word(uint8_t reg) { return (uint16_t)((regs[reg][0] << 8) | regs[reg][1]); }
    uint8_t conf() { return regs[0x01][0]; }
    bool lastIs(std::vector<uint8_t> v) { return !log.empty() && log.back() == v; }

protected:
    void _write(const uint8_t* data, size_t len) override {
        log.emplace_back(data, data + len);
        if (len > 1) regs[data[0]] = std::vector<uint8_t>(data + 1, data + len);
    }

    void _write_read(const uint8_t* data, size_t data_len,
                     uint8_t* buf, size_t buf_len) override {
        log.emplace_back(data, data + data_len);
        std::vector<uint8_t>& r = regs[data[0]];
        for (size_t i = 0; i < buf_len; i++) buf[i] = i < r.size() ? r[i] : 0;
    }
};

int main() {
    PointerMock m;
    STDS75Minimal sensor(m);
    sensor.init();
    check_true(m.log.empty(), "init_no_bus_access");

    struct { uint16_t w; float c; const char* label; } temps[] = {
        {0x7D00, 125.0f, "temp_125c"}, {0x1900, 25.0f, "temp_25c"}, {0x0A20, 10.125f, "temp_10_125c"},
        {0x0080, 0.5f, "temp_half"}, {0x0010, 0.0625f, "temp_lsb_12bit"}, {0x0000, 0.0f, "temp_zero"},
        {0xFF80, -0.5f, "temp_minus_half"}, {0xE700, -25.0f, "temp_minus25c"}, {0xC900, -55.0f, "temp_minus55c"},
    };
    for (auto& t : temps) {
        m.temp(t.w);
        check_true(sensor.readTemperature() == t.c, t.label);
    }
    check_true(m.lastIs({0x00}), "temp_reads_pointer_0");

    {
        PointerMock m2;
        m2.regs[0x01] = {0xFA};
        STDS75Full full(m2);
        check_true(m2.log.empty(), "full_constructor_no_bus_access");
        full.init();
        check_true(m2.log.size() == 1 && m2.lastIs({0x01}), "full_init_reads_conf");
        m2.temp(0x1900);
        check_true(full.readRaw() == 0x1900, "raw_value");
        m2.temp(0xC900);
        check_true(full.readRaw() == -0x3700, "raw_negative");
        check_true(full.readConfig() == 0xFA, "read_config");
    }

    {
        PointerMock m3;
        STDS75Full full(m3);
        full.init();
        const uint8_t codes[] = {0x20, 0x40, 0x60, 0x00};
        const float tcs[] = {0.3f, 0.6f, 1.2f, 0.15f};
        for (int i = 0; i < 4; i++) {
            uint8_t bits = i < 3 ? (uint8_t)(10 + i) : 9;
            check_true(full.setResolution(bits) && m3.conf() == codes[i], "resolution_set");
            check_true(full.getResolution() == bits, "resolution_readback");
            check_true(full.conversionTime() == tcs[i], "conversion_time");
        }
        size_t rbefore = m3.log.size();
        check_true(!full.setResolution(8) && !full.setResolution(13) && m3.log.size() == rbefore, "resolution_invalid_no_write");
        full.setFaultTolerance(6);
        check_true(m3.conf() == 0x18, "fault_tolerance_6");
        full.setFaultTolerance(4);
        check_true(m3.conf() == 0x10, "fault_tolerance_4");
        full.setFaultTolerance(2);
        check_true(m3.conf() == 0x08, "fault_tolerance_2");
        check_true(full.setFaultTolerance(1) && m3.conf() == 0x00, "fault_tolerance_1");
        size_t before = m3.log.size();
        check_true(!full.setFaultTolerance(3) && m3.log.size() == before, "fault_tolerance_invalid_no_write");
        full.setPolarity(true);
        check_true(m3.conf() == 0x04, "polarity_high");
        full.setThermostatMode(true);
        check_true(m3.conf() == 0x06, "thermostat_mode_interrupt");
        full.setResolution(12);
        check_true(m3.conf() == 0x66, "resolution_preserves_bits");
        full.shutdown();
        check_true(m3.conf() == 0x67, "shutdown_bit");
        m3.log.clear();
        check_true(full.isShutdown(), "is_shutdown");
        check_true(m3.log.size() == 1 && m3.lastIs({0x01}), "is_shutdown_reads_conf");
        full.wake();
        check_true(m3.conf() == 0x66, "wake_clears_bit");
        check_true(!full.isShutdown(), "is_shutdown_false");
        full.setPolarity(false);
        full.setThermostatMode(false);
        full.setResolution(9);
        check_true(m3.conf() == 0x00, "rmw_preserves_bits");
        m3.log.clear();
        full.setFaultTolerance(2);
        check_true(m3.log.size() == 1 && m3.lastIs({0x01, 0x08}), "rmw_single_write_no_read");
        full.writeConfig(0xFF);
        check_true(m3.conf() == 0x7F, "write_config_masks_reserved");
        m3.regs[0x01] = {0x01};
        full.readConfig();
        full.setThermostatMode(true);
        check_true(m3.conf() == 0x03, "read_config_refreshes_shadow");
    }

    {
        PointerMock m4;
        m4.regs[0x01] = {0x04};
        STDS75Full full(m4);
        full.setThermostatMode(true);
        check_true(m4.conf() == 0x06, "lazy_shadow_without_init");
    }

    {
        PointerMock m5;
        STDS75Full full(m5);
        full.init();
        check_true(full.getTos() == 80.0f, "default_tos");
        check_true(full.getThys() == 75.0f, "default_thys");
        full.setTos(80.0f);
        check_true(m5.word(0x03) == 0x5000, "tos_80_encoding");
        full.setThys(75.0f);
        check_true(m5.word(0x02) == 0x4B00, "thys_75_encoding");
        full.setTos(30.5f);
        check_true(full.getTos() == 30.5f, "tos_half_degree");
        full.setTos(30.0625f);
        check_true(full.getTos() == 30.0625f && m5.word(0x03) == 0x1E10, "tos_one_lsb");
        full.setTos(30.03f);
        check_true(full.getTos() == 30.0f, "tos_rounds_down");
        full.setTos(30.04f);
        check_true(full.getTos() == 30.0625f, "tos_rounds_up");
        full.setThys(-25.0f);
        check_true(m5.word(0x02) == 0xE700, "thys_negative_encoding");
        check_true(full.getThys() == -25.0f, "thys_negative_roundtrip");
        full.setThys(-10.5f);
        check_true(full.getThys() == -10.5f, "thys_negative_half");
        full.setTos(500.0f);
        check_true(full.getTos() == 125.0f && m5.word(0x03) == 0x7D00, "tos_clamped_high");
        full.setTos(-500.0f);
        check_true(full.getTos() == -55.0f && m5.word(0x03) == 0xC900, "tos_clamped_low");
        m5.regs[0x03] = {0x50, 0x0F};
        check_true(full.getTos() == 80.0f, "limit_ignores_low_bits");
    }

    {
        PointerMock m6;
        STDS75Full full(m6);
        full.init();
        full.setTos(30.0f);
        full.setThys(28.0f);
        m6.temp(25 << 8);
        check_true(!full.pollInterrupt(), "poll_inactive_below");
        m6.temp(30 << 8);
        check_true(!full.pollInterrupt(), "poll_inactive_at_tos");
        m6.temp(31 << 8);
        m6.log.clear();
        check_true(full.pollInterrupt(), "poll_active_above_tos");
        check_true(m6.log.size() >= 1 && m6.log[0] == std::vector<uint8_t>{0x00}, "poll_reads_temp_first");
        m6.temp(29 << 8);
        check_true(full.pollInterrupt(), "poll_hysteresis_holds");
        m6.temp(28 << 8);
        check_true(!full.pollInterrupt(), "poll_clears_at_thys");
        m6.temp(29 << 8);
        check_true(!full.pollInterrupt(), "poll_stays_clear");
    }

    check_true(STDS75Minimal::I2C_ADDRESS == 0x48, "i2c_address");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
