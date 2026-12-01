#include <cstdio>
#include <unistd.h>
#include "I2CConnectionLinux.h"
#include "PCF8563.h"

// Alarm clock: checks whether the clock survived (voltage-low flag) and sets
// it if not, prints the time for 10 s, arms an alarm for the next full
// minute, runs a 3 s one-shot countdown, then puts a 1 Hz square wave on
// CLKOUT for a few seconds.

static volatile uint8_t pendingFlags = 0;

static void onEvent(uint8_t flags) {
    pendingFlags |= flags;
}

int main() {
    I2CConnectionLinux connection(1, PCF8563Minimal::I2C_ADDRESS);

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
        usleep((1000) * 1000);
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
        if (!rtc.alarmFlag()) { usleep((1000) * 1000); continue; }  // Read alarm flag, () → bool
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
        usleep((100) * 1000);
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
    usleep((5000) * 1000);
    rtc.setClockOutput(0);                                   // Drive CLKOUT, (frequencyHz 32768|1024|32|1|0=off) → bool
    printf("CLKOUT off\n");
    return 0;
}
