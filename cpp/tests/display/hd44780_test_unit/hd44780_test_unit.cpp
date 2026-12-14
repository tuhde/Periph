#include <stdio.h>
#include <string>
#include <vector>
#include "I2CConnectionMock.h"
#include "CharLcdConnectionMock.h"
#include "PCF8574CharLcdConnection.h"
#include "ParallelCharLcdConnection.h"
#include "I2CCharLcdConnection.h"
#include "HD44780.h"

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

typedef std::vector<uint8_t> Bytes;
typedef CharLcdConnectionMock Mock;
typedef std::vector<Mock::Event> Events;

static Events cmds(std::initializer_list<uint8_t> v) {
    Events out;
    for (uint8_t b : v) out.push_back({Mock::INSTRUCTION, b});
    return out;
}

static Events datas(std::initializer_list<uint8_t> v) {
    Events out;
    for (uint8_t b : v) out.push_back({Mock::DATA, b});
    return out;
}

static Events operator+(Events a, const Events& b) {
    a.insert(a.end(), b.begin(), b.end());
    return a;
}

static Bytes values(const Events& events) {
    Bytes out;
    for (const Mock::Event& e : events) out.push_back(static_cast<uint8_t>(e.value));
    return out;
}

/// PCF8574 link and parallel link with their delays logged instead of slept.
static std::vector<std::string> pinLog;

static void logDelay(const char* unit, uint32_t n) { pinLog.push_back(unit + std::to_string(n)); }

class TestExpanderLink : public PCF8574CharLcdConnection {
public:
    using PCF8574CharLcdConnection::PCF8574CharLcdConnection;
    void delay_us(uint32_t us) override { logDelay("us", us); }
    void delay_ms(uint32_t ms) override { logDelay("ms", ms); }
};

class TestParallelLink : public ParallelCharLcdConnection {
public:
    using ParallelCharLcdConnection::ParallelCharLcdConnection;
    void delay_us(uint32_t us) override { logDelay("us", us); }
    void delay_ms(uint32_t ms) override { logDelay("ms", ms); }
};

class Pin : public OutputPin {
public:
    explicit Pin(const char* name) : _name(name) {}
    void set(bool high) override {
        level = high;
        pinLog.push_back(std::string(_name) + (high ? "=1" : "=0"));
    }
    bool level = false;

private:
    const char* _name;
};

/// (RS, nibble) on every falling edge of E, as RS << 4 | nibble.
static Bytes latched() {
    Bytes out;
    bool e = false, rs = false, d[4] = {false, false, false, false};
    for (const std::string& entry : pinLog) {
        if (entry.size() < 3 || entry[entry.size() - 2] != '=') continue;
        const bool level = entry.back() == '1';
        const std::string name = entry.substr(0, entry.size() - 2);
        if (name == "e") {
            if (e && !level) out.push_back(static_cast<uint8_t>(rs << 4 | d[3] << 3 | d[2] << 2 | d[1] << 1 | d[0]));
            e = level;
        } else if (name == "rs") {
            rs = level;
        } else if (name[0] == 'd') {
            d[name[1] - '4'] = level;
        }
    }
    return out;
}

