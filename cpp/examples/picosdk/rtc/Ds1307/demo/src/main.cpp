#include <stdio.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include <hardware/gpio.h>
#include "pico/stdlib.h"
#include "I2CConnectionPicoSDK.h"
#include "Ds1307.h"

static void out(const char* fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    vprintf(fmt, ap);
    va_end(ap);
}
static void pause_ms(unsigned ms) { sleep_ms(ms); }

static void print_dt(const Ds1307Minimal::DateTime& dt) {
    out("%04u-%02u-%02u %02u:%02u:%02u\n", (unsigned)dt.year, (unsigned)dt.month, (unsigned)dt.day,
        (unsigned)dt.hour, (unsigned)dt.minute, (unsigned)dt.second);
}

// Build with -DBATTERY=1 to run the power-cycle step (only with a backup cell on VBAT).
#ifndef BATTERY
#define BATTERY 0
#endif

static void show(Ds1307Full& rtc) {
    Ds1307Minimal::DateTime dt;
    rtc.getDatetime(dt);                                                // Read calendar clock, () → DateTime
    print_dt(dt);
}

static void run(Ds1307Full& rtc) {
    // --- Is the stored time valid? ---
    // A fresh chip (or one whose backup cell was missing) powers up with CH = 1: the oscillator
    // is stopped and the time is meaningless. setDatetime writes all seven registers in one
    // transaction and clears CH, starting the clock.
    if (!rtc.valid()) {                                                 // Query time validity, () → bool
        Ds1307Minimal::DateTime dt = {2026, 11, 29, 7, 12, 0, 0};
        rtc.setDatetime(dt);                                            // Write calendar clock, (DateTime) → bool
        out("clock was halted: set to 2026-11-29 12:00:00\n");
    }
    out("running: %d\n", rtc.isRunning() ? 1 : 0);                     // Query oscillator, () → bool

    // --- Watch it tick ---
    for (int i = 0; i < 10; i++) {
        show(rtc);
        pause_ms(1000);
    }

    // --- 12-hour mode ---
    // The chip can count in 12-hour AM/PM format; the driver still returns 0–23, so only the
    // raw HOURS register changes (bit 6 = 12-hour, bit 5 = PM).
    uint8_t hour, minute, second;
    rtc.setHourMode(true);                                              // Select 12/24-hour mode, (hour12) → void
    rtc.getTime(hour, minute, second);                                  // Read time, () → (hour, minute, second)
    out("12-hour mode, time %02u:%02u:%02u\n", (unsigned)hour, (unsigned)minute, (unsigned)second);
    rtc.setHourMode(false);                                             // Back to 24-hour mode, (hour12) → void

    // --- Halt and restart ---
    // While halted (CH = 1) the time stands still and the backup current drops.
    rtc.halt();                                                         // Stop the oscillator, () → void
    uint8_t before;
    rtc.getTime(hour, minute, before);
    pause_ms(2000);
    rtc.getTime(hour, minute, second);
    out("halted for 2 s: second %u -> %u\n", (unsigned)before, (unsigned)second);
    rtc.start();                                                        // Start the oscillator, () → void

    // --- Correct the time and date separately ---
    rtc.getTime(hour, minute, second);
    rtc.setTime(hour, minute, 0);                                       // Write time, (hour, minute, second) → bool
    rtc.setDate(2026, 11, 29, 7);                                       // Write date, (year, month, day, weekday) → bool
    uint16_t year;
    uint8_t month, day, weekday;
    rtc.getDate(year, month, day, weekday);                             // Read date, () → (year, month, day, weekday)
    out("date: %04u-%02u-%02u weekday %u\n", (unsigned)year, (unsigned)month, (unsigned)day, (unsigned)weekday);

    // --- SQW/OUT ---
    // Connect an LED (with resistor) or a scope to SQW/OUT with a pull-up. At 1 Hz the LED
    // blinks; the clock registers update on its falling edge.
    rtc.setSquareWave(1);                                               // Enable square wave, (frequencyHz 1|4096|8192|32768|0=off) → bool
    out("1 Hz square wave for 5 s, CONTROL=0x%02X\n", (unsigned)rtc.getControl());  // Read CONTROL, () → uint8_t
    pause_ms(5000);
    rtc.setOutput(false);                                               // Drive SQW/OUT as a level, (level) → void
    out("static low for 2 s\n");
    pause_ms(2000);
    rtc.setOutput(true);
    out("static high (released), CONTROL=0x%02X\n", (unsigned)rtc.getControl());

    // --- Battery-backed RAM ---
    // 56 bytes survive a power loss as long as the backup cell is fitted.
    const char msg[] = "hello DS1307";
    rtc.writeRam(0, (const uint8_t*)msg, 12);                           // Write battery-backed RAM, (address 0–55, data, length) → bool
    char text[13] = {0};
    rtc.readRam(0, (uint8_t*)text, 12);                                 // Read battery-backed RAM, (address 0–55, buf, length) → bool
    out("RAM: %s\n", text);

    // --- Power cycle (only with a backup cell) ---
    // Manual step: remove the 5 V supply for a few seconds while the 3 V cell on VBAT stays
    // connected, then restore it. Time keeps running and the RAM keeps the message.
#if BATTERY
    out("remove VCC briefly now, then restore it ...\n");
    pause_ms(15000);
    show(rtc);
    memset(text, 0, sizeof(text));
    rtc.readRam(0, (uint8_t*)text, 12);
    out("RAM after power cycle: %s\n", text);
#endif
}

int main(void) {
    // I2C0 on GP4 (SDA) / GP5 (SCL) — pico-sdk default I2C pins
    i2c_init(i2c0, 100 * 1000);
    gpio_set_function(4, GPIO_FUNC_I2C);
    gpio_set_function(5, GPIO_FUNC_I2C);
    gpio_pull_up(4);
    gpio_pull_up(5);
    stdio_init_all();
    sleep_ms(2000);  // let USB CDC enumerate
    I2CConnectionPicoSDK connection(i2c0, Ds1307Minimal::I2C_ADDRESS); // Create I²C connection, (i2c, addr=0x68)
    Ds1307Full rtc(connection);                                        // Create DS1307 Full driver, (connection)
    run(rtc);
    return 0;
}
