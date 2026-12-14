// Unit test for the ILI9488 driver and the MIPI DCS TFT base against DisplayConnectionMock — no hardware.
#include <stdio.h>
#include <stdint.h>
#include <string>
#include <vector>
#include "DisplayConnectionMock.h"
#include "ILI9488.h"
#include "ST7789.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char* label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else      { printf("FAIL %s\n", label); failed++; }
}

typedef DisplayConnectionMock::Event Event;
typedef ILI9488Minimal<DisplayConnectionMock> Mini;
typedef ILI9488Full<DisplayConnectionMock> Full;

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
        check_true(d.valid() && d.width() == 320 && d.height() == 480, "default geometry");
        check_true(s.rfind("B0 R d120 01 d120 11 d120 3A(66) 36(48) 20 "
                           "E0(00030908160A3F784C090A08161A0F) E1(001619030F05324546040E0D35370F) "
                           "C0(1715) C1(41) C5(001280) B0(00) B1(A0) B4(02) B6(02023B) B7(C6) F7(A9512C82) "
                           "13 2A(0000013F) 2B(000001DF) W2C D[", 0) == 0, "init sequence");
        check_true(s.size() > 8 && s.substr(s.size() - 7) == "E 29 B1", "init ends with display on and backlight");
        check_true(dataBytes(conn, 0) == 320u * 480u * 3u, "init clears the panel in 18-bit");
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
    // Full-scale RGB565 channels become FC on the wire (6 bits, top bit replicated).
    check_true(run(conn, [&] { d.fill_rect(1, 2, 2, 1, 0xF800); })
               == "2A(00010002) 2B(00020002) W2C DFC0000FC0000 E", "fill_rect wire bytes");
    {
        // A 3 x 2 bitmap clipped on the left: columns 1 and 2 of each row, cut in source units.
        const uint16_t words[6] = {0xF800, 0x07E0, 0x001F, 0x001F, 0xF800, 0x07E0};
        uint8_t bytes[12];
        for (int i = 0; i < 6; i++) { bytes[2 * i] = words[i] >> 8; bytes[2 * i + 1] = words[i] & 0xFF; }
        const std::string expect = "2A(00000001) 2B(00000001) W2C D00FC000000FC DFC000000FC00 E";
        check_true(run(conn, [&] { d.blit(-1, 0, 3, 2, bytes, sizeof(bytes)); }) == expect, "blit clipped, bytes");
        check_true(run(conn, [&] { d.blit(-1, 0, 3, 2, words, 6); }) == expect, "blit clipped, 16-bit");
        d.begin_pixels(0, 0, 3, 1);
        check_true(run(conn, [&] { d.write_pixels(bytes, 6); }) == "DFC000000FC000000FC", "write_pixels, bytes");
        check_true(run(conn, [&] { d.write_pixels(words, 3); }) == "DFC000000FC000000FC", "write_pixels, 16-bit");
        d.end_pixels();
    }
    check_true(run(conn, [&] { d.set_rotation(1); d.fill_rect(479, 319, 5, 5, 0); d.set_rotation(0); })
               .find("2A(01DF01DF) 2B(013F013F)") != std::string::npos, "landscape window");
    check_true(run(conn, [&] { d.sleep(); }) == "B0 28 10 d120", "sleep waits 120 ms");
    check_true(run(conn, [&] { d.wake(); }) == "11 d120 29 B1", "wake");
    check_true(run(conn, [&] { d.set_scroll_area(10, 30); }) == "33(000A01B8001E)", "scroll area");
    {
        DisplayConnectionMock rc(DisplayWireMode::kHalfDuplexPin);
        Full rd(rc);
        const uint8_t queued[3] = {0x01, 0x02, 0x03};
        rc.queueRead(queued, 3);
        uint8_t id[3] = {0, 0, 0};
        check_true(rd.read_id(id) && id[0] == 0x01 && id[1] == 0x02 && id[2] == 0x03, "read_id");
    }

    check_true(run(conn, [&] { d.set_brightness(200); }) == "51(C8) 53(24)", "brightness");
    check_true(run(conn, [&] { d.set_content_adaptive(2); }) == "55(02)", "content adaptive");
    check_true(run(conn, [&] { d.set_frame_rate(); }) == "B1(A011)", "frame rate default");
    check_true(run(conn, [&] { d.set_frame_rate(15, 3, 31); }) == "B1(F31F)", "frame rate");
    check_true(run(conn, [&] { d.set_dot_inversion(0); }) == "B4(00)", "column inversion");
    check_true(run(conn, [&] { d.set_dot_inversion(2); }) == "B4(02)", "dot inversion");
    check_true(run(conn, [&] { d.set_power_control(31, 1, 7); }) == "C0(1F01) C1(47)", "power control");
    check_true(run(conn, [&] { d.set_vcom(128); }) == "C5(008080)", "vcom");
    {
        uint8_t table[15];
        for (uint8_t i = 0; i < 15; i++) table[i] = i;
        check_true(run(conn, [&] { d.set_gamma_table(table, table); })
                   == "E0(000102030405060708090A0B0C0D0E) E1(000102030405060708090A0B0C0D0E)", "gamma table");
    }
    check_true(run(conn, [&] {
        d.set_gamma_curve(1); d.set_content_adaptive(4); d.set_frame_rate(16); d.set_frame_rate(10, 4);
        d.set_frame_rate(10, 0, 15); d.set_frame_rate(10, 0, 32); d.set_dot_inversion(3);
        d.set_power_control(0, 1, 0); d.set_power_control(1, 32, 0); d.set_power_control(1, 1, 2);
        d.set_power_control(1, 1, 8); d.set_vcom(129); d.set_gamma_table(nullptr, nullptr);
    }) == "", "out-of-range calls send nothing");

    printf("%d passed, %d failed\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
