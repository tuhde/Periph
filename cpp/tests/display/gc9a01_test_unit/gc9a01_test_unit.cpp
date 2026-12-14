// Unit test for the GC9A01 driver and the MIPI DCS TFT base against DisplayConnectionMock — no hardware.
#include <stdio.h>
#include <stdint.h>
#include <string>
#include <vector>
#include "DisplayConnectionMock.h"
#include "GC9A01.h"
#include "ST7789.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char* label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else      { printf("FAIL %s\n", label); failed++; }
}

typedef DisplayConnectionMock::Event Event;
typedef GC9A01Minimal<DisplayConnectionMock> Mini;
typedef GC9A01Full<DisplayConnectionMock> Full;

static std::string hexbyte(uint8_t b) {
    static const char* hex = "0123456789ABCDEF";
    std::string s;
    s += hex[b >> 4];
    s += hex[b & 15];
    return s;
}

static std::string hexbytes(const std::vector<uint8_t>& v) {
    std::string s;
    for (size_t i = 0; i < v.size(); i++) s += hexbyte(v[i]);
    return s;
}

// Commands are "CC" or "CC(params)", "W2C" begin_write, "D<hex>" data (length only above 40 bytes),
// "E" end_write, "R" reset, "d<ms>" delay, "B0"/"B1" backlight.
static std::string trace(const DisplayConnectionMock& m, size_t from = 0) {
    std::string s;
    const std::vector<Event>& ev = m.events();
    for (size_t i = from; i < ev.size(); i++) {
        if (!s.empty()) s += ' ';
        const Event& e = ev[i];
        switch (e.kind) {
            case Event::kReset:      s += "R"; break;
            case Event::kCommand:
                s += hexbyte(e.cmd);
                if (!e.bytes.empty()) s += "(" + hexbytes(e.bytes) + ")";
                break;
            case Event::kBeginWrite: s += "W" + hexbyte(e.cmd); break;
            case Event::kData:
                s += "D" + (e.bytes.size() > 40 ? "[" + std::to_string(e.bytes.size()) + "]" : hexbytes(e.bytes));
                break;
            case Event::kEndWrite:   s += "E"; break;
            case Event::kDelay:      s += "d" + std::to_string(e.timeoutMs); break;
            case Event::kBacklight:  s += e.level ? "B1" : "B0"; break;
            default:                 s += "?"; break;
        }
    }
    return s;
}

static size_t dataBytes(const DisplayConnectionMock& m, size_t from) {
    size_t n = 0;
    for (size_t i = from; i < m.events().size(); i++)
        if (m.events()[i].kind == Event::kData) n += m.events()[i].bytes.size();
    return n;
}

template <typename F>
static std::string run(DisplayConnectionMock& m, F fn) {
    size_t from = m.events().size();
    fn();
    return trace(m, from);
}

template <typename CHIP>
static std::string madctl(CHIP& d, DisplayConnectionMock& conn) {
    return run(conn, [&] { for (uint8_t r = 0; r < 4; r++) d.set_rotation(r); });
}

