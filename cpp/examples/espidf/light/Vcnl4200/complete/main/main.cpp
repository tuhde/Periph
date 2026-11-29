#include <stdio.h>
#include "freertos/FreeRTOS.h"
#include "freertos/task.h"
#include "driver/i2c_master.h"
#include "I2CConnectionESPIDF.h"
#include "Vcnl4200.h"

static void show(const char* label, long value) {
    printf("%s %ld\n", label, value);
}
static void showf(const char* label, float value) {
    printf("%s %.4f\n", label, (double)value);
}
static void waitMs(unsigned ms) {
    vTaskDelay(pdMS_TO_TICKS(ms));
}
static void onFlags(uint8_t flags) {
    printf("interrupt 0x%02X\n", flags);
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
    dev_cfg.device_address = Vcnl4200Minimal::I2C_ADDRESS;
    dev_cfg.scl_speed_hz = 400000;
    i2c_master_dev_handle_t dev;
    i2c_master_bus_add_device(bus, &dev_cfg, &dev);

    I2CConnectionESPIDF connection(dev);
    Vcnl4200Full sensor(connection);                    // Create VCNL4200 Full driver, (connection)
    bool ok = sensor.init();                            // Check ID 0x1058, power on ALS 50 ms and PS 16 bit, () → bool
    // ERR_ID if the ID is not 0x1058 (mask 0xF0FF), ERR_BUS on a NACK; lastError() tells which
    show("init", ok);
    show("error", sensor.lastError());                  // Error of the last operation, () → int
    show("id", sensor.deviceId());                      // Read the ID register, () → uint16_t
    // 0x1058 for the VCNL4200 (bits 11:8 = version code); 0 on a bus error
    show("proximity", sensor.readProximity());          // Read proximity, () → uint16_t counts
    // PS_DATA; larger = closer
    showf("lux", sensor.readLux());                     // Read ambient light, () → float lux
    // ALS_DATA × sensitivity of the current integration time
    show("als", sensor.readAls());                      // Read raw ALS, () → uint16_t counts
    // ALS_DATA, 0–65535
    show("white", sensor.readWhite());                  // Read raw white channel, () → uint16_t counts
    // WHITE_DATA, 0–65535
    showf("sensitivity 400 ms", Vcnl4200Minimal::alsSensitivity(400));  // ALS resolution, (milliseconds) → float lx/count
    // static: 0.024, 0.012, 0.006, 0.003 lx/count
    showf("range 400 ms", Vcnl4200Minimal::alsMaxRange(400));  // ALS range, (milliseconds) → float lx
    // static: 1573, 786, 393, 197 lx

    sensor.setAlsIntegrationTime(100);                  // ALS integration time, (milliseconds 50/100/200/400) → bool
    // 100 ms = 0.012 lx/count, 786 lx range
    show("als it ms", sensor.getAlsIntegrationTime());  // ALS integration time, () → uint16_t ms
    // read back from ALS_CONF
    sensor.setAlsPersistence(2);                        // ALS persistence, (count 1/2/4/8) → bool
    // consecutive results outside the window
    sensor.setAlsInterruptChannel(false);               // ALS interrupt channel, (white) → bool
    // false = ALS channel, true = white channel
    sensor.setAlsThresholds(1000, 20000);               // ALS window, (low, high counts) → bool
    // counts = lux / sensitivity
    uint16_t low = 0, high = 0;
    sensor.getAlsThresholds(low, high);                 // ALS window, (low&, high&) → bool
    // ALS_THDL, ALS_THDH
    show("als low", low);
    show("als high", high);
    sensor.alsDisable();                                // ALS off, () → bool
    // ALS_SD = 1
    sensor.alsEnable();                                 // ALS on, () → bool
    // ALS_SD = 0; next result after one integration

    sensor.setPsResolution(16);                         // PS resolution, (bits 12/16) → bool
    // set before the thresholds
    sensor.setPsDuty(160);                              // IRED duty, (ratio 160/320/640/1280) → bool
    // on/off ratio 1/160
    sensor.setPsIntegrationTime(2.0f);                  // PS integration time, (t 1/1.5/2/4/8/9) → bool
    // in units of T
    sensor.setPsPersistence(2);                         // PS persistence, (count 1–4) → bool
    // consecutive hits for an interrupt
    sensor.setPsMultiPulse(2);                          // Multi-pulse, (count 1/2/4/8) → bool
    // IRED pulses per measurement
    sensor.setLedCurrent(100);                          // IRED current, (milliamperes 50–200) → bool
    // 50, 75, 100, 120, 140, 160, 180 or 200 mA
    sensor.setPsThresholds(1000, 3000);                 // PS window, (low away, high close) → bool
    // ERR_ARG above 4095 at 12 bit
    sensor.getPsThresholds(low, high);                  // PS window, (low&, high&) → bool
    // PS_THDL, PS_THDH
    show("ps low", low);
    show("ps high", high);
    sensor.setPsCancellation(0);                        // Cancellation, (level 0–65535) → bool
    // subtracted from every PS result
    sensor.setPsSunlight(true);                         // Sunlight, (cancel, doubleImmunity=false, capability1_5x=false, outputFF=false) → bool
    // PS_SC_EN; the flags set PS_SC_ADV, PS_SP and PS_SPO
    sensor.setPsSmartPersistence(true);                 // Smart persistence, (on) → bool
    // faster response with persistence > 1
    sensor.psDisable();                                 // PS off, () → bool
    // PS_SD = 1
    sensor.psEnable();                                  // PS on, () → bool
    // PS_SD = 0

    sensor.setPsActiveForce(true);                      // Active-force mode, (on) → bool
    // PS measures only on trigger
    show("triggered", sensor.triggerPs());              // One PS measurement, () → uint16_t counts
    // writes PS_TRIG, waits, reads PS_DATA
    sensor.setPsActiveForce(false);
    sensor.setPsLogicOutput(true);                      // Logic-output mode, (on) → bool
    // INT low while close, high once away
    waitMs(1000);
    sensor.setPsLogicOutput(false);

    show("status", sensor.status());                    // Interrupt flags, () → uint8_t
    // INT_FLAG high byte; reading clears it
    sensor.enableInterrupt(Vcnl4200Minimal::SOURCE_ALS_HIGH | Vcnl4200Minimal::SOURCE_PS_CLOSE);  // Enable sources, (source) → bool
    // ALS_INT_EN covers both ALS sources; ERR_MODE for ALS in logic-output mode
    show("pending", sensor.pollInterrupt());            // Pending flags, () → uint8_t
    // reads and clears INT_FLAG
    sensor.onInterrupt(onFlags);                        // Subscribe, (callback(flags), intPin=nullptr) → void
    // falling edge on INT; without a pin call service()
    for (int i = 0; i < 100; i++) {
        sensor.service();                               // Poll and deliver, () → void
        waitMs(100);
    }
    sensor.offInterrupt();                              // Unsubscribe, () → void
    sensor.disableInterrupt(Vcnl4200Minimal::SOURCE_ALS_HIGH | Vcnl4200Minimal::SOURCE_ALS_LOW | Vcnl4200Minimal::SOURCE_PS_CLOSE | Vcnl4200Minimal::SOURCE_PS_AWAY);  // Disable sources, (source) → bool
    // clears ALS_INT_EN and PS_INT
}
