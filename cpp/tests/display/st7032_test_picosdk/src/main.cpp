#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "I2CCharLcdConnection.h"
#include "ST7032.h"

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
    I2CConnectionPicoSDK connection(i2c0, 0x3E);
    I2CCharLcdConnection link(connection);
    ST7032Minimal lcd(link);
    lcd.clear();
    lcd.print_at(0, 0, "ST7032 test");
    lcd.set_cursor(30, 5);  // out of range, ignored
    lcd.write("21 C");
    lcd.write_char(0x41);
    lcd.home();
    check_true(lcd.valid() && connection.ok(), "minimal");

    // The driver is write-only: every call must complete without a bus error (a NACK sets
    // ok() to false); the display is judged by eye.
    ST7032Full full(link);
    full.display(true);
    full.cursor(true, true);
    full.cursor(false);
    full.set_entry_mode(true, false);
    full.shift_display(true);
    full.shift_display(false);
    full.shift_cursor(true);
    full.shift_cursor(false);
    full.set_ddram_address(0x10);
    full.return_home();
    full.home();
    check_true(connection.ok(), "display_control");

    static const uint8_t heart[8] = {0x00, 0x0A, 0x1F, 0x1F, 0x0E, 0x04, 0x00, 0x00};
    full.create_char(0, heart);
    full.set_cursor(0, 1);
    full.write_char(0);
    full.set_contrast(40);
    full.set_booster(true);
    full.set_follower(true, 4);
    full.set_bias(false);
    full.set_osc_frequency(4);
    full.set_double_height(true);
    full.set_double_height(false);
    full.icon(false);
    full.write_icon(0, 0);
    full.send_command(0x0C);
    full.send_data(0x2A);
    check_true(connection.ok(), "custom_char_and_ext");

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    while (true) sleep_ms(1000);
}
