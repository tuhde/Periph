#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "PCF8563.h"

// Alarm clock: checks whether the clock survived (voltage-low flag) and sets
// it if not, prints the time for 10 s, arms an alarm for the next full
// minute, runs a 3 s one-shot countdown, then puts a 1 Hz square wave on
// CLKOUT for a few seconds.

static volatile uint8_t pendingFlags = 0;

static void onEvent(uint8_t flags) {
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
    dev_cfg.device_address = PCF8563Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);

    PCF8563Full rtc(connection);                             // Create PCF8563 Full driver, (connection)

    // --- Has the clock kept time? ---
    // VL is set at power-up and whenever VDD dropped below the low-voltage
    // threshold; the time can only be trusted again after it has been set.
    bool valid = rtc.clockValid();                           // Query clock integrity, () → bool
    printf("clock valid: %d\n", valid);
    if (!valid) {
        PCF8563Minimal::DateTime start{2026, 1, 1, 4, 0, 0, 0};
        rtc.setDatetime(start);                              // Write calendar clock, (year, month, day, weekday 0=Sun, hour, minute, second) → bool
        printf("clock set to 2026-01-01 00:00:00\n");
    }

    // --- Show the time ---
    PCF8563Minimal::DateTime dt;
    for (int i = 0; i < 10; ++i) {
        rtc.getDatetime(dt);                                 // Read calendar clock, () → DateTime
        printf("%04u-%02u-%02u %02u:%02u:%02u\n",
            dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second);
        vTaskDelay(pdMS_TO_TICKS(1000));
    }

    // --- Alarm at the next full minute ---
    // The alarm has minute resolution: matching on the minute alone fires
    // once the seconds roll over to 00. Without an INT pin the flags are
    // polled once per second.
    rtc.getDatetime(dt);                                     // Read calendar clock, () → DateTime
    uint8_t nextMinute = (uint8_t)((dt.minute + 1) % 60);
    PCF8563Full::Alarm alarm{nextMinute, PCF8563Full::ALARM_DISABLED, PCF8563Full::ALARM_DISABLED, PCF8563Full::ALARM_DISABLED};
    rtc.setAlarm(alarm);                                     // Configure alarm, (minute, hour, day, weekday) → void
    rtc.enableInterrupt(PCF8563Full::SOURCE_ALARM);          // Enable sources, (source) → void
    rtc.onInterrupt(onEvent);                                // Subscribe to interrupts, (callback, intPin=nullptr) → void
    printf("alarm set for minute %u\n", nextMinute);
    for (int i = 0; i < 65 && !(pendingFlags & PCF8563Full::SOURCE_ALARM); ++i) {
        if (!rtc.alarmFlag()) { vTaskDelay(pdMS_TO_TICKS(1000)); continue; }  // Read alarm flag, () → bool
        pendingFlags |= rtc.pollInterrupt();                 // Poll & clear flags, () → uint8_t
    }
    rtc.getDatetime(dt);                                     // Read calendar clock, () → DateTime
    printf("ALARM at %02u:%02u:%02u\n", dt.hour, dt.minute, dt.second);
    rtc.disableAlarm();                                      // Disable alarm, () → void

    // --- 3 s one-shot countdown ---
    // The timer reloads automatically; stop it after the first TF to make it
    // one-shot.
    pendingFlags = 0;
    rtc.configureTimer(3, PCF8563Full::SourceClock::Hz1);    // Start countdown timer, (value 1–255, sourceClock, pulsed=false) → bool
    rtc.enableInterrupt(PCF8563Full::SOURCE_TIMER);          // Enable sources, (source) → void
    int waitedMs = 0;
    while (!(pendingFlags & PCF8563Full::SOURCE_TIMER) && waitedMs < 5000) {
        if (rtc.timerFlag()) pendingFlags |= rtc.pollInterrupt();  // Read timer flag, () → bool
        vTaskDelay(pdMS_TO_TICKS(100));
        waitedMs += 100;
    }
    printf("timer expired after about %d ms\n", waitedMs);
    rtc.disableInterrupt(PCF8563Full::SOURCE_ALARM | PCF8563Full::SOURCE_TIMER);  // Disable sources, (source) → void
    rtc.disableTimer();                                      // Stop timer, () → void
    rtc.offInterrupt();                                      // Unsubscribe, () → void

    // --- 1 Hz on CLKOUT, then off ---
    // Probe the CLKOUT pin (open drain, needs a pull-up) to see the square wave.
    rtc.setClockOutput(1);                                   // Drive CLKOUT, (frequencyHz 32768|1024|32|1|0=off) → bool
    printf("CLKOUT 1 Hz for 5 s\n");
    vTaskDelay(pdMS_TO_TICKS(5000));
    rtc.setClockOutput(0);                                   // Drive CLKOUT, (frequencyHz 32768|1024|32|1|0=off) → bool
    printf("CLKOUT off\n");
}
