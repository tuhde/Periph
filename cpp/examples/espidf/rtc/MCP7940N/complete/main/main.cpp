#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "MCP7940N.h"

static void show(const char* label, unsigned long value) {
    printf("%s %lu\n", label, value);
}
static void showDt(const char* label, const MCP7940NMinimal::DateTime& dt) {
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
    dev_cfg.device_address = MCP7940NMinimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    MCP7940NFull rtc(connection);                          // Create MCP7940N Full driver, (connection)
    show("valid", rtc.valid());                          // Reads acknowledged, () → bool
                                                          // the constructor only reads RTCSEC/RTCWKDAY
    show("power failed", rtc.powerFailed());             // Read PWRFAIL, () → bool
    MCP7940NFull::PowerFailTime down, up;
    rtc.readPowerFailTimes(down, up);                    // Read time-stamps, (PowerFailTime&, PowerFailTime&) → void
                                                          // month, day, hour, minute; zero when PWRFAIL is clear
    show("power down month", down.month);
    show("power up minute", up.minute);
    rtc.clearPowerFail();                                // PWRFAIL = 0, () → void
                                                          // also resets the time-stamps

    MCP7940NMinimal::DateTime dt = {2027, 1, 1, 5, 12, 0, 0};
    rtc.setDatetime(dt);                                 // Write date/time, (DateTime) → bool
                                                          // 24-hour mode, ST = 1; weekday 0 = Sunday; clears PWRFAIL
    rtc.getDatetime(dt);                                 // Read date/time, (DateTime&) → void
    showDt("time", dt);
    show("leap year", rtc.isLeapYear());                 // Read LPYR, () → bool

    rtc.enableBattery(true);                             // VBATEN, (on) → void
                                                          // without it the clock stops when VCC fails
    rtc.stopOscillator();                                // ST = 0, () → void
    rtc.startOscillator();                               // ST = 1, () → void
    show("running", rtc.oscillatorRunning());            // Read OSCRUN, () → bool

    MCP7940NFull::Alarm a0 = {30, 0, 12, 5, 1, 1, MCP7940NFull::MATCH_ALL, false, false, false};
    rtc.setAlarm(0, a0);                                 // Program alarm, (index, Alarm) → bool
                                                          // clears ALMxIF and sets ALMxEN; MATCH_* selects the compared fields
    MCP7940NFull::Alarm a1 = {0, 15, 0, 0, 1, 1, MCP7940NFull::MATCH_MINUTES, true, false, false};
    rtc.setAlarm(1, a1);                                 // activeHigh sets ALMPOL, shared by both alarms
    MCP7940NFull::Alarm got;
    rtc.getAlarm(0, got);                                // Decode alarm, (index, Alarm&) → bool
    show("alarm 0 hour", got.hour);
    show("alarm 0 flag", rtc.alarmFlag(0));              // Read ALMxIF, (index) → bool
    rtc.clearAlarmFlag(0);                               // ALMxIF = 0, (index) → bool
    rtc.disableAlarm(1);                                 // ALMxEN = 0, (index) → bool

    rtc.setSquareWave(1);                                // MFP square wave, (frequencyHz: 1/4096/8192/32768/64, 0 = off) → bool
                                                          // clears both alarm enables; 64 = coarse-trim output
    rtc.setSquareWave(0);
    rtc.disableAlarm(0);
    rtc.setOutput(true);                                 // MFP general-purpose output, (level) → void
                                                          // only with SQWEN = 0 and both alarms off

    rtc.setTrim(10.0f);                                  // Digital trim, (ppm, coarse=false) → bool
                                                          // ≈ 1.017 ppm per step, ±129 ppm; positive = add clocks
    show("trim ppm x100", (unsigned long)(rtc.getTrim() * 100.0f + 0.5f));  // Read trim, () → float
    rtc.useExternalClock(false);                         // EXTOSC, (on) → void

    const uint8_t msg[6] = {'P', 'e', 'r', 'i', 'p', 'h'};
    rtc.writeSram(0, msg, 6);                            // Write SRAM, (address, data, length) → bool
    uint8_t sram[6];
    rtc.readSram(0, sram, 6);                            // Read SRAM, (address, data, length) → bool
    show("sram[0]", sram[0]);

    rtc.onInterrupt(onIrq);                              // Subscribe, (callback, intPin=nullptr) → void
                                                          // MFP edge per ALMPOL; without a pin call pollInterrupt()
    rtc.enableInterrupt(MCP7940NFull::SOURCE_ALARM0 | MCP7940NFull::SOURCE_ALARM1);  // ALMxEN = 1, SQWEN = 0, (source) → bool
    show("flags", rtc.pollInterrupt());                  // Read and clear alarm flags, () → uint8_t
    rtc.disableInterrupt(MCP7940NFull::SOURCE_ALARM0 | MCP7940NFull::SOURCE_ALARM1);  // ALMxEN = 0, (source) → bool
    rtc.offInterrupt();                                  // Unsubscribe, () → void
}
