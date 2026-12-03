#ifndef TEST_SDA
#define TEST_SDA 8
#endif
#ifndef TEST_SCL
#define TEST_SCL 9
#endif
#ifndef TEST_ADDR
#define TEST_ADDR 0x3E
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
    // The PCF8566 is write-only: every call must complete without a bus error
    // (a NACK sets ok() to false); the display is judged by eye.
    PCF8566Minimal lcd(connection);
    check_true(connection.ok(), "init");
    for (uint8_t p = 0; p < 12; p++) lcd.set_digit_7seg(p, PCF8566Minimal::SEVEN_SEG[p % 10]);
    check_true(connection.ok(), "set_digit_7seg");
    uint8_t all[12];
    for (uint8_t i = 0; i < 12; i++) all[i] = PCF8566Minimal::SEVEN_SEG[8] | PCF8566Minimal::SEG_DP;
    check_true(lcd.write_raw(0, all, sizeof(all)) && connection.ok(), "write_raw");
    lcd.clear();
    check_true(connection.ok(), "clear");

    PCF8566Full full(connection);
    check_true(connection.ok() && full.columns_per_byte() == 2, "full_init");
    full.disable();
    full.enable();
    check_true(connection.ok(), "disable_enable");
    check_true(full.set_blink(PCF8566Full::BLINK_2_HZ) && full.set_blink(PCF8566Full::BLINK_OFF) && connection.ok(),
               "set_blink");
    full.set_power_saving(true);
    full.set_power_saving(false);
    check_true(connection.ok(), "set_power_saving");
    check_true(full.set_mode(1, PCF8566Full::BIAS_1_2) && full.columns_per_byte() == 8 && connection.ok(),
               "set_mode_static");
    check_true(full.set_bank(1, 1) && full.set_bank(0, 0) && connection.ok(), "set_bank");
    check_true(full.set_blink(PCF8566Full::BLINK_1_HZ, true) && full.set_blink(PCF8566Full::BLINK_OFF) &&
               connection.ok(), "set_blink_alternate");
    check_true(full.device_select(0) && connection.ok(), "device_select");
    check_true(full.set_mode(4, PCF8566Full::BIAS_1_3) && connection.ok(), "restore_1_4");
    full.clear();
    check_true(connection.ok(), "clear_full");

    Serial.print("===DONE: "); Serial.print(passed); Serial.print(" passed, "); Serial.print(failed); Serial.println(" failed===");
}

void loop() { delay(1000); }
