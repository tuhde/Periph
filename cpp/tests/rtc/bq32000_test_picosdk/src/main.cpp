#include <stdio.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "BQ32000.h"

static void out(const char* fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    vprintf(fmt, ap);
    va_end(ap);
}

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char* label) {
    if (cond) { out("PASS %s\n", label); passed++; }
    else      { out("FAIL %s\n", label); failed++; }
}
#define CHECK(c, l) check_true((c), (l))

static void run_tests(BQ32000Full& rtc) {
    BQ32000Minimal::DateTime set = {2026, 11, 28, 6, 12, 0, 0};
    CHECK(rtc.setDatetime(set), "set_datetime");
    BQ32000Minimal::DateTime dt;
    rtc.getDatetime(dt);
    CHECK(dt.year == 2026 && dt.month == 11 && dt.day == 28 && dt.weekday == 6, "datetime_roundtrip_date");
    CHECK(dt.hour == 12 && dt.minute == 0 && dt.second <= 2, "datetime_roundtrip_time");
    CHECK(!rtc.oscillatorFailed(), "oscillator_fail_cleared_by_set_datetime");

    rtc.setCentury(true, 1);
    bool en = false;
    uint8_t cent = 0;
    rtc.getCentury(en, cent);
    CHECK(en && cent == 1, "century_roundtrip");
    rtc.getDatetime(dt);
    CHECK(dt.hour == 12, "century_keeps_hour");
    rtc.setCentury(false, 0);

    rtc.setCalibration(12.2f);
    CHECK(fabsf(rtc.getCalibration() - 12.207f) < 0.01f, "calibration_positive");
    rtc.setCalibration(-20.0f);
    CHECK(fabsf(rtc.getCalibration() + 20.345f) < 0.01f, "calibration_negative");
    rtc.setCalibration(0.0f);

    rtc.setIrq(false);
    CHECK((rtc.readRegister(0x07) & 0xC0) == 0x00, "irq_low");
    rtc.setIrq(true);
    CHECK((rtc.readRegister(0x07) & 0xC0) == 0x80, "irq_high");

    rtc.disableTrickleCharge();
    CHECK((rtc.readRegister(0x09) & 0x0F) == 0x0A && (rtc.readRegister(0x08) & 0x20) == 0, "trickle_disabled");
}

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 400 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    stdio_init_all();
    sleep_ms(2000);  // let USB CDC enumerate
    I2CConnectionPicoSDK connection(i2c0, BQ32000Minimal::I2C_ADDRESS);
    BQ32000Full rtc(connection);
    run_tests(rtc);
    out("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
