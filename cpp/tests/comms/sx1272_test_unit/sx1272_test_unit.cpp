#include <stdio.h>
#include <math.h>
#include <map>
#include <vector>
#include "Connection.h"
#include "SX1272.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static void check_eq(int got, int expected, const char *label) {
    if (got == expected) { printf("PASS %s\n", label); passed++; }
    else { printf("FAIL %s: got 0x%02X, expected 0x%02X\n", label, got, expected); failed++; }
}

/** SX1272 register model: write bit 7 = write, TX sets TxDone, RX delivers rx_packet. */
class RadioMock : public Connection {
public:
    std::map<uint8_t, uint8_t> regs;
    std::vector<uint8_t> fifo;
    std::vector<std::pair<uint8_t, uint8_t>> log;
    std::vector<uint8_t> rx_packet;
    bool has_rx_packet = false;
    bool rx_crc_error = false;
    bool tx_never_done = false;
    bool cad_detect = false;

    explicit RadioMock(InputPin* pin = nullptr) : Connection(pin) {
        regs[0x42] = 0x22;
        regs[0x31] = 0xC3;
    }

    int last(uint8_t reg) const {
        for (size_t i = log.size(); i-- > 0;) if (log[i].first == reg) return log[i].second;
        return -1;
    }
    bool wrote(uint8_t reg, uint8_t value) const {
        for (auto& e : log) if (e.first == reg && e.second == value) return true;
        return false;
    }
    void deliver() {
        fifo = rx_packet;
        regs[0x10] = 0;
        regs[0x13] = (uint8_t)rx_packet.size();
        regs[0x12] |= 0x40 | (rx_crc_error ? 0x20 : 0);
    }

protected:
    void _write(const uint8_t* data, size_t len) override {
        uint8_t reg = data[0] & 0x7F;
        if (reg == 0x00) { fifo.assign(data + 1, data + len); return; }
        uint8_t value = data[1];
        log.push_back({reg, value});
        if (reg == 0x12) { regs[0x12] &= (uint8_t)~value; return; }
        regs[reg] = value;
        if (reg == 0x01) {
            uint8_t mode = value & 0x07;
            if (mode == 0x03 && !tx_never_done) regs[0x12] |= 0x08;
            else if (mode == 0x05 || mode == 0x06) {
                if (has_rx_packet) deliver();
                else if (mode == 0x06) regs[0x12] |= 0x80;
            } else if (mode == 0x07) regs[0x12] |= 0x04 | (cad_detect ? 0x01 : 0);
        }
    }
    void _read(uint8_t* buf, size_t len) override { for (size_t i = 0; i < len; i++) buf[i] = 0; }
    void _write_read(const uint8_t* data, size_t, uint8_t* buf, size_t n) override {
        uint8_t reg = data[0] & 0x7F;
        for (size_t i = 0; i < n; i++) {
            if (reg == 0x00) buf[i] = i < fifo.size() ? fifo[i] : 0;
            else buf[i] = regs.count(reg + i) ? regs[reg + i] : 0;
        }
    }
};

class FakeOutputPin : public OutputPin {
public:
    std::vector<bool> calls;
    void set(bool high) override { calls.push_back(high); }
};

class FakeInputPin : public InputPin {
public:
    bool level = false;
    Handler handler = nullptr;
    uint8_t trigger = 0;
    bool onEdge(Handler h, uint8_t t = kFalling) override { handler = h; trigger = t; return true; }
    void offEdge(Handler h) override { if (handler == h) handler = nullptr; }
    bool isHigh() override { return level; }
};

static uint8_t g_status = 0;
static void on_irq(uint8_t status) { g_status = status; }

