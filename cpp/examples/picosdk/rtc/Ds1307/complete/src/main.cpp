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

static void print_dt(const Ds1307Minimal::DateTime& dt) {
    out("%04u-%02u-%02u %02u:%02u:%02u\n", (unsigned)dt.year, (unsigned)dt.month, (unsigned)dt.day,
        (unsigned)dt.hour, (unsigned)dt.minute, (unsigned)dt.second);
}

static void run(Ds1307Full& rtc) {
    Ds1307Minimal::DateTime set = {2026, 11, 29, 7, 14, 30, 0};
    rtc.setDatetime(set);                                               // Write calendar clock, (year 2000–2099, month, day, weekday 1=Mon…7=Sun, hour, minute, second) → bool
                                                                        // one 7-byte write; CH = 0 starts the oscillator, 24-hour mode
    Ds1307Minimal::DateTime dt;
    rtc.getDatetime(dt);                                                // Read calendar clock, () → DateTime
                                                                        // one burst read of 0x00–0x06; hour is always 0–23
    bool running = rtc.isRunning();                                     // Query oscillator, () → bool
                                                                        // true when SECONDS.CH = 0
    bool ok = rtc.valid();                                              // Query time validity, () → bool
                                                                        // false after a first power-up or a lost backup cell
    rtc.halt();                                                         // Stop the oscillator, () → void
                                                                        // CH = 1: minimises the backup current
    rtc.start();                                                        // Start the oscillator, () → void
                                                                        // CH = 0, the seconds value is kept

    rtc.setTime(9, 5, 0);                                               // Write time, (hour 0–23, minute, second) → bool
                                                                        // keeps CH and the current 12/24-hour mode
    uint8_t hour, minute, second;
    rtc.getTime(hour, minute, second);                                  // Read time, () → (hour, minute, second)
    rtc.setDate(2026, 11, 30, 1);                                       // Write date, (year, month, day, weekday 1=Mon…7=Sun) → bool
    uint16_t year;
    uint8_t month, day, weekday;
    rtc.getDate(year, month, day, weekday);                             // Read date, () → (year, month, day, weekday)

    rtc.setHourMode(true);                                              // Select 12/24-hour mode, (hour12) → void
                                                                        // re-enters the current hour in the new format
    rtc.setHourMode(false);                                             // Back to 24-hour mode, (hour12) → void

    rtc.setSquareWave(1);                                               // Enable square wave, (frequencyHz 1|4096|8192|32768|0=off) → bool
                                                                        // SQWE = 1; open-drain SQW/OUT needs a pull-up
    rtc.setSquareWave(0);                                               // Disable square wave, (0) → bool
                                                                        // SQWE = 0, the pin follows OUT
    rtc.setOutput(true);                                                // Drive SQW/OUT as a level, (level) → void
                                                                        // SQWE = 0, OUT = 1: open drain released
    uint8_t control = rtc.getControl();                                 // Read CONTROL, () → uint8_t
                                                                        // OUT bit 7, SQWE bit 4, RS bits 1:0

    const uint8_t msg[] = {'P', 'e', 'r', 'i', 'p', 'h'};
    rtc.writeRam(0, msg, sizeof(msg));                                  // Write battery-backed RAM, (address 0–55, data, length) → bool
                                                                        // starts at register 0x08 + address, no wrap past 55
    uint8_t data[7] = {0};
    rtc.readRam(0, data, 6);                                            // Read battery-backed RAM, (address 0–55, buf, length) → bool

    print_dt(dt);
    out("running=%d valid=%d\n", running ? 1 : 0, ok ? 1 : 0);
    out("%02u:%02u:%02u %04u-%02u-%02u weekday %u\n", (unsigned)hour, (unsigned)minute, (unsigned)second,
        (unsigned)year, (unsigned)month, (unsigned)day, (unsigned)weekday);
    out("CONTROL=0x%02X RAM=%s\n", (unsigned)control, (const char*)data);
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
