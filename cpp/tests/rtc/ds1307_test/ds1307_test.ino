#include <Wire.h>
#include <stdarg.h>
#include <stdio.h>
#include <math.h>
#include <string.h>
#include <Periph.h>

#ifndef TEST_SDA
#define TEST_SDA 8
#endif
#ifndef TEST_SCL
#define TEST_SCL 9
#endif
#ifndef TEST_I2C_FREQ
#define TEST_I2C_FREQ 100000
#endif
#ifndef TEST_ADDR
#define TEST_ADDR 0x68
#endif

I2CConnection connection(Wire, TEST_ADDR);

static void out(const char* fmt, ...) {
    char text[128];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(text, sizeof(text), fmt, ap);
    va_end(ap);
    Serial.print(text);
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

void setup() {
    Serial.begin(115200);
    delay(2000);
#if defined(ARDUINO_ARCH_ESP32)
    Wire.begin(TEST_SDA, TEST_SCL, TEST_I2C_FREQ);
#else
    Wire.begin();
    Wire.setClock(TEST_I2C_FREQ);
#endif
    Ds1307Full rtc(connection);
    run_tests(rtc);
    out("===DONE: %d passed, %d failed===\n", passed, failed);
}

void loop() {
    delay(1000);
}