int main() {
    uint8_t buf[256];
    size_t len = 0;

    // --- init: SX1272 register map, not SX1276 ---
    {
        RadioMock c;
        SX1272Minimal radio(c, 868000000UL);
        check_true(radio.valid(), "init_valid");
        check_eq(c.last(0x06), 0xD9, "init_frf_msb");
        check_eq(c.last(0x07), 0x00, "init_frf_mid");
        check_eq(c.last(0x08), 0x00, "init_frf_lsb");
        check_eq(c.last(0x1D), 0x0A, "init_modem_config1");
        check_eq(c.last(0x1E), 0x74, "init_modem_config2");
        check_eq(c.last(0x0C), 0x23, "init_lna");
        check_eq(c.last(0x39), 0x12, "init_sync_word");
        check_eq(c.last(0x31), 0x43, "init_detect_optimize_clears_aif");
        check_eq(c.last(0x33), 0x27, "init_invert_iq");
        check_eq(c.last(0x3B), 0x1D, "init_invert_iq2");
        check_eq(c.last(0x09), 0x8F, "init_pa_boost_17");
        check_eq(c.last(0x5A), 0x84, "init_pa_dac_default");
        check_eq(c.last(0x12), 0xFF, "init_irq_cleared");
        check_eq(c.last(0x01), 0x81, "init_op_mode_lora_standby");
        check_true(c.last(0x26) == -1, "init_no_modem_config3");
    }
    {
        RadioMock c;
        SX1272Minimal radio(c, 915000000UL, false);
        check_eq(c.last(0x06), 0xE4, "init_frf_915_msb");
        check_eq(c.last(0x07), 0xC0, "init_frf_915_mid");
        check_eq(c.last(0x09), 0x0F, "init_rfo_14");
    }
    {
        RadioMock c;
        c.regs[0x42] = 0x12;
        SX1272Minimal radio(c, 868000000UL);
        check_true(!radio.valid(), "init_rejects_sx1276");
        RadioMock c2;
        SX1272Minimal low(c2, 433000000UL);
        check_true(!low.valid(), "init_rejects_low_freq");
        SX1272Minimal high(c2, 1100000000UL);
        check_true(!high.valid(), "init_rejects_high_freq");
    }

    // --- send ---
    {
        RadioMock c;
        SX1272Minimal radio(c, 868000000UL);
        c.log.clear();
        const uint8_t hello[5] = {'h', 'e', 'l', 'l', 'o'};
        check_true(radio.send(hello, 5), "send_ok");
        check_true(c.fifo == std::vector<uint8_t>(hello, hello + 5), "send_fifo_content");
        check_eq(c.last(0x22), 5, "send_payload_length");
        check_eq(c.last(0x40), 0x40, "send_dio0_txdone");
        check_true(c.wrote(0x01, 0x83), "send_enters_tx");
        check_eq(c.last(0x01), 0x81, "send_back_to_standby");
        check_eq(c.regs[0x12] & 0x08, 0, "send_txdone_cleared");
        check_true(!radio.send(hello, 0), "send_empty_rejected");
        check_true(!radio.send(buf, 256), "send_256_rejected");
        c.tx_never_done = true;
        check_true(!radio.send(hello, 1), "send_timeout_false");
        check_eq(c.last(0x01), 0x81, "send_timeout_returns_standby");
    }

    // --- receive ---
    {
        RadioMock c;
        SX1272Minimal radio(c, 868000000UL);
        c.rx_packet = {1, 2, 3};
        c.has_rx_packet = true;
        c.log.clear();
        check_true(radio.receive(buf, len, 500), "receive_ok");
        check_true(len == 3 && buf[0] == 1 && buf[2] == 3, "receive_payload");
        check_eq(c.last(0x40), 0x00, "receive_dio0_rxdone");
        check_true(c.wrote(0x01, 0x86), "receive_uses_rxsingle");
        c.rx_crc_error = true;
        check_true(!radio.receive(buf, len, 500), "receive_crc_error_false");
        c.has_rx_packet = false;
        check_true(!radio.receive(buf, len, 100), "receive_timeout_false");
        check_eq(c.last(0x1F), 98, "receive_symb_timeout_lsb");
        radio.receive(buf, len, 1);
        check_eq(c.last(0x1F), 4, "receive_symb_timeout_min_4");
        radio.receive(buf, len, 5000);
        check_eq(c.last(0x1E), 0x77, "receive_symb_timeout_max_msb");
        check_eq(c.last(0x1F), 0xFF, "receive_symb_timeout_max_lsb");
    }

    // --- Full: configure ---
    {
        RadioMock c;
        SX1272Full radio(c, 868000000UL);
        check_true(radio.configure(12, 125, 8, false), "configure_sf12_ok");
        check_eq(c.last(0x1D), (4 << 3) | 0x01, "configure_cfg1_ldro_on");
        check_eq(c.last(0x1E) >> 4, 12, "configure_cfg2_sf12");
        radio.configure(7, 500, 6, true);
        check_eq(c.last(0x1D), (2 << 6) | (2 << 3) | 0x02, "configure_bw500_cr46_crc");
        radio.configure(12, 250, 5);
        check_eq(c.last(0x1D) & 1, 1, "configure_sf12_250_ldro");
        radio.configure(12, 500, 5);
        check_eq(c.last(0x1D) & 1, 0, "configure_sf12_500_no_ldro");
        radio.configure(11, 125, 5);
        check_eq(c.last(0x1D) & 1, 1, "configure_sf11_125_ldro");
        radio.configure(10, 125, 5);
        check_eq(c.last(0x1D) & 1, 0, "configure_sf10_125_no_ldro");
        check_true(!radio.configure(7, 62, 5), "configure_bad_bw");
        check_true(!radio.configure(13, 125, 5), "configure_bad_sf");
        check_true(!radio.configure(7, 125, 9), "configure_bad_cr");
        check_true(!radio.configure(6, 125, 5), "configure_sf6_needs_implicit");
        check_true(radio.configure(6, 125, 5, true, 10), "configure_sf6_implicit_ok");
        check_eq(c.last(0x1D) & 0x04, 0x04, "configure_sf6_implicit_bit");
        check_eq(c.last(0x31) & 7, 5, "configure_sf6_detect_opt");
        check_eq(c.last(0x37), 0x0C, "configure_sf6_detect_thresh");
        check_eq(c.last(0x22), 10, "configure_sf6_payload_len");
        check_true(!radio.send(buf, 3), "implicit_send_wrong_length");
        check_true(radio.send(buf, 10), "implicit_send_ok");
        c.rx_packet = std::vector<uint8_t>(10, 0);
        c.has_rx_packet = true;
        c.log.clear();
        radio.receive(buf, len, 200);
        check_eq(c.last(0x22), 10, "implicit_receive_writes_payload_len");
        radio.configure(7, 125, 5);
        check_eq(c.last(0x31) & 7, 3, "configure_restores_detect_opt");
        check_eq(c.last(0x37), 0x0A, "configure_restores_detect_thresh");
        check_eq(c.last(0x1D) & 0x04, 0, "configure_explicit_clears_implicit");

        SX1273Full r3(c, 868000000UL);
        check_true(!r3.configure(10, 125, 5), "sx1273_rejects_sf10");
        check_true(r3.configure(9, 125, 5), "sx1273_sf9_accepted");
    }

    // --- Full: time on air, preamble, frequency, power, IQ ---
    {
        RadioMock c;
        SX1272Full radio(c, 868000000UL);
        check_true(fabsf(radio.time_on_air(10) - 0.041216f) < 1e-5f, "time_on_air_sf7_10b");
        radio.configure(12, 125, 5);
        check_true(fabsf(radio.time_on_air(10) - 0.991232f) < 1e-4f, "time_on_air_sf12_ldro");
        check_true(radio.set_preamble_length(0x1234), "preamble_ok");
        check_eq(c.last(0x20), 0x12, "preamble_msb");
        check_eq(c.last(0x21), 0x34, "preamble_lsb");
        check_true(!radio.set_preamble_length(5), "preamble_too_short");
        check_true(radio.set_frequency(915000000UL), "set_frequency_ok");
        check_eq(c.last(0x06), 0xE4, "set_frequency_msb");
        check_true(!radio.set_frequency(100000000UL), "set_frequency_range");
        radio.set_tx_power(20);
        check_eq(c.last(0x5A), 0x87, "power_20_dac");
        check_eq(c.last(0x0B), 0x3B, "power_20_ocp");
        check_eq(c.last(0x09), 0x8F, "power_20_config");
        radio.set_tx_power(19);
        check_eq(c.last(0x09), 0x8F, "power_19_clamped_17");
        check_eq(c.last(0x5A), 0x84, "power_19_dac_off");
        check_eq(c.last(0x0B), 0x2B, "power_19_ocp_default");
        radio.set_tx_power(5);
        check_eq(c.last(0x09), 0x83, "power_5_boost");
        radio.set_tx_power(0);
        check_eq(c.last(0x09), 0x80, "power_0_clamped_to_2");
        radio.set_tx_power(10, false);
        check_eq(c.last(0x09), 0x0B, "power_rfo_10");
        radio.set_tx_power(-5);
        check_eq(c.last(0x09), 0x00, "power_rfo_kept_min");
        radio.set_tx_power(30);
        check_eq(c.last(0x09), 0x0F, "power_rfo_kept_max");
        radio.set_sync_word(0x34);
        check_eq(c.last(0x39), 0x34, "sync_word");
        radio.set_invert_iq(true, false);
        check_true(c.last(0x33) == 0x67 && c.last(0x3B) == 0x19, "invert_iq_rx");
        radio.set_invert_iq(false, true);
        check_true(c.last(0x33) == 0x26 && c.last(0x3B) == 0x19, "invert_iq_tx");
        radio.set_invert_iq();
        check_true(c.last(0x33) == 0x27 && c.last(0x3B) == 0x1D, "invert_iq_none");
        radio.sleep();
        check_eq(c.last(0x01), 0x80, "sleep_mode");
        radio.standby();
        check_eq(c.last(0x01), 0x81, "standby_mode");
        check_eq(radio.version(), 0x22, "version");
    }

    // --- RSSI / SNR / CAD ---
    {
        RadioMock c;
        SX1272Full radio(c, 868000000UL);
        c.regs[0x1B] = 60;
        check_true(radio.rssi() == -79.0f, "rssi");
        c.regs[0x1A] = 100;
        c.regs[0x19] = 20;
        check_true(radio.last_packet_snr() == 5.0f, "snr_positive");
        check_true(radio.last_packet_rssi() == -39.0f, "packet_rssi_positive_snr");
        c.regs[0x19] = 0xF0;
        check_true(radio.last_packet_snr() == -4.0f, "snr_negative");
        check_true(radio.last_packet_rssi() == -43.0f, "packet_rssi_negative_snr");
        check_true(!radio.channel_active(), "cad_idle");
        check_true(c.wrote(0x40, 0x80), "cad_dio0");
        check_eq(c.last(0x01), 0x81, "cad_back_to_standby");
        c.cad_detect = true;
        check_true(radio.channel_active(), "cad_busy");
    }

    // --- continuous receive, poll_interrupt ---
    {
        RadioMock c;
        SX1272Full radio(c, 868000000UL);
        radio.receive_continuous();
        check_eq(c.last(0x01), 0x85, "continuous_mode");
        check_true(!radio.read_packet(buf, len), "continuous_no_packet");
        c.rx_packet = {'a', 'b', 'c'};
        c.deliver();
        check_true(radio.read_packet(buf, len) && len == 3 && buf[0] == 'a', "continuous_packet");
        check_eq(c.regs[0x12] & 0x40, 0, "continuous_flags_cleared");
        c.deliver();
        uint8_t status = radio.poll_interrupt();
        check_true((status & SX1272Full::SOURCE_RX_DONE) != 0, "poll_returns_rxdone");
        check_eq(c.regs[0x12], 0, "poll_clears_flags");
        check_true(radio.read_packet(buf, len) && len == 3, "read_packet_after_poll");
        check_true(!radio.read_packet(buf, len), "pending_consumed");
        c.rx_crc_error = true;
        c.deliver();
        status = radio.poll_interrupt();
        check_true((status & SX1272Full::SOURCE_PAYLOAD_CRC_ERROR) != 0, "poll_returns_crc_error");
        check_true(!radio.read_packet(buf, len), "crc_error_not_pending");
        c.deliver();
        check_true(!radio.read_packet(buf, len), "read_packet_crc_error");
        radio.stop_receive();
        check_eq(c.last(0x01), 0x81, "stop_receive");
    }

    // --- use_interrupt, on_interrupt ---
    {
        FakeInputPin pin;
        RadioMock c(&pin);
        SX1272Full radio(c, 868000000UL);
        c.rx_packet = {'x', 'y', 'z'};
        c.has_rx_packet = true;
        pin.level = true;
        check_true(radio.receive(buf, len, 500, true) && len == 3, "use_interrupt_receive");
        c.has_rx_packet = false;
        pin.level = false;
        check_true(!radio.receive(buf, len, 50, true), "use_interrupt_timeout");
        RadioMock noPin;
        SX1272Full radio2(noPin, 868000000UL);
        check_true(!radio2.receive(buf, len, 10, true), "use_interrupt_without_pin");

        radio.on_interrupt(on_irq);
        check_true(pin.handler != nullptr, "on_interrupt_registers_handler");
        check_eq(pin.trigger, InputPin::kRising, "on_interrupt_rising");
        c.regs[0x12] = 0x08;
        pin.handler();
        check_eq(g_status, 0x08, "on_interrupt_callback_status");
        radio.off_interrupt();
        check_true(pin.handler == nullptr, "off_interrupt_removes_handler");
    }

    // --- reset pin ---
    {
        RadioMock c;
        FakeOutputPin rp;
        SX1272Full radio(c, 868000000UL, true, &rp);
        check_true(rp.calls.size() == 2 && rp.calls[0] && !rp.calls[1], "reset_pin_pulse_active_high");
        c.log.clear();
        check_true(radio.reset(), "reset_ok");
        check_true(rp.calls.size() == 4, "reset_pin_second_pulse");
        check_eq(c.last(0x01), 0x81, "reset_reruns_init");
        RadioMock c2;
        SX1272Full radio2(c2, 868000000UL);
        check_true(!radio2.reset(), "reset_requires_pin");
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
