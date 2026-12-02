#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "PCF2116.h"

int passed = 0;
int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static void check_near(float v, float lo, float hi, const char *label) {
    if (v >= lo && v <= hi) { printf("PASS %s\n", label); passed++; }
    else { printf("FAIL %s: %.4f not in [%.4f, %.4f]\n", label, (double)v, (double)lo, (double)hi); failed++; }
}

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, 0x3A);
    PCF2116Minimal lcd(connection);
    lcd.clear();
    lcd.print_at(0, 0, "PCF2116 test");
    lcd.set_cursor(30, 5);  // out of range, ignored
    lcd.write("caf\xC3\xA9");  // non-ASCII becomes '?'
    lcd.write_char(0x41);
    lcd.home();
    check_true(connection.ok(), "minimal");

    // The chip has no ID register and the drivers are write-only: every call must complete
    // without a bus error (a NACK sets ok() to false); the display is judged by eye.
    PCF2116Full full(connection);
    check_true(full.configure(PCF2116Full::LAYOUT_2X24, false) && full.lines() == 2 && full.columns() == 24,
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

    static const uint8_t heart[8] = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
    static const uint8_t codes[3] = {0, 1, 9};
    bool chars_ok = full.create_char(0, heart) && full.create_char(9, heart);
    full.write_chars(codes, sizeof(codes));
    check_true(chars_ok && !full.create_char(16, heart) && connection.ok(), "custom_chars");

    full.reset_by_instruction();
    check_true(connection.ok(), "reset_by_instruction");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    while (true) sleep_ms(1000);
}
