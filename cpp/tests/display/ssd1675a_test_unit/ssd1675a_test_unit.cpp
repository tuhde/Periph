// Unit test for the SSD1675A driver against DisplayConnectionMock — no hardware.
#include <stdio.h>
#include <stdint.h>
#include <string>
#include <vector>
#include "DisplayConnectionMock.h"
#include "SSD1675A.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char* label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else      { printf("FAIL %s\n", label); failed++; }
}

typedef DisplayConnectionMock::Event Event;
typedef SSD1675AMinimal<DisplayConnectionMock> Mini;
typedef SSD1675AFull<DisplayConnectionMock> Full;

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
                   && ev[2].kind == Event::kWaitBusy && ev[2].busyActiveHigh && ev[2].timeoutMs == 30000,
                   "init: 10 ms, reset, wait BUSY (active high)");
        check_true(cmds(m, 0) == "12: 74:54 7E:3B 01:270100 3A:30 3B:0A 3C:05 11:03 44:0013 45:00002701 "
                                 "4E:00 4F:0000",
                   "init command sequence");
        check_true(ev.back().kind == Event::kWaitBusy, "init ends with a BUSY wait");
        check_true(allHeld(m), "init: every command holds CS#");
    }
    {
        DisplayConnectionMock m;
        Mini wide(m, 122, 250);
        check_true(wide.valid() && cmds(m, 0).find("44:000F 45:0000F900") != std::string::npos,
                   "122 x 250 uses a 16-byte stride");
    }
    {
        DisplayConnectionMock m;
        check_true(!Mini(m, 0).valid(), "width zero");
        check_true(!Mini(m, 161).valid(), "width above 160");
        check_true(!Mini(m, 160, 15).valid(), "height below 16");
        check_true(!Mini(m, 160, 297).valid(), "height above 296");
        m.setReady(false);
        Mini d(m);
        check_true(!d.valid() && !d.show(), "init timeout makes the driver invalid");
    }

    const std::string otp = "1A:1900 22:90 20: 22:C7 20:";
    // ---- framebuffer and show ---------------------------------------------------------------
    {
        DisplayConnectionMock m;
        Full d(m, 16, 16);
        check_true(d.get_pixel(0, 0) == Full::WHITE, "white after init");
        check_true(d.set_pixel(0, 0) && d.get_pixel(0, 0) == Full::BLACK, "black pixel");
        check_true(d.set_pixel(9, 1, Full::RED) && d.get_pixel(9, 1) == Full::RED, "red pixel");
        d.set_pixel(16, 0);
        d.set_pixel(0, -1);
        size_t n = m.events().size();
        check_true(d.show(), "show succeeds");
        std::string bw = "7FFFFFBF", red = "00000040";
        for (int i = 0; i < 28; i++) { bw += "FF"; red += "00"; }
        check_true(cmds(m, n) == "4E:00 4F:0000 24:" + bw + " 4E:00 4F:0000 26:" + red + " " + otp,
                   "show: counters, planes, OTP waveform, display");
        check_true(m.events().back().kind == Event::kWaitBusy && allHeld(m), "show waits, CS# held");
    }
    {
        DisplayConnectionMock m;
        Full d(m, 16, 16);
        size_t n = m.events().size();
        d.show();
        check_true(cmds(m, n).find("26:" + std::string(64, '0')) != std::string::npos, "no red: zeros streamed");
        check_true(allHeld(m), "streamed zeros stay under the CS# hold");
        n = m.events().size();
        d.refresh();
        check_true(cmds(m, n) == otp, "refresh: temperature, OTP waveform, display only");
    }

    // ---- region and flip --------------------------------------------------------------------
    {
        DisplayConnectionMock m;
        Full d(m, 32, 16);
        d.set_pixel(8, 1);
        size_t n = m.events().size();
        check_true(d.show_region(9, 1, 3, 2), "show_region succeeds");
        check_true(cmds(m, n) == "44:0101 45:01000200 4E:01 4F:0100 24:7FFF 4E:01 4F:0100 26:0000 "
                                 "44:0003 45:00000F00 " + otp,
                   "show_region: byte-aligned window and restore");
        check_true(!d.show_region(0, 0, 0, 1) && !d.show_region(32, 0, 8, 1), "bad regions rejected");
    }
    {
        DisplayConnectionMock m;
        Full d(m, 16, 16);
        size_t n = m.events().size();
        d.set_flip(true, true);
        check_true(cmds(m, n) == "11:00 44:0100 45:0F000000 4E:01 4F:0F00", "flip registers");
        d.set_pixel(0, 0);
        n = m.events().size();
        d.show();
        std::string flipped = "24:FE";
        for (int i = 0; i < 31; i++) flipped += "FF";
        check_true(cmds(m, n).find(flipped) != std::string::npos, "flip: bytes bit-reversed");
        check_true(d.get_pixel(0, 0) == Full::BLACK, "flip: framebuffer unchanged");
    }
    {   // a plane longer than the stream buffer
        DisplayConnectionMock m;
        Full d(m, 160, 16);
        size_t n = m.events().size();
        d.show();
        std::string s = cmds(m, n);
        size_t at = s.find("26:");
        check_true(at != std::string::npos && s.find(' ', at) - at - 3 == 160 / 8 * 16 * 2,
                   "streamed red plane has the full length");
    }

    // ---- sleep / wake -----------------------------------------------------------------------
    {
        DisplayConnectionMock m;
        Full d(m, 16, 16);
        size_t n = m.events().size();
        d.sleep();
        check_true(cmds(m, n) == "10:01", "sleep mode 1");
        n = m.events().size();
        d.sleep(false);
        check_true(cmds(m, n) == "10:03", "sleep mode 2");
        size_t resets = m.resetCount();
        d.show();
        check_true(m.resetCount() == resets + 1, "show after sleep resets");
        check_true(d.wake() && m.resetCount() == resets + 2, "wake resets");
    }

    // ---- settings ---------------------------------------------------------------------------
    {
        DisplayConnectionMock m;
        Full d(m, 16, 16);
        size_t n = m.events().size();
#define LAST(call) (n = m.events().size(), d.call, cmds(m, n))
        check_true(LAST(set_gate_scan(true, false, true)) == "01:0F0005 0F:0000", "gate scan");
        check_true(LAST(set_gate_scan(false, false, false, 5)) == "01:0F0000 0F:0500", "gate scan start");
        check_true(LAST(set_gate_voltage(21.0f)) == "03:19", "VGH 21 V");
        check_true(LAST(set_gate_voltage(10.0f)) == "03:03", "VGH 10 V");
        check_true(LAST(set_gate_voltage(30.0f)) == "03:19", "VGH clamps");
        check_true(LAST(set_source_voltage(15.0f, 5.0f, -15.0f)) == "04:41A832", "source POR values");
        check_true(LAST(set_source_voltage(18.0f, 2.4f, -18.0f)) == "04:508E3E", "source table ends");
        check_true(LAST(set_source_voltage(9.0f, 8.8f, -9.0f)) == "04:23CE1A", "source 8.8 / 9.0 V");
        check_true(LAST(set_source_voltage(8.95f, 8.85f, -9.0f)) == "04:23CE1A", "source gap rounding");
        check_true(LAST(set_vcom(-0.2f)) == "2C:08", "VCOM -0.2 V");
        check_true(LAST(set_vcom(-1.0f)) == "2C:28", "VCOM -1.0 V");
        check_true(LAST(set_vcom(-3.0f)) == "2C:78", "VCOM -3.0 V");
        check_true(LAST(set_border(0xC0)) == "3C:C0", "border");
        check_true(LAST(set_soft_start(1, 2, 3, 4)) == "0C:01020304", "soft start");
        check_true(LAST(set_frame_timing(48, 10)) == "3A:30 3B:0A", "frame timing");
        check_true(LAST(send_command(0x7F)) == "7F:", "raw command");

        check_true(LAST(set_temperature(-25.0f)) == "", "set_temperature sends nothing");
        check_true(LAST(refresh()) == "1A:E700 22:90 20: 22:C7 20:", "temperature -25 C");
        d.set_temperature(0.5f);
        check_true(LAST(refresh()) == "1A:0080 22:90 20: 22:C7 20:", "temperature 0.5 C");
        d.set_temperature(25.0f);
        d.use_external_sensor(true);
        check_true(LAST(refresh()) == "22:B0 20: 22:C7 20:", "external sensor: 0xB0 instead of 0x1A + 0x90");
        d.use_external_sensor(false);

        static uint8_t lut[76] = {0};
        lut[70] = 0x17; lut[71] = 0x41; lut[72] = 0xAC; lut[73] = 0x32; lut[74] = 0x1B; lut[75] = 0x07;
        check_true(!d.write_lut(lut, 100), "lut length rejected");
        n = m.events().size();
        d.write_lut(lut, 70);
        check_true(cmds(m, n) == "32:" + std::string(140, '0'), "lut 70");
        n = m.events().size();
        d.refresh();
        check_true(cmds(m, n) == "22:C7 20:", "user lut: display only");
        n = m.events().size();
        d.write_lut(lut, 76);
        check_true(cmds(m, n) == "32:" + std::string(140, '0') + " 03:17 04:41AC32 3A:1B 3B:07",
                   "lut 76 trailing bytes");
        n = m.events().size();
        d.wake();
        check_true(cmds(m, n).find("32:" + std::string(140, '0')) != std::string::npos,
                   "wake sends the user waveform again");
        d.use_otp_waveform();
        n = m.events().size();
        d.refresh();
        check_true(cmds(m, n) == otp, "use_otp_waveform returns to the OTP waveform");
    }

    // ---- drawing ----------------------------------------------------------------------------
    {
        DisplayConnectionMock m;
        Full d(m, 16, 16);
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
