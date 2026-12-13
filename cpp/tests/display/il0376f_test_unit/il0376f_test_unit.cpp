// Unit test for the IL0376F driver against DisplayConnectionMock — no hardware.
#include <stdio.h>
#include <stdint.h>
#include <string>
#include <vector>
#include "DisplayConnectionMock.h"
#include "IL0376F.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char* label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else      { printf("FAIL %s\n", label); failed++; }
}

typedef DisplayConnectionMock::Event Event;

// Compact trace of the connection events: R reset, Cxx command, Dn data of n bytes,
// W<0|1> waitBusy(active level), rn read of n bytes.
static std::string trace(const DisplayConnectionMock& m, size_t from = 0) {
    static const char* hex = "0123456789ABCDEF";
    std::string s;
    const std::vector<Event>& ev = m.events();
    for (size_t i = from; i < ev.size(); i++) {
        if (!s.empty()) s += ' ';
        const Event& e = ev[i];
        switch (e.kind) {
            case Event::kReset:   s += "R"; break;
            case Event::kCommand: s += "C"; s += hex[e.cmd >> 4]; s += hex[e.cmd & 15]; break;
            case Event::kData:    s += "D" + std::to_string(e.bytes.size()); break;
            case Event::kWaitBusy: s += e.busyActiveHigh ? "W1" : "W0"; break;
            case Event::kRead:    s += "r" + std::to_string(e.length); break;
            case Event::kDelay:   s += "d" + std::to_string(e.timeoutMs); break;
            case Event::kBeginWrite: s += "bw" + std::to_string(e.cmd); break;
            case Event::kEndWrite:   s += "ew"; break;
            case Event::kBacklight:  s += e.level ? "bl1" : "bl0"; break;
        }
    }
    return s;
}

// First command event with the given opcode at or after `from`; nullptr if none.
static const Event* findCommand(const DisplayConnectionMock& m, uint8_t cmd, size_t from = 0) {
    const std::vector<Event>& ev = m.events();
    for (size_t i = from; i < ev.size(); i++)
        if (ev[i].kind == Event::kCommand && ev[i].cmd == cmd) return &ev[i];
    return nullptr;
}

static bool bytesEq(const std::vector<uint8_t>& got, std::initializer_list<uint8_t> want) {
    if (got.size() != want.size()) return false;
    size_t i = 0;
    for (uint8_t b : want) if (got[i++] != b) return false;
    return true;
}

typedef IL0376FMinimal<DisplayConnectionMock> Mini;
typedef IL0376FFull<DisplayConnectionMock> Full;

// Recognisable waveform: LUT i is filled with i + 1.
static uint8_t WF[120];

static const char* INIT_TRACE = "R W0 C00 C01 C61 C50 C41 C20 C21 C22 C23 C24 C25 C26 C27";

