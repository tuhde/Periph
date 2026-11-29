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
}
