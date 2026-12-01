// Auto-generated ESP-IDF test for PCF8563.
// Mirrors the Zephyr test for PCF8563; prints PASS/FAIL and exits.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "PCF8563.h"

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
    dev_cfg.device_address = PCF8563Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    PCF8563Minimal rtc(connection);                          // Create PCF8563 driver, (connection)

    PCF8563Minimal::DateTime dt{2026, 9, 23, 3, 12, 0, 0};
    check_true(rtc.setDatetime(dt), "set_datetime");        // Write calendar clock, (year, month, day, weekday 0=Sun, hour, minute, second) → bool

    PCF8563Minimal::DateTime readBack;
    rtc.getDatetime(readBack);                              // Read calendar clock, () → DateTime
    check_true(readBack.year == 2026 && readBack.month == 9 && readBack.day == 23 && readBack.weekday == 3,
               "datetime_roundtrip_date");
    check_true(readBack.hour == 12 && readBack.minute == 0, "datetime_roundtrip_time");

    PCF8563Full rtc_full(connection);                       // Create PCF8563 Full driver, (connection)
    check_true(rtc_full.clockValid(), "clock_valid_after_set_datetime");  // Query clock integrity, () → bool

    PCF8563Full::Alarm alarm{15, 6, PCF8563Full::ALARM_DISABLED, PCF8563Full::ALARM_DISABLED};
    rtc_full.setAlarm(alarm);                               // Configure alarm, (minute, hour, day, weekday) → void
    PCF8563Full::Alarm alarmBack;
    rtc_full.getAlarm(alarmBack);                           // Read alarm, () → Alarm
    check_true(alarmBack.minute == 15 && alarmBack.hour == 6
               && alarmBack.day == PCF8563Full::ALARM_DISABLED
               && alarmBack.weekday == PCF8563Full::ALARM_DISABLED, "alarm_roundtrip");
    rtc_full.disableAlarm();                                // Disable alarm, () → void
    rtc_full.getAlarm(alarmBack);
    check_true(alarmBack.minute == PCF8563Full::ALARM_DISABLED, "alarm_disabled");
    rtc_full.clearAlarmFlag();                              // Clear alarm flag, () → void
    check_true(!rtc_full.alarmFlag(), "alarm_flag_clear");  // Read alarm flag, () → bool

    rtc_full.configureTimer(30, PCF8563Full::SourceClock::Hz1);  // Start countdown timer, (value, sourceClock, pulsed=false) → bool
    uint8_t remaining = rtc_full.readTimer();               // Read timer counter, () → uint8_t
    check_true(remaining > 0 && remaining <= 30, "timer_running");
    rtc_full.disableTimer();                                // Stop timer, () → void
    rtc_full.clearTimerFlag();                              // Clear timer flag, () → void
    check_true(!rtc_full.timerFlag(), "timer_flag_clear");  // Read timer flag, () → bool

    rtc_full.setCentury(1);                                 // Write century bit, (value 0|1) → void
    rtc_full.getDatetime(readBack);
    check_true(readBack.month == 9, "century_keeps_month");
    rtc_full.setCentury(0);
    check_true(rtc_full.setClockOutput(0), "clock_output_off");  // Drive CLKOUT, (frequencyHz) → bool

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
