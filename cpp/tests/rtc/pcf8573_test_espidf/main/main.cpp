// Auto-generated ESP-IDF test for PCF8573.
// Mirrors the Zephyr test for PCF8573; prints PASS/FAIL and exits.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "PCF8573.h"

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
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
    dev_cfg.device_address = PCF8573Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    PCF8573Minimal rtc(connection);                          // Create PCF8573 driver, (connection)

    check_true(rtc.setTime({9, 23, 12, 0}), "set_time");     // Write clock, (Time {month, day, hour, minute}) → bool
    PCF8573Minimal::Time t;
    rtc.getTime(t);                                          // Read clock, () → Time
    check_true(t.month == 9 && t.day == 23 && t.hour == 12 && t.minute == 0, "time_roundtrip");

    PCF8573Full rtc_full(connection);                        // Create PCF8573 Full driver, (connection)
    check_true(!rtc_full.powerFailed(), "power_failed_clear_after_set_time");  // Read power-fail flag, () → bool

    check_true(rtc_full.setAlarm({12, 31, 6, 15}), "set_alarm");  // Write alarm, (Time) → bool
    PCF8573Minimal::Time a;
    rtc_full.getAlarm(a);                                    // Read alarm, () → Time
    check_true(a.month == 12 && a.day == 31 && a.hour == 6 && a.minute == 15, "alarm_roundtrip");
    PCF8573Full::Flags f;
    rtc_full.setCompareDate(false);                          // Select date compare, (compareDate) → void
    rtc_full.readFlags(f);                                   // Read flags byte, () → Flags
    check_true(f.noda, "noda_set");
    rtc_full.setCompareDate(true);
    rtc_full.readFlags(f);
    check_true(!f.noda, "noda_reset");
    rtc_full.clearAlarmFlag();                               // Clear alarm flag, () → void
    check_true(!rtc_full.alarmFlag(), "alarm_flag_clear");   // Read alarm flag, () → bool

    check_true(rtc_full.setDay(29), "set_day");              // Write days counter, (day 1–31) → bool
    rtc_full.getTime(t);
    check_true(t.day == 29, "set_day_readback");
    rtc_full.clearPowerFailed();                             // Clear power-fail flag, () → void
    rtc_full.getTime(t);
    check_true(t.month == 9 && t.day == 29, "time_kept_after_clear_power_failed");
    rtc_full.resetPrescaler();                               // Restart the seconds, () → void

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