int main() {
    for (int i = 0; i < 120; i++) WF[i] = static_cast<uint8_t>(i / 15 + 1);

    // ---- construction on the default 200 x 300 panel ---------------------------------------
    {
        static uint8_t bw[15000], red[7500];
        DisplayConnectionMock m;
        Mini chip(m, WF, bw, red);
        check_true(chip.valid(), "init_valid");
        check_true(trace(m) == INIT_TRACE, "init_sequence_reset_psr_pwr_tres_cdi_tse_luts");
        check_true(bytesEq(m.events()[2].bytes, {0xDF}), "init_psr_0xDF_kw");
        check_true(bytesEq(m.events()[3].bytes, {0x0F, 0x00, 0x08, 0x08}), "init_pwr_default");
        check_true(bytesEq(m.events()[4].bytes, {0xC8, 0x01, 0x2C}), "init_tres_200x300");
        check_true(bytesEq(m.events()[5].bytes, {0x17}), "init_cdi_0x17");
        check_true(bytesEq(m.events()[6].bytes, {0x80}), "init_tse_0x80");
        check_true(m.events()[7].bytes.size() == 15 && m.events()[7].bytes[0] == 1 &&
                   m.events()[14].bytes.size() == 15 && m.events()[14].bytes[14] == 8, "init_luts_15_bytes_each");
        check_true(m.events()[1].timeoutMs == 30000, "init_busy_wait_uses_timeout");
        check_true(chip.width() == 200 && chip.height() == 300 && chip.has_red(), "init_geometry");
        check_true(bw[0] == 0xFF && bw[14999] == 0xFF && red[0] == 0x00, "init_clears_to_white");
        check_true(Mini::bw_buffer_size(200, 300) == 15000 && Mini::red_buffer_size(200, 300) == 7500, "buffer_sizes_200x300");
    }
    // ---- smaller panel: TRES -----------------------------------------------------------------
    {
        static uint8_t bw[50 * 200];
        DisplayConnectionMock m;
        Mini chip(m, WF, bw, nullptr, 200, 200);
        check_true(chip.valid(), "tres_valid");
        const Event* t = findCommand(m, 0x61);
        check_true(t != nullptr && bytesEq(t->bytes, {0xC8, 0x00, 0xC8}), "tres_200x200_bytes");
        static uint8_t bw3[(150 + 3) / 4 * 10];
        DisplayConnectionMock m3;
        Mini chip3(m3, WF, bw3, nullptr, 150, 10);
        check_true(chip3.valid() && Mini::bw_buffer_size(150, 10) == 380 && Mini::red_buffer_size(150, 10) == 190,
                   "width_150_not_multiple_of_8_valid");
    }
    // ---- invalid configurations --------------------------------------------------------------
    {
        uint8_t buf[64];
        DisplayConnectionMock m;
        Mini nobuf(m, WF, nullptr);
        check_true(!nobuf.valid(), "null_buffer_invalid");
        Mini nowf(m, nullptr, buf);
        check_true(!nowf.valid(), "null_waveform_invalid");
        Mini badw(m, WF, buf, nullptr, 101, 8);
        check_true(!badw.valid(), "odd_width_invalid");
        Mini wide(m, WF, buf, nullptr, 202, 8);
        check_true(!wide.valid(), "width_over_200_invalid");
        Mini tall(m, WF, buf, nullptr, 16, 301);
        check_true(!tall.valid(), "height_over_300_invalid");
        Mini zero(m, WF, buf, nullptr, 16, 0);
        check_true(!zero.valid(), "height_zero_invalid");
        check_true(!nobuf.show(), "invalid_show_false");
        check_true(!nobuf.sleep(), "invalid_sleep_false");
    }
    // ---- framebuffer mapping (16 x 8: 4 bytes per K/W row, 2 per red row) -------------------------
    {
        uint8_t bw[32], red[16];
        DisplayConnectionMock m;
        Full chip(m, WF, bw, red, 16, 8);
        chip.set_pixel(0, 0, Full::BLACK);
        check_true(bw[0] == 0x3F, "black_pixel_in_d7_d6");
        chip.set_pixel(1, 0, Full::GRAY1);
        chip.set_pixel(2, 0, Full::GRAY2);
        check_true(bw[0] == 0x1B && chip.get_pixel(1, 0) == Full::GRAY1 && chip.get_pixel(2, 0) == Full::GRAY2,
                   "gray_levels_in_lower_pairs");
        chip.set_pixel(9, 1, Full::RED);
        check_true(chip.get_pixel(9, 1) == Full::BLACK && red[2 + 1] == 0, "red_is_black_in_kw_mode");
        uint8_t before = bw[0];
        chip.set_pixel(-1, 0); chip.set_pixel(0, -1); chip.set_pixel(16, 0); chip.set_pixel(0, 8);
        check_true(bw[0] == before && chip.get_pixel(99, 99) == Full::BLACK, "out_of_range_ignored");
        chip.clear(Full::RED);
        check_true(bw[7] == 0x00 && red[7] == 0x00, "clear_red_is_black_in_kw_mode");
        check_true(chip.set_mode(Full::MODE_KWR), "set_mode_kwr_with_red_buffer");
        chip.clear();
        chip.set_pixel(9, 1, Full::RED);
        check_true(chip.get_pixel(9, 1) == Full::RED && (red[3] & 0x40) == 0x40 && (bw[4 + 2] & 0xFF) == 0xFF,
                   "red_sets_red_bit_white_under");
        chip.set_pixel(9, 1, Full::BLACK);
        check_true(chip.get_pixel(9, 1) == Full::BLACK && (red[3] & 0x40) == 0, "black_clears_red_bit");
        chip.clear(Full::RED);
        check_true(bw[7] == 0xFF && red[7] == 0xFF, "clear_red_kwr");
        chip.clear(Full::BLACK);
        check_true(bw[0] == 0x00 && red[0] == 0x00, "clear_black");
        chip.clear(Full::GRAY2);
        check_true(bw[0] == 0xAA && chip.get_pixel(5, 5) == Full::GRAY2, "clear_gray2");
        chip.clear();
        check_true(bw[31] == 0xFF && red[15] == 0x00, "clear_default_white");
    }
    // ---- no red buffer ---------------------------------------------------------------------------
    {
        uint8_t bw[32];
        DisplayConnectionMock m;
        Full chip(m, WF, bw, nullptr, 16, 8);
        check_true(!chip.has_red(), "no_red_has_red_false");
        check_true(!chip.set_mode(Full::MODE_KWR), "set_mode_kwr_refused_without_red_buffer");
        chip.set_pixel(2, 2, Full::RED);
        check_true(chip.get_pixel(2, 2) == Full::BLACK, "red_drawn_as_black_without_red_buffer");
        size_t from = m.events().size();
        chip.show();
        check_true(trace(m, from) == "C10 D32 C13 D16 C04 W0 C12 W0 C02 W0", "show_sequence_zero_red_plane");
    }
    // ---- show ------------------------------------------------------------------------------------
    {
        uint8_t bw[32], red[16];
        DisplayConnectionMock m;
        Full chip(m, WF, bw, red, 16, 8);
        chip.set_mode(Full::MODE_KWR);
        chip.set_pixel(0, 0, Mini::BLACK);
        chip.set_pixel(15, 7, Mini::RED);
        size_t from = m.events().size();
        bool ok = chip.show();
        check_true(ok, "show_returns_true");
        check_true(trace(m, from) == "C10 D32 C13 D16 C04 W0 C12 W0 C02 W0", "show_sequence_dtm1_dtm2_pon_drf_pof");
        const std::vector<Event>& ev = m.events();
        check_true(ev[from + 1].bytes[0] == 0x3F && ev[from + 1].bytes[31] == 0xFF, "show_dtm1_is_2bpp_plane");
        check_true(ev[from + 3].bytes[0] == 0x00 && ev[from + 3].bytes[15] == 0x01, "show_dtm2_is_red_plane");
        check_true(ev[from + 5].timeoutMs == 30000 && !ev[from + 5].busyActiveHigh, "show_waits_busy_n_low_active");
    }
    {
        uint8_t bw[32];
        DisplayConnectionMock m;
        Full chip(m, WF, bw, nullptr, 16, 8);
        chip.set_interval(7, false, 0);
        chip.set_pixel(0, 0, Full::BLACK);
        size_t from = m.events().size();
        chip.show();
        check_true(m.events()[from + 1].bytes[0] == 0xC0 && m.events()[from + 1].bytes[1] == 0x00, "ddx0_inverts_bw_stream");
    }
    // ---- BUSY timeout ----------------------------------------------------------------------------
    {
        uint8_t bw[32];
        DisplayConnectionMock m;
        Mini chip(m, WF, bw, nullptr, 16, 8);
        m.setReady(false);
        check_true(!chip.show(), "show_false_on_busy_timeout");
        check_true(!chip.valid(), "timeout_marks_invalid");
        DisplayConnectionMock m2;
        m2.setReady(false);
        Mini dead(m2, WF, bw, nullptr, 16, 8);
        check_true(!dead.valid(), "init_busy_timeout_invalid");
    }
    // ---- sleep / wake --------------------------------------------------------------------------------
    {
        uint8_t bw[32];
        DisplayConnectionMock m;
        Full chip(m, WF, bw, nullptr, 16, 8);
        size_t from = m.events().size();
        check_true(chip.sleep(), "sleep_true");
        check_true(trace(m, from) == "", "sleep_sends_nothing_when_off");
        from = m.events().size();
        check_true(chip.show(), "show_after_sleep");
        check_true(trace(m, from).rfind("R W0 C00", 0) == 0, "show_after_sleep_wakes_first");
        from = m.events().size();
        check_true(chip.wake(), "wake_true");
        check_true(trace(m, from) == INIT_TRACE, "wake_resets_and_reinitialises_with_luts");
    }
    // ---- data chunking --------------------------------------------------------------------------------
    {
        uint8_t bw[32], red[16];
        DisplayConnectionMock m;
        Full chip(m, WF, bw, red, 16, 8);
        chip.set_data_chunk(4);
        size_t from = m.events().size();
        chip.show();
        check_true(trace(m, from) == "C10 D4 D4 D4 D4 D4 D4 D4 D4 C13 D4 D4 D4 D4 C04 W0 C12 W0 C02 W0", "chunked_pixel_transfers");
    }
    // ---- Full: settings -----------------------------------------------------------------------------
    {
        uint8_t bw[32];
        DisplayConnectionMock m;
        Full chip(m, WF, bw, nullptr, 16, 8);
        auto last = [&](uint8_t cmd) {
            const Event* r = nullptr;
            for (size_t i = 0; i < m.events().size(); i++)
                if (m.events()[i].kind == Event::kCommand && m.events()[i].cmd == cmd) r = &m.events()[i];
            return r;
        };
        chip.set_flip(true, false);
        check_true(bytesEq(last(0x00)->bytes, {0xDB}), "flip_horizontal_clears_shl");
        chip.set_flip(false, true);
        check_true(bytesEq(last(0x00)->bytes, {0xD7}), "flip_vertical_clears_ud");
        chip.set_flip(true, true);
        check_true(bytesEq(last(0x00)->bytes, {0xD3}), "flip_both");
        chip.set_flip(false, false);
        check_true(bytesEq(last(0x00)->bytes, {0xDF}), "flip_none_restores");
        check_true(chip.set_mode(Full::MODE_KW), "set_mode_kw_true");
        check_true(bytesEq(last(0x00)->bytes, {0xDF}), "mode_kw_sets_kwr_bit");

        chip.set_power(3, 20.0f, 4.0f, -4.0f);
        check_true(bytesEq(last(0x01)->bytes, {0x0F, 0x00, 0x08, 0x08}), "power_default_layout");
        chip.set_power(0, 17.0f, 8.0f, -2.4f);
        check_true(bytesEq(last(0x01)->bytes, {0x03, 0x03, 0x1C, 0x00}), "power_gate_and_red_range");
        chip.set_power(2, 18.0f, 2.4f, -8.0f);
        check_true(bytesEq(last(0x01)->bytes, {0x0B, 0x02, 0x00, 0x1C}), "power_rvshls_2");
        chip.set_vcom_dc(-1.0f);
        check_true(bytesEq(last(0x82)->bytes, {0x0A}), "vcom_dc_minus_1_0");
        chip.set_vcom_dc(0.0f);
        check_true(bytesEq(last(0x82)->bytes, {0x00}), "vcom_dc_zero");
        chip.set_vcom_dc(-9.0f);
        check_true(bytesEq(last(0x82)->bytes, {0x3F}), "vcom_dc_clamps_high");
        chip.set_frame_rate(50);
        check_true(bytesEq(last(0x30)->bytes, {0x2A}), "frame_rate_50hz_m5_n2");
        chip.set_frame_rate(137);
        check_true(bytesEq(last(0x30)->bytes, {0x39}), "frame_rate_137hz_m7_n1");
        chip.set_frame_rate(3);
        check_true(bytesEq(last(0x30)->bytes, {0x0E}), "frame_rate_3hz_m1_n6");
        chip.set_soft_start(0x17, 0x27, 0x07);
        check_true(bytesEq(last(0x06)->bytes, {0x17, 0x27, 0x07}), "soft_start");
        chip.set_interval(7);
        check_true(bytesEq(last(0x50)->bytes, {0x17}), "interval_default");
        chip.set_interval(2, true, 1);
        check_true(bytesEq(last(0x50)->bytes, {0x32}), "interval_border_floating");
        chip.set_temperature_sensor(false);
        check_true(bytesEq(last(0x41)->bytes, {0x00}), "temperature_sensor_internal");
        static uint8_t wf2[120];
        for (int i = 0; i < 120; i++) wf2[i] = static_cast<uint8_t>(0x40 + i / 15);
        size_t from = m.events().size();
        check_true(chip.set_waveform(wf2), "set_waveform_true");
        check_true(trace(m, from) == "C20 C21 C22 C23 C24 C25 C26 C27" && m.events()[from + 7].bytes[0] == 0x47,
                   "set_waveform_writes_eight_luts");
        check_true(!chip.set_waveform(nullptr), "set_waveform_null_false");
        chip.send_command(0x05);
        check_true(last(0x05) != nullptr, "send_command_raw");
        from = m.events().size();
        chip.wake();
        check_true(bytesEq(m.events()[from + 5].bytes, {0x32}) && bytesEq(m.events()[from + 6].bytes, {0x00}) &&
                   m.events()[from + 7].bytes[0] == 0x40, "wake_keeps_cdi_tse_and_new_waveform");
    }
    // ---- Full: set_mode with a red buffer -----------------------------------------------------------
    {
        uint8_t bw[32], red[16];
        DisplayConnectionMock m;
        Full chip(m, WF, bw, red, 16, 8);
        size_t from = m.events().size();
        check_true(chip.set_mode(Full::MODE_KWR), "set_mode_kwr_true");
        check_true(trace(m, from) == "C00" && bytesEq(m.events()[from].bytes, {0xCF}), "set_mode_kwr_psr_0xCF");
    }
    // ---- Full: reads ----------------------------------------------------------------------------------
    {
        uint8_t bw[32];
        DisplayConnectionMock m(DisplayWireMode::kHalfDuplexPin);
        Full chip(m, WF, bw, nullptr, 16, 8);
        uint8_t st = 0;
        const uint8_t status[] = {0x13};
        m.queueRead(status, 1);
        size_t from = m.events().size();
        check_true(chip.read_status(&st) && st == 0x13, "read_status");
        check_true(trace(m, from) == "C71 r1", "read_status_sequence");

        int8_t temp = 0;
        const uint8_t tsc[] = {0xE7, 0x00};
        m.queueRead(tsc, 2);
        from = m.events().size();
        check_true(chip.read_temperature(&temp) && temp == -25, "read_temperature_external_signed");
        check_true(trace(m, from) == "C04 W0 C40 r2 C02 W0", "read_temperature_powers_on_around_the_read");
        const uint8_t tsc2[] = {0x19, 0x00};
        m.queueRead(tsc2, 2);
        check_true(chip.read_temperature(&temp) && temp == 25, "read_temperature_external_positive");
        chip.set_temperature_sensor(false);
        const uint8_t tsc3[] = {0x1B, 0x00};
        m.queueRead(tsc3, 2);
        check_true(chip.read_temperature(&temp) && temp == 0x0B, "read_temperature_internal_ts_code");

        uint8_t chipRev = 0;
        const uint8_t revb[] = {0x2A};
        m.queueRead(revb, 1);
        check_true(chip.read_revision(&chipRev) && chipRev == 0x2A, "read_revision");

        float v = 0;
        const uint8_t vv[] = {0x14};
        m.queueRead(vv, 1);
        check_true(chip.read_vcom(&v) && v < -1.99f && v > -2.01f, "read_vcom_volts");

        bool low = true;
        const uint8_t lp1[] = {0x01};
        m.queueRead(lp1, 1);
        check_true(chip.read_low_power(&low) && !low, "read_low_power_normal");
        const uint8_t lp0[] = {0x00};
        m.queueRead(lp0, 1);
        check_true(chip.read_low_power(&low) && low, "read_low_power_low");

        DisplayConnectionMock simplex;
        Full s(simplex, WF, bw, nullptr, 16, 8);
        check_true(!s.read_status(&st), "read_fails_in_simplex");
    }
    // ---- drawing ---------------------------------------------------------------------------------------
    {
        uint8_t bw[10 * 10], red[5 * 10];
        DisplayConnectionMock m;
        Full chip(m, WF, bw, red, 40, 10);
        chip.set_mode(Full::MODE_KWR);
        chip.draw_line(0, 0, 9, 9, Full::BLACK);
        check_true(chip.get_pixel(0, 0) == Full::BLACK && chip.get_pixel(5, 5) == Full::BLACK
                   && chip.get_pixel(9, 9) == Full::BLACK && chip.get_pixel(5, 4) == Full::WHITE, "line_diagonal");
        chip.clear();
        chip.draw_line(2, 3, 12, 3, Full::RED);
        check_true(chip.get_pixel(2, 3) == Full::RED && chip.get_pixel(12, 3) == Full::RED
                   && chip.get_pixel(7, 3) == Full::RED && chip.get_pixel(7, 4) == Full::WHITE, "line_horizontal_red");
        chip.clear();
        chip.draw_rect(1, 1, 5, 4, Full::BLACK);
        check_true(chip.get_pixel(1, 1) == Full::BLACK && chip.get_pixel(5, 4) == Full::BLACK
                   && chip.get_pixel(3, 2) == Full::WHITE, "rect_outline");
        chip.draw_rect(10, 1, 3, 3, Full::GRAY1, true);
        check_true(chip.get_pixel(11, 2) == Full::GRAY1 && chip.get_pixel(12, 3) == Full::GRAY1
                   && chip.get_pixel(13, 3) == Full::WHITE && chip.get_pixel(9, 1) == Full::WHITE, "rect_filled_gray");
        chip.clear();
        const uint8_t bmp[2] = {0xA0, 0x40};   // row0: 1010..., row1: .1..
        chip.blit(4, 2, bmp, 4, 2, Full::BLACK);
        check_true(chip.get_pixel(4, 2) == Full::BLACK && chip.get_pixel(5, 2) == Full::WHITE
                   && chip.get_pixel(6, 2) == Full::BLACK && chip.get_pixel(5, 3) == Full::BLACK
                   && chip.get_pixel(4, 3) == Full::WHITE, "blit_msb_first_set_bits_only");
    }

    printf("%d passed, %d failed\n", passed, failed);
    return failed ? 1 : 0;
}
