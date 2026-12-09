// Unit test for the SSD1677 driver against DisplayConnectionMock — no hardware.
#include <stdio.h>
#include <stdint.h>
#include <string>
#include <vector>
#include "DisplayConnectionMock.h"
#include "SSD1677.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char* label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else      { printf("FAIL %s\n", label); failed++; }
}

typedef DisplayConnectionMock::Event Event;
typedef SSD1677Minimal<DisplayConnectionMock> Mini;
typedef SSD1677Full<DisplayConnectionMock> Full;

// Commands since `from` as "CC:bytes CC:bytes"; data streamed under a CS# hold
// is folded into the command it belongs to.
static std::string cmds(const DisplayConnectionMock& m, size_t from) {
    static const char* hex = "0123456789ABCDEF";
    std::string s;
    const std::vector<Event>& ev = m.events();
    for (size_t i = from; i < ev.size(); i++) {
        const Event& e = ev[i];
        if (e.kind == Event::kCommand) {
            if (!s.empty()) s += ' ';
            s += hex[e.cmd >> 4]; s += hex[e.cmd & 15]; s += ':';
        } else if (e.kind != Event::kData) {
            continue;
        }
        for (uint8_t b : e.bytes) { s += hex[b >> 4]; s += hex[b & 15]; }
    }
    return s;
}

static bool allHeld(const DisplayConnectionMock& m) {
    for (const Event& e : m.events())
        if ((e.kind == Event::kCommand || e.kind == Event::kData) && !e.holdCs) return false;
    return true;
}

