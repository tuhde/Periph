#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "Max31341.h"

#define I2C_NODE DT_NODELABEL(i2c0)

static int passed = 0, failed = 0;

static void check_true(bool cond, const char *label) {
    if (cond) { printk("PASS %s\n", label); passed++; }
    else       { printk("FAIL %s\n", label); failed++; }
}

static void waitMs(unsigned ms) {
    k_sleep(K_MSEC(ms));
}

int main(void) {
    const struct device *i2c_dev = DEVICE_DT_GET(I2C_NODE);
    if (!device_is_ready(i2c_dev)) {
        printk("FAIL device_ready\n");
        return 1;
    }
    I2CConnectionZephyr connection(i2c_dev, Max31341Minimal::I2C_ADDRESS);
    Max31341Minimal rtc(connection);                        // Create MAX31341 driver, (connection)
    check_true(rtc.valid(), "construct_minimal");           // Check REVID, () → bool

    Max31341Minimal::DateTime dt{2027, 1, 1, 5, 12, 0, 0};
    check_true(rtc.setDatetime(dt), "set_datetime");        // Write date/time, (DateTime) → bool
    waitMs(1200);
    Max31341Minimal::DateTime readBack;
    rtc.getDatetime(readBack);                              // Read date/time, (DateTime&) → void
    check_true(readBack.year == 2027 && readBack.month == 1 && readBack.day == 1 && readBack.weekday == 5,
               "datetime_roundtrip_date");
    check_true(readBack.hour == 12 && readBack.minute == 0 && readBack.second <= 3, "datetime_roundtrip_time");

    Max31341Minimal::DateTime late{2105, 2, 28, 4, 23, 59, 59};
    rtc.setDatetime(late);
    waitMs(1200);
    rtc.getDatetime(readBack);
    check_true(readBack.year == 2105 && ((readBack.month == 2 && readBack.day == 28) ||
                                         (readBack.month == 3 && readBack.day == 1)), "datetime_century");

    Max31341Full rtc_full(connection);                      // Create MAX31341 Full driver, (connection)
    check_true(rtc_full.revision() == 0x1, "revision");     // Read REVID, () → uint8_t
    rtc_full.clearFlags();                                  // Read and drop all flags, () → uint8_t
    check_true(!rtc_full.oscillatorStopped(), "oscillator_running_after_set");

    const uint8_t ram0[3] = {0x12, 0x34, 0x56};
    const uint8_t ram60[4] = {0xCA, 0xFE, 0x42, 0x99};
    uint8_t back[4] = {0, 0, 0, 0};
    rtc_full.writeRam(0, ram0, 3);                          // Write RAM, (address, data, length) → bool
    rtc_full.writeRam(60, ram60, 4);
    rtc_full.readRam(0, back, 3);                           // Read RAM, (address, data, length) → bool
    bool ramOk = back[0] == 0x12 && back[1] == 0x34 && back[2] == 0x56;
    rtc_full.readRam(60, back, 4);
    ramOk = ramOk && back[0] == 0xCA && back[1] == 0xFE && back[2] == 0x42 && back[3] == 0x99;
    check_true(ramOk, "ram_roundtrip");

    const int8_t ANY = Max31341Full::ANY;
    rtc_full.setAlarm(2, {ANY, 30, 6, 3, ANY});             // Program alarm, (index, Alarm) → bool
    Max31341Full::Alarm alarm;
    rtc_full.getAlarm(2, alarm);                            // Decode alarm, (index, Alarm&) → bool
    check_true(alarm.second == ANY && alarm.minute == 30 && alarm.hour == 6 && alarm.day == 3 && alarm.date == ANY,
               "alarm_roundtrip");
    rtc_full.disableAlarm(2);                               // A2IE = 0, (index) → bool

    rtc_full.setAlarm(1, {ANY, ANY, ANY, ANY, ANY});        // once per second
    waitMs(1200);
    check_true(rtc_full.alarmFlag(1), "alarm_flag_set");    // Read and consume A1F, (index) → bool
    rtc_full.disableAlarm(1);

    rtc_full.setTimer(16, 16);                              // Countdown 1 s, (count, frequencyHz, repeat) → bool
    waitMs(1300);
    check_true((rtc_full.clearFlags() & Max31341Full::SOURCE_TIMER) != 0, "timer_flag_set");
    rtc_full.stopTimer();                                   // TE = 0, () → void
    uint8_t count = rtc_full.readTimer();                   // Read Timer_Count, () → uint8_t
    check_true(count == 0 || count == 16, "timer_stopped");

    printk("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
