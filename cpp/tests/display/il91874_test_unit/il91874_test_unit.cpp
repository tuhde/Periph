// Unit test for the IL91874 driver against DisplayConnectionMock — no hardware.
#include <stdio.h>
#include <stdint.h>
#include <string>
#include <vector>
#include "DisplayConnectionMock.h"
#include "IL91874.h"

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

typedef IL91874Minimal<DisplayConnectionMock> Mini;
typedef IL91874Full<DisplayConnectionMock> Full;

int main() {
    // ---- construction on the default 320 x 300 panel ---------------------------------------
    {
        static uint8_t bw[12000], red[12000];
        DisplayConnectionMock m;
        Mini chip(m, bw, red);
        check_true(chip.valid(), "init_valid");
        check_true(trace(m) == "R W0 C00 C61 C50", "init_sequence_reset_wait_psr_tres_cdi");
        check_true(bytesEq(m.events()[2].bytes, {0x1F}), "init_psr_0x1F");
        check_true(bytesEq(m.events()[3].bytes, {0x01, 0x40, 0x01, 0x2C}), "init_tres_320x300");
        check_true(bytesEq(m.events()[4].bytes, {0x97}), "init_cdi_0x97_kw");
        check_true(m.events()[1].timeoutMs == 30000, "init_busy_wait_uses_timeout");
        check_true(chip.width() == 320 && chip.height() == 300 && chip.has_red(), "init_geometry");
        check_true(bw[0] == 0xFF && bw[11999] == 0xFF && red[0] == 0x00, "init_clears_to_white");
        check_true(Mini::buffer_size(320, 300) == 12000, "buffer_size_320x300");
    }
    // ---- smaller panel: TRES -----------------------------------------------------------------
    {
        static uint8_t bw[40 * 240];
        DisplayConnectionMock m;
        Mini chip(m, bw, nullptr, 320, 240);
        check_true(chip.valid(), "tres_valid");
        const Event* t = findCommand(m, 0x61);
        check_true(t != nullptr && bytesEq(t->bytes, {0x01, 0x40, 0x00, 0xF0}), "tres_320x240_bytes");
        static uint8_t bw2[25 * 100];
        DisplayConnectionMock m2;
        Mini chip2(m2, bw2, nullptr, 200, 100);
        t = findCommand(m2, 0x61);
        check_true(chip2.valid() && t != nullptr && bytesEq(t->bytes, {0x00, 0xC8, 0x00, 0x64}), "tres_200x100_even_width");
        static uint8_t bw3[(250 + 7) / 8 * 10];
        DisplayConnectionMock m3;
        Mini chip3(m3, bw3, nullptr, 250, 10);
        check_true(chip3.valid() && Mini::buffer_size(250, 10) == 320, "width_250_not_multiple_of_8_valid");
    }
    // ---- invalid configurations --------------------------------------------------------------
    {
        uint8_t buf[64];
        DisplayConnectionMock m;
        Mini nobuf(m, nullptr);
        check_true(!nobuf.valid(), "null_buffer_invalid");
        Mini badw(m, buf, nullptr, 101, 8);
        check_true(!badw.valid(), "odd_width_invalid");
        Mini wide(m, buf, nullptr, 322, 8);
        check_true(!wide.valid(), "width_over_320_invalid");
        Mini tall(m, buf, nullptr, 16, 301);
        check_true(!tall.valid(), "height_over_300_invalid");
        Mini zero(m, buf, nullptr, 16, 0);
        check_true(!zero.valid(), "height_zero_invalid");
        check_true(!nobuf.show(), "invalid_show_false");
        check_true(!nobuf.sleep(), "invalid_sleep_false");
    }
    // ---- framebuffer mapping (16 x 8) ----------------------------------------------------------
    {
        uint8_t bw[16], red[16];
        DisplayConnectionMock m;
        Full chip(m, bw, red, 16, 8);
        chip.set_pixel(0, 0, Full::BLACK);
        check_true(bw[0] == 0x7F, "black_clears_bw_bit7_of_first_pixel");
        chip.set_pixel(9, 1, Full::RED);
        check_true((bw[3] & 0x40) == 0 && (red[3] & 0x40) == 0 && chip.get_pixel(9, 1) == Full::BLACK,
                   "red_is_black_in_kw_mode");
        chip.set_pixel(9, 1, Full::WHITE);
        check_true((bw[3] & 0x40) == 0x40, "white_sets_bw_bit");
        uint8_t before = bw[0];
        chip.set_pixel(-1, 0); chip.set_pixel(0, -1); chip.set_pixel(16, 0); chip.set_pixel(0, 8);
        check_true(bw[0] == before && chip.get_pixel(99, 99) == Full::BLACK, "out_of_range_ignored");
        chip.clear(Full::RED);
        check_true(bw[7] == 0x00 && red[7] == 0x00, "clear_red_is_black_in_kw_mode");
        check_true(chip.set_mode(Full::MODE_KWR), "set_mode_kwr_with_red_buffer");
        chip.clear();
        chip.set_pixel(9, 1, Full::RED);
        check_true((bw[3] & 0x40) == 0 && (red[3] & 0x40) == 0x40, "red_sets_red_clears_bw_in_kwr");
        chip.set_pixel(9, 1, Full::WHITE);
        check_true((bw[3] & 0x40) == 0x40 && (red[3] & 0x40) == 0, "white_sets_bw_clears_red");
        check_true(chip.get_pixel(0, 0) == Full::WHITE && chip.get_pixel(9, 1) == Full::WHITE, "get_pixel_roundtrip");
        chip.set_pixel(5, 5, Full::RED);
        check_true(chip.get_pixel(5, 5) == Full::RED, "get_pixel_red");
        chip.clear(Full::RED);
        check_true(bw[7] == 0x00 && red[7] == 0xFF, "clear_red_kwr");
        chip.clear(Full::BLACK);
        check_true(bw[0] == 0x00 && red[0] == 0x00, "clear_black");
        chip.clear();
        check_true(bw[15] == 0xFF && red[15] == 0x00, "clear_default_white");
    }
    // ---- no red buffer ---------------------------------------------------------------------------
    {
        uint8_t bw[16];
        DisplayConnectionMock m;
        Full chip(m, bw, nullptr, 16, 8);
        check_true(!chip.has_red(), "no_red_has_red_false");
        check_true(!chip.set_mode(Full::MODE_KWR), "set_mode_kwr_refused_without_red_buffer");
        chip.set_pixel(2, 2, Full::RED);
        check_true(chip.get_pixel(2, 2) == Full::BLACK, "red_drawn_as_black_without_red_buffer");
        size_t from = m.events().size();
        chip.show();
        check_true(trace(m, from) == "C10 D16 C13 D16 C04 W0 C12 W0 C02 W0", "show_sequence_kw_without_red_buffer");
    }
    // ---- show ------------------------------------------------------------------------------------
    {
        uint8_t bw[16], red[16];
        DisplayConnectionMock m;
        Mini chip(m, bw, red, 16, 8);
        chip.set_pixel(0, 0, Mini::BLACK);
        chip.set_pixel(15, 7, Mini::RED);
        size_t from = m.events().size();
        bool ok = chip.show();
        check_true(ok, "show_returns_true");
        check_true(trace(m, from) == "C10 D16 C13 D16 C04 W0 C12 W0 C02 W0", "show_sequence_dtm1_dtm2_pon_drf_pof");
        const std::vector<Event>& ev = m.events();
        check_true(ev[from + 1].bytes[0] == 0x80 && ev[from + 1].bytes[15] == 0x01, "show_kw_dtm1_is_old_not_new");
        check_true(ev[from + 3].bytes[0] == 0x7F && ev[from + 3].bytes[15] == 0xFE, "show_kw_dtm2_is_new");
        check_true(ev[from + 5].timeoutMs == 30000 && !ev[from + 5].busyActiveHigh, "show_waits_busy_n_low_active");
    }
    {
        uint8_t bw[16], red[16];
        DisplayConnectionMock m;
        Full chip(m, bw, red, 16, 8);
        chip.set_mode(Full::MODE_KWR);
        chip.set_pixel(0, 0, Full::RED);
        size_t from = m.events().size();
        chip.show();
        const std::vector<Event>& ev = m.events();
        check_true(trace(m, from) == "C10 D16 C13 D16 C04 W0 C12 W0 C02 W0", "show_kwr_sequence");
        check_true(ev[from + 1].bytes[0] == 0x7F, "show_kwr_dtm1_is_bw_plane");
        check_true(ev[from + 3].bytes[0] == 0x80, "show_kwr_dtm2_is_red_plane");
    }
    // ---- BUSY timeout ----------------------------------------------------------------------------
    {
        uint8_t bw[16];
        DisplayConnectionMock m;
        Mini chip(m, bw, nullptr, 16, 8);
        m.setReady(false);
        check_true(!chip.show(), "show_false_on_busy_timeout");
        check_true(!chip.valid(), "timeout_marks_invalid");
        DisplayConnectionMock m2;
        m2.setReady(false);
        Mini dead(m2, bw, nullptr, 16, 8);
        check_true(!dead.valid(), "init_busy_timeout_invalid");
    }
    // ---- sleep / wake --------------------------------------------------------------------------------
    {
        uint8_t bw[16];
        DisplayConnectionMock m;
        Full chip(m, bw, nullptr, 16, 8);
        size_t from = m.events().size();
        check_true(chip.sleep(), "sleep_true");
        check_true(trace(m, from) == "C07", "sleep_sends_dslp_without_pof_when_off");
        check_true(bytesEq(m.events()[from].bytes, {0xA5}), "sleep_check_code_a5");
        from = m.events().size();
        check_true(chip.show(), "show_after_sleep");
        check_true(trace(m, from).rfind("R W0 C00", 0) == 0, "show_after_sleep_wakes_first");
        from = m.events().size();
        chip.sleep();
        from = m.events().size();
        check_true(chip.wake(), "wake_true");
        check_true(trace(m, from).find("R W0 C00") == 0, "wake_resets_and_reinitialises");
    }
    // ---- data chunking --------------------------------------------------------------------------------
    {
        uint8_t bw[16], red[16];
        DisplayConnectionMock m;
        Full chip(m, bw, red, 16, 8);
        chip.set_data_chunk(4);
        size_t from = m.events().size();
        chip.show();
        check_true(trace(m, from) == "C10 D16 C13 D4 D4 D4 D4 C04 W0 C12 W0 C02 W0", "chunked_new_plane_transfer_kw");
        chip.set_mode(Full::MODE_KWR);
        from = m.events().size();
        chip.show();
        check_true(trace(m, from) == "C10 D4 D4 D4 D4 C13 D4 D4 D4 D4 C04 W0 C12 W0 C02 W0", "chunked_pixel_transfers_kwr");
    }
    // ---- Full: settings -----------------------------------------------------------------------------
    {
        uint8_t bw[16];
        DisplayConnectionMock m;
        Full chip(m, bw, nullptr, 16, 8);
        auto last = [&](uint8_t cmd) {
            const Event* r = nullptr;
            for (size_t i = 0; i < m.events().size(); i++)
                if (m.events()[i].kind == Event::kCommand && m.events()[i].cmd == cmd) r = &m.events()[i];
            return r;
        };
        chip.set_flip(true, false);
        check_true(bytesEq(last(0x00)->bytes, {0x1B}), "flip_horizontal_clears_shl");
        chip.set_flip(false, true);
        check_true(bytesEq(last(0x00)->bytes, {0x17}), "flip_vertical_clears_ud");
        chip.set_flip(true, true);
        check_true(bytesEq(last(0x00)->bytes, {0x13}), "flip_both");
        chip.set_flip(false, false);
        check_true(bytesEq(last(0x00)->bytes, {0x1F}), "flip_none_restores");
        check_true(chip.set_mode(Full::MODE_KW), "set_mode_kw_true");
        check_true(bytesEq(last(0x00)->bytes, {0x1F}) && bytesEq(last(0x50)->bytes, {0x97}), "mode_kw_sets_bwr_and_cdi");

        chip.set_power(10.0f, -10.0f, 3.0f, 16.0f);
        check_true(bytesEq(last(0x01)->bytes, {0x03, 0x00, 0x26, 0x26, 0x03}), "power_layout_defaults");
        chip.set_power(15.0f, 5.0f, 12.0f, 13.0f);
        check_true(bytesEq(last(0x01)->bytes, {0x03, 0x03, 0x2B, 0x0D, 0x2B}), "power_clamps_and_vgh");
        chip.set_power(10.0f, 10.0f, 10.0f, 15.0f);
        check_true(bytesEq(last(0x01)->bytes, {0x03, 0x01, 0x26, 0x26, 0x26}), "power_gate_15v");
        chip.set_vcom_dc(-1.50f);
        check_true(bytesEq(last(0x82)->bytes, {0x1C}), "vcom_dc_minus_1_5");
        chip.set_vcom_dc(0.0f);
        check_true(bytesEq(last(0x82)->bytes, {0x00}), "vcom_dc_clamps_low");
        chip.set_vcom_dc(-9.0f);
        check_true(bytesEq(last(0x82)->bytes, {0x3A}), "vcom_dc_clamps_high");
        chip.set_osc(0, 60);
        check_true(bytesEq(last(0x30)->bytes, {0x3C}), "osc_por_value");
        chip.set_osc(2, 63);
        check_true(bytesEq(last(0x30)->bytes, {0xBF}), "osc_div2_f63");
        chip.set_power(11.0f, 11.0f, -3.0f);
        check_true(bytesEq(last(0x01)->bytes, {0x03, 0x00, 0x2B, 0x2B, 0x43}), "power_negative_vshr_sign_bit");
        chip.set_power_off_delays(5, 10, 40);
        check_true(bytesEq(last(0x03)->bytes, {0x07}), "power_off_delays_codes");
        chip.set_soft_start(0x17, 0x27, 0x07);
        check_true(bytesEq(last(0x06)->bytes, {0x17, 0x27, 0x07}), "soft_start");
        chip.set_interval(7);
        check_true(bytesEq(last(0x50)->bytes, {0x97}), "interval_default");
        chip.set_interval(0x0F, 0, 0);
        check_true(bytesEq(last(0x50)->bytes, {0x0F}), "interval_custom");
        chip.set_temperature_sensor(true, -3);
        check_true(last(0x41) == nullptr, "temperature_sensor_not_sent_before_pon");

        uint8_t lut[42] = {0};
        check_true(chip.write_lut(2, lut, 42), "write_lut_true");
        check_true(last(0x22)->bytes.size() == 42, "lut_length");
        check_true(bytesEq(last(0x00)->bytes, {0x3F}), "lut_sets_reg_bit");
        check_true(!chip.write_lut(5, lut, 42), "write_lut_table_out_of_range_false");
        check_true(!chip.write_lut(0, lut, 42), "write_lut_vcom_needs_44_bytes");
        uint8_t lutc[44] = {0};
        check_true(chip.write_lut(0, lutc, 44) && last(0x20)->bytes.size() == 44, "write_lut_vcom_44_bytes");
        chip.send_command(0x05);
        check_true(last(0x05) != nullptr, "send_command_raw");
    }
    // ---- Full: set_mode with a red buffer -----------------------------------------------------------
    {
        uint8_t bw[16], red[16];
        DisplayConnectionMock m;
        Full chip(m, bw, red, 16, 8);
        size_t from = m.events().size();
        check_true(chip.set_mode(Full::MODE_KWR), "set_mode_kwr_true");
        check_true(trace(m, from) == "C00 C50", "set_mode_kwr_sequence");
        check_true(bytesEq(m.events()[from].bytes, {0x0F}) && bytesEq(m.events()[from + 1].bytes, {0xD7}),
                   "set_mode_kwr_psr_and_cdi");
    }
    // ---- Full: partial window -----------------------------------------------------------------------
    {
        uint8_t bw[16], red[16];
        DisplayConnectionMock m;
        Full chip(m, bw, red, 16, 8);
        size_t from = m.events().size();
        bool ok = chip.show_region(3, 2, 6, 3);
        check_true(ok, "show_region_true");
        check_true(trace(m, from) == "C04 W0 C14 D2 D2 D2 C15 D2 D2 D2 C16 W0 C02 W0", "show_region_sequence");
        const Event* pd = findCommand(m, 0x14, from);
        check_true(pd != nullptr && bytesEq(pd->bytes, {0x00, 0x00, 0x00, 0x02, 0x00, 0x10, 0x00, 0x03}),
                   "show_region_pdtm1_window_widened_to_8_pixels");
        const Event* pr = findCommand(m, 0x16, from);
        check_true(pr != nullptr && bytesEq(pr->bytes, {0x00, 0x00, 0x00, 0x02, 0x00, 0x10, 0x00, 0x03}),
                   "show_region_pdrf_window");
        from = m.events().size();
        chip.show_region(0, 0, 8, 1, true);
        pr = findCommand(m, 0x16, from);
        check_true(pr != nullptr && bytesEq(pr->bytes, {0x80, 0x00, 0x00, 0x00, 0x00, 0x08, 0x00, 0x01}),
                   "show_region_dfv_en_bit");
        check_true(!chip.show_region(0, 0, 0, 5), "show_region_empty_false");
        check_true(!chip.show_region(40, 0, 4, 4), "show_region_outside_false");
        // TSE is sent after PON
        uint8_t bw2[16];
        DisplayConnectionMock m2;
        Full c2(m2, bw2, nullptr, 16, 8);
        c2.set_temperature_sensor(true, -3);
        from = m2.events().size();
        c2.show();
        check_true(trace(m2, from) == "C10 D16 C13 D16 C04 W0 C41 C12 W0 C02 W0", "tse_sent_right_after_pon");
        const Event* tse = findCommand(m2, 0x41, from);
        check_true(tse != nullptr && bytesEq(tse->bytes, {0x8B}), "tse_external_offset_minus_3");
    }
    // ---- Full: reads ----------------------------------------------------------------------------------
    {
        uint8_t bw[16];
        DisplayConnectionMock m(DisplayWireMode::kHalfDuplexPin);
        Full chip(m, bw, nullptr, 16, 8);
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
        check_true(chip.read_temperature(&temp) && temp == -25, "read_temperature_signed");
        check_true(trace(m, from) == "C04 W0 C40 r2 C02 W0", "read_temperature_powers_on_around_the_read");

        uint8_t chipRev = 0;
        const uint8_t revb[] = {0x2A};
        m.queueRead(revb, 1);
        check_true(chip.read_revision(&chipRev) && chipRev == 0x2A, "read_revision");

        float v = 0;
        const uint8_t vv[] = {0x1C};
        m.queueRead(vv, 1);
        check_true(chip.read_vcom(&v) && v < -1.49f && v > -1.51f, "read_vcom_volts");

        bool low = true;
        const uint8_t lp1[] = {0x01};
        m.queueRead(lp1, 1);
        check_true(chip.read_low_power(&low) && !low, "read_low_power_normal");
        const uint8_t lp0[] = {0x00};
        m.queueRead(lp0, 1);
        check_true(chip.read_low_power(&low) && low, "read_low_power_low");

        uint8_t otp[2] = {0, 0};
        const uint8_t rot[] = {0xFF, 0xA5, 0x12};
        m.queueRead(rot, 3);
        check_true(chip.read_otp(otp, 2) && otp[0] == 0xA5 && otp[1] == 0x12, "read_otp_drops_dummy");

        DisplayConnectionMock simplex;
        Full s(simplex, bw, nullptr, 16, 8);
        check_true(!s.read_status(&st), "read_fails_in_simplex");
    }
    // ---- drawing ---------------------------------------------------------------------------------------
    {
        uint8_t bw[40 * 10], red[40 * 10];
        DisplayConnectionMock m;
        Full chip(m, bw, red, 40, 10);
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
        chip.draw_rect(10, 1, 3, 3, Full::RED, true);
        check_true(chip.get_pixel(11, 2) == Full::RED && chip.get_pixel(12, 3) == Full::RED
                   && chip.get_pixel(13, 3) == Full::WHITE && chip.get_pixel(9, 1) == Full::WHITE, "rect_filled");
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
