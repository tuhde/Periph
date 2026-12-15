#ifndef TEST_SDA
#define TEST_SDA 8
#endif
#ifndef TEST_SCL
#define TEST_SCL 9
#endif
#ifndef TEST_ADDR
#define TEST_ADDR 0x3A
#endif

#include <Arduino.h>
#include <Wire.h>
#include <Periph.h>

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { Serial.print("PASS "); Serial.println(label); passed++; }
    else       { Serial.print("FAIL "); Serial.println(label); failed++; }
}

void setup() {
    Serial.begin(115200);
    delay(2000);
    Wire.begin(TEST_SDA, TEST_SCL, 100000);
    I2CConnection connection(Wire, TEST_ADDR);
    PCF2119Minimal lcd(connection, 2119, 'A', 5.0f);
    lcd.clear();
    lcd.print_at(0, 0, "PCF2119 test");
    lcd.set_cursor(30, 5);  // out of range, ignored
    lcd.write("caf\xC3\xA9");  // non-ASCII becomes '?'
    lcd.write_char(0x41);
    lcd.home();
    check_true(connection.ok(), "minimal");

    // The chip has no ID register and the drivers are write-only: every call must complete
    // without a bus error (a NACK sets ok() to false); the display is judged by eye.
    PCF2119Full full(connection, 2119, 'A', 5.0f);
    check_true(full.configure(PCF2119Full::LAYOUT_2_LINES) && full.rows() == 2 && full.columns() == 16,
               "configure");
    check_true(!full.configure(9), "configure_invalid");
    full.display(true);
    full.cursor(true, true);
    full.cursor(false, false);
    full.set_entry_mode(true, false);
    full.shift_display(true);
    full.shift_display(false);
    full.shift_cursor(true);
    full.shift_cursor(false);
    full.home();
    check_true(connection.ok(), "display_control");

    check_true(full.set_vlcd(5.0f) && full.set_icon_vlcd(5.0f) && full.set_voltage_multiplier(4) &&
               full.set_temperature_coefficient(0) && !full.set_vlcd(7.0f) && connection.ok(), "voltage");
    full.set_orientation(true, true);
    full.set_orientation(false, false);
    full.set_screen(false);
    check_true(connection.ok(), "orientation");

    static const uint8_t heart[8] = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
    static const uint8_t codes[3] = {8, 9, 9};
    bool chars_ok = full.create_char(8, heart) && full.create_char(9, heart);
    full.write_chars(codes, sizeof(codes));
    check_true(chars_ok && !full.create_char(16, heart) && connection.ok(), "custom_chars");

    bool icons_ok = full.set_icon(0, true) && full.set_icon(1, true, true) && !full.set_icon(160, true);
    full.set_icon_mode(false, true, false);
    full.set_icon_mode(false, false, false);
    full.clear_icons();
    check_true(icons_ok && connection.ok(), "icons");

    full.reset_by_instruction();
    check_true(connection.ok(), "reset_by_instruction");

    Serial.print("===DONE: "); Serial.print(passed); Serial.print(" passed, "); Serial.print(failed); Serial.println(" failed===");
}

void loop() { delay(1000); }