int main() {
    // --- initialisation ---------------------------------------------------------------
    Mock c;
    HD44780Minimal lcd(c);
    check_true(lcd.valid() && c.writes() == cmds({0x28, 0x08, 0x01, 0x06, 0x0C}), "init_writes");
    check_true(c.events == Events{{Mock::RESET_IF, 0}, {Mock::BACKLIGHT, 1},
                                  {Mock::INSTRUCTION, 0x28}, {Mock::DELAY_US, 100},
                                  {Mock::INSTRUCTION, 0x08}, {Mock::DELAY_US, 100},
                                  {Mock::INSTRUCTION, 0x01}, {Mock::DELAY_MS, 10},
                                  {Mock::INSTRUCTION, 0x06}, {Mock::DELAY_US, 100},
                                  {Mock::INSTRUCTION, 0x0C}, {Mock::DELAY_US, 100}},
               "init_order_and_waits");
    {
        Mock m(8);
        HD44780Minimal other(m);
        check_true(m.writes()[0].value == 0x38, "init_8bit_function_set");
    }
    {
        Mock m;
        HD44780Minimal other(m, 8, 1);
        check_true(m.writes()[0].value == 0x20, "init_one_line");
    }
    {
        Mock m;
        HD44780Full other(m, 16, 1, HD44780Minimal::ROM_A00, true);
        check_true(m.writes()[0].value == 0x24, "init_tall_font");
    }
    {
        Mock m;
        HD44780Full other(m, 16, 2, HD44780Minimal::ROM_A00, true);
        check_true(m.writes()[0].value == 0x28, "tall_font_ignored_with_2_rows");
    }
    {
        Mock m;
        HD44780Minimal rows(m, 16, 3), size(m, 40, 4), rom(m, 16, 2, 9);
        rows.write("x");
        rows.clear();
        check_true(!rows.valid() && !size.valid() && !rom.valid() && m.events.empty(), "bad_arguments");
    }

    // --- cursor and text ----------------------------------------------------------------
    {
        Mock m;
        HD44780Full big(m, 20, 4);
        const uint8_t starts[4] = {0x00, 0x40, 0x14, 0x54};
        bool ok = true;
        for (int row = 0; row < 4; row++) {
            big.set_cursor(2, row);
            ok = ok && m.writes().back().value == static_cast<uint32_t>(0x80 | (starts[row] + 2));
        }
        check_true(ok, "set_cursor_rows");
        m.events.clear();
        big.set_cursor(20, 0);
        big.set_cursor(0, 4);
        big.set_cursor(-1, 0);
        check_true(m.events.empty(), "set_cursor_out_of_range");
        big.clear();
        check_true(m.events == Events{{Mock::INSTRUCTION, 1}, {Mock::DELAY_MS, 5}}, "clear");
        m.events.clear();
        big.home();
        check_true(m.events == Events{{Mock::INSTRUCTION, 2}, {Mock::DELAY_MS, 5}}, "home");
        m.events.clear();
        big.write("Hi");
        check_true(m.events == Events{{Mock::DATA, 'H'}, {Mock::DELAY_US, 100},
                                      {Mock::DATA, 'i'}, {Mock::DELAY_US, 100}}, "write");
        m.events.clear();
        big.print_at(1, 1, "X");
        check_true(m.writes() == cmds({0xC1}) + datas({0x58}), "print_at");
        m.events.clear();
        big.write_char(0xF4);
        check_true(m.writes() == datas({0xF4}), "write_char");
    }

    // --- character sets -----------------------------------------------------------------
    {
        Mock m;
        HD44780Minimal a00(m);
        m.events.clear();
        a00.write("\x07\n\x10\\~}¥→←°αäβßεµμσρ√¢ñöθ∞ΩüΣπ÷█｡ﾟé");
        check_true(values(m.writes()) == Bytes{
            0x07, 0x0A, 0x3F, 0x3F, 0x3F, 0x7D, 0x5C, 0x7E, 0x7F, 0xDF, 0xE0, 0xE1, 0xE2, 0xE2, 0xE3, 0xE4, 0xE4,
            0xE5, 0xE6, 0xE8, 0xEC, 0xEE, 0xEF, 0xF2, 0xF3, 0xF4, 0xF5, 0xF6, 0xF7, 0xFD, 0xFF, 0xA1, 0xDF, 0x3F},
            "rom_a00");
        m.events.clear();
        a00.write("\xC3" "A\x80");
        check_true(values(m.writes()) == Bytes{0x3F, 0x41, 0x3F}, "malformed_utf8");
    }
    {
        Mock m;
        HD44780Minimal a02(m, 16, 2, HD44780Minimal::ROM_A02);
        m.events.clear();
        a02.write("\\~⌂↑↓→←≤≥απΣστΘΩδ∞♥εƒωμµé°¨ÿ€");
        check_true(values(m.writes()) == Bytes{
            0x5C, 0x7E, 0x7F, 0x18, 0x19, 0x1A, 0x1B, 0x1C, 0x1D, 0x90, 0x93, 0x94, 0x95, 0x97, 0x99, 0x9A, 0x9B,
            0x9C, 0x9D, 0x9E, 0xA8, 0xB8, 0xB5, 0xB5, 0xE9, 0xB0, 0x3F, 0xFF, 0x3F}, "rom_a02");
    }

    // --- display control ----------------------------------------------------------------
    {
        Mock m;
        HD44780Full full(m);
        m.events.clear();
        full.display(false);
        full.cursor(true, true);
        full.display(true);
        full.cursor(true);
        full.cursor(false, true);
        full.cursor(false);
        check_true(m.writes() == cmds({0x08, 0x0B, 0x0F, 0x0E, 0x0D, 0x0C}), "display_cursor");
        m.events.clear();
        full.backlight(false);
        check_true(m.events == Events{{Mock::BACKLIGHT, 0}}, "backlight");
        m.events.clear();
        full.set_entry_mode(true, true);
        full.set_entry_mode(false, false);
        full.shift_cursor(true);
        full.shift_cursor(false);
        full.shift_display(true);
        full.shift_display(false);
        check_true(m.writes() == cmds({0x07, 0x04, 0x14, 0x10, 0x1C, 0x18}), "entry_and_shift");
        m.events.clear();
        full.send_command(0x02);
        full.send_command(0x80);
        full.send_data(0x41);
        check_true(m.events == Events{{Mock::INSTRUCTION, 2}, {Mock::DELAY_MS, 5}, {Mock::INSTRUCTION, 0x80},
                                      {Mock::DELAY_US, 100}, {Mock::DATA, 0x41}, {Mock::DELAY_US, 100}},
                   "raw_access");
    }

    // --- custom characters and address tracking -----------------------------------------
    {
        static const uint8_t heart[8] = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0xFF};
        static const uint8_t blank[10] = {0};
        static const uint8_t ramp[10] = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10};
        Mock m;
        HD44780Full full(m);
        full.set_cursor(3, 1);
        full.write("ab");
        m.events.clear();
        check_true(full.create_char(2, heart) &&
                   m.writes() == cmds({0x50}) + datas({0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x1F}) + cmds({0xC5}),
                   "create_char");
        auto restored = [&]() {
            full.create_char(0, blank);
            return static_cast<int>(m.writes().back().value & 0x7F);
        };
        full.shift_cursor(false);
        check_true(restored() == 0x44, "track_shift_cursor");
        full.clear();
        check_true(restored() == 0x00, "track_clear");
        full.set_ddram_address(0x27);
        full.write_char(' ');
        check_true(restored() == 0x40, "track_wrap_line0");
        full.set_ddram_address(0x67);
        full.write_char(' ');
        check_true(restored() == 0x00, "track_wrap_line1");
        full.shift_cursor(false);
        check_true(restored() == 0x67, "track_wrap_backward");
        full.home();
        check_true(restored() == 0x00, "track_home");

        full.set_ddram_address(0x05);
        full.set_entry_mode(false, false);
        full.write_char(' ');
        m.events.clear();
        full.create_char(1, ramp);
        check_true(m.writes() == cmds({0x4F}) + datas({8, 7, 6, 5, 4, 3, 2, 1}) + cmds({0x84}),
                   "create_char_decrement");
        full.clear();
        m.events.clear();
        full.create_char(1, ramp);
        check_true(m.writes()[0].value == 0x48, "clear_restores_increment");
        check_true(!full.create_char(8, heart), "create_char_index");

        Mock tm;
        HD44780Full tall(tm, 16, 1, HD44780Minimal::ROM_A00, true);
        tm.events.clear();
        check_true(tall.create_char(3, ramp) &&
                   tm.writes() == cmds({0x70}) + datas({1, 2, 3, 4, 5, 6, 7, 8, 9, 10}) + cmds({0x80}),
                   "create_char_tall");
        check_true(!tall.create_char(4, ramp), "create_char_tall_index");
    }

    // --- PCF8574 link -------------------------------------------------------------------
    {
        I2CConnectionMock i2c;
        TestExpanderLink link(i2c);
        const auto& w = i2c.writes();
        check_true(link.interface_bits() == 4 && link.has_backlight(), "pcf_properties");
        pinLog.clear();
        link.reset_interface();
        check_true(w == std::vector<Bytes>{{0x08}, {0x3C, 0x38}, {0x3C, 0x38}, {0x3C, 0x38}, {0x2C, 0x28}},
                   "pcf_reset_bytes");
        check_true(pinLog == std::vector<std::string>{"ms50", "ms5", "us150", "us150", "us150"}, "pcf_reset_waits");
        i2c.clearWrites();
        link.write(0x28, false);
        check_true(w == std::vector<Bytes>{{0x2C, 0x28, 0x8C, 0x88}}, "pcf_instruction");
        i2c.clearWrites();
        link.write(0x41, true);
        link.write(0x42, true);
        check_true(w == std::vector<Bytes>{{0x49, 0x4D, 0x49, 0x1D, 0x19}, {0x4D, 0x49, 0x2D, 0x29}},
                   "pcf_data_rs_change");
        i2c.clearWrites();
        link.set_backlight(false);
        link.write(0x41, true);
        link.write(0x01, false);
        check_true(w == std::vector<Bytes>{{0x01}, {0x45, 0x41, 0x15, 0x11}, {0x00, 0x04, 0x00, 0x14, 0x10}},
                   "pcf_backlight_kept");
    }
    {
        I2CConnectionMock i2c;
        PCF8574CharLcdConnection::Pins pins;
        pins.rs = 6; pins.rw = 5; pins.e = 4; pins.backlight = 7;
        pins.d4 = 0; pins.d5 = 1; pins.d6 = 2; pins.d7 = 3;
        TestExpanderLink link(i2c, pins);
        link.write(0xA5, true);
        check_true(i2c.writes() == std::vector<Bytes>{{0xCA, 0xDA, 0xCA, 0xD5, 0xC5}}, "pcf_custom_mapping");
    }

    // --- parallel link ------------------------------------------------------------------
    {
        Pin rs("rs"), e("e"), d4("d4"), d5("d5"), d6("d6"), d7("d7"), bl("bl");
        TestParallelLink link(rs, e, d4, d5, d6, d7, &bl);
        TestParallelLink bare(rs, e, d4, d5, d6, d7);
        check_true(link.interface_bits() == 4 && link.has_backlight() && !bare.has_backlight(),
                   "parallel_properties");
        pinLog.clear();
        link.reset_interface();
        check_true(latched() == Bytes{3, 3, 3, 2} && bl.level, "parallel_reset_nibbles");
        pinLog.clear();
        link.write(0xA5, true);
        check_true(latched() == Bytes{0x1A, 0x15}, "parallel_write");
        check_true(std::vector<std::string>(pinLog.begin(), pinLog.begin() + 9) == std::vector<std::string>{
            "rs=1", "d4=0", "d5=1", "d6=0", "d7=1", "us1", "e=1", "us1", "e=0"}, "parallel_nibble_timing");
        link.set_backlight(false);
        check_true(!bl.level, "parallel_backlight");
    }

    // --- native I2C link ----------------------------------------------------------------
    {
        I2CConnectionMock i2c;
        I2CCharLcdConnection link(i2c);
        link.write(0x38, false);
        link.write(0x41, true);
        link.set_backlight(true);
        check_true(i2c.writes() == std::vector<Bytes>{{0x00, 0x38}, {0x40, 0x41}}, "native_i2c");
        check_true(link.interface_bits() == 8 && !link.has_backlight(), "native_properties");
    }

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
