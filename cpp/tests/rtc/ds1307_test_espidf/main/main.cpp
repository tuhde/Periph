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

static int passed = 0;
static int failed = 0;

static void check_true(bool cond, const char* label) {
    if (cond) { out("PASS %s\n", label); passed++; }
    else      { out("FAIL %s\n", label); failed++; }
}
#define CHECK(c, l) check_true((c), (l))

static void run_tests(Ds1307Full& rtc) {
    Ds1307Minimal::DateTime set = {2026, 11, 29, 7, 12, 0, 0};
    CHECK(rtc.setDatetime(set), "set_datetime");
    Ds1307Minimal::DateTime dt;
    rtc.getDatetime(dt);
    CHECK(dt.year == 2026 && dt.month == 11 && dt.day == 29 && dt.weekday == 7, "datetime_roundtrip_date");
    CHECK(dt.hour == 12 && dt.minute == 0 && dt.second <= 2, "datetime_roundtrip_time");
    CHECK(rtc.isRunning() && rtc.valid(), "running_after_set_datetime");

    rtc.halt();
    CHECK(!rtc.isRunning(), "halted");
    rtc.start();
    CHECK(rtc.isRunning(), "restarted");

    uint8_t hour = 0, minute = 0, second = 0;
    CHECK(rtc.setTime(21, 15, 0), "set_time");
    rtc.getTime(hour, minute, second);
    CHECK(hour == 21 && minute == 15 && second <= 2, "time_roundtrip");
    CHECK(rtc.setDate(2024, 2, 29, 4), "set_date");
    uint16_t year = 0;
    uint8_t month = 0, day = 0, weekday = 0;
    rtc.getDate(year, month, day, weekday);
    CHECK(year == 2024 && month == 2 && day == 29 && weekday == 4, "date_roundtrip");

    rtc.setHourMode(true);
    rtc.getTime(hour, minute, second);
    CHECK(hour == 21, "hour_mode_12h_keeps_hour");
    rtc.setHourMode(false);
    rtc.getTime(hour, minute, second);
    CHECK(hour == 21, "hour_mode_24h_keeps_hour");

    CHECK(rtc.setSquareWave(1), "set_square_wave");
    CHECK((rtc.getControl() & 0x13) == 0x10, "square_wave_1hz");
    rtc.setOutput(true);
    CHECK((rtc.getControl() & 0x90) == 0x80, "output_high");
    rtc.setOutput(false);
    CHECK((rtc.getControl() & 0x90) == 0x00, "output_low");

    const uint8_t msg[] = {'P', 'e', 'r', 'i', 'p', 'h'};
    uint8_t buf[6] = {0};
    CHECK(rtc.writeRam(0, msg, sizeof(msg)), "write_ram");
    rtc.readRam(0, buf, sizeof(buf));
    CHECK(memcmp(buf, msg, sizeof(msg)) == 0, "ram_roundtrip");
    const uint8_t last = 0x5A;
    rtc.writeRam(55, &last, 1);
    rtc.readRam(55, buf, 1);
    CHECK(buf[0] == 0x5A, "ram_last_byte");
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
    I2CConnectionESPIDF connection(dev);
    Ds1307Full rtc(connection);
    run_tests(rtc);
    out("===DONE: %d passed, %d failed===\n", passed, failed);
}
