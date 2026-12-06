#include <stdio.h>
#include <stdint.h>
#include <math.h>
#include <map>
#include <vector>
#include "I2CConnectionMock.h"
#include "TMP007.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static bool near(float a, float b, float tol = 1e-6f) { return fabsf(a - b) <= tol; }

// Pointer-addressed 16-bit register file: the TMP007 registers are consecutive
// words, which would overlap in the shared byte-slot mock.
class PointerMock : public I2CConnectionMock {
public:
    std::map<uint8_t, uint16_t> words;
    std::vector<std::vector<uint8_t>> log;

    PointerMock() {
        words[0x1F] = 0x0078; words[0x02] = 0x1140; words[0x04] = 0x4000; words[0x05] = 0x0000;
    }

    int lastWrite(uint8_t reg) {
        for (size_t i = log.size(); i-- > 0;)
            if (log[i].size() == 3 && log[i][0] == reg) return (log[i][1] << 8) | log[i][2];
        return -1;
    }

protected:
    void _write(const uint8_t* data, size_t len) override {
        log.emplace_back(data, data + len);
        if (len == 3) words[data[0]] = (uint16_t)((data[1] << 8) | data[2]);
    }

    void _write_read(const uint8_t* data, size_t data_len,
                     uint8_t* buf, size_t buf_len) override {
        log.emplace_back(data, data + data_len);
        uint16_t w = words[data[0]];
        uint8_t b[2] = { (uint8_t)(w >> 8), (uint8_t)(w & 0xFF) };
        for (size_t i = 0; i < buf_len; i++) buf[i] = i < 2 ? b[i] : 0;
    }
};

static uint16_t lastStatus = 0;
static void onAlert(uint16_t status) { lastStatus = status; }

class FakePin : public InputPin {
public:
    bool high = true;
    Handler handler = nullptr;
    uint8_t trigger = 0;
    bool onEdge(Handler h, uint8_t t = kFalling) override { handler = h; trigger = t; return true; }
    void offEdge(Handler h) override { if (handler == h) handler = nullptr; }
    bool isHigh() override { return high; }
};

