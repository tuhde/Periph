// Unit test for the ILI9341 driver and the MIPI DCS TFT base against DisplayConnectionMock — no hardware.
#include <stdio.h>
#include <stdint.h>
#include <string>
#include <vector>
#include "DisplayConnectionMock.h"
#include "ILI9341.h"
#include "ST7789.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char* label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else      { printf("FAIL %s\n", label); failed++; }
}

typedef DisplayConnectionMock::Event Event;
typedef ILI9341Minimal<DisplayConnectionMock> Mini;
typedef ILI9341Full<DisplayConnectionMock> Full;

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
        check_true(d.valid() && d.width() == 240 && d.height() == 320, "default geometry");
        check_true(s.rfind("B0 R d120 01 d120 11 d120 3A(55) 36(48) 20 "
                           "CF(00C130) ED(64031281) E8(850078) CB(392C003402) F7(20) EA(0000) C0(23) C1(10) "
                           "C5(3E28) C7(86) B1(0018) B6(088227) F2(00) 26(01) "
                           "E0(0F312B0C0E084EF1370710030E0900) E1(000E1403110731C148080F0C31360F) "
                           "13 2A(000000EF) 2B(0000013F) W2C D[", 0) == 0, "init sequence");
        check_true(s.size() > 8 && s.substr(s.size() - 7) == "E 29 B1", "init ends with display on and backlight");
        check_true(dataBytes(conn, 0) == 240u * 320u * 2u, "init clears the panel");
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
        Mini d(c1, 1, false, true, false);
        std::string s = trace(c1);
        check_true(s.find("36(60)") != std::string::npos && s.find(" 21 ") != std::string::npos,
                   "rotation and inversion");
        check_true(!Mini(c2, 4).valid() && c2.events().empty(), "rotation 4 rejected");
    }

    DisplayConnectionMock conn;
    Full d(conn);
    check_true(run(conn, [&] { d.fill_rect(1, 2, 3, 2, 0x1234); })
               == "2A(00010003) 2B(00020003) W2C D123412341234123412341234 E", "fill_rect wire bytes");
    check_true(run(conn, [&] { d.set_rotation(1); d.fill_rect(319, 239, 5, 5, 0); d.set_rotation(0); })
               .find("2A(013F013F) 2B(00EF00EF)") != std::string::npos, "landscape window");
    check_true(run(conn, [&] { d.sleep(); }) == "B0 28 10 d120", "sleep waits 120 ms");
    check_true(run(conn, [&] { d.wake(); }) == "11 d120 29 B1", "wake");
    check_true(run(conn, [&] { d.set_scroll_area(10, 30); }) == "33(000A0118001E)", "scroll area");
    {
        DisplayConnectionMock rc(DisplayWireMode::kHalfDuplexPin);
        Full rd(rc);
        const uint8_t queued[3] = {0x00, 0x93, 0x41};
        rc.queueRead(queued, 3);
        uint8_t id[3] = {0, 0, 0};
        check_true(rd.read_id(id) && id[0] == 0x00 && id[1] == 0x93 && id[2] == 0x41, "read_id");
    }

    check_true(run(conn, [&] { d.set_brightness(200); }) == "51(C8) 53(24)", "brightness");
    check_true(run(conn, [&] { d.set_content_adaptive(2); }) == "55(02)", "content adaptive");
    check_true(run(conn, [&] { d.set_frame_rate(24); d.set_frame_rate(31, 3); }) == "B1(0018) B1(031F)",
               "frame rate");
    check_true(run(conn, [&] { d.set_inversion_control(true, false, false); d.set_inversion_control(false, true, true); })
               == "B4(04) B4(03)", "inversion control");
    check_true(run(conn, [&] { d.set_power_control(35, 2); }) == "C0(23) C1(12)", "power control");
    check_true(run(conn, [&] { d.set_vcom(62, 40); }) == "C5(3E28)", "vcom");
    check_true(run(conn, [&] { d.set_vcom_offset(-58); d.set_vcom_offset(63); }) == "C7(86) C7(FF)", "vcom offset");
    {
        uint8_t table[15];
        for (uint8_t i = 0; i < 15; i++) table[i] = i;
        check_true(run(conn, [&] { d.set_gamma_table(table, table); })
                   == "E0(000102030405060708090A0B0C0D0E) E1(000102030405060708090A0B0C0D0E)", "gamma table");
    }
    check_true(run(conn, [&] {
        d.set_content_adaptive(4); d.set_frame_rate(15); d.set_frame_rate(32); d.set_frame_rate(24, 4);
        d.set_power_control(2, 0); d.set_power_control(35, 4); d.set_vcom(128, 0); d.set_vcom(0, 101);
        d.set_vcom_offset(64); d.set_vcom_offset(-64); d.set_gamma_table(nullptr, nullptr);
    }) == "", "out-of-range calls send nothing");

    printf("%d passed, %d failed\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
