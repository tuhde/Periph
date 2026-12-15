#include <cstdio>
#include <cstdint>
#include <cstring>
#include <cmath>
#include <vector>
#include "Connection.h"
#include "InputPin.h"
#include "OutputPin.h"
#include "Si4703.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

// Register-pointer-less Si4703 simulator: writes start at 0x02, reads at 0x0A.
class SimChip : public Connection {
public:
    uint16_t r[16] = {0};
    std::vector<std::vector<uint8_t>> log;
    uint16_t seekTarget = 0x0A0;

    explicit SimChip(uint8_t dev = 9, uint16_t deviceid = 0x1242, InputPin* pin = nullptr) : Connection(pin) {
        r[0] = deviceid;
        r[1] = static_cast<uint16_t>(dev << 6);
        r[7] = 0x0100;
    }

protected:
    void _write(const uint8_t* data, size_t len) override {
        log.emplace_back(data, data + len);
        for (size_t i = 0; i < len / 2; i++) {
            uint8_t idx = 2 + i;
            uint16_t old = r[idx];
            r[idx] = (data[2 * i] << 8) | data[2 * i + 1];
            if (idx == 3) {
                if ((r[3] & 0x8000) && !(old & 0x8000)) { r[11] = r[3] & 0x3FF; r[10] |= 0x4000; }
                else if (!(r[3] & 0x8000)) r[10] &= ~0x4000;
            }
            if (idx == 2) {
                if ((r[2] & 0x0100) && !(old & 0x0100)) {
                    r[11] = seekTarget & 0x3FF; r[10] |= 0x4000;
                    if (seekTarget == 0xFFFF) r[10] |= 0x2000;
                } else if (!(r[2] & 0x0100)) r[10] &= ~(0x4000 | 0x2000);
            }
        }
        _setOk(true);
    }
    void _read(uint8_t* buf, size_t len) override {
        uint8_t idx = 0x0A;
        for (size_t i = 0; i < len / 2; i++) {
            buf[2 * i] = r[idx] >> 8;
            buf[2 * i + 1] = r[idx] & 0xFF;
            idx = (idx + 1) & 0x0F;
        }
        _setOk(true);
    }
    void _write_read(const uint8_t*, size_t, uint8_t* buf, size_t buf_len) override {
        memset(buf, 0, buf_len);
    }
};

class FakePin : public InputPin {
public:
    Handler handler = nullptr;
    uint8_t trigger = 0;
    bool onEdge(Handler h, uint8_t t = kFalling) override { handler = h; trigger = t; return true; }
    void offEdge(Handler) override { handler = nullptr; }
    bool isHigh() override { return true; }
};

class FakeOut : public OutputPin {
public:
    int* log; int id;
    FakeOut(int* l, int i) : log(l), id(i) {}
    void set(bool high) override { static int n = 0; log[n++] = id * 2 + (high ? 1 : 0); }
};

static int cb_status = -1;
static void on_int(uint8_t s) { cb_status = s; }

