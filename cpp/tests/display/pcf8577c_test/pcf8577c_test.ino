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
    // The PCF8577C is write-only: every call must complete without a bus error
    // (a NACK sets ok() to false); the display is judged by eye.
    PCF8577CMinimal lcd(connection);
    check_true(connection.ok(), "init");
    lcd.write_segments(0x0000FFFF);
    check_true(connection.ok(), "write_segments");
    bool all_ok = true;
    for (uint8_t s = 1; s <= PCF8577CMinimal::SEGMENTS; s++) all_ok = lcd.set_segment(s) && all_ok;
    check_true(all_ok && connection.ok(), "set_segment");
    const uint8_t raw[] = {0x55, 0x2A, 0x55, 0x2A};
    check_true(lcd.write_raw(raw, sizeof(raw)) && connection.ok(), "write_raw");
    lcd.clear();
    check_true(connection.ok(), "clear");

    PCF8577CFull full(connection);
    check_true(connection.ok(), "full_init");
    check_true(full.write_bank(1, 0x55555555) && connection.ok(), "write_bank");
    check_true(full.show_bank(1) && full.show_bank(0) && connection.ok(), "show_bank");
    full.set_mode(true);
    check_true(connection.ok(), "set_mode_duplex");
    full.write_duplex(0x0000FFFF, 0xFFFF0000);
    check_true(connection.ok(), "write_duplex");
    check_true(full.set_segment_duplex(1, 2, true) && connection.ok(), "set_segment_duplex");
    full.set_mode(false);
    check_true(connection.ok(), "set_mode_direct");
    check_true(full.set_subaddress(0), "set_subaddress");
    check_true(full.write_raw_at(0, raw, sizeof(raw)) && connection.ok(), "write_raw_at");
    full.output_expander(0x0000000F);
    check_true(connection.ok(), "output_expander");
    full.write_duplex(0, 0);
    full.clear();
    check_true(connection.ok(), "restore");

    Serial.print("===DONE: "); Serial.print(passed); Serial.print(" passed, "); Serial.print(failed); Serial.println(" failed===");
}

void loop() { delay(1000); }
