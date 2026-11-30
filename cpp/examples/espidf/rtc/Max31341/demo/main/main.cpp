#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Max31341.h"

static void show(const char* label, unsigned long value) {
    printf("%s %lu\n", label, value);
}
static void showDt(const char* label, const Max31341Minimal::DateTime& dt) {
    printf("%s %04u-%02u-%02u %02u:%02u:%02u weekday %u\n", label, dt.year, dt.month, dt.day,
           dt.hour, dt.minute, dt.second, dt.weekday);
}
static void waitMs(unsigned ms) {
    vTaskDelay(pdMS_TO_TICKS(ms));
}
static void onIrq(uint8_t status) {
    printf("interrupt status 0x%02X\n", status);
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
    dev_cfg.device_address = Max31341Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    Max31341Full rtc(connection);                          // Create MAX31341 Full driver, (connection)
    show("revision", rtc.revision());                    // Read REVID, () → uint8_t
    Max31341Minimal::DateTime dt;

    // --- A stopped oscillator means the time is not valid ---
    // OSF is set after the first power-up; the chip comes out of reset with the
    // oscillator off, which the constructor fixes. Set a known time once.
    if (rtc.oscillatorStopped()) {                       // Read and consume OSF, () → bool
        Max31341Minimal::DateTime start = {2027, 1, 1, 5, 12, 0, 0};
        rtc.setDatetime(start);                          // Write date/time, (DateTime) → bool
        show("oscillator had stopped - clock set", 1);
    }
    rtc.clearFlags();                                    // Drop stale flags, () → uint8_t
    rtc.setTimeout(true);                                // Keep the I²C bus timeout, (enabled) → void

    // --- The running clock ---
    for (int i = 0; i < 10; i++) {
        rtc.getDatetime(dt);                             // Read date/time, (DateTime&) → void
        showDt("time", dt);
        waitMs(1000);
    }

    // --- Alarm 1 five seconds ahead (hour, minute and second match) ---
    const int8_t ANY = Max31341Full::ANY;
    rtc.getDatetime(dt);
    unsigned long total = dt.hour * 3600UL + dt.minute * 60UL + dt.second + 5;
    rtc.setAlarm(1, {(int8_t)(total % 60), (int8_t)((total / 60) % 60), (int8_t)((total / 3600) % 24), ANY, ANY});  // Program alarm, (index, Alarm) → bool
    Max31341Full::Alarm alarm;
    rtc.getAlarm(1, alarm);                              // Decode alarm, (index, Alarm&) → bool
    show("alarm 1 second", (unsigned long)alarm.second);
    rtc.onInterrupt(onIrq);                              // Subscribe, (callback, intPin=nullptr) → void
    rtc.enableInterrupt(Max31341Full::SOURCE_ALARM1);    // A1IE + INTCN = 1, (source) → bool
    bool fired = false;
    for (int i = 0; i < 16 && !fired; i++) {
        uint8_t status = rtc.pollInterrupt();            // Read and clear flags, () → uint8_t
        show("flags", status);
        fired = (status & Max31341Full::SOURCE_ALARM1) != 0;
        waitMs(500);
    }
    show("alarm 1 fired", fired);
    rtc.offInterrupt();                                  // Unsubscribe, () → void
    rtc.disableInterrupt(Max31341Full::SOURCE_ALARM1);   // Clear A1IE, (source) → bool
    rtc.disableAlarm(1);                                 // A1IE = 0, (index) → bool
    show("alarm 1 flag now", rtc.alarmFlag(1));          // Read and consume A1F, (index) → bool

    // --- Repeating countdown: 32 counts at 16 Hz = 2 s ---
    rtc.setTimer(32, 16, true);                          // Countdown, (count, frequencyHz, repeat) → bool
    for (int i = 0; i < 3; i++) {
        waitMs(2100);
        show("timer flag", (rtc.clearFlags() & Max31341Full::SOURCE_TIMER) != 0);
        show("count", rtc.readTimer());                  // Read Timer_Count, () → uint8_t
    }
    rtc.pauseTimer();                                    // TPAUSE = 1, () → void
    show("paused at", rtc.readTimer());
    waitMs(1000);
    show("still", rtc.readTimer());
    rtc.resumeTimer();                                   // TPAUSE = 0, () → void
    rtc.stopTimer();                                     // TE = 0, () → void

    // --- 1 Hz square wave on INTB/CLKOUT ---
    rtc.setExternalClock(0);                             // Internal oscillator, (frequencyHz) → bool
    rtc.setSquareWave(1);                                // Square wave, (frequencyHz) → bool
    show("1 Hz square wave on INTB/CLKOUT", 1);
    waitMs(3000);

    // --- 64 bytes of RAM ---
    const uint8_t msg[5] = {'h', 'e', 'l', 'l', 'o'};
    rtc.writeRam(0, msg, 5);                             // Write RAM, (address, data, length) → bool
    uint8_t ram[5];
    rtc.readRam(0, ram, 5);                              // Read RAM, (address, data, length) → bool
    show("RAM[0]", ram[0]);

    // --- Backup supply on AIN ---
    // Only with a super-capacitor or rechargeable cell on AIN: power management
    // with automatic switch-over and a 3 kΩ trickle charger. Skipped by default.
    const bool supercapAttached = false;
    if (supercapAttached) {
        rtc.setPowerManagement(Max31341Full::SUPPLY_AUTO);  // D_MODE = 01, automatic, (supply) → bool
        rtc.setTrickleCharger(3);                        // 3 kΩ + Schottky, (resistorKohm, diode) → bool
    } else {
        rtc.setTrickleCharger(0);                        // Charger off
        show("trickle charger skipped (no super-capacitor)", 0);
    }

    // --- Analog comparator and digital input ---
    // Drive AIN across 1.7 V (or toggle D1) during the next 3 s to see the flags.
    rtc.setComparator(1.7f, false);                      // D_MODE = 00, BREF, AIP, (thresholdV, rising) → bool
    rtc.setDigitalInterruptPolarity(false);              // D1 falling edge, (rising) → void
    rtc.clearFlags();
    waitMs(3000);
    uint8_t flags = rtc.clearFlags();
    show("analog flag", (flags & Max31341Full::SOURCE_ANALOG) != 0);
    show("digital flag", (flags & Max31341Full::SOURCE_DIGITAL) != 0);

    // --- Data retention: 5 nA, the clock stops ---
    rtc.getDatetime(dt);
    showDt("before", dt);
    rtc.enterDataRetention();                            // DATA_RETEN, then OSCONZ, () → void
    waitMs(2000);
    rtc.exitDataRetention();                             // back to normal operation, () → void
    rtc.getDatetime(dt);
    showDt("after", dt);

    // --- Stopping the oscillator sets OSF ---
    rtc.stopOscillator();                                // OSCONZ = 1, () → void
    waitMs(1000);
    rtc.startOscillator();                               // OSCONZ = 0, () → void
    show("OSF after stop/start", rtc.oscillatorStopped());
    rtc.softReset();                                     // SWRSTN 0 → 1, () → void
}
