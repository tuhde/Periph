#include <zephyr/kernel.h>
#include <zephyr/device.h>
#include <zephyr/devicetree.h>
#include "I2CConnectionZephyr.h"
#include "Ds1371.h"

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
    I2CConnectionZephyr connection(i2c_dev, Ds1371Minimal::I2C_ADDRESS);
    Ds1371Minimal rtc(connection);                          // Create DS1371 driver, (connection)

    rtc.setSeconds(1798761600UL);                           // Write 32-bit counter, (seconds) → void
    uint32_t seconds = rtc.getSeconds();                    // Read 32-bit counter, () → uint32_t
    check_true(seconds >= 1798761600UL && seconds <= 1798761602UL, "seconds_roundtrip");

    Ds1371Minimal::DateTime dt{2027, 1, 1, 5, 12, 0, 0};
    check_true(rtc.setDatetime(dt), "set_datetime");        // Write UTC date/time, (DateTime) → bool
    Ds1371Minimal::DateTime readBack;
    rtc.getDatetime(readBack);                              // Read UTC date/time, (DateTime&) → void
    check_true(readBack.year == 2027 && readBack.month == 1 && readBack.day == 1 && readBack.weekday == 5,
               "datetime_roundtrip_date");
    check_true(readBack.hour == 12 && readBack.minute == 0, "datetime_roundtrip_time");

    Ds1371Full rtc_full(connection);                        // Create DS1371 Full driver, (connection)
    check_true(!rtc_full.oscillatorStopped(), "oscillator_running_after_set");

    rtc_full.setSquareWave(1);                              // Square wave, (frequencyHz) → bool
    check_true((rtc_full.getControl() & 0x0E) == 0x00, "square_wave_1hz");

    rtc_full.disableAlarm();                                // WACE = AIE = 0, () → void
    const uint8_t ram[3] = {0x12, 0x34, 0x56};
    uint8_t back[3] = {0, 0, 0};
    rtc_full.writeRam(ram);                                 // Write RAM, (data[3]) → void
    rtc_full.readRam(back);                                 // Read RAM, (data[3]) → void
    check_true(back[0] == 0x12 && back[1] == 0x34 && back[2] == 0x56, "ram_roundtrip");

    rtc_full.setAlarm(1, true);                             // Periodic alarm, (seconds, enableInterrupt) → bool
    check_true((rtc_full.getControl() & 0x69) == 0x49, "alarm_control_bits");
    waitMs(2200);
    check_true(rtc_full.alarmFlag(), "alarm_flag_set");     // Read AF, () → bool
    rtc_full.clearAlarmFlag();                              // Clear AF, () → void
    rtc_full.disableInterrupt(Ds1371Full::SOURCE_ALARM);    // Clear AIE/WACE/INTCN, (source) → bool
    check_true(!rtc_full.alarmFlag(), "alarm_flag_cleared");

    printk("===DONE: %d passed, %d failed===\n", passed, failed);
    return failed == 0 ? 0 : 1;
}
