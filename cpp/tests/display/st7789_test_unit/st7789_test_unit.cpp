// Unit test for the ST7789 driver and the MIPI DCS TFT base against DisplayConnectionMock — no hardware.
#include <stdio.h>
#include <stdint.h>
#include <string>
#include <vector>
#include "DisplayConnectionMock.h"
#include "ST7789.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char* label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else      { printf("FAIL %s\n", label); failed++; }
}

typedef DisplayConnectionMock::Event Event;
typedef ST7789Minimal<DisplayConnectionMock> Mini;
typedef ST7789Full<DisplayConnectionMock> Full;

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

static std::string offsets(uint16_t width, uint16_t height) {
    DisplayConnectionMock conn;
    Full d(conn, width, height);
    std::string s;
    for (uint8_t r = 0; r < 4; r++) {
        d.set_rotation(r);
        std::string t = run(conn, [&] { d.draw_pixel(0, 0, 0); });
        s += std::to_string(d.width()) + "x" + std::to_string(d.height()) + ":" + t.substr(3, 4) + "," + t.substr(16, 4) + " ";
    }
    return s;
}

int main() {
    {
        DisplayConnectionMock conn;
        Mini d(conn);
        std::string s = trace(conn);
        check_true(d.valid() && d.width() == 240 && d.height() == 320, "default geometry");
        check_true(s.rfind("B0 R d120 01 d120 11 d120 3A(55) 36(00) 21 13 2A(000000EF) 2B(0000013F) W2C D[", 0) == 0,
                   "init head");
        check_true(s.size() > 8 && s.substr(s.size() - 7) == "E 29 B1", "init ends with display on and backlight");
        check_true(dataBytes(conn, 0) == 240u * 320u * 2u, "init clears the panel");
    }
    {
        DisplayConnectionMock conn;
        Mini d(conn, 240, 320, -1, -1, 1, false, true);
        std::string s = trace(conn);
        check_true(s.find("36(68)") != std::string::npos && s.find(" 20 ") != std::string::npos,
                   "rotation, BGR and no inversion");
    }

    check_true(offsets(135, 240) == "135x240:0034,0028 240x135:0028,0035 135x240:0035,0028 240x135:0028,0034 ",
               "offsets 135 x 240");
    check_true(offsets(240, 240) == "240x240:0000,0000 240x240:0000,0000 240x240:0000,0050 240x240:0050,0000 ",
               "offsets 240 x 240");
    check_true(offsets(240, 280).rfind("240x280:0000,0014", 0) == 0, "offsets 240 x 280");
    check_true(offsets(170, 320).rfind("170x320:0023,0000", 0) == 0, "offsets 170 x 320");
    check_true(offsets(172, 320).rfind("172x320:0022,0000", 0) == 0, "offsets 172 x 320");

    {
        DisplayConnectionMock c1, c2, c3, c4, c5;
        check_true(!Mini(c1, 241, 320).valid() && !Mini(c2, 240, 321).valid() && !Mini(c3, 240, 320, 1, 0).valid()
                   && !Mini(c4, 0, 10).valid() && !Mini(c5, 240, 320, -1, -1, 4).valid(), "invalid geometry rejected");
        check_true(c1.events().empty() && c5.events().empty(), "invalid driver sends nothing");
    }

    {
        DisplayConnectionMock conn;
        Full d(conn);
        check_true(run(conn, [&] { d.set_rotation(2); d.set_color_order(true); d.set_rotation(3); })
                   == "36(C0) 36(C8) 36(A8)", "MADCTL values");
        check_true(run(conn, [&] { d.set_rotation(4); }) == "", "rotation 4 ignored");
    }

    DisplayConnectionMock conn;
    Full d(conn, 135, 240);
    check_true(run(conn, [&] { d.fill_rect(1, 2, 3, 2, 0x1234); })
               == "2A(00350037) 2B(002A002B) W2C D123412341234123412341234 E", "fill_rect wire bytes");
    check_true(run(conn, [&] { d.fill_rect(-5, -5, 7, 7, 0); }).rfind("2A(00340035) 2B(00280029)", 0) == 0,
               "fill_rect clipped");
    check_true(run(conn, [&] { d.fill_rect(135, 0, 5, 5, 0); d.fill_rect(0, 0, 0, 5, 0); d.draw_pixel(-1, 0, 1);
                               d.draw_pixel(0, 240, 1); }) == "", "off screen sends nothing");
    check_true(Full::color565(255, 0, 0) == 0xF800 && Full::color565(0, 255, 0) == 0x07E0
               && Full::color565(0, 0, 255) == 0x001F && Full::color565(255, 255, 255) == 0xFFFF, "color565");

    uint8_t bitmap[24];
    for (uint8_t i = 0; i < 24; i++) bitmap[i] = i;
    check_true(run(conn, [&] { d.blit(10, 20, 4, 3, bitmap, sizeof(bitmap)); })
               == "2A(003E0041) 2B(003C003E) W2C D000102030405060708090A0B0C0D0E0F1011121314151617 E", "blit");
    check_true(run(conn, [&] { d.blit(133, -1, 4, 3, bitmap, sizeof(bitmap)); })
               == "2A(00B900BA) 2B(00280029) W2C D08090A0B D10111213 E", "blit clipped");
    check_true(run(conn, [&] { d.blit(-2, 0, 4, 3, bitmap, sizeof(bitmap)); }).find("D04050607 D0C0D0E0F D14151617")
               != std::string::npos, "blit clipped left");
    uint16_t words[4] = {0x0102, 0x0304, 0x0506, 0x0708};
    check_true(run(conn, [&] { d.blit(0, 0, 2, 2, words, 4); }).find("D0102030405060708") != std::string::npos,
               "blit 16-bit values");
    bool short_ok = true;
    check_true(run(conn, [&] { short_ok = d.blit(0, 0, 4, 3, bitmap, 22); }) == "" && !short_ok,
               "blit short data rejected");
    check_true(run(conn, [&] { d.blit(200, 0, 4, 3, bitmap, sizeof(bitmap)); }) == "", "blit off screen");

    check_true(run(conn, [&] { d.draw_hline(0, 0, 10, 0); }).rfind("2A(0034003D) 2B(00280028)", 0) == 0, "hline");
    check_true(run(conn, [&] { d.draw_vline(0, 0, 10, 0); }).rfind("2A(00340034) 2B(00280031)", 0) == 0, "vline");
    check_true(run(conn, [&] { d.draw_line(9, 5, 0, 5, 1); }).rfind("2A(0034003D) 2B(002D002D) W2C D", 0) == 0,
               "horizontal line is one window");
    {
        size_t from = conn.events().size();
        d.draw_line(3, 0, 3, 9, 1);
        check_true(conn.events().size() - from == 5, "vertical line is one window");
        from = conn.events().size();
        d.draw_line(0, 0, 3, 3, 1);
        check_true(conn.events().size() - from == 20 && dataBytes(conn, from) == 8, "diagonal pixels");
        from = conn.events().size();
        d.draw_line(0, 0, 5, 1, 1);
        check_true(conn.events().size() - from == 10 && dataBytes(conn, from) == 12, "shallow line runs");
        from = conn.events().size();
        d.draw_rect(0, 0, 4, 3, 1);
        check_true(dataBytes(conn, from) == 20, "rect outline");
        from = conn.events().size();
        d.draw_rect(0, 0, 4, 3, 1, true);
        check_true(dataBytes(conn, from) == 24, "rect filled");
    }

    {
        const uint8_t a[4] = {0, 1, 0, 2};
        const uint16_t b[2] = {3, 4};
        bool ok = false;
        check_true(run(conn, [&] { ok = d.begin_pixels(1, 1, 2, 2); d.write_pixels(a, 4); d.write_pixels(b, 2);
                                   d.end_pixels(); })
                   == "2A(00350036) 2B(0029002A) W2C D00010002 D00030004 E" && ok, "begin/write/end");
        check_true(run(conn, [&] { ok = d.begin_pixels(-1, 0, 2, 2) || d.begin_pixels(0, 0, 136, 1)
                                        || d.begin_pixels(0, 239, 1, 2) || d.begin_pixels(0, 0, 0, 1); }) == ""
                   && !ok, "begin_pixels outside rejected");
    }

    {
        DisplayConnectionMock c;
        Full p(c, 240, 280);
        check_true(run(c, [&] { p.set_scroll_area(10, 30); }) == "33(001E00F00032)", "scroll area");
        check_true(run(c, [&] { p.scroll(5); }) == "37(0023)", "scroll");
        check_true(run(c, [&] { p.scroll(245); p.scroll(-1); }) == "37(0023) 37(010D)", "scroll wraps");
        check_true(run(c, [&] { p.scroll_off(); }) == "13 37(0000)", "scroll off");
        check_true(run(c, [&] { p.set_partial_area(0, 99); }) == "30(00140077) 12", "partial");
        check_true(run(c, [&] { p.partial_off(); }) == "13", "partial off");
        check_true(run(c, [&] { p.set_scroll_area(200, 80); p.set_partial_area(0, 280); p.set_partial_area(5, 4); })
                   == "", "bad areas ignored");
        p.set_rotation(1);
        check_true(run(c, [&] { p.set_scroll_area(); p.scroll(1); p.set_partial_area(0, 1); }) == "",
                   "scroll and partial need rotation 0");
    }

    check_true(run(conn, [&] { d.set_inversion(false); d.set_inversion(true); }) == "20 21", "inversion");
    check_true(run(conn, [&] { d.set_idle(true); d.set_idle(false); }) == "39 38", "idle");
    check_true(run(conn, [&] { d.set_tearing(true); d.set_tearing(true, true); d.set_tearing(false); })
               == "35(00) 35(01) 34", "tearing");
    check_true(run(conn, [&] { d.set_gamma_curve(1); d.set_gamma_curve(4); d.set_gamma_curve(0);
                               d.set_gamma_curve(5); }) == "26(01) 26(08)", "gamma curve");
    check_true(run(conn, [&] { d.sleep(); }) == "B0 28 10 d5", "sleep");
    check_true(run(conn, [&] { d.wake(); }) == "11 d120 29 B1", "wake");
    check_true(run(conn, [&] { d.display_off(); d.display_on(); }) == "28 29", "display off/on");
    {
        const uint8_t raw[2] = {1, 2};
        check_true(run(conn, [&] { d.send_command(0xAB, raw, 2); }) == "AB(0102)", "raw command");
        uint8_t id[3] = {0, 0, 0};
        check_true(!d.read_id(id), "read_id needs half duplex");
        DisplayConnectionMock rc(DisplayWireMode::kHalfDuplexPin);
        Full rd(rc);
        const uint8_t queued[3] = {0x85, 0x85, 0x52};
        rc.queueRead(queued, 3);
        check_true(rd.read_id(id) && id[0] == 0x85 && id[1] == 0x85 && id[2] == 0x52, "read_id");
    }

    check_true(run(conn, [&] { d.set_brightness(200); }) == "51(C8) 53(24)", "brightness");
    check_true(run(conn, [&] { d.set_content_adaptive(2); d.set_content_adaptive(3, 3); d.set_content_adaptive(0, 0); })
               == "55(02) 55(B3) 55(80)", "content adaptive");
    check_true(run(conn, [&] { d.set_frame_rate(15); d.set_frame_rate(31, true); }) == "C6(0F) C6(FF)", "frame rate");
    check_true(run(conn, [&] { d.set_porch(12, 13); }) == "B2(0C0D003333)", "porch");
    check_true(run(conn, [&] { d.set_gate_voltage(3, 5); }) == "B7(35)", "gate voltage");
    check_true(run(conn, [&] { d.set_vcom(32); }) == "BB(20)", "vcom");
    check_true(run(conn, [&] { d.set_vrh(11); }) == "C2(01FF) C3(0B)", "vrh");
    check_true(run(conn, [&] { d.set_vdv(32); }) == "C2(01FF) C4(20)", "vdv");
    check_true(run(conn, [&] { d.set_power_control(2, 2, 1); }) == "D0(A4A1)", "power control");
    {
        uint8_t table[14];
        for (uint8_t i = 0; i < 14; i++) table[i] = i;
        check_true(run(conn, [&] { d.set_gamma_table(table, table); })
                   == "E0(000102030405060708090A0B0C0D) E1(000102030405060708090A0B0C0D)", "gamma table");
    }
    check_true(run(conn, [&] {
        d.set_content_adaptive(4); d.set_content_adaptive(1, 2); d.set_frame_rate(32); d.set_porch(0, 1);
        d.set_porch(1, 128); d.set_gate_voltage(8, 0); d.set_vcom(64); d.set_vrh(40); d.set_vdv(64);
        d.set_power_control(3, 0, 0); d.set_gamma_table(nullptr, nullptr);
    }) == "", "out-of-range calls send nothing");

    printf("%d passed, %d failed\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
