#include <stdio.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "Ds1371.h"

static void show(const char* label, unsigned long value) {
    printf("%s %lu\n", label, value);
}
static void showDt(const char* label, const Ds1371Minimal::DateTime& dt) {
    printf("%s %04u-%02u-%02uT%02u:%02u:%02uZ weekday %u\n", label, dt.year, dt.month, dt.day,
           dt.hour, dt.minute, dt.second, dt.weekday);
}
static void onAlarm(uint8_t status) {
    printf("alarm status 0x%02X\n", status);
}

int main(void) {
    stdio_init_all();
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    I2CConnectionPicoSDK connection(i2c0, Ds1371Minimal::I2C_ADDRESS);
    Ds1371Full rtc(connection);                          // Create DS1371 Full driver, (connection)

    rtc.setSeconds(1798761600UL);                        // Write 32-bit counter, (seconds) → void
                                                          // one 4-byte write; resets the divider chain and clears OSF
    show("seconds", rtc.getSeconds());                   // Read 32-bit counter, () → uint32_t s
    Ds1371Minimal::DateTime dt = {2027, 1, 1, 5, 12, 0, 0};
    rtc.setDatetime(dt);                                 // Write UTC date/time, (DateTime) → bool
                                                          // converted to Unix seconds; weekday is only range-checked
    rtc.getDatetime(dt);                                 // Read UTC date/time, (DateTime&) → void
    showDt("utc", dt);

    show("osf", rtc.oscillatorStopped());                // Read oscillator stop flag, () → bool
    rtc.clearOscillatorFlag();                           // Clear OSF, () → void
    rtc.stopOscillator();                                // Stop oscillator (EOSC = 1), () → void
                                                          // low-power standby; the counter halts and OSF is set
    rtc.startOscillator();                               // Start oscillator (EOSC = 0), () → void
    show("control", rtc.getControl());                   // Read CONTROL, () → uint8_t

    rtc.setSquareWave(1);                                // Square wave on SQW/INT, (frequencyHz: 1/4096/8192/32768, 0 off) → bool
                                                          // INTCN = 0; 0 selects interrupt mode with AIE = 0 (pin idle)

    rtc.disableAlarm();                                  // Disable counter (WACE = AIE = 0), () → void
    const uint8_t ram[3] = {0x12, 0x34, 0x56};
    rtc.writeRam(ram);                                   // Write the 3 counter bytes as RAM, (data[3]) → void
    uint8_t back[3];
    rtc.readRam(back);                                   // Read the 3 counter bytes as RAM, (data[3]) → void
    show("ram0", back[0]);

    rtc.setAlarm(5, true);                               // Periodic alarm, (seconds: 1..16777215, enableInterrupt) → bool
                                                          // AF is set every 5 s; SQW/INT low until AF is cleared
    show("af", rtc.alarmFlag());                         // Read AF, () → bool
    rtc.clearAlarmFlag();                                // Clear AF, () → void

    rtc.setWatchdog(2048);                               // Arm watchdog, (ticks: 1..16777215) → bool
                                                          // timeout = ticks / 4096 s = 0.5 s; WDS must be low
    rtc.feedWatchdog();                                  // Reload watchdog, () → void
    show("watchdog", rtc.getWatchdog());                 // Read counter seed, () → uint32_t
                                                          // reading the counter also reloads the watchdog

    rtc.onInterrupt(onAlarm);                            // Subscribe to interrupts, (callback, intPin = nullptr) → void
                                                          // callback gets the pre-clear STATUS byte when AF was set
    rtc.enableInterrupt(Ds1371Full::SOURCE_ALARM);       // Alarm/watchdog mode + INTCN/AIE/WACE, (source) → bool
    show("status", rtc.pollInterrupt());                 // Read STATUS and clear AF, () → uint8_t
    rtc.disableInterrupt(Ds1371Full::SOURCE_ALARM);      // Clear AIE, WACE and INTCN, (source) → bool
    rtc.offInterrupt();                                  // Unsubscribe, () → void
    return 0;
}
