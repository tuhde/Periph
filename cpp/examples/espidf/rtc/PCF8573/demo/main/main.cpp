#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "PCF8573.h"

// Minute alarm clock: checks the power-fail flag and sets the clock if it is
// set, prints the time for 10 s, arms an alarm for the next full minute
// (hours and minutes only) and reports it when COMP fires, then rounds the
// time with adjustTime and restarts the seconds with resetPrescaler.

static volatile uint8_t pendingFlags = 0;

static void onAlarm(uint8_t flags) {
    pendingFlags |= flags;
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

    PCF8573Full rtc(connection);                             // Create PCF8573 Full driver, (connection)

    // --- Has the clock kept time? ---
    // POWF is latched after a power failure; the counters are undefined then.
    bool failed = rtc.powerFailed();                         // Read power-fail flag, () → bool
    printf("power failed: %d\n", failed);
    if (failed) {
        rtc.setTime({1, 1, 0, 0});                           // Write clock, (Time {month, day, hour, minute}) → bool
        PCF8573Full::Flags f;
        rtc.readFlags(f);                                    // Read flags byte, () → Flags
        printf("clock set to 01-01 00:00, flags noda %d comp %d powf %d sec %d min %d\n",
            f.noda, f.comp, f.powf, f.secLevel, f.minLevel);
    }

    // --- Show the time ---
    // The chip has no seconds register, so the minute changes without warning.
    PCF8573Minimal::Time t;
    for (int i = 0; i < 10; ++i) {
        rtc.getTime(t);                                      // Read clock, () → Time
        printf("%02u-%02u %02u:%02u\n", t.month, t.day, t.hour, t.minute);
        vTaskDelay(pdMS_TO_TICKS(1000));
    }

    // --- Alarm at the next full minute ---
    // With NODA set only hours and minutes are compared; COMP is set 4 ms
    // after the minute counter advances and stays set until cleared.
    rtc.getTime(t);                                          // Read clock, () → Time
    PCF8573Minimal::Time alarm = t;
    alarm.minute = (uint8_t)((t.minute + 1) % 60);
    if (alarm.minute == 0) alarm.hour = (uint8_t)((t.hour + 1) % 24);
    rtc.clearAlarmFlag();                                    // Clear alarm flag, () → void
    rtc.setAlarm(alarm);                                     // Write alarm, (Time) → bool
    rtc.setCompareDate(false);                               // Select date compare, (compareDate) → void
    rtc.getAlarm(alarm);                                     // Read alarm, () → Time
    printf("alarm set for %02u:%02u\n", alarm.hour, alarm.minute);

    rtc.onInterrupt(onAlarm);                                // Subscribe to alarms, (callback, intPin=nullptr) → void
    bool fired = false;
    for (int i = 0; i < 130 && !fired; ++i) {
        fired = pendingFlags != 0 || rtc.pollInterrupt();    // Poll & clear COMP, () → bool
        vTaskDelay(pdMS_TO_TICKS(500));
    }
    rtc.offInterrupt();                                      // Unsubscribe, () → void
    rtc.getTime(t);                                          // Read clock, () → Time
    if (fired) printf("ALARM at %02u:%02u\n", t.hour, t.minute);
    else printf("no alarm within 65 s\n");
    printf("alarm flag now: %d\n", rtc.alarmFlag());         // Read alarm flag, () → bool
    rtc.clearAlarmFlag();                                    // Clear alarm flag, () → void

    // --- Trim the time ---
    // adjustTime rounds to the nearest minute; resetPrescaler restarts the
    // seconds at 0 (call it on a known second boundary).
    rtc.adjustTime();                                        // Round to the nearest minute, () → void
    rtc.resetPrescaler();                                    // Restart the seconds, () → void
    rtc.getTime(t);                                          // Read clock, () → Time
    printf("after adjust: %02u-%02u %02u:%02u\n", t.month, t.day, t.hour, t.minute);

    // --- Leap day ---
    // There is no year register: in a leap year write 29 February yourself
    // on 28 February before midnight. Here only the current day is rewritten.
    rtc.setDay(t.day);                                       // Write days counter, (day 1–31) → bool
    rtc.clearPowerFailed();                                  // Clear power-fail flag, () → void
    printf("done\n");
}
