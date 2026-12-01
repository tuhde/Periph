#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "PCF8563.h"

static void onEvent(uint8_t flags) {
    printf("interrupt flags=0x%02X\n", flags);
}

int main(void) {
    stdio_init_all();
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, PCF8563Minimal::I2C_ADDRESS);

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
    return 0;
}
