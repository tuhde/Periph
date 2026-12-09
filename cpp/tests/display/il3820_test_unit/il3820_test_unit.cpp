// Unit test for the IL3820 driver against DisplayConnectionMock — no hardware.
#include <stdio.h>
#include <stdint.h>
#include <string>
#include <vector>
#include "DisplayConnectionMock.h"
#include "IL3820.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char* label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else      { printf("FAIL %s\n", label); failed++; }
}

typedef DisplayConnectionMock::Event Event;
typedef IL3820Minimal<DisplayConnectionMock> Mini;
typedef IL3820Full<DisplayConnectionMock> Full;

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
        check_true(cmds(m, 0) == "01:3F0100 03:EA 04:0A 3A:02 3B:08 3C:33 11:03 44:001D 45:00003F01 "
                                 "4E:00 4F:0000",
                   "init command sequence (no software reset)");
        check_true(allHeld(m), "init: every command holds CS#");
    }
    {
        DisplayConnectionMock m;
        Mini wide(m, 128, 296);
        check_true(wide.valid() && cmds(m, 0).find("44:000F 45:00002701") != std::string::npos,
                   "128 x 296 uses a 16-byte stride");
    }
    {
        DisplayConnectionMock m;
        check_true(!Mini(m, 0).valid(), "width zero");
        check_true(!Mini(m, 241).valid(), "width above 240");
        check_true(!Mini(m, 240, 15).valid(), "height below 16");
        check_true(!Mini(m, 240, 321).valid(), "height above 320");
        m.setReady(false);
        Mini d(m);
        check_true(!d.valid() && !d.show(), "init timeout makes the driver invalid");
    }

    const std::string otp = "1A:1900 22:FF 20:";
    const std::string white(64, 'F');
    const std::string sync = " 4E:00 4F:0000 24:" + white;
    // ---- framebuffer and show ---------------------------------------------------------------
    {
        DisplayConnectionMock m;
        Full d(m, 16, 16);
        check_true(d.get_pixel(0, 0) == Full::WHITE, "white after init");
        check_true(d.set_pixel(0, 0) && d.get_pixel(0, 0) == Full::BLACK, "black pixel");
        check_true(d.set_pixel(9, 1) && d.get_pixel(9, 1) == Full::BLACK, "second black pixel");
        d.set_pixel(16, 0);
        d.set_pixel(0, -1);
        size_t n = m.events().size();
        check_true(d.show(), "show succeeds");
        std::string fb = "7FFFFFBF";
        for (int i = 0; i < 28; i++) fb += "FF";
        check_true(cmds(m, n) == "4E:00 4F:0000 24:" + fb + " " + otp + " 4E:00 4F:0000 24:" + fb,
                   "show: counters, RAM, OTP waveform, history sync");
        check_true(allHeld(m), "show: CS# held");
    }
    {
        DisplayConnectionMock m;
        Full d(m, 16, 16);
        size_t n = m.events().size();
        d.refresh();
        check_true(cmds(m, n) == otp + sync, "refresh: temperature, OTP waveform, history sync");
        size_t waits = 0;
        for (size_t i = n; i < m.events().size(); i++) if (m.events()[i].kind == Event::kWaitBusy) waits++;
        check_true(waits == 1, "one BUSY wait after the activation");
    }

    // ---- region and flip --------------------------------------------------------------------
    {
        DisplayConnectionMock m;
        Full d(m, 32, 16);
        d.set_pixel(8, 1);
        size_t n = m.events().size();
        check_true(d.show_region(9, 1, 3, 2), "show_region succeeds");
        std::string frame = "FFFFFFFFFF7F";
        for (int i = 0; i < 58; i++) frame += "FF";
        check_true(cmds(m, n) == "44:0101 45:01000200 4E:01 4F:0100 24:7FFF 44:0003 45:00000F00 " + otp
                                 + " 4E:00 4F:0000 24:" + frame,
                   "show_region: byte-aligned window, restore, update, sync");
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
    {   // a frame longer than the stream buffer
        DisplayConnectionMock m;
        Full d(m, 160, 16);
        d.set_flip(true, false);
        size_t n = m.events().size();
        d.show();
        std::string s = cmds(m, n);
        size_t at = s.find("24:");
        check_true(at != std::string::npos && s.find(' ', at) - at - 3 == 160 / 8 * 16 * 2,
                   "streamed frame has the full length");
    }

    // ---- sleep / wake -----------------------------------------------------------------------
    {
        DisplayConnectionMock m;
        Full d(m, 16, 16);
        size_t n = m.events().size();
        d.sleep();
        check_true(cmds(m, n) == "10:01", "deep sleep");
        size_t resets = m.resetCount();
        d.show();
        check_true(m.resetCount() == resets + 1, "show after sleep resets");
        d.sleep();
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
        check_true(LAST(set_gate_voltage(22.0f, -20.0f)) == "03:EA", "VGH/VGL POR");
        check_true(LAST(set_gate_voltage(15.0f, -15.0f)) == "03:00", "VGH/VGL minimum");
        check_true(LAST(set_gate_voltage(21.0f, -18.0f)) == "03:C6", "VGH 21 V / VGL -18 V");
        check_true(LAST(set_gate_voltage(30.0f, -30.0f)) == "03:EA", "VGH/VGL clamp");
        check_true(LAST(set_source_voltage(15.0f)) == "04:0A", "VSH 15 V");
        check_true(LAST(set_source_voltage(10.0f)) == "04:00", "VSH 10 V");
        check_true(LAST(set_source_voltage(17.0f)) == "04:0E", "VSH 17 V");
        check_true(LAST(set_source_voltage(20.0f)) == "04:0E", "VSH clamps");
        check_true(LAST(set_vcom(0x55)) == "2C:55", "VCOM raw");
        check_true(LAST(set_border(0xC0)) == "3C:C0", "border");
        check_true(LAST(set_soft_start(0xCF, 0xCE, 0x8D)) == "0C:CFCE8D", "soft start");
        check_true(LAST(set_non_overlap(10)) == "0B:05", "non-overlap 10");
        check_true(LAST(set_non_overlap(4)) == "0B:02", "non-overlap 4");
        check_true(LAST(set_non_overlap(40)) == "0B:0E", "non-overlap clamps");
        check_true(LAST(set_frame_timing(22, 8)) == "3A:16 3B:08", "frame timing");
        check_true(LAST(set_initial_update(2, true, 1)) == "21:92", "initial update option with bypass");
        check_true(LAST(set_initial_update(1)) == "21:01", "initial update default");
        check_true(LAST(send_command(0xFF)) == "FF:", "raw command");

        check_true(LAST(set_temperature(-25.0f)) == "", "set_temperature sends nothing");
        check_true(LAST(refresh()) == "1A:E700 22:FF 20:" + sync, "temperature -25 C");
        d.set_temperature(0.5f);
        check_true(LAST(refresh()) == "1A:0080 22:FF 20:" + sync, "temperature 0.5 C");
        d.set_temperature(25.0f);
        d.use_external_sensor(true);
        check_true(LAST(refresh()) == "1D: 22:FF 20:" + sync, "external sensor: 0x1D instead of 0x1A");
        d.use_external_sensor(false);
        d.set_initial_display(false);
        check_true(LAST(refresh()) == "1A:1900 22:F7 20:" + sync, "no initial display: 0xF7");
        d.set_initial_display(true);

        static uint8_t lut[30] = {0};
        check_true(!d.write_lut(lut, 70), "lut length rejected");
        n = m.events().size();
        d.write_lut(lut, 30);
        check_true(cmds(m, n) == "32:" + std::string(60, '0'), "lut 30");
        n = m.events().size();
        d.refresh();
        check_true(cmds(m, n) == "22:C0 20: 22:0C 20: 22:03 20:" + sync, "user lut: three-step update");
        size_t waits = 0;
        for (size_t i = n; i < m.events().size(); i++) if (m.events()[i].kind == Event::kWaitBusy) waits++;
        check_true(waits == 3, "user lut: three BUSY waits");
        d.set_initial_display(false);
        check_true(LAST(refresh()).find("22:04") != std::string::npos, "user lut without initial display: 0x04");
        d.set_initial_display(true);
        n = m.events().size();
        d.wake();
        std::string w = cmds(m, n);
        check_true(w.find("32:" + std::string(60, '0')) != std::string::npos && w.find("21:01") != std::string::npos,
                   "wake sends the user waveform and update control again");
        d.use_otp_waveform();
        n = m.events().size();
        d.refresh();
        check_true(cmds(m, n) == otp + sync, "use_otp_waveform returns to the OTP waveform");
    }

    // ---- drawing ----------------------------------------------------------------------------
    {
        DisplayConnectionMock m;
        Full d(m, 16, 16);
        d.clear(Full::BLACK);
        check_true(d.get_pixel(5, 5) == Full::BLACK, "clear black");
        d.clear();
        d.draw_line(0, 0, 7, 7);
        check_true(d.get_pixel(3, 3) == Full::BLACK && d.get_pixel(3, 4) == Full::WHITE, "line");
        d.clear();
        d.draw_rect(1, 1, 4, 4);
        check_true(d.get_pixel(1, 1) == Full::BLACK && d.get_pixel(2, 2) == Full::WHITE, "outline rect");
        d.draw_rect(1, 1, 4, 4, Full::BLACK, true);
        check_true(d.get_pixel(2, 2) == Full::BLACK, "filled rect");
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
