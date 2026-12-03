#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "PCF8566.h"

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

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    while (true) sleep_ms(1000);
}
