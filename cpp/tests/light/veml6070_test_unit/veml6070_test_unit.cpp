#include <stdio.h>
#include <math.h>
#include <string>
#include <vector>
#include "I2CConnectionMock.h"
#include "Veml6070.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static void check_close(float got, float expected, float tol, const char *label) {
    check_true(fabsf(got - expected) <= tol, label);
}

static std::vector<uint8_t> cmds(const I2CConnectionMock& c) {
    std::vector<uint8_t> out;
    for (const auto& w : c.writes()) out.push_back(w[0]);
    return out;
}

static uint8_t last(const I2CConnectionMock& c) { return c.writes().back()[0]; }

static bool eq(const std::vector<uint8_t>& a, std::initializer_list<uint8_t> b) {
    return a == std::vector<uint8_t>(b);
}

static void queue_uva(I2CConnectionMock& lsb, I2CConnectionMock& msb, uint16_t v) {
    msb.queueRead({(uint8_t)(v >> 8)});
    lsb.queueRead({(uint8_t)(v & 0xFF)});
}

class FakePin : public InputPin {
public:
    Handler handler = nullptr;
    bool isHigh() override { return true; }
    bool onEdge(Handler h, uint8_t) override { handler = h; return true; }
    void offEdge(Handler h) override { if (handler == h) handler = nullptr; }
};

static std::vector<uint8_t> got;
static void on_ack(uint8_t status) { got.push_back(status); }

