#include <stdio.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Ds1307.h"

static void out(const char* fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    vprintf(fmt, ap);
    va_end(ap);
}
static void pause_ms(unsigned ms) { vTaskDelay(pdMS_TO_TICKS(ms)); }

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
    dev_cfg.device_address = Ds1307Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 100000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);
    I2CConnectionESPIDF connection(dev);                                // Create I²C connection, (dev 0x68)
    Ds1307Full rtc(connection);                                        // Create DS1307 Full driver, (connection)
    run(rtc);
    while (true) pause_ms(1000);
}