int main() {
    // Minimal
    {
        PointerMock m;
        TMP007Minimal sensor(m);
        check_true(m.log.empty(), "constructor_no_bus_access");
        check_true(sensor.init(), "init_accepts_device_id");
        check_true(m.log.size() == 1 && m.log[0].size() == 1 && m.log[0][0] == 0x1F, "init_reads_device_id_only");

        struct { uint16_t w; float c; const char* label; } temps[] = {
            {0x0C80, 25.0f, "tobj_25c"}, {0x3200, 100.0f, "tobj_100c"}, {0xE000, -64.0f, "tobj_negative"},
            {0xFFFC, -0.03125f, "tobj_minus_one_lsb"}, {0x0004, 0.03125f, "tobj_one_lsb"},
        };
        for (auto& t : temps) {
            m.words[0x03] = t.w;
            check_true(sensor.objectTemperature() == t.c, t.label);
        }
        m.words[0x03] = 0x3201;
        check_true(isnan(sensor.objectTemperature()), "ndv_returns_nan");
        m.words[0x01] = 0x0C80;
        check_true(sensor.dieTemperature() == 25.0f, "tdie_25c");
        m.words[0x01] = 0xF300;
        check_true(sensor.dieTemperature() == -26.0f, "tdie_negative");

        PointerMock bad;
        bad.words[0x1F] = 0x0000;
        TMP007Minimal b(bad);
        check_true(!b.init(), "init_rejects_wrong_device_id");
    }

    // Full
    {
        PointerMock m;
        TMP007Full full(m);
        check_true(full.init() && full.deviceId() == 0x0078, "device_id");
        m.words[0x03] = 0x3200; m.words[0x01] = 0x1900; m.words[0x00] = 0x0100;
        check_true(full.objectTemperatureRaw() == 0x0C80, "raw_object");
        check_true(full.dieTemperatureRaw() == 0x0640, "raw_die");
        check_true(near(full.sensorVoltage(), 256 * 156.25e-9f, 1e-12f), "sensor_voltage");
        m.words[0x00] = 0xFF00;
        check_true(near(full.sensorVoltage(), -256 * 156.25e-9f, 1e-12f), "sensor_voltage_negative");
        check_true(full.dataValid(), "data_valid");
        m.words[0x03] = 0x3201;
        check_true(!full.dataValid(), "data_invalid");
        check_true(full.dataReady(), "data_ready_set");
        m.words[0x04] = 0x0000;
        check_true(!full.dataReady(), "data_ready_clear");
        m.words[0x04] = 0xE200;
        check_true(full.readStatus() == 0xE200, "read_status");

        m.words[0x02] = 0x1140;
        check_true(full.setConversionRate(3), "rate_3_accepted");
        check_true(m.lastWrite(0x02) == (0x1140 | (3 << 9)), "rate_3_write");
        check_true(full.conversionTime() == 2.01f, "conversion_time_2_01");
        full.setConversionRate(7);
        check_true(m.lastWrite(0x02) == (0x1140 | (7 << 9)), "rate_7_replaces_old_bits");
        check_true(full.conversionTime() == 4.0f, "conversion_time_4_0");
        check_true(!full.setConversionRate(8), "rate_8_rejected");
        full.setTransientCorrection(false);
        check_true((m.lastWrite(0x02) & 0x0040) == 0 && (m.lastWrite(0x02) & 0x1000), "tc_off");
        full.setTransientCorrection(true);
        check_true((m.lastWrite(0x02) & 0x0040) == 0x0040, "tc_on");
        full.setAlertMode(true);
        check_true((m.lastWrite(0x02) & 0x0020) == 0x0020, "comparator_mode");
        full.setAlertMode(false);
        check_true((m.lastWrite(0x02) & 0x0020) == 0, "interrupt_mode");
        full.powerDown();
        check_true((m.lastWrite(0x02) & 0x1000) == 0, "power_down_clears_mod");
        full.powerUp();
        check_true((m.lastWrite(0x02) & 0x1000) == 0x1000, "power_up_sets_mod");
        check_true((m.lastWrite(0x02) & 0x0100) == 0x0100, "config_write_keeps_alrten");
        m.log.clear();
        check_true(full.reset(), "reset_ok");
        check_true(m.log[0].size() == 3 && m.log[0][0] == 0x02 && m.log[0][1] == 0x80 && m.log[0][2] == 0x00, "reset_writes_rst");

        full.setObjectLimits(20.0f, 40.0f);
        check_true(m.lastWrite(0x07) == (40 << 6) && m.lastWrite(0x06) == (80 << 6), "object_limits_encoding");
        float lo, hi;
        full.getObjectLimits(lo, hi);
        check_true(lo == 20.0f && hi == 40.0f, "get_object_limits");
        full.setDieLimits(-10.0f, 85.5f);
        check_true(m.lastWrite(0x09) == ((-20 & 0x3FF) << 6) && m.lastWrite(0x08) == (171 << 6), "die_limits_encoding");
        full.getDieLimits(lo, hi);
        check_true(lo == -10.0f && hi == 85.5f, "get_die_limits");
        full.setObjectLimits(-300.0f, 300.0f);
        full.getObjectLimits(lo, hi);
        check_true(lo == -256.0f && hi == 255.5f, "limits_clamped");
        full.setObjectLimits(0.24f, 0.26f);
        full.getObjectLimits(lo, hi);
        check_true(lo == 0.0f && hi == 0.5f, "limits_rounded");

        m.words[0x0A] = 0x260E; m.words[0x0B] = 0x0106; m.words[0x0C] = 0xFF9B; m.words[0x0D] = 0xFF3A;
        m.words[0x0E] = 0xFF71; m.words[0x0F] = 0x0553; m.words[0x10] = 0x0000; m.words[0x11] = 0x0034;
        m.words[0x12] = 0x0000;
        TMP007Full::Coefficients co;
        full.getCoefficients(co);
        check_true(near(co.s0 / 4.5475e-18f, (float)0x260E, 1.0f), "coef_s0");
        check_true(near(co.a2 / 5.96e-08f, -101.0f, 0.01f), "coef_a2_signed");
        check_true(near(co.b0 / 1.5625e-07f, -198.0f, 0.01f), "coef_b0_signed");
        check_true(near(co.tc0 / 5e-06f, 52.0f, 0.01f), "coef_tc0");
        m.words[0x10] = 0xFFF0;
        full.getCoefficients(co);
        check_true(near(co.c2, -4.768e-02f, 1e-6f), "coef_c2_12bit_signed");
        check_true(full.setCoefficient(TMP007Full::COEFF_A1, 0.001f), "set_a1_ok");
        check_true(m.lastWrite(0x0B) == 262, "set_a1_value");
        full.setCoefficient(TMP007Full::COEFF_C2, -0.0477f);
        check_true(m.lastWrite(0x10) == ((-1 & 0xFFF) << 4), "set_c2_in_bits_15_4");
        check_true(!full.setCoefficient((TMP007Full::Coefficient)9, 1.0f), "unknown_coefficient_rejected");
        full.setCoefficients(co);
        check_true(m.lastWrite(0x12) == 0x0000 && m.lastWrite(0x11) == 0x0034, "set_all_coefficients");

        m.words[0x05] = 0x0000;
        check_true(full.enableInterrupt(TMP007Full::SOURCE_OBJECT_HIGH), "enable_ok");
        check_true(m.lastWrite(0x05) == 0xA000, "enable_sets_alrten_and_source");
        full.enableInterrupt(TMP007Full::SOURCE_OBJECT_LOW | TMP007Full::SOURCE_DATA_INVALID);
        check_true(m.lastWrite(0x05) == 0xB200, "enable_combination");
        full.disableInterrupt(TMP007Full::SOURCE_OBJECT_HIGH);
        check_true(m.lastWrite(0x05) == 0x9200, "disable_clears_source_keeps_rest");
        check_true(!full.enableInterrupt(0) && !full.enableInterrupt(0x0001) && !full.enableInterrupt(0x8000), "bad_source_rejected");
        m.words[0x04] = 0xA000;
        check_true(full.pollInterrupt() == 0xA000, "poll_interrupt");

        FakePin pin;
        full.onInterrupt(onAlert, &pin);
        check_true(pin.handler != nullptr && pin.trigger == InputPin::kFalling, "on_interrupt_falling_edge");
        pin.handler();
        check_true(lastStatus == 0xA000, "handler_delivers_status");
        full.offInterrupt();
        check_true(pin.handler == nullptr, "off_interrupt_unsubscribes");
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