int main() {
    {
        DisplayConnectionMock conn;
        Mini d(conn);
        std::string s = trace(conn);
        check_true(d.valid() && d.width() == 240 && d.height() == 240, "default geometry");
        check_true(s.rfind("B0 R d120 01 d150 11 d120 3A(55) 36(48) 21 EF EB(14) FE EF EB(14) 84(40) 85(FF) 86(FF) 87(FF) 88(0A) 89(21) 8A(00) 8B(80) 8C(01) 8D(01) 8E(FF) 8F(FF) B6(0000) 90(08080808) BD(06) BC(00) FF(600104) C3(13) C4(13) C9(22) BE(11) E1(100E) DF(210C02) F0(45090808262A) F1(43707236376F) F2(45090808262A) F3(43707236376F) ED(1B0B) AE(77) CD(63) E8(34) 62(180D71ED7070180F71EF7070) 63(181171F17070181371F37070) 64(2829F101F10007) 66(3C00CD67454510000000) 67(003C0000000154103298) 74(10858000004E00) 98(3E07) 13 2A(000000EF) 2B(000000EF) W2C D[", 0) == 0, "init sequence");
        check_true(s.size() > 8 && s.substr(s.size() - 7) == "E 29 B1", "init ends with display on and backlight");
        check_true(dataBytes(conn, 0) == 240u * 240u * 2u, "init clears the panel");
    }
    {
        DisplayConnectionMock c1, c2, c3, c4;
        Full a(c1);
        Full b(c2, 0, false, false, false);
        Full c(c3, 0, true, false, false);
        ST7789Full<DisplayConnectionMock> e(c4);
        check_true(madctl(a, c1) == "36(48) 36(28) 36(88) 36(E8)", "MADCTL default (mirrored, BGR)");
        check_true(madctl(b, c2) == "36(00) 36(60) 36(C0) 36(A0)", "MADCTL not mirrored");
        check_true(madctl(c, c3) == "36(40) 36(20) 36(80) 36(E0)", "MADCTL mirrored, RGB");
        check_true(madctl(e, c4) == "36(00) 36(60) 36(C0) 36(A0)", "ST7789 MADCTL unchanged");
    }
    {
        DisplayConnectionMock c1, c2;
        Mini d(c1, 1, false, false, false);
        std::string s = trace(c1);
        check_true(s.find("36(60)") != std::string::npos && s.find(" 20 ") != std::string::npos,
                   "rotation and inversion");
        check_true(!Mini(c2, 4).valid() && c2.events().empty(), "rotation 4 rejected");
    }

    DisplayConnectionMock conn;
    Full d(conn);
    check_true(run(conn, [&] { d.fill_rect(1, 2, 3, 2, 0x1234); })
               == "2A(00010003) 2B(00020003) W2C D123412341234123412341234 E", "fill_rect wire bytes");
    check_true(run(conn, [&] { d.set_rotation(1); d.fill_rect(239, 239, 5, 5, 0); d.set_rotation(0); })
               .find("2A(00EF00EF) 2B(00EF00EF)") != std::string::npos, "landscape window");
    check_true(run(conn, [&] { d.sleep(); }) == "B0 28 10 d120", "sleep waits 120 ms");
    check_true(run(conn, [&] { d.wake(); }) == "11 d120 29 B1", "wake");
    check_true(run(conn, [&] { d.set_scroll_area(10, 30); }) == "33(000A00C8001E)", "scroll area");
    {
        DisplayConnectionMock rc(DisplayWireMode::kHalfDuplexPin);
        Full rd(rc);
        const uint8_t queued[3] = {0x00, 0x9A, 0x01};
        rc.queueRead(queued, 3);
        uint8_t id[3] = {0, 0, 0};
        check_true(rd.read_id(id) && id[0] == 0x00 && id[1] == 0x9A && id[2] == 0x01, "read_id");
    }

    check_true(run(conn, [&] { d.set_brightness(200); }) == "51(C8) 53(24)", "brightness");
    check_true(run(conn, [&] {
        d.set_dot_inversion(0); d.set_dot_inversion(1); d.set_dot_inversion(2);
        d.set_dot_inversion(4); d.set_dot_inversion(8);
    }) == "E8(04) E8(14) E8(24) E8(34) E8(44)", "dot inversion");
    check_true(run(conn, [&] { d.set_power_control(19, 18, 34); }) == "C3(13) C4(12) C9(22)", "power control");
    {
        uint8_t pos[12], neg[12];
        for (uint8_t i = 0; i < 12; i++) { pos[i] = i; neg[i] = static_cast<uint8_t>(20 + i); }
        check_true(run(conn, [&] { d.set_gamma_table(pos, neg); })
                   == "F2(000102030405) F3(060708090A0B) F0(141516171819) F1(1A1B1C1D1E1F)", "gamma table");
    }
    check_true(run(conn, [&] {
        d.set_gamma_curve(1); d.set_dot_inversion(3); d.set_power_control(128, 0, 0);
        d.set_power_control(0, 128, 0); d.set_power_control(0, 0, 64); d.set_gamma_table(nullptr, nullptr);
    }) == "", "unsupported and out-of-range calls send nothing");

    printf("%d passed, %d failed\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
