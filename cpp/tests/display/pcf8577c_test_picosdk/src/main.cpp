#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "PCF8577C.h"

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

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
    while (true) sleep_ms(1000);
}
