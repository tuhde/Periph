#include <stdio.h>
#include <vector>
#include "I2CConnectionMock.h"
#include "DisplayConnectionMock.h"
#include "SH1107.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

typedef std::vector<uint8_t> Bytes;

static bool eq(const Bytes& a, std::initializer_list<uint8_t> b) {
    return a == Bytes(b);
}

static size_t mark(const I2CConnectionMock& c) { return c.writes().size(); }
static const Bytes& last(const I2CConnectionMock& c) { return c.writes().back(); }

int main() {
    // ---- Minimal: initialization (I²C) ------------------------------------------------
    I2CConnectionMock c;
    SH1107Minimal lcd(c);
    check_true(lcd.valid() && lcd.width() == 128 && lcd.height() == 128, "geometry_128x128");
    check_true(eq(c.writes()[0], {0x00, 0xAE, 0xD5, 0x50, 0xA8, 0x7F, 0xD3, 0x00, 0xDC, 0x00, 0xA0, 0xC0,
                                  0x81, 0x80, 0xD9, 0x22, 0xDB, 0x35, 0x20, 0xA4, 0xA6}), "init_setup_stream");
    check_true(eq(c.writes()[1], {0x00, 0xAD, 0x81}), "init_dcdc_on");
    check_true(eq(c.writes()[2], {0x00, 0xB0, 0x00, 0x10}), "init_clear_page0_address");
    bool chunks_ok = true;
    size_t expect[5] = {31, 31, 31, 31, 4};
    for (size_t i = 0; i < 5; i++) {
        const Bytes& w = c.writes()[3 + i];
        if (w[0] != 0x40 || w.size() - 1 != expect[i]) chunks_ok = false;
        for (size_t k = 1; k < w.size(); k++) if (w[k] != 0) chunks_ok = false;
    }
    check_true(chunks_ok, "init_clear_data_chunks_31x4_4");
    check_true(c.writes().size() == 2 + 16 * 6 + 1, "init_clears_16_pages");
    check_true(eq(c.writes()[2 + 15 * 6], {0x00, 0xBF, 0x00, 0x10}), "init_page15_address");
    check_true(eq(last(c), {0x00, 0xAF}), "init_display_on_last");

    // ---- Minimal: pixels and show -----------------------------------------------------
    size_t n0 = mark(c);
    lcd.set_pixel(3, 10);
    lcd.set_pixel(127, 127);
    lcd.set_pixel(128, 0);      // out of range, ignored
    lcd.set_pixel(-1, 5);
    check_true(mark(c) == n0, "set_pixel_framebuffer_only");
    lcd.show();
    check_true(c.writes().size() - n0 == 96, "show_16_pages_6_writes");
    check_true(eq(c.writes()[n0 + 6], {0x00, 0xB1, 0x00, 0x10}), "show_page1_address");
    check_true(c.writes()[n0 + 7][1 + 3] == 0x04, "show_pixel_page1_col3_bit2");
    check_true(c.writes()[n0 + 95].back() == 0x80, "show_pixel_page15_col127_bit7");
    lcd.set_pixel(3, 10, false);
    lcd.clear();
    n0 = mark(c);
    lcd.show();
    bool zero = true;
    for (size_t i = n0; i < c.writes().size(); i++)
        if (c.writes()[i][0] == 0x40) for (size_t k = 1; k < c.writes()[i].size(); k++) if (c.writes()[i][k]) zero = false;
    check_true(zero, "clear_zeroes_framebuffer");

    // ---- Minimal: options and validation ----------------------------------------------
    I2CConnectionMock o;
    SH1107Minimal ext(o, 128, 64, false);
    check_true(eq(o.writes()[1], {0x00, 0xAD, 0x80}), "external_dcdc_stream");
    check_true(o.writes()[0][4] == 0xA8 && o.writes()[0][5] == 0x3F, "custom_height_multiplex");
    I2CConnectionMock bad;
    check_true(!SH1107Minimal(bad, 129, 128).valid(), "invalid_width");
    check_true(!SH1107Minimal(bad, 128, 60).valid(), "invalid_height_multiple");
    check_true(!SH1107Minimal(bad, 128, 136).valid(), "invalid_height_max");
    check_true(bad.writes().empty(), "invalid_arguments_no_bus_traffic");

    // ---- Full -------------------------------------------------------------------------
    I2CConnectionMock fc;
    SH1107Full full(fc);
    full.set_contrast(0x55);
    check_true(eq(last(fc), {0x00, 0x81, 0x55}), "set_contrast");
    full.set_display(false);
    check_true(eq(last(fc), {0x00, 0xAE}), "display_off");
    full.set_display(true);
    check_true(eq(last(fc), {0x00, 0xAF}), "display_on");
    full.sleep();
    check_true(eq(last(fc), {0x00, 0xAE}), "sleep");
    full.wake();
    check_true(eq(last(fc), {0x00, 0xAF}), "wake");
    full.set_invert(true);
    check_true(eq(last(fc), {0x00, 0xA7}), "invert_on");
    full.set_invert(false);
    check_true(eq(last(fc), {0x00, 0xA6}), "invert_off");
    full.set_all_on(true);
    check_true(eq(last(fc), {0x00, 0xA5}), "all_on");
    full.set_all_on(false);
    check_true(eq(last(fc), {0x00, 0xA4}), "all_on_off");
    full.set_flip(true, true);
    check_true(eq(last(fc), {0x00, 0xA1, 0xC8}), "flip_both");
    full.set_flip(false, true);
    check_true(eq(last(fc), {0x00, 0xA0, 0xC8}), "flip_vertical_only");
    full.set_flip(false, false);
    check_true(eq(last(fc), {0x00, 0xA0, 0xC0}), "flip_none");
    full.set_start_line(100);
    check_true(eq(last(fc), {0x00, 0xDC, 100}), "start_line_100");
    full.set_display_offset(90);
    check_true(eq(last(fc), {0x00, 0xD3, 90}), "display_offset");
    full.set_multiplex(128);
    check_true(eq(last(fc), {0x00, 0xA8, 127}), "multiplex_128");
    full.set_clock(3, 8);
    check_true(eq(last(fc), {0x00, 0xD5, 0x82}), "clock");
    full.set_precharge(2, 5);
    check_true(eq(last(fc), {0x00, 0xD9, 0x52}), "precharge");
    full.set_vcom_deselect(0x40);
    check_true(eq(last(fc), {0x00, 0xDB, 0x40}), "vcom");
    full.set_dcdc(false);
    check_true(eq(last(fc), {0x00, 0xAD, 0x80}), "dcdc_off");
    full.set_dcdc(true);
    check_true(eq(last(fc), {0x00, 0xAD, 0x81}), "dcdc_on");
    full.set_dcdc(true, 5);
    check_true(eq(last(fc), {0x00, 0xAD, 0x8B}), "dcdc_on_freq_5");
    check_true(!full.set_dcdc(true, 8), "dcdc_freq_range");
    full.set_addressing_mode(true);
    check_true(eq(last(fc), {0x00, 0x21}), "addressing_vertical");
    size_t n1 = mark(fc);
    full.set_pixel(2, 9);
    full.show();
    check_true(fc.writes().size() - n1 == 128 * 2, "show_vertical_per_column_2_writes_128");
    check_true(eq(fc.writes()[n1 + 4], {0x00, 0xB0, 0x02, 0x10}), "show_vertical_column2_address");
    check_true(fc.writes()[n1 + 5][1 + 1] == 0x02 && fc.writes()[n1 + 5].size() == 17, "show_vertical_column2_page1_bit1");
    full.set_addressing_mode(false);
    check_true(eq(last(fc), {0x00, 0x20}), "addressing_page");
    const uint8_t raw[2] = {0xE3, 0xE3};
    full.send_command(raw, 2);
    check_true(eq(last(fc), {0x00, 0xE3, 0xE3}), "send_command_raw");

    n0 = mark(fc);
    full.show_page(2);
    check_true(eq(fc.writes()[n0], {0x00, 0xB2, 0x00, 0x10}) && fc.writes().size() - n0 == 6, "show_page_2");
    full.show_page(16);
    check_true(fc.writes().size() - n0 == 6, "show_page_out_of_range_ignored");

    // ---- framebuffer drawing ----------------------------------------------------------
    full.fill(true);
    check_true(full.get_pixel(0, 0) && full.get_pixel(127, 127), "fill_on");
    full.fill(false);
    check_true(!full.get_pixel(0, 0) && !full.get_pixel(127, 127), "fill_off");
    check_true(!full.get_pixel(-1, 0) && !full.get_pixel(0, 128), "get_pixel_out_of_range_false");
    full.draw_line(0, 0, 9, 9);
    check_true(full.get_pixel(0, 0) && full.get_pixel(5, 5) && full.get_pixel(9, 9) && !full.get_pixel(5, 6), "draw_line_diagonal");
    full.fill(false);
    full.draw_rect(10, 20, 5, 4);
    check_true(full.get_pixel(10, 20) && full.get_pixel(14, 23) && full.get_pixel(12, 20) && !full.get_pixel(12, 21), "draw_rect_outline");
    full.fill(false);
    full.draw_rect(10, 20, 3, 3, true, true);
    check_true(full.get_pixel(11, 21) && full.get_pixel(12, 22) && !full.get_pixel(13, 22), "draw_rect_filled");
    full.fill(false);
    const uint8_t bmp[4] = {0xFF, 0x0F, 0x01, 0x80};
    check_true(full.blit(4, 8, bmp, 4, 2), "blit_returns_true");
    check_true(full.get_pixel(4, 8) && full.get_pixel(4, 15) && full.get_pixel(5, 8) && !full.get_pixel(5, 12) &&
               full.get_pixel(5, 11) && full.get_pixel(4, 16) && full.get_pixel(5, 23) && !full.get_pixel(4, 17), "blit_two_page_rows");
    check_true(!full.blit(4, 3, bmp, 2), "blit_unaligned_y_rejected");

    // ---- reads (I²C) ------------------------------------------------------------------
    I2CConnectionMock rc;
    SH1107Full chip(rc);
    rc.queueRead({0x47});
    uint8_t status = 0;
    check_true(chip.read_status(status) && status == 0x47, "read_status_value");
    check_true(eq(last(rc), {0x00}), "read_status_writes_command_control_byte");
    rc.queueRead({0xEE, 0x11, 0x22, 0x33});
    size_t k = mark(rc);
    uint8_t ram[3] = {0, 0, 0};
    check_true(chip.read_page(2, 5, ram, 3) && ram[0] == 0x11 && ram[1] == 0x22 && ram[2] == 0x33, "read_page_discards_dummy");
    check_true(eq(rc.writes()[k], {0x00, 0xB2, 0x05, 0x10}), "read_page_sets_address");
    check_true(eq(rc.writes()[k + 1], {0x40}), "read_page_data_control_byte");

    // ---- SPI --------------------------------------------------------------------------
    DisplayConnectionMock sm;
    SH1107SpiMinimal<DisplayConnectionMock> spi(sm);
    Bytes cmds;
    size_t datas = 0;
    bool data_ok = true;
    for (const auto& e : sm.events()) {
        if (e.kind == DisplayConnectionMock::Event::kCommand) cmds.push_back(e.cmd);
        if (e.kind == DisplayConnectionMock::Event::kData) { datas++; if (e.bytes.size() != 128) data_ok = false; }
    }
    check_true(sm.events()[0].kind == DisplayConnectionMock::Event::kReset, "spi_reset_first");
    check_true(cmds.size() >= 22 && cmds[0] == 0xAE && cmds[19] == 0xA6 && cmds[20] == 0xAD && cmds[21] == 0x81, "spi_setup_and_dcdc");
    check_true(cmds.back() == 0xAF, "spi_display_on_last_command");
    check_true(datas == 16 && data_ok, "spi_init_clear_16_pages_128_bytes");
    size_t e0 = sm.events().size();
    spi.set_pixel(5, 0);
    spi.show();
    check_true(sm.events()[e0].cmd == 0xB0 && sm.events()[e0 + 1].cmd == 0x00 && sm.events()[e0 + 2].cmd == 0x10, "spi_show_page0_address");
    check_true(sm.events()[e0 + 3].kind == DisplayConnectionMock::Event::kData && sm.events()[e0 + 3].bytes.size() == 128 &&
               sm.events()[e0 + 3].bytes[5] == 1, "spi_show_page_data_128_bytes");
    DisplayConnectionMock sm2;
    SH1107SpiFull<DisplayConnectionMock> sf(sm2);
    uint8_t st = 0xFF, rb[1];
    check_true(!sf.read_status(st) && !sf.read_page(0, 0, rb, 1), "spi_reads_unsupported");
    sf.set_contrast(0x20);
    const auto& ev = sm2.events();
    check_true(ev[ev.size() - 2].cmd == 0x81 && ev[ev.size() - 1].cmd == 0x20, "spi_full_contrast");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
