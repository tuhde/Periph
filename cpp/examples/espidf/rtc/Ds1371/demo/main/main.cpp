#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Ds1371.h"

static void show(const char* label, unsigned long value) {
    printf("%s %lu\n", label, value);
}
static void showDt(const char* label, const Ds1371Minimal::DateTime& dt) {
    printf("%s %04u-%02u-%02uT%02u:%02u:%02uZ weekday %u\n", label, dt.year, dt.month, dt.day,
           dt.hour, dt.minute, dt.second, dt.weekday);
}
static void waitMs(unsigned ms) {
    vTaskDelay(pdMS_TO_TICKS(ms));
}
static void onAlarm(uint8_t status) {
    printf("alarm status 0x%02X\n", status);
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
    dev_cfg.device_address = Ds1371Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    Ds1371Full rtc(connection);                          // Create DS1371 Full driver, (connection)

    /* A stopped oscillator means the counter is meaningless. OSF is set at first
       power-up and after any oscillator stop; the counter has no epoch of its own,
       so seed it with Unix time (a fixed date here — use the host clock if any). */
    if (rtc.oscillatorStopped()) {                       // Read OSF, () → bool
        Ds1371Minimal::DateTime start = {2027, 1, 1, 5, 0, 0, 0};
        rtc.setDatetime(start);                          // Write UTC date/time, (DateTime) → bool
        show("oscillator was stopped - counter set", 1);
    }

    /* Elapsed-time clock: the counter is plain Unix time. */
    for (int i = 0; i < 10; i++) {
        Ds1371Minimal::DateTime dt;
        show("seconds", rtc.getSeconds());               // Read counter, () → uint32_t
        rtc.getDatetime(dt);                             // Read UTC date/time, (DateTime&) → void
        showDt("utc", dt);
        waitMs(1000);
    }

    /* 1 Hz square wave on SQW/INT (restarted by every counter write). */
    rtc.setSquareWave(1);                                // Square wave, (frequencyHz) → bool
    show("control", rtc.getControl());                   // Read CONTROL, () → uint8_t
    waitMs(3000);

    /* Periodic alarm: AF every 5 s, SQW/INT low until cleared. */
    rtc.onInterrupt(onAlarm);                            // Subscribe, (callback, intPin = nullptr) → void
    rtc.setAlarm(5, true);                               // Periodic alarm, (seconds, enableInterrupt) → bool
    rtc.enableInterrupt(Ds1371Full::SOURCE_ALARM);       // Alarm mode + INTCN/AIE/WACE, (source) → bool
    bool fired = false;
    for (int i = 0; i < 140 && !fired; i++) {
        fired = (rtc.pollInterrupt() & Ds1371Full::STATUS_ALARM) != 0;  // Read STATUS and clear AF, () → uint8_t
        waitMs(50);
    }
    show("alarm fired", fired);
    rtc.offInterrupt();                                  // Unsubscribe, () → void
    if (rtc.alarmFlag()) rtc.clearAlarmFlag();           // Read AF, () → bool; clear AF, () → void
    rtc.disableInterrupt(Ds1371Full::SOURCE_ALARM);      // Clear AIE/WACE/INTCN, (source) → bool

    /* Watchdog: 2048 ticks = 0.5 s, fed three times, then left to expire. */
    rtc.setWatchdog(2048);                               // Arm watchdog, (ticks) → bool
    for (int i = 0; i < 3; i++) {
        waitMs(200);
        rtc.feedWatchdog();                              // Reload watchdog, () → void
        show("fed watchdog, AF", rtc.alarmFlag());
    }
    show("watchdog seed (ticks)", rtc.getWatchdog());    // Read counter seed (also feeds), () → uint32_t
    waitMs(600);
    show("watchdog expired, AF", rtc.alarmFlag());       // AF stays set during the 250 ms pulse
    waitMs(300);
    show("after the 250 ms pulse, AF", rtc.alarmFlag()); // AF clears itself in watchdog mode
    rtc.disableInterrupt(Ds1371Full::SOURCE_WATCHDOG);   // Clear AIE/WACE/INTCN, (source) → bool

    /* With the counter disabled its three bytes are RAM. */
    rtc.disableAlarm();                                  // WACE = AIE = 0, () → void
    const uint8_t ram[3] = {0xCA, 0xFE, 0x42};
    rtc.writeRam(ram);                                   // Write RAM, (data[3]) → void
    uint8_t back[3];
    rtc.readRam(back);                                   // Read RAM, (data[3]) → void
    show("ram0", back[0]);
    show("ram1", back[1]);
    show("ram2", back[2]);

    /* Stopping the oscillator halts the counter and sets OSF. */
    rtc.stopOscillator();                                // EOSC = 1, () → void
    waitMs(1000);
    show("OSF after stop", rtc.oscillatorStopped());
    rtc.startOscillator();                               // EOSC = 0, () → void
    rtc.clearOscillatorFlag();                           // Clear OSF, () → void
    show("OSF after restart and clear", rtc.oscillatorStopped());
}