int main() {
    {
        SimChip sim;
        Si4703Full fm(sim, 100.0f, 8);
        check_true(fm.found(), "init: found");
        check_true((sim.r[2] & 0x4001) == 0x4001, "init: enabled and unmuted");
        check_true(sim.r[2] & 0x0400, "init: SKMODE set");
        check_true(sim.r[4] & 0x0800, "init: de-emphasis 50us");
        check_true(sim.r[5] == ((0x19 << 8) | 0x10 | 8), "init: seek threshold, spacing, volume");
        check_true(sim.r[6] == 0x48, "init: SKSNR 4 SKCNT 8");
        check_true((sim.r[3] & 0x3FF) == 125, "init: channel 125");
        check_true(!(sim.r[3] & 0x8000), "init: TUNE cleared");
        check_true(sim.r[7] == 0x0100, "init: 0x07 untouched without crystal");
        uint8_t d, rev, fw;
        fm.part_info(d, rev, fw);
        check_true(d == 9 && fm.has_rds(), "part_info Si4703");

        fm.set_frequency(97.5f);
        check_true((sim.r[3] & 0x3FF) == 100, "set_frequency chan 100");
        check_true(fabsf(fm.frequency() - 97.5f) < 1e-3f, "frequency reads back");
        check_true(!fm.set_frequency(80.0f), "out-of-band does nothing");
        check_true((sim.r[3] & 0x3FF) == 100, "out-of-band leaves channel");
        fm.set_volume(15);
        check_true((sim.r[5] & 0xF) == 15, "set_volume");
        fm.set_volume(16);
        check_true((sim.r[5] & 0xF) == 15, "volume range check");
        fm.mute(true);
        check_true(!(sim.r[2] & 0x4000), "mute clears DMUTE");
        fm.mute(false);
        check_true(sim.r[2] & 0x4000, "unmute sets DMUTE");

        float f = 0;
        sim.seekTarget = 0x0A0;
        check_true(fm.seek(true, f) && fabsf(f - 103.5f) < 1e-3f, "seek up frequency");
        check_true(!(sim.r[2] & 0x0100) && (sim.r[2] & 0x0200), "seek: SEEK cleared, SEEKUP set");
        sim.seekTarget = 0xFFFF;
        check_true(!fm.seek(false, f), "seek: SF/BL gives false");
        check_true(!(sim.r[2] & 0x0200), "seek down bit");

        fm.configure(Si4703Full::BAND_JAPAN, Si4703Full::SPACE_50K, 75, true);
        check_true(((sim.r[5] >> 6) & 3) == 2 && ((sim.r[5] >> 4) & 3) == 2, "configure band/space");
        check_true(!(sim.r[4] & 0x0800), "configure 75us");
        check_true(!(sim.r[2] & 0x0400), "configure wrap clears SKMODE");
        check_true(fabsf(fm.frequency() - 90.0f) < 1e-3f, "configure retunes into band");
        uint16_t before = sim.r[5];
        fm.configure(3);
        check_true(sim.r[5] == before, "configure invalid does nothing");

        fm.configure_seek(30, 5, 10);
        check_true((sim.r[5] >> 8) == 30 && (sim.r[6] & 0xFF) == 0x5A, "configure_seek");
        fm.set_mono(true);
        check_true(sim.r[2] & 0x2000, "set_mono");
        fm.set_softmute(false, 2, 3);
        check_true((sim.r[2] & 0x8000) && (sim.r[6] >> 12) == 0xB, "set_softmute");
        fm.set_extended_volume_range(true);
        check_true(sim.r[6] & 0x100, "set_extended_volume_range");
        fm.set_stereo_blend(2);
        check_true(((sim.r[4] >> 6) & 3) == 2, "set_stereo_blend");
        fm.set_agc(false);
        check_true(sim.r[4] & 0x0400, "set_agc off sets AGCD");
        fm.set_gpio(1, Si4703Full::GPIO_HIGH);
        fm.set_gpio(2, Si4703Full::GPIO_FUNCTION);
        fm.set_gpio(3, Si4703Full::GPIO_LOW);
        check_true((sim.r[4] & 0x3F) == 0x27, "set_gpio fields");
        fm.set_gpio(1, Si4703Full::GPIO_FUNCTION);
        check_true((sim.r[4] & 3) == 3, "gpio1 function rejected");

        sim.r[10] = 0x1000 | 0x0100 | 50;
        check_true(fm.signal_strength() == 50 && fm.is_stereo(), "signal_strength and is_stereo");
        check_true(!fm.is_station(), "is_station false when AFCRL");
        sim.r[10] = 0x0100 | 50;
        check_true(fm.is_station(), "is_station true");
        sim.r[10] = 0x0100 | 10;
        check_true(!fm.is_station(), "is_station false below threshold");

        fm.enable_rds(true);
        check_true((sim.r[4] & 0x1000) && (sim.r[2] & 0x0800), "enable_rds");
        sim.r[10] = 0x8000 | 0x0800;
        check_true(fm.rds_ready() && fm.rds_synchronized(), "rds_ready and rds_synchronized");
        sim.r[12] = 0x1111; sim.r[13] = 0x2222; sim.r[14] = 0x3333; sim.r[15] = 0x4444;
        uint16_t a, b, c, dd;
        check_true(fm.read_rds_group(a, b, c, dd) && a == 0x1111 && b == 0x2222 && c == 0x3333 && dd == 0x4444,
                   "read_rds_group");
        sim.r[11] = 3 << 14;
        check_true(!fm.read_rds_group(a, b, c, dd), "read_rds_group rejects uncorrectable");
        sim.r[11] = 1 << 14;
        check_true(fm.read_rds_group(a, b, c, dd, 1), "read_rds_group accepts level 1");
        check_true(!fm.read_rds_group(a, b, c, dd, 0), "read_rds_group rejects level 1 at max 0");
        sim.r[10] = 0;
        check_true(!fm.read_rds_group(a, b, c, dd), "read_rds_group false when not ready");
    }
    {
        SimChip sim(1);
        Si4703Full fm(sim);
        uint8_t d, rev, fw;
        fm.part_info(d, rev, fw);
        check_true(d == 1 && !fm.has_rds(), "part_info Si4702");
        fm.enable_rds(true);
        check_true(!(sim.r[4] & 0x1000), "Si4702 enable_rds does nothing");
    }
    {
        SimChip sim(9, 0x1234);
        Si4703Minimal fm(sim);
        check_true(!fm.found(), "wrong DEVICEID: not found");
    }
    {
        SimChip sim;
        Si4703Full fm(sim, 100.0f, 8, true);
        check_true(sim.r[7] == 0x8100, "crystal: XOSCEN written");
        check_true(sim.log[0].size() == 12, "crystal: 6-word write first");
        fm.set_gpio(3, Si4703Full::GPIO_LOW);
        check_true(((sim.r[4] >> 4) & 3) == 0, "crystal: gpio3 rejected");
    }
    {
        SimChip sim;
        Si4703Full fm(sim);
        fm.mute(true);
        fm.enable_rds(true);
        fm.standby(true, true);
        check_true(!(sim.r[4] & 0x1000), "standby: RDS cleared");
        check_true(sim.r[7] & 0x4000, "standby: AHIZEN set");
        check_true(!fm.set_frequency(100.0f), "standby: set_frequency refused");
        sim.r[2] = 0;
        fm.standby(false);
        check_true(!(sim.r[7] & 0x4000), "wake: AHIZEN cleared");
        check_true((sim.r[2] & 0x4001) == 0x0001, "wake: enabled and still muted");
        check_true(sim.r[4] & 0x1000, "wake: RDS restored");
        check_true((sim.r[3] & 0x3FF) == 125, "wake: retuned");
    }
    {
        FakePin pin;
        SimChip sim(9, 0x1242, &pin);
        Si4703Full fm(sim);
        fm.enable_interrupt(Si4703Full::SOURCE_SEEK_TUNE_COMPLETE | Si4703Full::SOURCE_RDS_READY);
        check_true((sim.r[4] & 0xC000) == 0xC000 && ((sim.r[4] >> 2) & 3) == 1, "enable_interrupt bits");
        fm.disable_interrupt(Si4703Full::SOURCE_RDS_READY);
        check_true((sim.r[4] & 0x4000) && ((sim.r[4] >> 2) & 3) == 1, "disable one keeps GPIO2");
        fm.disable_interrupt(Si4703Full::SOURCE_SEEK_TUNE_COMPLETE);
        check_true(((sim.r[4] >> 2) & 3) == 0, "disable all frees GPIO2");
        sim.r[10] = 0x8000 | 0x4000;
        check_true(fm.poll_interrupt() == 3, "poll_interrupt");
        fm.on_interrupt(on_int);
        check_true(pin.trigger == InputPin::kFalling && pin.handler, "on_interrupt: falling edge");
        pin.handler();
        check_true(cb_status == 3, "on_interrupt: callback");
        fm.off_interrupt();
        check_true(pin.handler == nullptr, "off_interrupt");
    }
    {
        int log[8] = {0};
        FakeOut rst(log, 1), sdio(log, 2);
        Si4703Minimal::reset_2wire(rst, &sdio);
        check_true(log[0] == 4 && log[1] == 2 && log[2] == 3, "reset_2wire sequence");
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
