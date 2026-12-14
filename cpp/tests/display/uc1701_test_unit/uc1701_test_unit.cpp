#include <stdio.h>
#include <string.h>
#include <vector>
#include "DisplayConnectionMock.h"
#include "UC1701.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

typedef std::vector<uint8_t> Bytes;
typedef DisplayConnectionMock::Event Event;

static Bytes cmds(const DisplayConnectionMock& c, size_t from = 0) {
    Bytes out;
    for (size_t i = from; i < c.events().size(); i++)
        if (c.events()[i].kind == Event::kCommand) out.push_back(c.events()[i].cmd);
    return out;
}

static std::vector<Bytes> datas(const DisplayConnectionMock& c, size_t from = 0) {
    std::vector<Bytes> out;
    for (size_t i = from; i < c.events().size(); i++)
        if (c.events()[i].kind == Event::kData) out.push_back(c.events()[i].bytes);
    return out;
}

static Bytes head(const Bytes& b, size_t n) {
    return b.size() < n ? b : Bytes(b.begin(), b.begin() + static_cast<long>(n));
}

int main() {
    // ---- UC1701 -----------------------------------------------------------------------
    DisplayConnectionMock c;
    UC1701Minimal<DisplayConnectionMock> lcd(c);
    const Bytes setup = {0xAE, 0xA2, 0xA1, 0xC0, 0x40, 0xA6, 0xA4, 0x27, 0x81, 16, 0xFA, 0x90};
    check_true(lcd.valid() && lcd.width() == 102 && lcd.height() == 64, "uc_geometry_102x64");
    check_true(c.events()[0].kind == Event::kReset, "uc_reset_first");
    Bytes all = cmds(c);
    check_true(head(all, 12) == setup, "uc_setup_stream");
    check_true(all[12] == 0x2C && all[13] == 0x2E && all[14] == 0x2F, "uc_power_sequence");
    check_true(datas(c).size() == 9 && datas(c)[0] == Bytes(132, 0), "uc_clear_data");
    check_true(all.back() == 0xAF, "uc_display_on_last");
    size_t n0 = c.events().size();
    lcd.set_pixel(101, 63);
    lcd.show();
    check_true(head(cmds(c, n0), 3) == Bytes({0xB0, 0x10, 0x00}), "uc_show_column_0_reversed");
    std::vector<Bytes> d = datas(c, n0);
    check_true(d.size() == 8 && d[0].size() == 102 && d[7][101] == 0x80, "uc_show_data");

    DisplayConnectionMock o;
    UC1701Minimal<DisplayConnectionMock> top(o, 102, 64, 30, 9, 7, 16, false, true);
    n0 = o.events().size();
    top.show();
    check_true(head(cmds(o, n0), 3) == Bytes({0xB0, 0x11, 0x0E}), "uc_12_oclock_column_30");

    DisplayConnectionMock x;
    check_true(!UC1701Minimal<DisplayConnectionMock>(x, 102, 64, 30, 9, 7, 38).valid(), "uc_vlcd_limit_7");
    check_true(!UC1701Minimal<DisplayConnectionMock>(x, 102, 64, 30, 9, 6, 49).valid(), "uc_vlcd_limit_6");
    check_true(!UC1701Minimal<DisplayConnectionMock>(x, 102, 64, 30, 9, 5, 63).valid(), "uc_vlcd_limit_5");
    check_true(UC1701Minimal<DisplayConnectionMock>(x, 102, 64, 30, 9, 4, 63).valid(), "uc_ratio4_unlimited");
    check_true(!UC1701Minimal<DisplayConnectionMock>(x, 102, 64, 30, 9, 8, 16).valid(), "uc_invalid_ratio");
    check_true(!UC1701Minimal<DisplayConnectionMock>(x, 102, 64, 31).valid(), "uc_invalid_offset");

    DisplayConnectionMock f;
    UC1701Full<DisplayConnectionMock> full(f);
    n0 = f.events().size();
    check_true(full.set_contrast(37) && !full.set_contrast(38), "uc_contrast_limit");
    check_true(cmds(f, n0) == Bytes({0x81, 37}), "uc_contrast_bytes");
    n0 = f.events().size();
    check_true(full.set_resistor_ratio(6) && !full.set_resistor_ratio(8), "uc_ratio");
    check_true(cmds(f, n0) == Bytes({0x26}), "uc_ratio_bytes");
    full.set_contrast(48);
    check_true(!full.set_resistor_ratio(7), "uc_ratio_7_rejected_at_48");
    n0 = f.events().size();
    check_true(full.set_temp_compensation(-0.11f) && full.set_temp_compensation(-0.05f)
               && !full.set_temp_compensation(-0.1f) && !full.set_temp_compensation(0.0f), "uc_temp_args");
    check_true(cmds(f, n0) == Bytes({0xFA, 0x90, 0xFA, 0x10}), "uc_temp_bytes");
    n0 = f.events().size();
    full.sleep();
    full.wake();
    check_true(cmds(f, n0) == Bytes({0xAE, 0xA5, 0xA4, 0xAF}), "uc_sleep_wake");
    n0 = f.events().size();
    full.refresh();
    Bytes r = cmds(f, n0);
    check_true(head(r, 13) == Bytes({0xE2, 0xA2, 0xA1, 0xC0, 0x40, 0xA6, 0xA4, 0x26, 0x81, 48, 0xFA, 0x10, 0x2F}),
               "uc_refresh_settings");
    check_true(r.back() == 0xAF, "uc_refresh_display_on");

    // ---- NT7534 -----------------------------------------------------------------------
    DisplayConnectionMock nc;
    NT7534Minimal<DisplayConnectionMock> nt(nc);
    all = cmds(nc);
    check_true(nt.width() == 128 && head(all, 13) == Bytes({0xAE, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0x24, 0x81, 32,
                                                           0x2C, 0x2E, 0x2F}), "nt_setup_and_power");
    check_true(NT7534Minimal<DisplayConnectionMock>(x, 128, 64, 0, 9, 7, 63).valid(), "nt_no_vlcd_limit");

    DisplayConnectionMock nf;
    NT7534Full<DisplayConnectionMock> nfull(nf);
    n0 = nf.events().size();
    check_true(nfull.set_n_line(13) && !nfull.set_n_line(33), "nt_n_line_args");
    check_true(cmds(nf, n0) == Bytes({0x85, 12}), "nt_n_line_on");
    check_true(nfull.set_resistor_ratio(5), "nt_ratio");
    n0 = nf.events().size();
    nfull.refresh();
    r = cmds(nf, n0);
    check_true(head(r, 13) == Bytes({0xE2, 0xA2, 0xA0, 0xC8, 0x40, 0xA6, 0xA4, 0x25, 0x81, 32, 0x85, 12, 0x2F}),
               "nt_refresh");
    n0 = nf.events().size();
    nfull.set_n_line(0);
    check_true(cmds(nf, n0) == Bytes({0x84}), "nt_n_line_off");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed ? 1 : 0;
}
