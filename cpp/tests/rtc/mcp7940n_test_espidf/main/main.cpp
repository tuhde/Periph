// Auto-generated ESP-IDF test for MCP7940N.
// Mirrors the Zephyr test for MCP7940N; prints PASS/FAIL and exits.

#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "MCP7940N.h"

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printf("PASS %s\n", label); passed++; }
    else       { printf("FAIL %s\n", label); failed++; }
}

static void waitMs(unsigned ms) {
    vTaskDelay(pdMS_TO_TICKS(ms));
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
    dev_cfg.device_address = MCP7940NMinimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    MCP7940NMinimal rtc(connection);                        // Create MCP7940N driver, (connection)
    check_true(rtc.valid(), "construct_minimal");           // Reads acknowledged, () → bool

    MCP7940NMinimal::DateTime dt{2027, 1, 1, 5, 12, 0, 0};
    check_true(rtc.setDatetime(dt), "set_datetime");        // Write date/time, start oscillator, (DateTime) → bool
    waitMs(1200);
    MCP7940NMinimal::DateTime readBack;
    rtc.getDatetime(readBack);                              // Read date/time, (DateTime&) → void
    check_true(readBack.year == 2027 && readBack.month == 1 && readBack.day == 1 && readBack.weekday == 5,
               "datetime_roundtrip_date");
    check_true(readBack.hour == 12 && readBack.minute == 0 && readBack.second >= 1 && readBack.second <= 3,
               "datetime_roundtrip_time");

    MCP7940NFull rtc_full(connection);                      // Create MCP7940N Full driver, (connection)
    check_true(rtc_full.oscillatorRunning(), "oscillator_running");  // Read OSCRUN, () → bool
    rtc_full.enableBattery(true);                           // VBATEN = 1, (on) → void
    rtc.getDatetime(readBack);
    check_true(readBack.weekday == 5, "battery_keeps_weekday");

    MCP7940NMinimal::DateTime leap{2028, 2, 29, 2, 23, 59, 59};
    rtc.setDatetime(leap);
    check_true(rtc_full.isLeapYear(), "leap_year");         // Read LPYR, () → bool

    const uint8_t sram0[3] = {0x12, 0x34, 0x56};
    const uint8_t sram60[4] = {0xCA, 0xFE, 0x42, 0x99};
    uint8_t back[4] = {0, 0, 0, 0};
    rtc_full.writeSram(0, sram0, 3);                        // Write SRAM, (address, data, length) → bool
    rtc_full.writeSram(60, sram60, 4);
    rtc_full.readSram(0, back, 3);                          // Read SRAM, (address, data, length) → bool
    bool sramOk = back[0] == 0x12 && back[1] == 0x34 && back[2] == 0x56;
    rtc_full.readSram(60, back, 4);
    sramOk = sramOk && back[0] == 0xCA && back[1] == 0xFE && back[2] == 0x42 && back[3] == 0x99;
    check_true(sramOk, "sram_roundtrip");

    MCP7940NFull::Alarm alarm = {0, 30, 6, 3, 15, 7, MCP7940NFull::MATCH_ALL, false, false, false};
    rtc_full.setAlarm(0, alarm);                            // Program alarm, (index, Alarm) → bool
    MCP7940NFull::Alarm got;
    rtc_full.getAlarm(0, got);                              // Decode alarm, (index, Alarm&) → bool
    check_true(got.second == 0 && got.minute == 30 && got.hour == 6 && got.weekday == 3 && got.date == 15 &&
               got.month == 7 && got.match == MCP7940NFull::MATCH_ALL && got.enabled, "alarm_roundtrip");
    rtc_full.disableAlarm(0);                               // ALMxEN = 0, (index) → bool

    rtc.getDatetime(readBack);
    MCP7940NFull::Alarm everySecond = {(uint8_t)((readBack.second + 1) % 60), 0, 0, 0, 1, 1,
                                       MCP7940NFull::MATCH_SECONDS, false, false, false};
    rtc_full.setAlarm(1, everySecond);
    waitMs(1500);
    check_true((rtc_full.pollInterrupt() & MCP7940NFull::SOURCE_ALARM1) != 0, "alarm_flag_set");  // Read and clear flags, () → uint8_t
    check_true(!rtc_full.alarmFlag(1), "alarm_flag_cleared");  // Read ALMxIF, (index) → bool
    rtc_full.disableAlarm(1);

    rtc_full.setTrim(10.0f);                                // Digital trim, (ppm, coarse=false) → bool
    float trim = rtc_full.getTrim();                        // Read trim, () → float
    check_true(trim > 10.07f && trim < 10.27f, "trim_roundtrip");
    rtc_full.setTrim(0.0f);

    printf("===DONE: %d passed, %d failed===\n", passed, failed);
}
