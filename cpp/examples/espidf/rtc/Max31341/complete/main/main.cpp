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
    show("valid", rtc.valid());                          // Check REVID, () → bool
                                                          // the constructor left reset and started the oscillator if needed
    Max31341Minimal::DateTime dt = {2027, 1, 1, 5, 12, 0, 0};
    rtc.setDatetime(dt);                                 // Write date/time, (DateTime) → bool
                                                          // one burst, then Set_RTC pulse (10 ms); runs one second later
    rtc.getDatetime(dt);                                 // Read date/time, (DateTime&) → void
    showDt("time", dt);
    show("revision", rtc.revision());                    // Read REVID, () → uint8_t

    show("osf", rtc.oscillatorStopped());                // Read and consume OSF, () → bool
                                                          // Int_status_reg clears on read; other flags are kept
    rtc.stopOscillator();                                // OSCONZ = 1, () → void
    rtc.startOscillator();                               // OSCONZ = 0, () → void
    rtc.softReset();                                     // SWRSTN 0 → 1, () → void

    const int8_t ANY = Max31341Full::ANY;
    rtc.setAlarm(1, {30, 0, 12, ANY, ANY});              // Program alarm, (index, Alarm{second, minute, hour, day, date}) → bool
                                                          // ANY fields are masked; also sets A1IE/A2IE
    rtc.setAlarm(2, {ANY, 0, 7, 1, ANY});                // Alarm 2 has no seconds; day = weekday match, date = day of month
    Max31341Full::Alarm alarm;
    rtc.getAlarm(1, alarm);                              // Decode alarm, (index, Alarm&) → bool
    show("alarm1 hour", (unsigned long)alarm.hour);
    show("alarm1 flag", rtc.alarmFlag(1));               // Read and consume A1F/A2F, (index) → bool
    rtc.disableAlarm(2);                                 // A2IE = 0, (index) → bool
    show("flags", rtc.clearFlags());                     // Read all flags and drop them, () → uint8_t

    rtc.setTimer(32, 16, true);                          // Countdown, (count: 1..255, frequencyHz: 1024/256/64/16, repeat=false) → bool
                                                          // TIF every 32 / 16 Hz = 2 s
    rtc.pauseTimer();                                    // TPAUSE = 1, () → void
    show("timer", rtc.readTimer());                      // Read Timer_Count, () → uint8_t
    rtc.resumeTimer();                                   // TPAUSE = 0, () → void
    rtc.stopTimer();                                     // TE = 0, () → void

    rtc.setSquareWave(1);                                // Square wave on INTB/CLKOUT, (frequencyHz: 1/4096/8192/32768, 0 = interrupt output) → bool
    rtc.setExternalClock(0);                             // Sync input on INTA/CLKIN, (frequencyHz: 1/50/60/32768, 0 = internal) → bool

    rtc.setComparator(2.0f, false);                      // AIN comparator, (thresholdV: 1.3/1.7/2.0/2.2, rising=false) → bool
    rtc.setPowerManagement(Max31341Full::SUPPLY_AUTO);   // AIN = backup supply, (supply: SUPPLY_AUTO/VCC/BACKUP) → bool
                                                          // automatic switch-over; analog flag = power fail
    rtc.setTrickleCharger(0, false);                     // Trickle charger, (resistorKohm: 3/6/11, 0 = off, diode=false) → bool
                                                          // only enable with a rechargeable cell on AIN
    rtc.setDigitalInterruptPolarity(true);               // D1 edge, (rising) → void
    rtc.setTimeout(true);                                // I²C bus timeout, (enabled) → void

    rtc.enterDataRetention();                            // DATA_RETEN = 1, OSCONZ = 1, () → void
                                                          // 5 nA; clock stops, RAM and registers are kept
    rtc.exitDataRetention();                             // DATA_RETEN = 0, OSCONZ = 0, () → void

    const uint8_t msg[6] = {'P', 'e', 'r', 'i', 'p', 'h'};
    rtc.writeRam(0, msg, 6);                             // Write RAM, (address: 0..63, data, length) → bool
    uint8_t ram[6];
    rtc.readRam(0, ram, 6);                              // Read RAM, (address, data, length) → bool
    show("ram0", ram[0]);

    rtc.onInterrupt(onIrq);                              // Subscribe, (callback, intPin=nullptr) → void
                                                          // callback gets the Int_status_reg flags
    rtc.enableInterrupt(Max31341Full::SOURCE_ALARM1 | Max31341Full::SOURCE_TIMER);  // Int_en bits + INTCN = 1, (source) → bool
    show("status", rtc.pollInterrupt());                 // Read and clear flags, () → uint8_t
    rtc.disableInterrupt(Max31341Full::SOURCE_ALARM1 | Max31341Full::SOURCE_TIMER); // Clear Int_en bits, (source) → bool
    rtc.offInterrupt();                                  // Unsubscribe, () → void
}
