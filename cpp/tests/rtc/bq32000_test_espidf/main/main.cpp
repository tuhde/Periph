#include <stdio.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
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

extern "C" void app_main(void) {
    i2c_master_bus_config_t bus_cfg = {};
    bus_cfg.i2c_port = I2C_NUM_0;
    bus_cfg.sda_io_num = static_cast<gpio_num_t>(21);
    bus_cfg.scl_io_num = static_cast<gpio_num_t>(22);
    bus_cfg.clk_source = I2C_CLK_SRC_DEFAULT;
    bus_cfg.glitch_ignore_cnt = 7;
    bus_cfg.flags.enable_internal_pullup = true;
    i2c_master_bus_handle_t bus;
    i2c_new_master_bus(&bus_cfg, &bus);

    i2c_device_config_t dev_cfg = {};
    dev_cfg.dev_addr_length = I2C_ADDR_BIT_LEN_7;
    dev_cfg.device_address = BQ32000Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);
    I2CConnectionESPIDF connection(dev);
    BQ32000Full rtc(connection);
    run_tests(rtc);
    out("===DONE: %d passed, %d failed===\n", passed, failed);
}