int main() {
    // ---- initialisation --------------------------------------------------------------------
    {
        DisplayConnectionMock m;
        Mini d(m);
        check_true(d.valid(), "init valid");
        const std::vector<Event>& ev = m.events();
        check_true(ev[0].kind == Event::kDelay && ev[0].timeoutMs == 10 && ev[1].kind == Event::kReset
                   && ev[2].kind == Event::kWaitBusy && ev[2].busyActiveHigh && ev[2].timeoutMs == 60000,
                   "init: 10 ms, reset, wait BUSY (active high)");
        check_true(cmds(m, 0) == "12: 01:DF0100 11:03 44:00001F03 45:0000DF01 3C:05 18:80 0C:AEC7C3C040 4E:0000 4F:0000",
                   "init command sequence");
        check_true(ev.back().kind == Event::kWaitBusy, "init ends with a BUSY wait");
        check_true(allHeld(m), "init: every command holds CS#");
    }
    {
        DisplayConnectionMock m;
        check_true(!Mini(m, 122).valid(), "width not a multiple of 8");
        check_true(!Mini(m, 968).valid(), "width above 960");
        check_true(!Mini(m, 200, 681).valid(), "height above 680");
        m.setReady(false);
        Mini d(m);
        check_true(!d.valid() && !d.show(), "init timeout makes the driver invalid");
    }

    // ---- framebuffer and show ---------------------------------------------------------------
    {
        DisplayConnectionMock m;
        Full d(m, 16, 2);
        check_true(d.get_pixel(0, 0) == Full::WHITE, "white after init");
        check_true(d.set_pixel(0, 0) && d.get_pixel(0, 0) == Full::BLACK, "black pixel");
        check_true(d.set_pixel(9, 1, Full::RED) && d.get_pixel(9, 1) == Full::RED, "red pixel");
        d.set_pixel(16, 0);
        d.set_pixel(0, -1);
        size_t n = m.events().size();
        check_true(d.show(), "show succeeds");
        check_true(cmds(m, n) == "4E:0000 4F:0000 24:7FFFFFBF 4E:0000 4F:0000 26:00000040 22:F7 20:",
                   "show: counters, planes, sequence");
        check_true(m.events().back().kind == Event::kWaitBusy && allHeld(m), "show waits, CS# held");
    }
    {
        DisplayConnectionMock m;
        Full d(m, 16, 2);
        size_t n = m.events().size();
        d.show();
        check_true(cmds(m, n).find("26:00000000") != std::string::npos, "no red: zeros streamed");
        check_true(allHeld(m), "streamed zeros stay under the CS# hold");
        n = m.events().size();
        d.set_update_mode(Full::MODE_BW);
        d.refresh();
        check_true(cmds(m, n) == "22:FF 20:", "refresh in B/W mode");
    }

    // ---- region and flip --------------------------------------------------------------------
    {
        DisplayConnectionMock m;
        Full d(m, 32, 4);
        d.set_pixel(8, 1);
        size_t n = m.events().size();
        check_true(d.show_region(9, 1, 3, 2), "show_region succeeds");
        check_true(cmds(m, n) == "44:08000F00 45:01000200 4E:0800 4F:0100 24:7FFF 4E:0800 4F:0100 26:0000 "
                                 "44:00001F00 45:00000300 22:F7 20:",
                   "show_region: byte-aligned window and restore");
        check_true(!d.show_region(0, 0, 0, 1) && !d.show_region(32, 0, 8, 1), "bad regions rejected");
    }
    {
        DisplayConnectionMock m;
        Full d(m, 16, 2);
        size_t n = m.events().size();
        d.set_flip(true, true);
        check_true(cmds(m, n) == "11:00 44:0F000000 45:01000000 4E:0F00 4F:0100", "flip registers");
        d.set_pixel(0, 0);
        n = m.events().size();
        d.show();
        check_true(cmds(m, n).find("24:FEFFFFFF") != std::string::npos, "flip: bytes bit-reversed");
        check_true(d.get_pixel(0, 0) == Full::BLACK, "flip: framebuffer unchanged");
    }
    {   // a plane longer than the stream buffer
        DisplayConnectionMock m;
        Full d(m, 200, 4);
        size_t n = m.events().size();
        d.show();
        std::string s = cmds(m, n);
        size_t at = s.find("26:");
        check_true(at != std::string::npos && s.find(' ', at) - at - 3 == 200 / 8 * 4 * 2,
                   "streamed red plane has the full length");
    }

    // ---- sleep / wake -----------------------------------------------------------------------
    {
        DisplayConnectionMock m;
        Full d(m, 16, 2);
        size_t n = m.events().size();
        d.sleep();
        check_true(cmds(m, n) == "10:03", "deep sleep");
        size_t resets = m.resetCount();
        d.show();
        check_true(m.resetCount() == resets + 1, "show after sleep resets");
        check_true(d.wake() && m.resetCount() == resets + 2, "wake resets");
    }

    // ---- settings ---------------------------------------------------------------------------
    {
        DisplayConnectionMock m;
        Full d(m, 16, 2);
        size_t n = m.events().size();
#define LAST(call) (n = m.events().size(), d.call, cmds(m, n))
        check_true(LAST(set_gate_scan(true, false)) == "01:010004", "gate scan");
        check_true(LAST(set_gate_voltage(20.0f)) == "03:17", "VGH 20 V");
        check_true(LAST(set_gate_voltage(12.0f)) == "03:07", "VGH 12 V");
        check_true(LAST(set_gate_voltage(16.0f)) == "03:0F", "VGH 16 V");
        check_true(LAST(set_source_voltage(15.0f, 5.0f, -15.0f)) == "04:41A832", "source POR values");
        check_true(LAST(set_source_voltage(17.0f, 2.4f, -17.0f)) == "04:4B8E3A", "source table ends");
        check_true(LAST(set_source_voltage(9.0f, 8.8f, -9.0f)) == "04:23CE1A", "source 8.8 / 9.0 V");
        check_true(LAST(set_source_voltage(15.0f, 9.0f, -9.0f)) == "04:41231A", "VSH2 9.0 V");
        check_true(LAST(set_source_voltage(10.0f, 8.95f, -9.0f)) == "04:28231A", "source gap rounding");
        check_true(LAST(set_source_voltage(20.0f, 5.0f, -5.0f)) == "04:4BA81A", "VSH1 and VSL clamp");
        check_true(!d.set_source_voltage(5.0f, 6.0f, -15.0f), "vsh1 < vsh2 rejected");
        check_true(LAST(set_vcom(-0.2f)) == "2C:08", "VCOM -0.2 V");
        check_true(LAST(set_vcom(-3.0f)) == "2C:78", "VCOM -3.0 V");
        check_true(LAST(set_vcom(-4.0f)) == "2C:A0", "VCOM -4.0 V");
        check_true(LAST(set_vcom(-9.0f)) == "2C:A0", "VCOM clamps");
        check_true(LAST(set_border(0xC0)) == "3C:C0", "border");
        check_true(LAST(set_soft_start(1, 2, 3, 4, 5)) == "0C:0102030405", "soft start");
        check_true(LAST(set_temperature_sensor(false)) == "18:48", "external sensor");
        check_true(LAST(write_temperature(25.0f)) == "1A:1900", "temperature 25 C");
        check_true(LAST(write_temperature(-25.0f)) == "1A:E700", "temperature -25 C");
        check_true(LAST(write_temperature(0.5f)) == "1A:0080", "temperature 0.5 C");
        check_true(LAST(send_command(0x7F)) == "7F:", "raw command");

        static uint8_t lut[110] = {0};
        lut[105] = 0x17; lut[106] = 0x41; lut[107] = 0xA8; lut[108] = 0x32; lut[109] = 0x36;
        check_true(!d.write_lut(lut, 100), "lut length rejected");
        n = m.events().size();
        d.write_lut(lut, 105);
        check_true(cmds(m, n) == "32:" + std::string(210, '0'), "lut 105");
        n = m.events().size();
        d.refresh();
        check_true(cmds(m, n) == "22:C7 20:", "user lut: display only, colour");
        n = m.events().size();
        d.write_lut(lut, 110);
        check_true(cmds(m, n).substr(214) == "03:17 04:41A832 2C:36", "lut 110 trailing bytes");
        d.set_update_mode(Full::MODE_BW);
        n = m.events().size();
        d.refresh();
        check_true(cmds(m, n) == "22:CF 20:", "user lut: display only, B/W");
        d.wake();
        n = m.events().size();
        d.refresh();
        check_true(cmds(m, n) == "22:FF 20:", "wake returns to the OTP waveform");
    }

    // ---- drawing ----------------------------------------------------------------------------
    {
        DisplayConnectionMock m;
        Full d(m, 16, 8);
        d.clear(Full::RED);
        check_true(d.get_pixel(5, 5) == Full::RED, "clear red");
        d.clear();
        d.draw_line(0, 0, 7, 7);
        check_true(d.get_pixel(3, 3) == Full::BLACK && d.get_pixel(3, 4) == Full::WHITE, "line");
        d.clear();
        d.draw_rect(1, 1, 4, 4);
        check_true(d.get_pixel(1, 1) == Full::BLACK && d.get_pixel(2, 2) == Full::WHITE, "outline rect");
        d.draw_rect(1, 1, 4, 4, Full::RED, true);
        check_true(d.get_pixel(2, 2) == Full::RED, "filled rect");
        d.clear();
        const uint8_t bitmap[1] = {0xA0};
        d.blit(8, 0, bitmap, 4, 1);
        check_true(d.get_pixel(8, 0) == Full::BLACK && d.get_pixel(9, 0) == Full::WHITE
                   && d.get_pixel(10, 0) == Full::BLACK, "blit");
        m.setReady(false);
        check_true(!d.wait_busy(5) && !d.show(), "BUSY timeout returns false");
        m.setReady(true);
        check_true(d.show(), "driver usable again after a timeout");
    }

    printf("%d passed, %d failed\n", passed, failed);
    return failed ? 1 : 0;
}
