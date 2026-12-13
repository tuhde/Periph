// Unit test for the ST7735 driver and the MIPI DCS TFT base against DisplayConnectionMock — no hardware.
#include <stdio.h>
#include <stdint.h>
#include <string>
#include <vector>
#include "DisplayConnectionMock.h"
#include "ST7735.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char* label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else      { printf("FAIL %s\n", label); failed++; }
}

typedef DisplayConnectionMock::Event Event;
typedef ST7735Minimal<DisplayConnectionMock> Mini;
typedef ST7735Full<DisplayConnectionMock> Full;
typedef ST7735Panel Panel;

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

static std::string offsets(Panel panel, uint16_t width = 0, uint16_t height = 0, int16_t x = -1, int16_t y = -1) {
    DisplayConnectionMock conn;
    Full d(conn, panel, 0, width, height, x, y);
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
        check_true(d.valid() && d.width() == 128 && d.height() == 160, "default geometry");
        check_true(s.rfind("B0 R d120 01 d120 11 d120 3A(55) 36(08) 20 B1(012C2D) B2(012C2D) B3(012C2D012C2D) B4(07) "
                           "C0(A20284) C1(C5) C2(0A00) C3(8A2A) C4(8AEE) C5(0E) E0(", 0) == 0, "init head");
        check_true(s.find("13 2A(00020081) 2B(000100A0) W2C D[") != std::string::npos, "init window");
        check_true(s.size() > 8 && s.substr(s.size() - 7) == "E 29 B1", "init ends with display on and backlight");
        check_true(dataBytes(conn, 0) == 128u * 160u * 2u, "init clears the panel");
    }
    {
        DisplayConnectionMock conn;
        Mini d(conn, Panel::kGreen128x160, 1, 0, 0, -1, -1, 1, 0);
        std::string s = trace(conn);
        check_true(s.find("36(60)") != std::string::npos && s.find(" 21 ") != std::string::npos,
                   "rotation, RGB and inversion");
    }

    check_true(offsets(Panel::kGreen128x160) == "128x160:0002,0001 160x128:0001,0002 128x160:0002,0001 160x128:0001,0002 ",
               "offsets green 128x160");
    check_true(offsets(Panel::kRed128x160).rfind("128x160:0000,0000", 0) == 0, "offsets red 128x160");
    check_true(offsets(Panel::kBlack128x160).rfind("128x160:0000,0000", 0) == 0, "offsets black 128x160");
    check_true(offsets(Panel::kGreen128x128) == "128x128:0002,0001 128x128:0001,0002 128x128:0002,0003 128x128:0003,0002 ",
               "offsets green 128x128");
    check_true(offsets(Panel::kMini80x160).rfind("80x160:0018,0000", 0) == 0, "offsets mini 80x160");
    check_true(offsets(Panel::kMini80x160Ips) == "80x160:001A,0001 160x80:0001,001A 80x160:001A,0001 160x80:0001,001A ",
               "offsets mini 80x160 ips");
    check_true(offsets(Panel::kGreen128x160, 100, 100).rfind("100x100:0010,001F", 0) == 0, "custom size is centred");
    check_true(offsets(Panel::kGreen128x160, 0, 0, 0, 0).find("128x160:0004,0002") != std::string::npos,
               "explicit offsets");
    {
        const Panel panels[4] = {Panel::kRed128x160, Panel::kBlack128x160, Panel::kMini80x160Ips, Panel::kMini80x160};
        const char* expected[4] = {"36(08) 20", "36(00) 20", "36(08) 21", "36(00) 20"};
        bool all = true;
        for (uint8_t i = 0; i < 4; i++) {
            DisplayConnectionMock conn;
            Mini d(conn, panels[i]);
            all = all && trace(conn).find(expected[i]) != std::string::npos;
        }
        check_true(all, "preset colour order and inversion");
    }

    {
        DisplayConnectionMock c1, c2, c3, c4, c5;
        const Panel p = Panel::kGreen128x160;
        check_true(!Mini(c1, p, 0, 133).valid() && !Mini(c2, p, 0, 0, 163).valid() && !Mini(c3, p, 0, 0, 0, 5).valid()
                   && !Mini(c4, p, 0, 0, 0, -1, 3).valid() && !Mini(c5, p, 4).valid(), "invalid geometry rejected");
        check_true(c1.events().empty() && c5.events().empty(), "invalid driver sends nothing");
    }

    {
        DisplayConnectionMock conn;
        Full d(conn);
        check_true(run(conn, [&] { d.set_rotation(2); d.set_color_order(false); d.set_rotation(3); })
                   == "36(C8) 36(C0) 36(A0)", "MADCTL values");
        check_true(run(conn, [&] { d.set_rotation(4); }) == "", "rotation 4 ignored");
    }

    DisplayConnectionMock conn;
    Full d(conn, Panel::kMini80x160Ips);
    check_true(run(conn, [&] { d.fill_rect(1, 2, 3, 2, 0x1234); })
               == "2A(001B001D) 2B(00030004) W2C D123412341234123412341234 E", "fill_rect wire bytes");
    check_true(run(conn, [&] { d.fill_rect(-5, -5, 7, 7, 0); }).rfind("2A(001A001B) 2B(00010002)", 0) == 0,
               "fill_rect clipped");
    check_true(run(conn, [&] { d.fill_rect(80, 0, 5, 5, 0); d.fill_rect(0, 0, 0, 5, 0); d.draw_pixel(-1, 0, 1);
                               d.draw_pixel(0, 160, 1); }) == "", "off screen sends nothing");
    check_true(Full::color565(255, 0, 0) == 0xF800 && Full::color565(0, 255, 0) == 0x07E0
               && Full::color565(0, 0, 255) == 0x001F && Full::color565(255, 255, 255) == 0xFFFF, "color565");

    uint8_t bitmap[24];
    for (uint8_t i = 0; i < 24; i++) bitmap[i] = i;
    check_true(run(conn, [&] { d.blit(10, 20, 4, 3, bitmap, sizeof(bitmap)); })
               == "2A(00240027) 2B(00150017) W2C D000102030405060708090A0B0C0D0E0F1011121314151617 E", "blit");
    check_true(run(conn, [&] { d.blit(78, -1, 4, 3, bitmap, sizeof(bitmap)); })
               == "2A(00680069) 2B(00010002) W2C D08090A0B D10111213 E", "blit clipped");
    check_true(run(conn, [&] { d.blit(-2, 0, 4, 3, bitmap, sizeof(bitmap)); }).find("D04050607 D0C0D0E0F D14151617")
               != std::string::npos, "blit clipped left");
    uint16_t words[4] = {0x0102, 0x0304, 0x0506, 0x0708};
    check_true(run(conn, [&] { d.blit(0, 0, 2, 2, words, 4); }).find("D0102030405060708") != std::string::npos,
               "blit 16-bit values");
    bool short_ok = true;
    check_true(run(conn, [&] { short_ok = d.blit(0, 0, 4, 3, bitmap, 22); }) == "" && !short_ok,
               "blit short data rejected");
    check_true(run(conn, [&] { d.blit(200, 0, 4, 3, bitmap, sizeof(bitmap)); }) == "", "blit off screen");

    check_true(run(conn, [&] { d.draw_hline(0, 0, 10, 0); }).rfind("2A(001A0023) 2B(00010001)", 0) == 0, "hline");
    check_true(run(conn, [&] { d.draw_vline(0, 0, 10, 0); }).rfind("2A(001A001A) 2B(0001000A)", 0) == 0, "vline");
    check_true(run(conn, [&] { d.draw_line(9, 5, 0, 5, 1); }).rfind("2A(001A0023) 2B(00060006) W2C D", 0) == 0,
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
                   == "2A(001B001C) 2B(00020003) W2C D00010002 D00030004 E" && ok, "begin/write/end");
        check_true(run(conn, [&] { ok = d.begin_pixels(-1, 0, 2, 2) || d.begin_pixels(0, 0, 81, 1)
                                        || d.begin_pixels(0, 159, 1, 2) || d.begin_pixels(0, 0, 0, 1); }) == ""
                   && !ok, "begin_pixels outside rejected");
    }

    {
        DisplayConnectionMock c;
        Full p(c);
        check_true(run(c, [&] { p.set_scroll_area(10, 30); }) == "33(000B0078001F)", "scroll area");
        check_true(run(c, [&] { p.scroll(5); }) == "37(0010)", "scroll");
        check_true(run(c, [&] { p.scroll(125); p.scroll(-1); }) == "37(0010) 37(0082)", "scroll wraps");
        check_true(run(c, [&] { p.scroll_off(); }) == "13 37(0000)", "scroll off");
        check_true(run(c, [&] { p.set_partial_area(0, 99); }) == "30(00010064) 12", "partial");
        check_true(run(c, [&] { p.partial_off(); }) == "13", "partial off");
        check_true(run(c, [&] { p.set_scroll_area(100, 60); p.set_partial_area(0, 160); p.set_partial_area(5, 4); })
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
    check_true(run(conn, [&] { d.sleep(); }) == "B0 28 10 d120", "sleep");
    check_true(run(conn, [&] { d.wake(); }) == "11 d120 29 B1", "wake");
    check_true(run(conn, [&] { d.display_off(); d.display_on(); }) == "28 29", "display off/on");
    {
        const uint8_t raw[2] = {1, 2};
        check_true(run(conn, [&] { d.send_command(0xAB, raw, 2); }) == "AB(0102)", "raw command");
        uint8_t id[3] = {0, 0, 0};
        check_true(!d.read_id(id), "read_id needs half duplex");
        DisplayConnectionMock rc(DisplayWireMode::kHalfDuplexPin);
        Full rd(rc);
        const uint8_t queued[3] = {0x7C, 0x89, 0xF0};
        rc.queueRead(queued, 3);
        check_true(rd.read_id(id) && id[0] == 0x7C && id[1] == 0x89 && id[2] == 0xF0, "read_id");
    }

    check_true(run(conn, [&] { d.set_frame_rate(1); d.set_frame_rate(15, 1, 63); }) == "B1(012C2D) B1(0F013F)",
               "frame rate");
    check_true(run(conn, [&] { d.set_inversion_control(true, true, true); d.set_inversion_control(false, true, false); })
               == "B4(07) B4(02)", "inversion control");
    check_true(run(conn, [&] { d.set_power_control(5, 2, 2); }) == "C0(A20284)", "power control");
    check_true(run(conn, [&] { d.set_gate_voltage(3, 1, 1); }) == "C1(C5)", "gate voltage");
    check_true(run(conn, [&] { d.set_vcom(14); }) == "C5(0E)", "vcom");
    {
        uint8_t table[16];
        for (uint8_t i = 0; i < 16; i++) table[i] = i;
        check_true(run(conn, [&] { d.set_gamma_table(table, table); })
                   == "E0(000102030405060708090A0B0C0D0E0F) E1(000102030405060708090A0B0C0D0E0F)", "gamma table");
    }
    check_true(run(conn, [&] {
        d.set_frame_rate(16); d.set_frame_rate(1, 0, 1); d.set_frame_rate(1, 1, 64); d.set_power_control(8, 0, 0);
        d.set_power_control(0, 32, 0); d.set_gate_voltage(0, 0, 3); d.set_gate_voltage(0, 4, 0); d.set_vcom(64);
        d.set_gamma_table(nullptr, nullptr);
    }) == "", "out-of-range calls send nothing");

    printf("%d passed, %d failed\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
