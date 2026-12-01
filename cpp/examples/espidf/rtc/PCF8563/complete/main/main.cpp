#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "PCF8563.h"

static void onEvent(uint8_t flags) {
    printf("interrupt flags=0x%02X\n", flags);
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
                                                             // reads the control registers as a bus check; no writes

    PCF8563Minimal::DateTime dt{2026, 9, 23, 3, 14, 30, 0};
    rtc.setDatetime(dt);                                     // Write calendar clock, (year 2000–2099, month, day, weekday 0=Sun, hour, minute, second) → bool
                                                             // one burst 0x02–0x08; clears VL, C = 0
    rtc.getDatetime(dt);                                     // Read calendar clock, () → DateTime
                                                             // one burst read; the counters are frozen during the access
    bool valid = rtc.clockValid();                           // Query clock integrity, () → bool
                                                             // false after power-up or a brown-out (VL = 1)
    rtc.clearVl();                                           // Clear voltage-low flag, () → void
                                                             // rewrites the seconds value unchanged
    rtc.stop();                                              // Stop the clock, () → void
                                                             // STOP = 1; CLKOUT at 32.768 kHz keeps running
    rtc.start();                                             // Release the clock, () → void

    PCF8563Full::Alarm alarm{0, 9, PCF8563Full::ALARM_DISABLED, PCF8563Full::ALARM_DISABLED};
    rtc.setAlarm(alarm);                                     // Configure alarm, (minute, hour, day, weekday; ALARM_DISABLED = ignore) → void
                                                             // fires daily at 09:00
    rtc.getAlarm(alarm);                                     // Read alarm, () → Alarm
                                                             // disabled fields decode as ALARM_DISABLED
    bool af = rtc.alarmFlag();                               // Read alarm flag, () → bool
    rtc.clearAlarmFlag();                                    // Clear alarm flag, () → void
                                                             // writes AF = 0 and TF = 1 (unchanged)
    rtc.disableAlarm();                                      // Disable alarm, () → void
                                                             // all AE_x = 1 and AIE = 0

    rtc.configureTimer(10, PCF8563Full::SourceClock::Hz1, false);  // Start countdown timer, (value 1–255, sourceClock, pulsed=false) → bool
                                                             // 10 / 1 Hz = 10 s period, then TF is set
    uint8_t remaining = rtc.readTimer();                     // Read timer counter, () → uint8_t
                                                             // live value, read twice until consistent
    bool tf = rtc.timerFlag();                               // Read timer flag, () → bool
    rtc.clearTimerFlag();                                    // Clear timer flag, () → void
    rtc.disableTimer();                                      // Stop timer, () → void
                                                             // TE = 0, TD = 11 (1/60 Hz) for power saving

    rtc.setClockOutput(1);                                   // Drive CLKOUT, (frequencyHz 32768|1024|32|1|0=off) → bool
                                                             // 1 Hz square wave on the open-drain CLKOUT pin
    rtc.setClockOutput(0);                                   // Drive CLKOUT, (frequencyHz 32768|1024|32|1|0=off) → bool
                                                             // 0 = high impedance, saves power
    rtc.setCentury(0);                                       // Write century bit, (value 0|1) → void
                                                             // toggled by the chip at the 99 → 00 rollover

    rtc.onInterrupt(onEvent);                                // Subscribe to interrupts, (callback, intPin=nullptr) → void
                                                             // needs an INT pin on the connection or the intPin argument
    rtc.enableInterrupt(PCF8563Full::SOURCE_ALARM | PCF8563Full::SOURCE_TIMER);  // Enable sources, (source) → void
                                                             // sets AIE and TIE
    uint8_t flags = rtc.pollInterrupt();                     // Poll & clear flags, () → uint8_t
                                                             // returns AF/TF and clears the ones that were set
    rtc.disableInterrupt(PCF8563Full::SOURCE_ALARM | PCF8563Full::SOURCE_TIMER);  // Disable sources, (source) → void
    rtc.offInterrupt();                                      // Unsubscribe, () → void

    printf("%04u-%02u-%02u %02u:%02u:%02u valid=%d\n",
        dt.year, dt.month, dt.day, dt.hour, dt.minute, dt.second, valid);
    printf("alarm %u:%02u af=%d timer=%u tf=%d flags=0x%02X\n",
        alarm.hour, alarm.minute, af, remaining, tf, flags);
}