int main() {
    {   // constructor: no bus access; Minimal init writes 0x06
        I2CConnectionMock lsb, msb;
        VEML6070Minimal m(lsb, msb);
        check_true(lsb.writes().empty() && msb.writes().empty(), "ctor_no_bus_access");
        check_true(m.init(), "init_ok");
        check_true(eq(cmds(lsb), {0x06}), "init_command");
        check_true(msb.writes().empty(), "init_no_msb_write");

        uint16_t v = 0;
        queue_uva(lsb, msb, 0x1234);
        check_true(m.readUva(v) && v == 0x1234, "read_uva_value");
        queue_uva(lsb, msb, 0xFFFF);
        check_true(m.readUva(v) && v == 0xFFFF, "read_uva_max");
        msb.failNextReads(1);
        check_true(!m.readUva(v), "read_uva_msb_nack");
        lsb.failNextReads(1);
        check_true(!m.readUva(v), "read_uva_lsb_nack");
        lsb.failNextWrites(1);
        check_true(!m.init(), "init_nack");
    }
    I2CConnectionMock lsb, msb, ara;
    VEML6070Full s(lsb, msb, &ara);
    check_true(lsb.writes().empty() && ara.writes().empty(), "full_ctor_no_bus_access");
    ara.failNextReads(1);
    check_true(s.init(), "full_init_ok");
    check_true(eq(cmds(lsb), {0x06}), "full_init_command");
    check_true(s.command() == 0x06, "full_init_ara_nack_ignored");

    {   // integration time
        const float f[4] = {0.5f, 1.0f, 2.0f, 4.0f};
        const uint8_t c[4] = {0x02, 0x06, 0x0A, 0x0E};
        for (int i = 0; i < 4; i++) {
            std::string l = "it_" + std::to_string(i) + "_command";
            check_true(s.setIntegrationTime(f[i]) && last(lsb) == c[i], l.c_str());
            l = "it_" + std::to_string(i) + "_get";
            check_true(s.getIntegrationTime() == f[i], l.c_str());
        }
        size_t n = lsb.writes().size();
        check_true(!s.setIntegrationTime(3.0f), "it_invalid");
        check_true(lsb.writes().size() == n, "it_invalid_no_write");
        s.setIntegrationTime(1.0f);
    }
    {   // refresh time and irradiance
        check_close(s.refreshTime(300), 0.125f, 1e-6f, "refresh_300k_1t");
        check_close(s.refreshTime(240), 0.100f, 1e-6f, "refresh_240k_1t");
        s.setIntegrationTime(4.0f);
        check_close(s.refreshTime(600), 1.0f, 1e-6f, "refresh_600k_4t");
        s.setIntegrationTime(1.0f);
        check_true(s.refreshTime(0) == 0.0f, "refresh_invalid");
        float e = 0;
        queue_uva(lsb, msb, 100);
        check_true(s.readIrradiance(e, 240), "irradiance_240k_ok");
        check_close(e, 5.0f, 1e-4f, "irradiance_240k");
        queue_uva(lsb, msb, 100);
        s.readIrradiance(e);
        check_close(e, 4.0f, 1e-4f, "irradiance_default_rset");
        check_true(!s.readIrradiance(e, 0), "irradiance_invalid_rset");
    }
    {   // shutdown / wake keep the other bits
        s.setIntegrationTime(2.0f);
        check_true(s.shutdown() && last(lsb) == 0x0B, "shutdown_command");
        check_true(s.wake() && last(lsb) == 0x0A, "wake_command");
        s.setIntegrationTime(1.0f);
    }
    {   // ACK
        s.setAck(true);
        check_true(s.command() == 0x26, "ack_102");
        s.setAck(true, 145);
        check_true(s.command() == 0x36, "ack_145");
        s.setAck(false, 145);
        check_true(s.command() == 0x16, "ack_off_145");
        s.setAck(false);
        check_true(s.command() == 0x06, "ack_off");
        check_true(!s.setAck(true, 100), "ack_invalid");
        check_true(s.command() == 0x06, "ack_invalid_no_change");
        lsb.failNextWrites(1);
        check_true(!s.setAck(true) && s.command() == 0x06, "ack_nack_keeps_shadow");
    }
    {   // interrupt enable / disable
        check_true(s.enableInterrupt() && last(lsb) == 0x26, "enable_interrupt_102");
        check_true(s.enableInterrupt(145) && last(lsb) == 0x36, "enable_interrupt_145");
        check_true(s.disableInterrupt() && last(lsb) == 0x16, "disable_interrupt_keeps_thd");
        check_true(!s.enableInterrupt(50), "enable_interrupt_invalid");
    }
    {   // pollInterrupt: ARA ACK -> 1, NACK -> 0
        ara.queueRead({0x71});
        check_true(s.pollInterrupt() == 1, "poll_interrupt_ack");
        ara.failNextReads(1);
        check_true(s.pollInterrupt() == 0, "poll_interrupt_nack");
        check_true(ara.writes().empty(), "poll_no_writes_to_ara");
        check_true(msb.writes().empty(), "no_writes_to_msb");
    }
    {   // INT pin subscription
        FakePin pin;
        check_true(s.onInterrupt(on_ack, &pin), "on_interrupt_ok");
        ara.queueRead({0x71});
        pin.handler();
        check_true(got.size() == 1 && got[0] == 1, "callback_on_ack");
        ara.failNextReads(1);
        pin.handler();
        check_true(got.size() == 1, "no_callback_on_nack");
        s.offInterrupt();
        check_true(pin.handler == nullptr, "off_interrupt_detaches");
    }
    {   // no ARA connection
        I2CConnectionMock l2, m2;
        VEML6070Full s2(l2, m2);
        s2.init();
        check_true(eq(cmds(l2), {0x06}), "full_init_without_ara");
        check_true(s2.pollInterrupt() == -1, "poll_without_ara");
        check_true(!s2.onInterrupt(on_ack), "on_interrupt_without_pin");
        FakePin pin;
        got.clear();
        s2.onInterrupt(on_ack, &pin);
        pin.handler();
        check_true(got.size() == 1 && got[0] == 1, "callback_without_ara");
        s2.offInterrupt();
    }
    bool reserved = true;
    for (uint8_t c : cmds(lsb)) reserved = reserved && (c & 0xC2) == 0x02;
    check_true(reserved, "reserved_bits");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
